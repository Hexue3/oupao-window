package com.oupao.wiz

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import com.oupao.wiz.ocrkit.RectWire
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.util.UUID

/**
 * 名称：ImageSourceAdapter —— 目标 App（微博 / B站 / 小红书）进程里的图片源适配器
 * （移植自 aicy ImageSourceAdapter.kt；hook 写法从 CompatModule.hook().intercept 改成 XBridge.hookMethod + XMH）
 *
 * 进程/调用方：Boot.dispatch 在 com.sina.weibo / tv.danmaku.bili / com.xingin.xhs 进程里装。
 * 两件事：
 *  1. [ImageRegionBridge.ACTION_SCAN] → 回 [ImageRegionBridge.ACTION_REPLY]：当前页每个图片格的
 *     屏幕矩形 + 原图 URL（微博 FeedItemPicView 的 M:LiveData List<PicInfo>、B站 BiliImageView、
 *     微博全屏查看器 ImageViewerNormalItemView、小红书 NoteXYImageView + Fresco）。
 *  2. [ImageRegionBridge.ACTION_FETCH_IMAGE] → 按点回原图 URL（http）或落盘 PNG 路径。
 *
 * 关键点（aicy 原版验证过的坑，别改回去）：
 *  - 只在 Activity.onResume 里注册 receiver、记 top/last；onStop 只清 top（留 last）——
 *    半透明浮层盖住页面时 onPause 会来，onStop 才是真的被挡住；
 *  - 回包用广播（包可见性会吃掉 ContentProvider 调用）；发往 [ImageRegionBridge.APP_PACKAGE]；
 *  - 反射只碰已知字段/方法名（小红书 dump 类结构会 VerifyError）。
 */
internal object ImageSourceAdapter {
    private val main = Handler(Looper.getMainLooper())
    private var top: WeakReference<Activity>? = null
    /** Kept across onStop: the region layout is still valid while the picker covers the page. */
    private var last: WeakReference<Activity>? = null
    private var registered = false
    private var installed = false
    /** Fresco loads whatever URL the app asked for; remember it per view for the fetch. */
    private val viewUris = java.util.WeakHashMap<View, String>()
    private var lastBuilder: WeakReference<Any>? = null
    private var lastBuilderView: View? = null

    /** 只对这三个包装（同 aicy CompatModule.IMAGE_SOURCE_PACKAGES）。 */
    @JvmStatic
    fun supports(pkg: String): Boolean = pkg in ImageRegionBridge.PACKAGES

    fun install(loader: ClassLoader?) {
        if (installed) return
        installed = true
        // onResume tracks whichever activity is actually on screen, including after back navigation.
        val onResume = Activity::class.java.getDeclaredMethod("onResume")
        XBridge.hookMethod(onResume, XMH.after { p ->
            val activity = p.thisObject as? Activity
            if (activity != null) {
                top = WeakReference(activity)
                last = WeakReference(activity)
                if (!registered) {
                    registered = true
                    try {
                        activity.applicationContext.registerReceiver(receiver,
                            IntentFilter().apply {
                                addAction(ImageRegionBridge.ACTION_FETCH_IMAGE)
                                addAction(ImageRegionBridge.ACTION_SCAN)
                            },
                            Context.RECEIVER_EXPORTED)
                    } catch (error: Throwable) {
                        SLog.e("ImageSourceAdapter: fetch receiver failed", error)
                    }
                }
            }
        })
        // Clearing on onPause would drop the page while our translucent relay is on top; only a
        // stopped activity is really hidden, and that is what keeps a second process from answering.
        val onStop = Activity::class.java.getDeclaredMethod("onStop")
        XBridge.hookMethod(onStop, XMH.before { p ->
            val activity = p.thisObject as? Activity
            if (activity != null && top?.get() === activity) top = null
        })
        installFrescoHooks(loader)
        installNoteUriHooks(loader)
        installBiliHooks(loader)
        SLog.i("ImageSourceAdapter: image source hooks installed")
    }

