package com.oupao.wiz

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import android.widget.VideoView
import java.lang.ref.WeakReference
import java.util.Collections
import java.util.WeakHashMap

/**
 * 名称：XhsVideoAdapter —— 小红书「正在播放的视频」直链提取
 *
 * 进程/调用方：只装在 com.xingin.xhs 进程（Boot.dispatch 分支）。
 * 关键点：aicy 原版用 CompatModule.hook(m).intercept { chain -> ... } 写法，这里逐个换成
 *         XBridge.hookMethod(m, XMH.before/after { p -> ... })：
 *           - intercept 里 proceed 之前做的事（读 args）→ XMH.before（p.argOrNull(i)）；
 *           - proceed 之后读返回值的事 → XMH.after（p.result）；
 *           - thisObject 在 before/after 都是 p.thisObject。
 *         小红书视频走 MediaPlayer / 自带 RedPlayerCore：从 setDataSource、Gson 反序列化、
 *         VideoStreamItem.getUrl、kotlinx 序列化器、OkHttp 请求 URL、Field.set 等多个入口
 *         抓 http(s) 流地址，再用「可见的 RedVideoView / 播放中的 player」确定当前这一条。
 */
internal object XhsVideoAdapter {
    private const val TAG = VideoSourceBridge.TAG
    private const val PACKAGE = "com.xingin.xhs"
    private const val MAX_AGE_MS = 120_000L
    private const val MAX_JSON_CHARS = 2_000_000
    private var activity = WeakReference<Activity>(null)
    private var registered = false
    private val viewSources = Collections.synchronizedMap(WeakHashMap<View, Pair<String, Long>>())
    private val playerSources = Collections.synchronizedMap(WeakHashMap<Any, Pair<String, Long>>())

    @JvmStatic
    fun install(cl: ClassLoader?) {
        val onResume = Activity::class.java.getDeclaredMethod("onResume")
        XBridge.hookMethod(onResume, XMH.after { p ->
            val current = p.thisObject as? Activity
            if (current?.packageName == PACKAGE) {
                activity = WeakReference(current)
                if (!registered) {
                    registered = true
                    current.applicationContext.registerReceiver(receiver,
                        IntentFilter(VideoSourceBridge.ACTION_SCAN), Context.RECEIVER_EXPORTED)
                }
            }
        })
        hookDataSource(cl, String::class.java)
        hookDataSource(cl, Context::class.java, Uri::class.java)
        installRedPlayer(cl)
        installViewBinding(cl)
        hookExtractor(cl)
        installNetworkHook(cl)
        installStreamHook(cl)
        installSerializerHook(cl)
        installVideoInfoHook(cl)
        installGsonHook(cl)
        installFieldHook(cl)
        SLog.i("$TAG: Xhs video hooks installed")
    }

    /** Gson fills model fields by reflection; catch the stream URL at the moment it is written. */
    private fun installFieldHook(cl: ClassLoader?) {
        try {
            val set = java.lang.reflect.Field::class.java
                .getDeclaredMethod("set", Any::class.java, Any::class.java)
            XBridge.hookMethod(set, XMH.before { p ->
                val field = p.thisObject as? java.lang.reflect.Field
                if (field != null && field.declaringClass.name.contains("VideoStreamItem") &&
                    (field.name == "url" || field.name == "masterUrl")) {
                    val value = p.argOrNull(1) as? String
                    if (value != null && (value.startsWith("http://") || value.startsWith("https://"))) {
                        capture(value)
                    }
                }
            })
            SLog.i("$TAG: Xhs field hook installed")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs field hook failed", error)
        }
    }

    /** The note detail payload is JSON; grab the stream URL before the player picks it. */
    private fun installGsonHook(cl: ClassLoader?) {
        try {
            val gson = Class.forName("com.google.gson.Gson", false, cl)
            val typeClass = Class.forName("java.lang.reflect.Type", false, cl)
            val signatures = listOf(
                arrayOf(String::class.java, Class::class.java),
                arrayOf(String::class.java, typeClass)
            )
            for (signature in signatures) {
                val method = try {
                    gson.getDeclaredMethod("fromJson", *signature)
                } catch (_: Throwable) {
                    continue
                }
                XBridge.hookMethod(method, XMH.before { p ->
                    val json = p.argOrNull(0) as? String
                    if (json != null && json.length < MAX_JSON_CHARS &&
                        (json.contains("masterUrl") || json.contains("\"video\""))) {
                        harvestJson(json)
                    }
                })
            }
            SLog.i("$TAG: Xhs gson hook installed")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs gson hook failed", error)
        }
    }

