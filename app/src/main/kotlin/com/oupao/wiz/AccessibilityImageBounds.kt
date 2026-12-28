package com.oupao.wiz

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 名称：AccessibilityImageBounds —— 自创识屏的「精确 ImageView 屏幕坐标」无障碍来源。
 *
 * 为什么要有它：识屏结果里的图片框现在靠 [com.oupao.wiz.ocrkit.ImageDetect] 在截图像素里猜，
 * 聊天/浏览器里经常猜偏或漏。无障碍把当前窗口的 ImageView / ImageButton 节点的
 * `boundsInScreen` 直接报出来，是布局的真实坐标，比像素猜测准。
 *
 * 两段：
 *  - [OcrImageAccessibilityService]：用户在系统设置里手动开启的无障碍服务（不用在 LSPosed 里
 *    给每个 App 勾作用域）。只在窗口变化 / 内容变化事件里做**限频**的轻量遍历（默认内容变化
 *    400ms 一次），把合格的图片 Rect（最多 [MAX_RECTS] 个）连同时间戳放进 companion 的
 *    volatile 列表；不弹窗、不发通知、不落盘、不上传、不申请额外权限。
 *  - [AccessibilityImageBounds]：给 [OupaoScreenOcr.scan] 和结果面板用的只读 API：
 *    `isEnabled(context)`（系统设置里有没有开）/ `recent()`（3 秒内有效的 Rect 列表，屏幕像素、
 *    屏幕坐标系）/ `openSettings(context)`（跳到系统「无障碍」设置页）。
 *
 * 开启方式：设置页入口（主代理稍后接）→ [openSettings] → 「已下载的应用 / 欧泡小窗」里打开
 * 「欧泡识屏图片坐标」；或 `adb shell settings put secure enabled_accessibility_services ...`。
 * 没开时 [recent] 恒为空，调用方退回 ImageDetect 像素猜测即可。
 */

/** 一个节点最多往下走几层（防畸形树）。 */
private const val MAX_DEPTH = 24
/** 一次扫描最多看多少个节点（防卡主线程）。 */
private const val NODE_BUDGET = 600
/** 一次扫描最多收几个 Rect（和 companion 列表上限一致）。 */
private const val MAX_RECTS = 12

/**
 * 无障碍服务本体：注册见 AndroidManifest 的 `com.oupao.wiz.OcrImageAccessibilityService`
 * + `@xml/ocr_accessibility_config`（typeWindowStateChanged|typeWindowContentChanged、
 * flagDefault|flagReportViewIds、canRetrieveWindowContent、notificationTimeout=200）。
 *
 * 线程：onAccessibilityEvent 在主线程；只有它和 [AccessibilityImageBounds.recent]（任意线程读）
 * 碰 companion 的 volatile 状态，写入的 List 是不可变的，读侧拿副本，不加锁。
 */
class OcrImageAccessibilityService : AccessibilityService() {