    /**
     * xhs's detail image builds its Fresco controller through its own builder instead of calling
     * setImageURI, so the source Uri is captured where the builder receives it.
     */
    private fun installNoteUriHooks(loader: ClassLoader?) {
        val noteClass = try {
            Class.forName("com.xingin.matrix.notedetail.imagecontent.imagegallery.util.NoteXYImageView",
                false, loader)
        } catch (_: Throwable) {
            return
        }
        try {
            val getBuilder = declaredMethod(noteClass, "getControllerBuilder") ?: return
            val builderClass = getBuilder.returnType
            val setUri = try {
                declaredMethod(builderClass, "i", Uri::class.java)
            } catch (_: Throwable) {
                null
            }
            if (setUri != null) {
                XBridge.hookMethod(setUri, XMH.before { p ->
                    recordBuilderUri(p.thisObject, p.arg<Uri>(0))
                })
            }
            // The detail gallery also feeds the builder a plain String URL.
            val setUrl = try {
                declaredMethod(builderClass, "j", String::class.java)
            } catch (_: Throwable) {
                null
            }
            if (setUrl != null) {
                XBridge.hookMethod(setUrl, XMH.before { p ->
                    val value = p.argString(0)
                    recordBuilderUri(p.thisObject, value?.let(Uri::parse))
                })
            }
            XBridge.hookMethod(getBuilder, XMH.after { p ->
                val result = p.result
                if (result != null) {
                    lastBuilder = WeakReference(result)
                    lastBuilderView = p.thisObject as? View
                }
            })
            SLog.i("ImageSourceAdapter: note image uri hooks installed builder=" + builderClass.name +
                " setUri=" + (setUri != null) + " setUrl=" + (setUrl != null))
        } catch (error: Throwable) {
            SLog.e("ImageSourceAdapter: note image uri hooks failed", error)
        }
    }

    /**
     * B站 loads every picture through ImageRequestBuilder.into(BiliImageView); remembering that
     * builder's Uri gives the real source even when the view itself only exposes a decoded bitmap.
     */
    private fun installBiliHooks(loader: ClassLoader?) {
        val builderClass = try {
            Class.forName("com.bilibili.lib.image2.ImageRequestBuilder", false, loader)
        } catch (_: Throwable) {
            return
        }
        var installed = false
        for (method in builderClass.declaredMethods) {
            if (method.name != "into" || method.parameterCount != 1 ||
                !method.parameterTypes[0].name.endsWith("BiliImageView")) continue
            XBridge.hookMethod(method, XMH.before { p ->
                val builder = p.thisObject
                val view = p.arg<View>(0)
                val uri = invokeNoArg(builder, "getUri\$imageloader_release") as? Uri
                if (view != null && uri != null &&
                    uri.scheme in listOf("http", "https")) {
                    synchronized(viewUris) { viewUris[view] = uri.toString() }
                }
            })
            installed = true
        }
        SLog.i("ImageSourceAdapter: bili image hooks installed=" + installed)
    }

    private fun recordBuilderUri(builder: Any?, uri: Uri?) {
        if (uri == null || builder == null) return
        val view = lastBuilderView
        if (view == null || lastBuilder?.get() !== builder) return
        synchronized(viewUris) { viewUris[view] = uri.toString() }
    }

    private fun declaredMethod(type: Class<*>, name: String,
                               vararg parameter: Class<*>): java.lang.reflect.Method? {
        var current: Class<*>? = type
        while (current != null) {
            try {
                return current.getDeclaredMethod(name, *parameter)
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            }
        }
        return null
    }