    private fun harvestJson(json: String) {
        val url = XhsVideoUrl.firstLikeVideo(json) ?: return
        capture(url)
    }

    /** ArchVideoInfoV2 is the note's whole video descriptor; mediaSource keeps the raw JSON. */
    private fun installVideoInfoHook(cl: ClassLoader?) {
        try {
            val serializer = Class.forName(
                "com.xingin.arch.model.note.media.video.ArchVideoInfoV2\$\$serializer",
                false, cl)
            val deserialize = serializer.declaredMethods.firstOrNull {
                it.name == "deserialize" && it.parameterCount == 1
            } ?: return
            XBridge.hookMethod(deserialize, XMH.after { p -> harvestVideoInfo(p.result) })
            SLog.i("$TAG: Xhs video info serializer hook installed")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs video info hook failed", error)
        }
    }

    private fun harvestVideoInfo(info: Any?) {
        if (info == null) return
        val source = readField(info, "mediaSource")?.toString() ?: ""
        val url = XhsVideoUrl.firstLikeVideo(source)
        if (url != null) {
            capture(url)
            return
        }
        val media = readField(info, "media") ?: return
        val stream = invokeNoArg(media, "getStream") ?: return
        harvestStreams(stream)
    }

    private fun readField(target: Any, name: String): Any? {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            try {
                val field = type.getDeclaredField(name)
                field.isAccessible = true
                return field.get(target)
            } catch (_: NoSuchFieldException) {
                type = type.superclass
            } catch (_: Throwable) {
                return null
            }
        }
        return null
    }

    /**
     * The note JSON is decoded through VideoStream$$serializer; harvesting there works even if
     * the player's own getUrl call sites were inlined by R8.
     */
    private fun installSerializerHook(cl: ClassLoader?) {
        try {
            val serializer = Class.forName(
                "com.xingin.arch.model.note.media.video.VideoStream\$\$serializer", false, cl)
            val deserialize = serializer.declaredMethods.firstOrNull {
                it.name == "deserialize" && it.parameterCount == 1
            } ?: return
            XBridge.hookMethod(deserialize, XMH.after { p -> harvestStreams(p.result) })
            SLog.i("$TAG: Xhs stream serializer hook installed")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs serializer hook failed", error)
        }
    }

    private fun harvestStreams(stream: Any?) {
        if (stream == null) return
        for (getter in arrayOf("getH264", "getH265", "getH266")) {
            val items = invokeNoArg(stream, getter) as? List<*> ?: continue
            for (item in items) {
                if (item == null) continue
                val url = invokeNoArg(item, "getUrl") as? String ?: continue
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    capture(url)
                    return
                }
            }
        }
    }

    /** The note model exposes each stream's URL through VideoStreamItem.getUrl(). */
    private fun installStreamHook(cl: ClassLoader?) {
        try {
            val itemClass = Class.forName(
                "com.xingin.arch.model.note.media.video.VideoStreamItem", false, cl)
            val getUrl = itemClass.getDeclaredMethod("getUrl")
            XBridge.hookMethod(getUrl, XMH.after { p ->
                val value = p.result as? String
                if (value != null && (value.startsWith("http://") || value.startsWith("https://"))) {
                    capture(value)
                }
            })
            SLog.i("$TAG: Xhs stream url hook installed")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs stream hook failed", error)
        }
    }

    /** Extractors feed the codec directly in xhs's player; the URL arrives here too. */
    private fun hookExtractor(cl: ClassLoader?) {
        try {
            val method = android.media.MediaExtractor::class.java
                .getDeclaredMethod("setDataSource", String::class.java)
            XBridge.hookMethod(method, XMH.before { p ->
                val value = p.argOrNull(0) as? String
                if (value != null && (value.startsWith("http://") || value.startsWith("https://"))) {
                    capture(value)
                }
            })
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs extractor hook failed", error)
        }
    }

    /** xhs's own player reads the stream over OkHttp; the request URL is the video source. */
    private fun installNetworkHook(cl: ClassLoader?) {
        try {
            val chainClass = Class.forName("okhttp3.internal.http.RealInterceptorChain", false, cl)
            val requestClass = Class.forName("okhttp3.Request", false, cl)
            val proceed = chainClass.getDeclaredMethod("proceed", requestClass)
            XBridge.hookMethod(proceed, XMH.before { p ->
                val request = p.argOrNull(0)
                val url = request?.let { invokeNoArg(it, "url") }
                val text = url?.let { invokeNoArg(it, "toString") as? String }
                if (text != null && XhsVideoUrl.looksLikeVideo(text)) capture(text)
            })
            SLog.i("$TAG: Xhs network hook ready")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs network hook failed", error)
        }
    }

    private fun invokeNoArg(receiver: Any, name: String): Any? {
        var type: Class<*>? = receiver.javaClass
        while (type != null) {
            val method = try {
                type.getDeclaredMethod(name)
            } catch (_: NoSuchMethodException) {
                null
            }
            if (method != null) {
                return try {
                    method.isAccessible = true
                    method.invoke(receiver)
                } catch (_: Throwable) {
                    null
                }
            }
            type = type.superclass
        }
        return null
    }

    /** Current xhs videos play through the bundled RedPlayerCore instead of MediaPlayer. */
    private fun installRedPlayer(cl: ClassLoader?) {
        try {
            val core = Class.forName("com.xingin.redplayercore.RedPlayerCore", false, cl)
            var hooked = 0
            for (method in core.declaredMethods) {
                if (method.name != "setDataSource" && method.name != "setDataSourceJson") continue
                if (method.parameterCount == 0) continue
                method.isAccessible = true
                val count = method.parameterCount
                XBridge.hookMethod(method, XMH.before { p ->
                    var source: String? = null
                    for (index in 0 until count) {
                        when (val value = p.argOrNull(index)) {
                            is String -> {
                                val candidate = firstVideoUrl(value)
                                if (candidate != null) {
                                    source = candidate
                                    capture(candidate)
                                }
                            }
                            is Uri -> {
                                val candidate = value.toString()
                                if (XhsVideoUrl.usable(candidate)) {
                                    source = candidate
                                    capture(candidate)
                                }
                            }
                            is Map<*, *> -> SLog.i("$TAG: Xhs redplayer headerKeys=" + value.keys)
                        }
                    }
                    if (source != null) {
                        playerSources[p.thisObject] = source to System.currentTimeMillis()
                    }
                })
                hooked++
            }
            SLog.i("$TAG: Xhs redplayer hooks installed=$hooked")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs redplayer hooks failed", error)
        }
    }

    private fun captureFromText(text: String) {
        firstVideoUrl(text)?.let(::capture)
    }

    private fun firstVideoUrl(text: String): String? = XhsVideoUrl.first(text)

    private fun installViewBinding(cl: ClassLoader?) {
        try {
            val viewClass = Class.forName("com.xingin.redplayer.manager.RedVideoView", false, cl)
            val dataClass = Class.forName("com.xingin.redplayer.model.RedVideoData", false, cl)
            val bind = viewClass.getDeclaredMethod("b", dataClass)
            XBridge.hookMethod(bind, XMH.after { p ->
                val view = p.thisObject as? View
                val source = urlFromData(p.argOrNull(0))
                if (view != null && source != null) {
                    viewSources[view] = source to System.currentTimeMillis()
                }
            })
            SLog.i("$TAG: Xhs visible view binding installed")
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs visible view binding failed", error)
        }
    }

    private fun urlFromData(data: Any?): String? {
        if (data == null) return null
        val base = readField(data, "e") as? String
        if (XhsVideoUrl.usable(base)) return base
        val streams = readField(data, "g") as? List<*> ?: return null
        for (item in streams) {
            if (item == null) continue
            val candidate = readField(item, "a") as? String
            if (XhsVideoUrl.usable(candidate)) return candidate
        }
        return null
    }

    private fun hookDataSource(cl: ClassLoader?, vararg parameter: Class<*>) {
        try {
            val method = MediaPlayer::class.java.getDeclaredMethod("setDataSource", *parameter)
            XBridge.hookMethod(method, XMH.before { p ->
                val value = when {
                    parameter.size == 1 -> p.argOrNull(0) as? String
                    else -> (p.argOrNull(1) as? Uri)?.toString()
                }
                if (value != null) capture(value)
            })
        } catch (error: Throwable) {
            SLog.e("$TAG: Xhs video data source hook failed", error)
        }
    }

    private fun capture(value: String) {
        if (!value.startsWith("http://") && !value.startsWith("https://")) return
        val uri = Uri.parse(value)
        // Gson-escaped JSON can leave a bare "?sign" template; never hand that to the CDN.
        if (uri.host?.endsWith("xhscdn.com") == true && uri.getQueryParameter("sign").isNullOrBlank()) {
            SLog.i("$TAG: Xhs video source unsigned template length=" + value.length +
                " hasSignEq=" + value.contains("?sign=") +
                " hasEscapedEq=" + value.contains("\\u003d") +
                " queryKeys=" + uri.queryParameterNames)
        }
        SLog.i("$TAG: Xhs video source captured length=" + value.length +
            " scheme=" + uri.scheme + " host=" + uri.host +
            " queryKeys=" + uri.queryParameterNames +
            " signLength=" + (uri.getQueryParameter("sign")?.length ?: 0))
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val nonce = intent.getStringExtra("nonce") ?: return
            if (nonce.length != 36) return
            val response = Bundle().apply { putString("nonce", nonce) }
            try {
                currentSource()?.let { source ->
                    response.putString("url", source.url)
                    response.putString("rect", VideoSourceBridge.encodeRect(source.rect))
                    response.putInt("width", source.width)
                    response.putInt("height", source.height)
                    response.putString("identity", source.identity)
                }
                val accepted = context.contentResolver.call(
                    VideoSourceBridge.uri, "respond", null, response)?.getBoolean("accepted")
                SLog.i("$TAG: Xhs video reply=" + (response.getString("url") != null) +
                    " accepted=" + accepted)
            } catch (failure: Exception) {
                SLog.i("$TAG: Xhs video source unavailable: " + failure.javaClass.simpleName)
            }
        }
    }

    private fun currentSource(): VideoSourceBridge.Source? {
        val current = activity.get()?.takeIf { !it.isFinishing && !it.isDestroyed } ?: return null
        val bounds = current.getSystemService(android.view.WindowManager::class.java)
            .currentWindowMetrics.bounds
        val playing = visibleView(current.window.decorView,
            "com.xingin.redplayer.manager.RedVideoView")
        val surface = videoRect(current.window.decorView)
        // A stale URL from the previous note must never resurrect the video button on a page
        // that has no video surface at all.
        if (playing == null && surface == null) return null
        val bound = playing?.let { viewSources[it] }
            ?.takeIf { System.currentTimeMillis() - it.second <= MAX_AGE_MS }
        val active = activePlayerUrl()
        // Only a source tied to the currently playing player (or its visible bound view) is
        // trusted. Never fall back to the last URL captured anywhere: XHS preloads the next
        // note, so that URL is routinely the following video.
        val stream = active ?: bound?.first
        if (stream == null) {
            SLog.i("$TAG: Xhs video source unresolved active=null view=" +
                (bound != null) + " surface=" + (surface != null))
            return null
        }
        val rect = playing?.let {
            val value = Rect()
            if (it.getGlobalVisibleRect(value) && !value.isEmpty) value else null
        } ?: surface ?: return null
        if (rect.isEmpty) return null
        val identity = System.identityHashCode(current).toString() + ":" +
            stream.hashCode()
        return VideoSourceBridge.Source(stream, rect, bounds.width(), bounds.height(), identity)
    }

    /** The player that is actually playing is the note on screen; preloaded players stay idle. */
    private fun activePlayerUrl(): String? {
        val now = System.currentTimeMillis()
        var bestPlaying: Pair<String, Long>? = null
        var bestIdle: Pair<String, Long>? = null
        var bestPosition = -1L
        for ((player, entry) in playerSources) {
            if (now - entry.second > MAX_AGE_MS) continue
            val playing = runCatching { invokeNoArg(player, "isPlaying") as? Boolean }.getOrNull()
            val position = runCatching {
                (invokeNoArg(player, "getCurrentPosition") as? Number)?.toLong()
            }.getOrNull() ?: -1L
            if (playing == true && (bestPlaying == null || position > bestPosition)) {
                bestPlaying = entry
                bestPosition = position
            } else if (playing != true && position > 0 &&
                (bestIdle == null || position > bestPosition)
            ) {
                bestIdle = entry
                bestPosition = position
            }
        }
        return (bestPlaying ?: bestIdle)?.first
    }

    /** The visible redplayer view owns the URL of the note the user is actually watching. */
    private fun visibleView(root: View, className: String): View? {
        var best: View? = null
        var bestArea = 0
        val queue = ArrayDeque<View>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen++ < 4000) {
            val view = queue.removeFirst()
            if (!view.isShown) continue
            if (view.javaClass.name == className) {
                val rect = Rect()
                if (view.getGlobalVisibleRect(rect) && !rect.isEmpty) {
                    val area = rect.width() * rect.height()
                    if (area > bestArea) {
                        bestArea = area
                        best = view
                    }
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        return best
    }

    /** The largest visible video surface is what the panel should cover with its video region. */
    private fun videoRect(root: View): Rect? {
        var best: Rect? = null
        var bestArea = 0
        val queue = ArrayDeque<View>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen++ < 4000) {
            val view = queue.removeFirst()
            if (!view.isShown) continue
            if (view is SurfaceView || view is TextureView || view is VideoView) {
                val rect = Rect()
                if (view.getGlobalVisibleRect(rect) && !rect.isEmpty) {
                    val area = rect.width() * rect.height()
                    if (area > bestArea) {
                        bestArea = area
                        best = rect
                    }
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        return best
    }
}
