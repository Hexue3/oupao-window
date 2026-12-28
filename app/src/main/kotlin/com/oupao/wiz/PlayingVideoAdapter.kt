package com.oupao.wiz

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import java.lang.ref.WeakReference

/**
 * 名称：PlayingVideoAdapter —— 抖音「正在播放的视频」直链提取
 *
 * 进程/调用方：只装在 com.ss.android.ugc.aweme 进程（Boot.dispatch 分支）。
 * 关键点：aicy 原版用 CompatModule.hook(chain).intercept 写法；这里换成
 *         XBridge.hookMethod + XMH.after/before（XBridge 的 after 在 proceed 之后跑，
 *         thisObject 即原方法的接收者）。
 *         只在 O5 规则的 4 个播放页里取：RTViewPager 当前项 → item.video._h264PlayAddr.urlList.last
 *         → 覆盖播放器视图的 SurfaceView/TextureView 的全局可见矩形；图片/图文不动。
 *         发布前重查 index/adapter/item 身份，防止滑走后把上一页的链接当成当前页。
 */
internal object PlayingVideoAdapter {
    private var activity = WeakReference<Activity>(null)
    private var registered = false
    private val main = Handler(Looper.getMainLooper())
    private val pages = setOf(
        "com.ss.android.ugc.aweme.main.MainActivity",
        "com.ss.android.ugc.aweme.splash.SplashActivity",
        "com.ss.android.ugc.aweme.detail.ui.DetailActivity",
        "com.ss.android.ugc.aweme.detail.ultra.ui.UltraDetailActivity"
    )

    @JvmStatic
    fun install(cl: ClassLoader?) {
        runCatching {
            val resume = Activity::class.java.getDeclaredMethod("onResume")
            XBridge.hookMethod(resume, XMH.after { p ->
                val current = p.thisObject as? Activity ?: return@after
                if (current.packageName == VideoSourceBridge.SOURCE_PACKAGE) {
                    activity = WeakReference(current)
                    if (!registered) {
                        current.applicationContext.registerReceiver(object : BroadcastReceiver() {
                            override fun onReceive(context: Context, intent: Intent) {
                                val nonce = intent.getStringExtra("nonce") ?: return
                                if (nonce.length != 36) return
                                val response = Bundle().apply { putString("nonce", nonce) }
                                try {
                                    activity.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.let {
                                        extract(it)?.let { source ->
                                            response.putString("url", source.url)
                                            response.putString("rect", VideoSourceBridge.encodeRect(source.rect))
                                            response.putInt("width", source.width)
                                            response.putInt("height", source.height)
                                            response.putString("identity", source.identity)
                                        }
                                    }
                                    // Fast, local Binder exchange: only an outstanding nonce and source UID can reply.
                                    val replied = context.contentResolver.call(
                                        VideoSourceBridge.uri, "respond", null, response)?.getBoolean("accepted")
                                    SLog.i("${VideoSourceBridge.TAG}: Video source reply=" +
                                        (response.getString("url") != null) + " accepted=" + replied)
                                } catch (failure: Exception) {
                                    SLog.i("${VideoSourceBridge.TAG}: Playing video source unavailable: " +
                                        failure.javaClass.simpleName)
                                }
                            }
                        }, IntentFilter(VideoSourceBridge.ACTION_SCAN), Context.RECEIVER_EXPORTED)
                        registered = true
                        SLog.i("${VideoSourceBridge.TAG}: Playing video scan receiver registered")
                    }
                }
            })
            val pause = Activity::class.java.getDeclaredMethod("onPause")
            XBridge.hookMethod(pause, XMH.before { p ->
                if (activity.get() === p.thisObject) activity.clear()
            })
        }.onFailure { SLog.e("${VideoSourceBridge.TAG}: PlayingVideoAdapter.install 失败", it) }
    }