    /** Records the URL each Fresco view was asked to show, so the fetch can use the source. */
    private fun installFrescoHooks(loader: ClassLoader?) {
        val viewClass = try {
            Class.forName("com.facebook.drawee.view.SimpleDraweeView", false, loader)
        } catch (_: Throwable) {
            return
        }
        val signatures = listOf(
            arrayOf(String::class.java),
            arrayOf(String::class.java, Any::class.java),
            arrayOf(Uri::class.java),
            arrayOf(Uri::class.java, Any::class.java)
        )
        for (signature in signatures) {
            try {
                val method = viewClass.getDeclaredMethod("setImageURI", *signature)
                XBridge.hookMethod(method, XMH.before { p ->
                    val view = p.thisObject as? View
                    val value = p.argOrNull(0)
                    val uri = when (value) {
                        is String -> value
                        is Uri -> value.toString()
                        else -> null
                    }
                    if (view != null && uri != null) {
                        synchronized(viewUris) { viewUris[view] = uri }
                    }
                })
            } catch (_: Throwable) {
                // This Fresco version may not expose that overload.
            }
        }
    }

    private val WEIBO_SIZES = arrayOf("original", "uhd", "largest", "mw2000", "large")
    private val BITMAP_GETTERS = arrayOf("getUnderlyingBitmap", "getBitmap", "getImageBitmap")
    private val WRAPPER_GETTERS = arrayOf(
        "getCurrent", "getDrawable", "getTopLevelDrawable", "getCloseableImage",
        "getImage", "getStaticImage")

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ImageRegionBridge.ACTION_SCAN) {
                val nonce = intent.getStringExtra("nonce") ?: return
                if (nonce.length != 36) return
                // The relay may have stopped the page; its view tree is still the right one.
                val activity = top?.get() ?: last?.get() ?: return
                main.post { answerRegions(context, activity, nonce) }
                return
            }
            val request = intent.getStringExtra(ImageRegionBridge.EXTRA_FETCH_REQUEST) ?: return
            val x = intent.getIntExtra(ImageRegionBridge.EXTRA_FETCH_X, -1)
            val y = intent.getIntExtra(ImageRegionBridge.EXTRA_FETCH_Y, -1)
            SLog.i("ImageSourceAdapter: image fetch request at " + x + "," + y)
            if (x < 0 || y < 0) return
            val activity = top?.get() ?: return
            main.post { deliver(context, activity, request, x, y) }
        }
    }

    /** Reports every picture cell the current page draws, as screen rectangles. */
    private fun answerRegions(context: Context, activity: Activity, nonce: String) {
        val regions = try {
            imageRegions(activity)
        } catch (error: Throwable) {
            SLog.e("ImageSourceAdapter: image regions lookup failed", error)
            emptyList()
        }
        try {
            context.sendBroadcast(Intent(ImageRegionBridge.ACTION_REPLY)
                .setPackage(ImageRegionBridge.APP_PACKAGE)
                .putExtra("nonce", nonce)
                .putExtra("regions", regions.joinToString(";") {
                    RectWire.encode(it.rect.left, it.rect.top, it.rect.right, it.rect.bottom) +
                        "|" + (it.url ?: "-")
                }))
            SLog.i("ImageSourceAdapter: image regions=" + regions.size + " sent")
        } catch (error: Throwable) {
            SLog.e("ImageSourceAdapter: image regions reply failed", error)
        }
    }

    /** Weibo grids report their cells; B站 reports each BiliImageView; other views are ignored. */
    private fun imageRegions(activity: Activity): List<ImageRegionBridge.Region> {
        val decor = activity.window?.decorView ?: return emptyList()
        val window = Rect(0, 0, decor.width, decor.height)
        val regions = ArrayList<ImageRegionBridge.Region>()
        val seen = HashSet<String>()
        walk(decor) { view ->
            if (view.visibility != View.VISIBLE) return@walk
            if (isBiliImage(view)) {
                // Every cover/avatar is a BiliImageView; keep the real picture sizes only.
                val visible = Rect()
                val density = view.resources.displayMetrics.density
                val minimum = Math.round(64 * density)
                if (view.getGlobalVisibleRect(visible) && visible.width() >= minimum &&
                    visible.height() >= minimum && visible.intersect(window) &&
                    seen.add(encodeRect(visible))) {
                    val source = viewSource(view, visible.centerX(), visible.centerY())
                    regions.add(ImageRegionBridge.Region(Rect(visible), source))
                }
                return@walk
            }
            if (isWeiboViewerItem(view)) {
                // The full-screen viewer draws one picture; its origin Uri comes from the app.
                val visible = Rect()
                if (view.getGlobalVisibleRect(visible) && !visible.isEmpty &&
                    seen.add(encodeRect(visible))) {
                    val source = viewSource(view, visible.centerX(), visible.centerY())
                    regions.add(ImageRegionBridge.Region(Rect(visible), source))
                }
                return@walk
            }
            if (!isWeiboPicView(view)) return@walk
            val items = readField(view, "M") as? List<*> ?: return@walk
            if (items.isEmpty()) return@walk
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            val viewBounds = Rect(location[0], location[1],
                location[0] + view.width, location[1] + view.height)
            for (index in items.indices) {
                val cell = weiboCellRect(view, index, items.size) ?: continue
                val screen = Rect(cell)
                screen.offset(location[0], location[1])
                // A folded grid may describe cells beyond its own bounds; drop those phantoms.
                if (!screen.intersect(viewBounds) || !screen.intersect(window) ||
                    screen.width() < 32 || screen.height() < 32) continue
                if (seen.add(encodeRect(screen))) {
                    // The source is resolved now, while the app is still the pressed page.
                    val source = weiboSource(view, screen.centerX(), screen.centerY())
                    regions.add(ImageRegionBridge.Region(Rect(screen), source))
                }
            }
        }
        return regions
    }

    private fun encodeRect(rect: Rect): String =
        RectWire.encode(rect.left, rect.top, rect.right, rect.bottom)

    /** Walks the view tree with a hard cap; the feed may hold thousands of recycled views. */
    private fun walk(root: View, visit: (View) -> Unit) {
        val queue = ArrayDeque<View>()
        queue.add(root)
        var seen = 0
        while (queue.isNotEmpty() && seen++ < 4000) {
            val view = queue.removeFirst()
            visit(view)
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    queue.add(view.getChildAt(index))
                }
            }
        }
    }

    private fun deliver(context: Context, activity: Activity, request: String, x: Int, y: Int) {
        val result = Intent(ImageRegionBridge.ACTION_FETCH_IMAGE_RESULT)
            .putExtra(ImageRegionBridge.EXTRA_FETCH_REQUEST, request)
        val candidate = try {
            activity.window?.decorView?.let { findCandidate(it, x, y) }
        } catch (error: Throwable) {
            SLog.e("ImageSourceAdapter: image lookup failed", error)
            null
        }
        val source = candidate?.source
        val bitmap = candidate?.bitmap
        if (source == null && bitmap == null) {
            SLog.i("ImageSourceAdapter: no image at " + x + "," + y + " in " +
                activity.javaClass.name)
            activity.window?.decorView?.let { logViews(it, x, y) }
            context.sendBroadcast(result)
            return
        }
        SLog.i("ImageSourceAdapter: image source " +
            (source?.take(120) ?: (bitmap!!.width.toString() + "x" + bitmap.height)))
        answer(context, result, bitmap, source)
    }

    /** Runs the slow part off the main thread: encoding, local copy or download hand-off. */
    private fun answer(context: Context, result: Intent, bitmap: Bitmap?, source: String?) {
        Thread({
            try {
                val file = when {
                    source != null && source.startsWith("http") -> null
                    source != null -> copyLocal(context, source)
                    bitmap != null -> encode(context, bitmap)
                    else -> null
                }
                if (source != null && source.startsWith("http")) {
                    result.putExtra(ImageRegionBridge.EXTRA_FETCH_URL, source)
                } else if (file != null) {
                    result.putExtra(ImageRegionBridge.EXTRA_FETCH_PATH, file.absolutePath)
                }
                context.sendBroadcast(result)
                SLog.i("ImageSourceAdapter: image fetch delivered " +
                    (if (source != null && source.startsWith("http")) "url" else "file"))
            } catch (error: Throwable) {
                SLog.e("ImageSourceAdapter: image fetch failed", error)
                context.sendBroadcast(result)
            }
        }, "Oupao-image-src").start()
    }

    private fun encode(context: Context, bitmap: Bitmap): File {
        val file = File(context.cacheDir, "oupao_src_" + UUID.randomUUID().toString() + ".png")
        FileOutputStream(file).use { output ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                throw IllegalStateException("encode failed")
            }
        }
        return file
    }

    /** Copies a local file/content URI into the app cache so our root copy can reach it. */
    private fun copyLocal(context: Context, uri: String): File? {
        val parsed = Uri.parse(uri)
        val file = File(context.cacheDir, "oupao_src_" + UUID.randomUUID().toString() + ".png")
        if (parsed.scheme == "file") {
            val source = parsed.path?.let { File(it) }
            if (source == null || !source.isFile) return null
            return try {
                source.inputStream().use { input ->
                    FileOutputStream(file).use { output -> input.copyTo(output) }
                }
                if (file.length() > 0) file else {
                    file.delete()
                    null
                }
            } catch (error: Throwable) {
                SLog.e("ImageSourceAdapter: image local copy failed", error)
                file.delete()
                null
            }
        }
        if (parsed.scheme != "content") return null
        return try {
            context.contentResolver.openInputStream(parsed)?.use { input ->
                FileOutputStream(file).use { output -> input.copyTo(output) }
            } ?: return null
            if (file.length() > 0) file else {
                file.delete()
                null
            }
        } catch (error: Throwable) {
            SLog.e("ImageSourceAdapter: image local copy failed", error)
            file.delete()
            null
        }
    }

    private class Candidate(val bitmap: Bitmap?, val source: String?)

    /** Prefers the app's own source URI; falls back to the smallest decodable bitmap. */
    private fun findCandidate(root: View, x: Int, y: Int): Candidate? {
        val views = ArrayList<View>()
        collect(root, x, y, views)
        SLog.i("ImageSourceAdapter: image fetch candidates=" + views.size)
        var bestSource: Candidate? = null
        var bestSourceArea = Int.MAX_VALUE
        var bestBitmap: Candidate? = null
        var bestBitmapArea = Int.MAX_VALUE
        for (view in views) {
            val area = Math.max(1, view.width) * Math.max(1, view.height)
            val source = viewSource(view, x, y)
            if (source == null && view is ImageView) {
                SLog.i("ImageSourceAdapter: image tag " + view.javaClass.name + "=" +
                    (view.tag?.toString()?.take(120) ?: "-"))
            }
            if (source != null && area < bestSourceArea) {
                bestSourceArea = area
                bestSource = Candidate(null, source)
            }
            if (source == null && view is ImageView) {
                val bitmap = bitmapOf(view.drawable) ?: continue
                if (area < bestBitmapArea) {
                    bestBitmapArea = area
                    bestBitmap = Candidate(bitmap, null)
                }
            }
            if (source == null && isWeiboViewerItem(view)) {
                val bitmap = invokeNoArg(view, "s") as? Bitmap ?: continue
                if (area < bestBitmapArea) {
                    bestBitmapArea = area
                    bestBitmap = Candidate(bitmap, null)
                }
            }
        }
        return bestSource ?: bestBitmap
    }

    /**
     * Resolves the source picture: the URL recorded from setImageURI, xhs's own Uri field, the
     * Weibo picture model, the Weibo viewer, or the ImageRequest kept by the Fresco controller.
     * Only known fields are touched.
     */
    private fun viewSource(view: View, x: Int, y: Int): String? {
        synchronized(viewUris) { viewUris[view]?.let { return it } }
        if (isWeiboPicView(view)) return weiboSource(view, x, y)
        if (isBiliImage(view)) {
            // B站自家 ImageRequest 把当前 URL 存在 impl 的字符串字段里。
            val impl = invokeNoArg(view, "getImageImpl\$imageloader_release")
            val url = impl?.let { readField(it, "e") as? String }
            SLog.i("ImageSourceAdapter: bili image impl=" + (impl != null) +
                " url=" + (url?.take(110) ?: "-"))
            if (!url.isNullOrEmpty() && url.startsWith("http")) return url
        } else if (view.javaClass.name.contains("bilibili")) {
            SLog.i("ImageSourceAdapter: bili hierarchy miss " + view.javaClass.name +
                " super=" + (view.javaClass.superclass?.name ?: "-"))
        }
        if (isWeiboViewerItem(view)) {
            val uri = invokeNoArg(view, "t") as? Uri
            if (uri != null && uri.scheme in listOf("http", "https", "content", "file")) {
                return uri.toString()
            }
        }
        if (view.javaClass.name.contains("NoteXYImageView")) {
            val field = readField(view, "d") as? Uri
            if (field != null && field.scheme in listOf("http", "https", "content")) {
                return field.toString()
            }
        }
        // Fresco's controller keeps the ImageRequest in field r; it exposes the source Uri.
        val controller = invokeNoArg(view, "getController") ?: return null
        val request = readField(controller, "r")
            ?: invokeNoArg(controller, "getImageRequest")
        val source = request?.let { invokeNoArg(it, "getSourceUri") } as? Uri
        return if (source != null && source.scheme in listOf("http", "https")) {
            source.toString()
        } else null
    }

    /** Maps the press point to the picture cell the grid actually draws and returns its source. */
    private fun weiboSource(view: View, x: Int, y: Int): String? {
        val items = readField(view, "M") as? List<*> ?: return null
        if (items.isEmpty()) return null
        val index = weiboIndex(view, items.size, x, y)
        val item = items.getOrNull(index) ?: items.firstOrNull() ?: return null
        val url = weiboOriginal(item)
        SLog.i("ImageSourceAdapter: weibo picture index=" + index + "/" + items.size +
            " url=" + (url?.take(100) ?: "-"))
        return url
    }

    private fun weiboIndex(view: View, count: Int, x: Int, y: Int): Int {
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val localX = x - location[0]
        val localY = y - location[1]
        var nearest = 0
        var nearestDistance = Long.MAX_VALUE
        for (index in 0 until count) {
            val rect = weiboCellRect(view, index, count) ?: continue
            if (rect.contains(localX, localY)) return index
            // The finger may land in a cell gap or the rounded corner; take the closest cell.
            val dx = when {
                localX < rect.left -> rect.left - localX
                localX > rect.right -> localX - rect.right
                else -> 0
            }
            val dy = when {
                localY < rect.top -> rect.top - localY
                localY > rect.bottom -> localY - rect.bottom
                else -> 0
            }
            val distance = dx.toLong() * dx + dy.toLong() * dy
            if (distance < nearestDistance) {
                nearestDistance = distance
                nearest = index
            }
        }
        return nearest
    }

    /**
     * FeedItemPicView.a(index, rect) is the app's own grid layout; reusing it keeps the pressed
     * cell and the saved picture identical. Plain grid geometry is only the fallback.
     */
    private fun weiboCellRect(view: View, index: Int, count: Int): Rect? {
        val rect = Rect()
        val method = try {
            view.javaClass.getMethod("a", Integer.TYPE, Rect::class.java)
        } catch (_: Throwable) {
            null
        }
        if (method != null) {
            try {
                method.invoke(view, index, rect)
                if (!rect.isEmpty) return rect
            } catch (_: Throwable) {
                // Obfuscation changed the signature; use geometry below.
            }
        }
        if (count <= 0 || view.width <= 0 || view.height <= 0) return null
        if (count == 1) return Rect(0, 0, view.width, view.height)
        val columns = if (count == 4) 2 else 3
        val rows = (count + columns - 1) / columns
        val cellWidth = view.width / columns
        val cellHeight = view.height / rows
        if (cellWidth <= 0 || cellHeight <= 0) return null
        val row = index / columns
        val column = index % columns
        return Rect(column * cellWidth, row * cellHeight,
            (column + 1) * cellWidth, (row + 1) * cellHeight)
    }

    /**
     * Weibo's m.d wraps a PicInfo whose sizes are separate fields. The largest pixel area is the
     * original variant; the item's current display URL is only a fallback.
     */
    private fun weiboOriginal(item: Any): String? {
        val picInfo = invokeNoArg(item, "a")
        if (picInfo != null) {
            var best: String? = null
            var bestArea = -1L
            for (name in WEIBO_SIZES) {
                val size = readField(picInfo, name) ?: continue
                val url = readField(size, "url") as? String ?: continue
                if (!url.startsWith("http")) continue
                val width = readField(size, "width") as? Int ?: 0
                val height = readField(size, "height") as? Int ?: 0
                val area = Math.max(1, width).toLong() * Math.max(1, height)
                if (area > bestArea) {
                    bestArea = area
                    best = url
                }
            }
            if (best != null) return best
        }
        val direct = invokeNoArg(item, "f") as? String
        if (!direct.isNullOrEmpty() && direct.startsWith("http")) return direct
        for (method in item.javaClass.methods) {
            if (method.parameterCount != 0 || method.returnType != String::class.java) continue
            val value = try {
                method.isAccessible = true
                method.invoke(item) as? String
            } catch (_: Throwable) {
                null
            }
            if (!value.isNullOrEmpty() && value.startsWith("http")) return value
        }
        return null
    }

    /** 微博图片卡是 FeedItemPicView extends MblogItemPicView，两者都要认。 */
    private fun isWeiboPicView(view: View): Boolean {
        var type: Class<*>? = view.javaClass
        while (type != null) {
            val name = type.name
            if (name.contains("MblogItemPicView") || name.contains("FeedItemPicView")) return true
            type = type.superclass
        }
        return false
    }

    /** B站 all picture widgets derive from com.bilibili.lib.image2.view.BiliImageView. */
    private fun isBiliImage(view: View): Boolean {
        var type: Class<*>? = view.javaClass
        while (type != null) {
            if (type.name == "com.bilibili.lib.image2.view.BiliImageView") return true
            type = type.superclass
        }
        return false
    }

    /** The full-screen Weibo viewer holds the origin Uri (t) and the displayed bitmap (s). */
    private fun isWeiboViewerItem(view: View): Boolean {
        val name = view.javaClass.name
        return name.startsWith("com.sina.weibo.") && name.contains("ImageViewerNormalItemView")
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
            } catch (error: Throwable) {
                SLog.e("ImageSourceAdapter: image field " + name + " failed: " +
                    error.javaClass.simpleName, null)
                return null
            }
        }
        return null
    }

    private fun logViews(root: View, x: Int, y: Int) {
        val queue = ArrayDeque<View>()
        queue.add(root)
        val found = ArrayList<View>()
        var seen = 0
        SLog.i("ImageSourceAdapter: image root " + root.javaClass.name + " " +
            root.width + "x" + root.height + " children=" +
            ((root as? ViewGroup)?.childCount ?: -1))
        while (queue.isNotEmpty() && seen++ < 2000) {
            val view = queue.removeFirst()
            if (view.visibility != View.VISIBLE) continue
            val location = IntArray(2)
            view.getLocationOnScreen(location)
            if (x >= location[0] && x < location[0] + view.width &&
                y >= location[1] && y < location[1] + view.height) {
                found.add(view)
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) queue.add(view.getChildAt(index))
            }
        }
        found.sortBy { Math.max(1, it.width) * Math.max(1, it.height) }
        for (view in found.take(12)) {
            SLog.i("ImageSourceAdapter: image view " + view.javaClass.name +
                " " + view.width + "x" + view.height)
        }
    }

    private fun collect(root: View, x: Int, y: Int, output: ArrayList<View>) {
        if (root.visibility != View.VISIBLE) return
        if (root is ImageView || isWeiboPicView(root) || isWeiboViewerItem(root)) {
            val location = IntArray(2)
            root.getLocationOnScreen(location)
            if (x >= location[0] && x < location[0] + root.width &&
                y >= location[1] && y < location[1] + root.height) {
                if (isWeiboPicView(root) || isWeiboViewerItem(root)) {
                    SLog.i("ImageSourceAdapter: weibo view collected " + root.javaClass.name)
                }
                output.add(root)
            }
        }
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                root.getChildAt(index)?.let { collect(it, x, y, output) }
            }
        }
    }

    private fun bitmapOf(drawable: Drawable?): Bitmap? {
        if (drawable is BitmapDrawable) return drawable.bitmap
        // Fresco and similar loaders wrap the decoded bitmap in custom drawables that report
        // no intrinsic size; walk their public accessors before giving up.
        extractBitmap(drawable, 0)?.let { return it }
        val width = drawable?.intrinsicWidth ?: 0
        val height = drawable?.intrinsicHeight ?: 0
        if (drawable == null || width <= 0 || height <= 0) return null
        return try {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            drawable.setBounds(0, 0, width, height)
            drawable.draw(canvas)
            bitmap
        } catch (error: Throwable) {
            SLog.e("ImageSourceAdapter: image bitmap unavailable", error)
            null
        }
    }

    /** Follows Fresco-style wrapper chains to the decoded bitmap, without touching app code. */
    private fun extractBitmap(node: Any?, depth: Int): Bitmap? {
        if (node == null || depth > 6) return null
        for (name in BITMAP_GETTERS) {
            val bitmap = invokeNoArg(node, name) as? Bitmap
            if (bitmap != null) return bitmap
        }
        if (node is android.graphics.drawable.DrawableWrapper) {
            extractBitmap(node.drawable, depth + 1)?.let { return it }
        }
        if (node is android.graphics.drawable.LayerDrawable) {
            for (index in 0 until Math.min(node.numberOfLayers, 8)) {
                extractBitmap(node.getDrawable(index), depth + 1)?.let { return it }
            }
        }
        // Fresco's ArrayDrawable (fade/rounded wrappers) exposes layers through the same names.
        val layers = (invokeNoArg(node, "getNumberOfLayers") as? Int) ?: 0
        for (index in 0 until Math.min(layers, 8)) {
            val child = invokeWithInt(node, "getDrawable", index) ?: continue
            extractBitmap(child, depth + 1)?.let { return it }
        }
        for (name in WRAPPER_GETTERS) {
            val next = invokeNoArg(node, name) ?: continue
            if (next === node) continue
            extractBitmap(next, depth + 1)?.let { return it }
        }
        return null
    }

    private fun invokeWithInt(receiver: Any, name: String, argument: Int): Any? {
        var type: Class<*>? = receiver.javaClass
        while (type != null) {
            val method = try {
                type.getDeclaredMethod(name, Integer.TYPE)
            } catch (_: NoSuchMethodException) {
                null
            }
            if (method != null) {
                return try {
                    method.isAccessible = true
                    method.invoke(receiver, argument)
                } catch (_: Throwable) {
                    null
                }
            }
            type = type.superclass
        }
        return null
    }

    private fun invokeNoArg(receiver: Any?, name: String): Any? {
        if (receiver == null) return null
        var type: Class<*>? = receiver.javaClass
        while (type != null) {
            val method = try {
                type.getDeclaredMethod(name)
            } catch (_: NoSuchMethodException) {
                null
            }
            if (method != null) {
                if (method.parameterCount != 0) return null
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
}