    /** 上一次扫描的时刻（elapsedRealtime）；0 = 从没扫过。 */
    private var lastScanAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        lastScanAt = 0L
        publish(emptyList(), 0L)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val type = event?.eventType ?: return
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return
        // 自己（识屏浮层 OcrOverlayActivity 等）的窗口不算，免得把面板自己当目标。
        if (event.packageName?.toString() == packageName) return
        val now = SystemClock.elapsedRealtime()
        // 限频：窗口切换 50ms 防抖（切换不频繁，要快），内容变化 400ms 一次（列表滚动时刷屏也不卡）。
        val gap = if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) STATE_GAP_MS else CONTENT_GAP_MS
        if (lastScanAt != 0L && now - lastScanAt < gap) return
        lastScanAt = now
        scan(now)
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        lastScanAt = 0L
        publish(emptyList(), 0L)
        super.onDestroy()
    }

    /** 扫一次当前活动窗口，把合格的图片框发布出去；扫到 0 个也发布空（旧框立即失效）。 */
    private fun scan(now: Long) {
        val root = runCatching { rootInActiveWindow }.getOrNull()
        if (root == null) {
            publish(emptyList(), now)
            return
        }
        val dm = resources.displayMetrics
        val minSide = (MIN_SIDE_DP * dm.density).toInt()
        val out = ArrayList<Rect>(MAX_RECTS)
        val budget = intArrayOf(NODE_BUDGET)
        runCatching { traverse(root, out, 0, budget, minSide, dm.widthPixels, dm.heightPixels) }
        publish(out, now)
    }

    private fun traverse(
        n: AccessibilityNodeInfo?,
        out: MutableList<Rect>,
        depth: Int,
        budget: IntArray,
        minSide: Int,
        screenW: Int,
        screenH: Int,
    ) {
        if (n == null || depth > MAX_DEPTH || budget[0] <= 0 || out.size >= MAX_RECTS) return
        budget[0]--

        val cls = n.className?.toString().orEmpty()
        val id = n.viewIdResourceName.orEmpty()
        val desc = n.contentDescription?.toString().orEmpty()
        if (n.isVisibleToUser && isImageLike(cls, id)) {
            val r = Rect()
            n.getBoundsInScreen(r)
            if (accept(r, desc, id, minSide, screenW, screenH)) out.add(r)
        }

        val count = n.childCount
        for (i in 0 until count) {
            if (out.size >= MAX_RECTS || budget[0] <= 0) return
            traverse(n.getChild(i), out, depth + 1, budget, minSide, screenW, screenH)
        }
    }

    /**
     * 图片类节点：className 含 ImageView / ImageButton，或带图片语义（image / drawable / thumb /
     * sticker / emoticon），或 viewId 像图片（同参考实现 AicyAccessibilityService.kt 的 isImageLike）。
     * 注：AccessibilityNodeInfo 不直接暴露 drawable，只能按类名 / viewId 判断；extras 里带
     * drawable 键的也当图片（少数控件会塞）。
     */
    private fun isImageLike(cls: String, id: String): Boolean {
        val c = cls.lowercase()
        if (c.contains("imageview") || c.contains("imagebutton")) return true
        if (c.contains("image") || c.contains("drawable") || c.contains("thumb") ||
            c.contains("sticker") || c.contains("emoticon")
        ) return true
        val i = id.lowercase()
        return i.contains("image") || i.contains("picture") || i.contains("photo") ||
            i.contains("thumb") || i.contains("pic_") || i.endsWith("_pic") ||
            i.contains("sticker") || i.contains("emoticon") || i.contains("drawable")
    }

    /**
     * 过滤（沿用参考实现的口径并补齐）：
     *  - 宽高都要 >= [MIN_SIDE_DP] dp（48dp，按 density 换算）——小图标不要；
     *  - 完全在屏外 / 空框不要；
     *  - contentDescription / viewId 是头像、图标、返回、关闭类的不要；
     *  - 贴边小图不要（左右贴边且宽度 <= 屏宽 18%，或上下贴边且高度 <= 屏高 18%）：聊天头像是这种；
     *  - 纯色：无障碍拿不到节点像素，**无法判断 → 保留**（由调用方决定要不要再拿截图验）。
     */
    private fun accept(
        r: Rect,
        desc: String,
        id: String,
        minSide: Int,
        screenW: Int,
        screenH: Int,
    ): Boolean {
        if (r.width() < minSide || r.height() < minSide) return false
        if (r.right <= 0 || r.bottom <= 0 || r.left >= screenW || r.top >= screenH) return false
        if (isJunkText(desc) || isJunkText(id)) return false
        return !isEdgeSmall(r, screenW, screenH)
    }

    private fun isJunkText(s: String): Boolean {
        if (s.isEmpty()) return false
        val t = s.lowercase()
        for (k in JUNK_WORDS) if (t.contains(k)) return true
        return false
    }

    private fun isEdgeSmall(r: Rect, screenW: Int, screenH: Int): Boolean {
        val nearLeft = r.left <= screenW * EDGE_FRACTION
        val nearRight = r.right >= screenW * (1f - EDGE_FRACTION)
        val nearTop = r.top <= screenH * EDGE_FRACTION
        val nearBottom = r.bottom >= screenH * (1f - EDGE_FRACTION)
        if ((nearLeft || nearRight) && r.width() <= screenW * SMALL_FRACTION) return true
        if ((nearTop || nearBottom) && r.height() <= screenH * SMALL_FRACTION) return true
        return false
    }

    companion object {
        /** 结果有效时长：3 秒。 */
        const val TTL_MS = 3000L
        /** 小于 48dp 的图不算（小图标）。 */
        private const val MIN_SIDE_DP = 48f
        /** 贴边判定：屏宽/屏高 2% 以内算贴边。 */
        private const val EDGE_FRACTION = 0.02f
        /** 贴边小图：该方向 <= 屏宽/屏高 18%。 */
        private const val SMALL_FRACTION = 0.18f
        private const val STATE_GAP_MS = 50L
        private const val CONTENT_GAP_MS = 400L
        /** 头像/图标/返回/关闭类 contentDescription（小写比较，含中英文）。 */
        private val JUNK_WORDS = arrayOf(
            "头像", "avatar", "head", "icon", "返回", "关闭", "back", "close",
        )

        /** 最近一次扫描的框（不可变 List，屏幕像素、屏幕坐标系）。 */
        @Volatile private var rects: List<Rect> = emptyList()

        /** 最近一次扫描时刻（elapsedRealtime）；0 = 没扫过 / 已停用。 */
        @Volatile private var stamp = 0L

        private fun publish(list: List<Rect>, at: Long) {
            rects = if (list.isEmpty()) emptyList() else list.toList()
            stamp = at
        }

        /** 3 秒内扫到的图片框副本；过期 / 没开服务 = 空。任意线程可调。 */
        internal fun snapshot(): List<Rect> {
            val at = stamp
            if (at == 0L) return emptyList()
            if (SystemClock.elapsedRealtime() - at > TTL_MS) return emptyList()
            return rects.map { Rect(it) }
        }
    }
}

/**
 * 给识屏调用方的只读 API（屏幕像素坐标，和 `OcrLine.rect` 不是同一坐标系，注意换算/直接画）。
 */
object AccessibilityImageBounds {

    /**
     * 系统「无障碍」里有没有启用 [OcrImageAccessibilityService]：
     * 看 `Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES` 的冒号分隔列表里有没有本组件。
     */
    @JvmStatic
    fun isEnabled(context: Context): Boolean {
        val expected = ComponentName(context.applicationContext, OcrImageAccessibilityService::class.java)
        val raw = runCatching {
            Settings.Secure.getString(
                context.applicationContext.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull().orEmpty()
        if (raw.isEmpty()) return false
        return raw.split(':').any { part ->
            val cn = ComponentName.unflattenFromString(part.trim()) ?: return@any false
            cn.packageName == expected.packageName && cn.className == expected.className
        }
    }

    /**
     * 最近 3 秒内无障碍扫到的 ImageView 屏幕坐标（屏幕像素，屏幕坐标系），最多 12 个。
     * 服务没开 / 过期 / 当前窗口没图片时返回空列表，调用方应退回 ImageDetect 像素猜测。
     */
    @JvmStatic
    fun recent(): List<Rect> = OcrImageAccessibilityService.snapshot()

    /** 跳到系统「无障碍」设置页，让用户手动打开「欧泡小窗」里的这个服务。 */
    @JvmStatic
    fun openSettings(context: Context) {
        runCatching {
            val i = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            if (context !is Activity) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(i)
        }
    }
}