    private fun extract(current: Activity): VideoSourceBridge.Source? {
        if (current.javaClass.name !in pages) {
            SLog.i("${VideoSourceBridge.TAG}: Video page rule not matched: " + current.javaClass.name)
            return null
        }
        val decor = current.window.decorView
        val pager = find(decor) { it.javaClass.name == "com.ss.android.ugc.aweme.common.widget.RTViewPager" }
        if (pager == null) {
            // Bounded diagnostics: names only, no feed content.
            val candidates = LinkedHashSet<String>()
            walk(decor) {
                val name = it.javaClass.name
                if ((name.contains("Pager", true) || name.endsWith("ViewPager")) && candidates.size < 6) {
                    candidates.add(name)
                }
            }
            SLog.i("${VideoSourceBridge.TAG}: Video pager not found; pager-like views=" + candidates)
            return null
        }
        val index = pager.javaClass.getMethod("getCurrentItem").invoke(pager) as? Int ?: return null
        val adapter = pager.javaClass.getMethod("getAdapter").invoke(pager) ?: return null
        val items = adapter.javaClass.getMethod("getItems").invoke(adapter) as? List<*> ?: return null
        val item = items.getOrNull(index) ?: return null
        // O5 distinguishes image posts/live photos from videos; never turn them into a video region.
        val images = field(item, "images") as? Collection<*>
        if (!images.isNullOrEmpty()) return null
        val video = field(item, "video") ?: return null
        val address = field(video, "_h264PlayAddr") ?: return null
        val urls = field(address, "urlList") as? List<*> ?: return null
        val url = urls.lastOrNull() as? String ?: return null
        val viewport = Rect()
        if (!pager.getGlobalVisibleRect(viewport) || viewport.isEmpty) return null
        val surface = find(pager) {
            val visible = Rect()
            (it is SurfaceView || it is TextureView) && it.getGlobalVisibleRect(visible) &&
                !visible.isEmpty && visible.contains(viewport.centerX(), viewport.centerY())
        } ?: return null
        val rect = Rect()
        if (!surface.getGlobalVisibleRect(rect) || rect.isEmpty) return null
        // Recheck the same list, adapter and index before publishing a source after a feed swipe.
        if (pager.javaClass.getMethod("getCurrentItem").invoke(pager) != index ||
            pager.javaClass.getMethod("getAdapter").invoke(pager) !== adapter ||
            (adapter.javaClass.getMethod("getItems").invoke(adapter) as? List<*>)?.getOrNull(index) !== item) return null
        val bounds = current.getSystemService(android.view.WindowManager::class.java).currentWindowMetrics.bounds
        if (bounds.left != 0 || bounds.top != 0 || !rect.intersect(bounds)) return null
        SLog.i("${VideoSourceBridge.TAG}: Playing video source found rect=$rect")
        val identity = "${System.identityHashCode(current)}:${System.identityHashCode(pager)}:$index:${System.identityHashCode(item)}"
        return VideoSourceBridge.Source(url, rect, bounds.width(), bounds.height(), identity)
    }

    private fun find(root: View, match: (View) -> Boolean): View? {
        val queue = ArrayDeque<View>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen++ < 4000) {
            val next = queue.removeFirst()
            if (!next.isShown) continue
            if (match(next)) return next
            if (next is ViewGroup) for (index in 0 until next.childCount) queue.add(next.getChildAt(index))
        }
        return null
    }

    private fun walk(root: View, visit: (View) -> Unit) {
        val queue = ArrayDeque<View>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen++ < 4000) {
            val next = queue.removeFirst()
            visit(next)
            if (next is ViewGroup) for (index in 0 until next.childCount) queue.add(next.getChildAt(index))
        }
    }

    private fun field(target: Any, name: String): Any? {
        var type: Class<*>? = target.javaClass
        while (type != null) {
            try {
                return type.getDeclaredField(name).apply { isAccessible = true }.get(target)
            } catch (_: NoSuchFieldException) { type = type.superclass }
        }
        return null
    }
}
