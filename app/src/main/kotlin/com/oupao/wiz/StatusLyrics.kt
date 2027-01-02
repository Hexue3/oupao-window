package com.oupao.wiz

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.DecelerateInterpolator
import android.widget.TextView
import java.util.Locale

/**
 * 名称：StatusLyrics —— 状态栏音乐歌词（SystemUI 进程）
 *
 * 数据来自 LyricSource（Flyme ticker 协议）；本类只负责把歌词摆进状态栏：
 *  - 挂载点优先 `status_bar_contents`，其次时钟父容器；挂在宿主的 ViewOverlay 上，
 *    不参与 ColorOS 状态栏的 measure/layout；
 *  - 歌词出现时临时隐藏时钟和通知图标（退出时恢复原可见状态），减少状态栏占位；
 *    区域 = 时钟左边缘 → 中间切口/流体云胶囊左边缘；
 *  - 流体云胶囊占据中间区域时，优先缩到胶囊左侧，空间不足则暂不显示；
 *  - 暂停/停止/无歌词：淡出并恢复时钟。
 *
 * 性能：没有逐帧循环。只在显示期间挂 OnPreDraw 比较布局键（位置/字号/颜色），
 * 变了才重排；胶囊扫描 800ms 缓存一次。
 */
object StatusLyrics {

    private const val TAG = "OupaoLyrics"

    private val handler = Handler(Looper.getMainLooper())

    private var ctx: Context? = null
    private var host: ViewGroup? = null
    private var view: StatusLyricView? = null
    private var attached = false

    private var clock: TextView? = null
    private var icons: View? = null
    private var rightEnd: View? = null
    private var cutoutSpace: View? = null

    private var iconsHiddenFor: View? = null
    private var iconsOriginalVisibility = View.VISIBLE

    private var showing = false
    private var pendingText: String? = null
    private var currentText: String? = null

    private var clockHiddenFor: View? = null
    private var clockOriginalVisibility = View.VISIBLE
    /**
     * 歌词显示期间我们压住了时钟/图标；锁屏时歌词撤掉但**时钟保持隐藏**（正常锁屏这个位置不显示时钟），
     * 解锁后再恢复成系统默认。
     */
    private var hiddenByLock = false

    /** 屏幕灭/亮广播：锁屏时立刻撤歌词（时钟保持隐藏），解锁时恢复默认 */
    private var screenReceiver: android.content.BroadcastReceiver? = null

    private var lastBoundsKey = ""
    private var textSizePx = 0f
    private var lastStyleKey = ""

    // 可用宽度/位置切换（胶囊出现、切口变化）时用过渡动画，避免硬切
    private var boundsAnim: ValueAnimator? = null
    private var bL = 0
    private var bT = 0
    private var bW = 0
    private var bH = 0
    private var capsuleCache: Rect? = null
    private var capsuleAt = 0L
    private var clockMissingLogged = false

    private val locA = IntArray(2)
    private val locB = IntArray(2)

    private val idCache = HashMap<String, Int>()

    private val lyricListener = LyricSource.Listener { text ->
        handler.post { render(text) }
    }

    // ---------------- 安装 ----------------

    /** 返回挂上的 hook 数（通知源或状态栏宿主任一挂上就算可用；0 才置灰） */
    @JvmStatic
    fun install(cl: ClassLoader?): Int {
        val src = runCatching { LyricSource.install(cl, lyricListener) }.getOrDefault(0)
        val bar = runCatching { installBarHooks(cl) }.getOrDefault(0)
        SLog.i("$TAG: 安装 hook=$bar 通知源=$src")
        return maxOf(src, bar)
    }

    private val FRAGMENTS = arrayOf(
        "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
        "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
        "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentEx",
        "com.oplus.systemui.statusbar.phone.fragment.CollapsedStatusBarFragmentExImpl",
    )

    private val BAR_VIEWS = arrayOf(
        "com.android.systemui.statusbar.phone.PhoneStatusBarView",
        "com.oplus.systemui.statusbar.phone.PhoneStatusBarView",
        "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarView",
        "com.oplus.systemui.statusbar.phone.PhoneStatusBarViewExImpl",
        "com.oplus.systemui.statusbar.phone.OplusPhoneStatusBarViewExImpl",
    )

    private val WINDOWS = arrayOf(
        "com.android.systemui.statusbar.window.StatusBarWindowView",
        "com.oplus.systemui.statusbar.window.StatusBarWindowView",
        "com.oplus.systemui.statusbar.phone.OplusStatusBarWindowView",
    )

    private fun installBarHooks(cl: ClassLoader?): Int {
        var n = 0
        for (name in FRAGMENTS) {
            val cls = runCatching { Rt.cls(cl, name) }.getOrNull() ?: continue
            for (m in cls.declaredMethods) {
                if (m.name == "onViewCreated" && m.parameterTypes.isNotEmpty() &&
                    View::class.java.isAssignableFrom(m.parameterTypes[0])
                ) {
                    runCatching { m.isAccessible = true }
                    val cb = object : XMH() {
                        override fun afterHookedMethod(param: XMP) {
                            scheduleAttach(param.args.getOrNull(0) as? View)
                        }
                    }
                    if (XBridge.hookMethod(m, cb) != null) n++
                }
                if (m.name == "onCreateView" && View::class.java.isAssignableFrom(m.returnType)) {
                    runCatching { m.isAccessible = true }
                    val cb = object : XMH() {
                        override fun afterHookedMethod(param: XMP) {
                            scheduleAttach(param.result as? View)
                        }
                    }
                    if (XBridge.hookMethod(m, cb) != null) n++
                }
            }
        }
        for (name in BAR_VIEWS) {
            val cls = runCatching { Rt.cls(cl, name) }.getOrNull() ?: continue
            val m = cls.declaredMethods.firstOrNull {
                it.name == "onFinishInflate" && it.parameterTypes.isEmpty()
            } ?: continue
            runCatching { m.isAccessible = true }
            val cb = object : XMH() {
                override fun afterHookedMethod(param: XMP) {
                    scheduleAttach(param.thisObject as? View)
                }
            }
            if (XBridge.hookMethod(m, cb) != null) n++
        }
        for (name in WINDOWS) {
            val cls = runCatching { Rt.cls(cl, name) }.getOrNull() ?: continue
            val m = cls.declaredMethods.firstOrNull {
                it.name == "onAttachedToWindow" && it.parameterTypes.isEmpty()
            } ?: continue
            runCatching { m.isAccessible = true }
            val cb = object : XMH() {
                override fun afterHookedMethod(param: XMP) {
                    scheduleAttach(param.thisObject as? View)
                }
            }
            if (XBridge.hookMethod(m, cb) != null) n++
        }
        if (n == 0) SLog.i("$TAG: 状态栏宿主 hook 没挂上（等窗口扫描兜底）")
        return n
    }

    /** SystemUI Application.onCreate 之后调用：起媒体状态监听 + 窗口扫描兜底 */
    @JvmStatic
    fun onSystemUiReady(c: Context) {
        val app = c.applicationContext ?: c
        ctx = app
        runCatching {
            LyricSource.start(app, { Cfg.statusLyrics() }, lyricListener)
        }.onFailure { SLog.e("$TAG: LyricSource.start 失败", it) }
        runCatching {
            if (screenReceiver == null) {
                val r = object : android.content.BroadcastReceiver() {
                    override fun onReceive(rc: Context?, i: android.content.Intent?) {
                        when (i?.action) {
                            // 灭屏/锁屏：状态栏可能不再重绘，事件驱动立刻撤歌词；时钟保持隐藏
                            android.content.Intent.ACTION_SCREEN_OFF -> {
                                Cfg.resetSleepCache()
                                clearForSleep()
                            }
                            // 解锁：先恢复锁屏期间压住的默认时钟，再尽快把歌词接回来
                            android.content.Intent.ACTION_USER_PRESENT -> {
                                Cfg.resetSleepCache()
                                onUnlocked()
                            }
                        }
                    }
                }
                app.registerReceiver(r, android.content.IntentFilter().apply {
                    addAction(android.content.Intent.ACTION_SCREEN_OFF)
                    addAction(android.content.Intent.ACTION_USER_PRESENT)
                })
                screenReceiver = r
            }
        }.onFailure { SLog.e("$TAG: 屏幕状态监听失败", it) }
        scheduleScan()
    }

    /** 灭屏/锁屏：立刻撤歌词；时钟/图标**保持隐藏**（正常锁屏这个位置不显示时钟），解锁时再恢复 */
    private fun clearForSleep() {
        handler.post {
            showing = false
            currentText = null
            pendingText = null
            runCatching { view?.clearNow() }
            // 只有我们确实压过时钟/图标时才需要解锁恢复
            if (clockHiddenFor != null || iconsHiddenFor != null) hiddenByLock = true
        }
    }

    /**
     * 解锁：恢复默认时钟，并尽快把歌词接回来。
     * 解锁瞬间 KeyguardManager 可能还报 locked（转场），sleepingNow 又带 1s 缓存，
     * 所以补几次短延迟重试，避免"解锁后要等下一句歌词才出现"。
     */
    private fun onUnlocked() {
        handler.post {
            if (hiddenByLock) {
                hiddenByLock = false
                restoreClock()
                restoreNotificationIcons()
            }
            if (!Cfg.sleepingNow()) LyricSource.refresh()
        }
        handler.postDelayed({
            if (!Cfg.sleepingNow()) LyricSource.refresh()
        }, 350L)
        handler.postDelayed({
            if (!Cfg.sleepingNow()) LyricSource.refresh()
        }, 900L)
    }

    private fun scheduleScan() {
        for (i in 0 until 8) {
            handler.postDelayed({ if (host == null) scanRoots() }, 500L + i * 500L)
        }
    }

    private fun scanRoots() {
        runCatching {
            val wmg = Class.forName("android.view.WindowManagerGlobal")
            val inst = wmg.getMethod("getInstance").invoke(null) ?: return
            val roots = wmg.getMethod("getWindowViews").invoke(inst) as? List<*> ?: return
            SLog.r("$TAG", "窗口扫描 roots=" + roots.size, 4000L)
            for (o in roots) {
                if (o is ViewGroup && o.isAttachedToWindow && findHost(o) != null) {
                    attachNow(o, 2)
                    return
                }
            }
            SLog.r("$TAG", "窗口扫描：没有找到可用状态栏宿主", 4000L)
        }.onFailure { SLog.r("$TAG", "窗口扫描失败 " + it.javaClass.simpleName, 4000L) }
    }

    // ---------------- 宿主挂载 ----------------

    private fun scheduleAttach(root: View?) {
        if (root == null) return
        handler.postDelayed({ attachNow(root, 0) }, 80L)
    }

    private fun attachNow(root: View, attempt: Int) {
        val c = ctx ?: Ctx.sysUi() ?: return
        ctx = c
        val h = findHost(root)
        if (h == null) {
            if (attempt < 6) handler.postDelayed({ attachNow(root, attempt + 1) }, 160L)
            return
        }
        if (h !== host || !attached) {
            detachView(restore = true)
            host = h
            val v = ensureView(c) ?: return
            runCatching { h.overlay.add(v) }
            attached = true
            h.addOnLayoutChangeListener(layoutListener)
            h.viewTreeObserver.addOnPreDrawListener(preDraw)
            clock = null
            icons = null
            rightEnd = null
            cutoutSpace = null
            lastBoundsKey = ""
            SLog.i("$TAG: 状态栏宿主已挂 " + h.javaClass.simpleName +
                " " + h.width + "x" + h.height)
            handler.postDelayed({ relayout(true) }, 90L)
            handler.postDelayed({ relayout(true) }, 260L)
        }
        render(pendingText)
    }

    private fun ensureView(c: Context): StatusLyricView? {
        view?.let { return it }
        val v = StatusLyricView(c)
        v.visibility = View.GONE
        view = v
        return v
    }

    private fun detachView(restore: Boolean) {
        val h = host
        val v = view
        if (attached && h != null && v != null) runCatching { h.overlay.remove(v) }
        if (h != null) {
            runCatching { h.removeOnLayoutChangeListener(layoutListener) }
            runCatching { h.viewTreeObserver.removeOnPreDrawListener(preDraw) }
        }
        attached = false
        host = null
        boundsAnim?.cancel()
        boundsAnim = null
        bW = 0
        if (restore && !Cfg.sleepingNow()) {
            restoreClock()
            restoreNotificationIcons()
        }
        clock = null
        icons = null
        rightEnd = null
        cutoutSpace = null
        showing = false
        currentText = null
        v?.clearNow()
    }

    // ---------------- 渲染 ----------------

    private fun render(text: String?) {
        pendingText = text
        // 锁屏/灭屏：清掉歌词但**继续压住时钟**——锁屏界面有自己的大时钟，
        // 状态栏那个位置本该留空；恢复时钟要等解锁后（复用模块统一判据）。
        // 锁屏/灭屏：清掉歌词；时钟/图标保持隐藏（正常锁屏这个位置不显示时钟），解锁后恢复默认。
        // 事件（SCREEN_OFF）会先做一遍，这里兜底覆盖没收到广播/状态变化的情况。
        if (Cfg.sleepingNow()) {
            if (showing || currentText != null) {
                showing = false
                currentText = null
                view?.clearNow()
            }
            if (clockHiddenFor != null || iconsHiddenFor != null) hiddenByLock = true
            return
        }
        // 从锁屏回来（没收到 USER_PRESENT 时）：先恢复默认时钟，再走正常逻辑
        if (hiddenByLock) {
            hiddenByLock = false
            restoreClock()
            restoreNotificationIcons()
        }
        // 迟注入时宿主 hook 赶不上状态栏创建；一有歌词就先扫一次窗口再继续
        if (host == null) scanRoots()
        val v = view ?: return
        val t = if (Cfg.statusLyrics()) text else null
        if (t == null) {
            showing = false
            handler.removeCallbacks(styleWatch)
            currentText = null
            v.clearNow()
            restoreClock()
            restoreNotificationIcons()
            return
        }
        if (host == null || !attached) {
            // 迟注入时宿主 hook 可能赶不上状态栏创建；有歌词就再扫一次窗口，别一直早退
            if (host == null) scanRoots()
            return
        }
        // SystemUI 重建通知图标行时可能清掉宿主 Overlay；每句重挂一次，保证不消失
        ensureOverlay()
        val h = host!!
        ensureRefs(h)
        if (clock == null) {
            // 时钟都没找到就别显示，否则歌词会盖住原生时钟
            if (!clockMissingLogged) {
                clockMissingLogged = true
                SLog.i("$TAG: 没找到状态栏时钟，暂不显示歌词")
            }
            return
        }
        clockMissingLogged = false
        val first = !showing
        showing = true
        v.visibility = View.VISIBLE
        hideClock()
        hideNotificationIcons()
        relayout(first)
        applyStyle(v)
        armStyleWatch()
        v.setLine(
            t,
            animate = !first && currentText != null && currentText != t,
            posMs = runCatching { LyricSource.positionMs() }.getOrDefault(-1L)
        )
        currentText = t
    }

    private fun ensureOverlay() {
        val h = host ?: return
        val v = view ?: return
        if (!attached) return
        runCatching {
            h.overlay.remove(v)
            h.overlay.add(v)
        }
    }

    private fun applyStyle(v: StatusLyricView) {
        val c = ctx ?: return
        val clk = clock
        val color = clk?.currentTextColor?.takeIf { Color.alpha(it) != 0 } ?: foreground(c)
        // 字号固定 10~20 dp，不再跟随/回退时钟字号
        val sizePx = Cfg.lyricsSizeDp() * c.resources.displayMetrics.density
        val weight = Cfg.lyricsWeight()
        val fade = Cfg.lyricsFadeDp()
        textSizePx = sizePx
        lastStyleKey = "$color|$sizePx|$weight|$fade"
        v.applyStyle(color, sizePx, clk?.typeface, weight, fade)
    }

    /** 样式滑条（字号/字重/淡出）改动后无需换句、无需重启：变化即重设样式并主动重绘。 */
    private fun checkStyleChanged(): Boolean {
        if (!showing) return false
        val v = view ?: return false
        val c = ctx ?: return false
        val clk = clock
        val color = clk?.currentTextColor?.takeIf { Color.alpha(it) != 0 } ?: foreground(c)
        val sizePx = Cfg.lyricsSizeDp() * c.resources.displayMetrics.density
        val weight = Cfg.lyricsWeight()
        val fade = Cfg.lyricsFadeDp()
        val key = "$color|$sizePx|$weight|$fade"
        if (key != lastStyleKey) {
            lastStyleKey = key
            textSizePx = sizePx
            v.applyStyle(color, sizePx, clk?.typeface, weight, fade)
            v.invalidate()
            return true
        }
        return false
    }

    /** 静止歌词不会触发 preDraw：歌词显示期间每 350ms 检查一次样式滑条变化，歌词隐藏/锁屏自动停。 */
    private val styleWatch = object : Runnable {
        override fun run() {
            if (!showing) return
            runCatching { checkStyleChanged() }
            handler.postDelayed(this, 350L)
        }
    }

    private fun armStyleWatch() {
        handler.removeCallbacks(styleWatch)
        handler.postDelayed(styleWatch, 350L)
    }

    private fun foreground(c: Context): Int {
        val night = (c.resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        return if (night) Color.WHITE else Color.BLACK
    }

    private fun relayout(force: Boolean) {
        val h = host ?: return
        val v = view ?: return
        if (!showing) return
        ensureRefs(h)
        applyStyle(v)

        val hostW = h.width
        val hostH = if (h.height > 0) h.height else statusBarHeight()
        if (hostW <= 0) return

        var left = if (clock != null) locX(clock!!, h) else dp(6)
        if (left < 0) left = 0
        val endX = if (rightEnd != null) locX(rightEnd!!, h) else hostW - dp(6)
        // ColorOS 17 的通知图标区紧挨在时钟右边，不能当歌词右边界（会只剩几个字宽）。
        // 可用区 = 时钟 → 中间切口（没有则用右侧系统图标区），胶囊在下面再避让。
        val cutoutX = cutoutSpace?.let { locX(it, h) } ?: 0
        var right = if (cutoutX > left + dp(48)) cutoutX else endX
        if (right <= left + dp(24)) right = hostW - dp(6)

        // 流体云胶囊避让
        val cap = capsuleRect()
        if (cap != null) {
            val hostScreenX = screenX(h)
            val rowTop = screenY(h)
            val row = Rect(hostScreenX + left, rowTop, hostScreenX + right, rowTop + hostH)
            if (Rect.intersects(row, cap)) {
                val gap = dp(6)
                val leftEnd = cap.left - hostScreenX - gap
                val rightStart = cap.right - hostScreenX + gap
                when {
                    leftEnd - left >= dp(56) -> right = leftEnd
                    right - rightStart >= dp(56) -> left = rightStart
                    else -> {
                        // 胶囊占满：先让出位置，胶囊消失后的 pre-draw 会重新显示
                        v.visibility = View.INVISIBLE
                        restoreClock()
                        restoreNotificationIcons()
                        return
                    }
                }
            }
        }

        val width = (right - left).coerceAtLeast(1)

        // 垂直：和时钟同一中线。宿主带 paddingTop，直接用 0..hostH 会整体偏上。
        var top = 0
        var viewH = hostH
        val clk = clock
        if (clk != null && clk.height > 0) {
            clk.getLocationInWindow(locA)
            h.getLocationInWindow(locB)
            val centerY = locA[1] - locB[1] + clk.height / 2
            viewH = maxOf(clk.height, (textSizePx + dp(4)).toInt())
            top = (centerY - viewH / 2).coerceIn(0, (hostH - viewH).coerceAtLeast(0))
        }

        applyBounds(v, left, top, width, viewH)

        val key = boundsKey(h)
        if (force || key != lastBoundsKey) lastBoundsKey = key
    }

    /** 摆放歌词视图；宽度/位置变化时 180ms 过渡，避免胶囊出现时硬切 */
    private fun applyBounds(v: StatusLyricView, l: Int, t: Int, w: Int, h: Int) {
        if (v.visibility != View.VISIBLE) v.visibility = View.VISIBLE
        if (bW <= 0) {
            place(v, l, t, w, h)
            bL = l; bT = t; bW = w; bH = h
            return
        }
        if (l == bL && t == bT && w == bW && h == bH) return

        boundsAnim?.cancel()
        val fl = bL; val ft = bT; val fw = bW; val fh = bH
        val a = ValueAnimator.ofFloat(0f, 1f)
        a.duration = 180L
        a.interpolator = DecelerateInterpolator()
        a.addUpdateListener { va ->
            val p = va.animatedFraction
            place(
                v,
                (fl + (l - fl) * p).toInt(),
                (ft + (t - ft) * p).toInt(),
                (fw + (w - fw) * p).toInt().coerceAtLeast(1),
                (fh + (h - fh) * p).toInt().coerceAtLeast(1)
            )
        }
        a.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (boundsAnim === animation) {
                    boundsAnim = null
                    bL = l; bT = t; bW = w; bH = h
                }
            }
        })
        boundsAnim = a
        a.start()
    }

    private fun place(v: StatusLyricView, l: Int, t: Int, w: Int, h: Int) {
        v.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY)
        )
        v.layout(l, t, l + w, t + h)
    }

    private fun ensureRefs(h: ViewGroup) {
        if (clock == null || clock!!.parent == null) clock = findClock(h)
        if (icons == null || icons!!.parent == null) icons = findIcons(h)
        if (rightEnd == null || rightEnd!!.parent == null) rightEnd = findRightEnd(h)
        if (cutoutSpace == null || cutoutSpace!!.parent == null) {
            cutoutSpace = findById(h, "cutout_space_view")
        }
    }

    private fun boundsKey(h: ViewGroup): String {
        val sb = StringBuilder(40)
        sb.append(h.width).append('x').append(h.height)
        val clk = clock
        if (clk != null) {
            clk.getLocationInWindow(locA)
            sb.append(':').append(locA[0]).append(',').append(locA[1])
                .append(',').append(clk.textSize.toInt())
                .append(',').append(clk.currentTextColor)
        }
        val ic = icons
        if (ic != null) {
            ic.getLocationInWindow(locA)
            sb.append('|').append(locA[0]).append(',').append(ic.width)
        }
        val cutout = cutoutSpace
        if (cutout != null) {
            cutout.getLocationInWindow(locA)
            sb.append('#').append(locA[0]).append(',').append(cutout.width)
        }
        return sb.toString()
    }

    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (showing) relayout(false)
    }

    /** 只在显示期间、布局键变化时重排；不做逐帧绘制 */
    private val preDraw = ViewTreeObserver.OnPreDrawListener {
        if (showing && host != null) {
            // 锁屏瞬间不一定有新句子触发 render：立刻撤歌词，时钟保持隐藏，解锁再恢复
            if (Cfg.sleepingNow()) {
                showing = false
                currentText = null
                view?.clearNow()
                if (clockHiddenFor != null || iconsHiddenFor != null) hiddenByLock = true
                return@OnPreDrawListener true
            }
            if (hiddenByLock) {
                hiddenByLock = false
                restoreClock()
                restoreNotificationIcons()
            }
            val h = host!!
            ensureRefs(h)
            // 系统刷新状态栏时可能把时钟/图标重新显示出来，这里持续让位
            hideClock()
            hideNotificationIcons()
            checkStyleChanged()
            val k = boundsKey(h)
            if (k != lastBoundsKey) relayout(false)
        }
        true
    }

    // ---------------- 时钟隐藏/恢复 ----------------

    private fun hideClock() {
        val c = clock ?: return
        if (!showing) return
        if (clockHiddenFor !== c) {
            restoreClock()
            clockOriginalVisibility = c.visibility
            clockHiddenFor = c
        }
        // ColorOS 更新时钟内容时可能把可见性改回 VISIBLE，这里持续压住
        if (c.visibility != View.INVISIBLE) c.visibility = View.INVISIBLE
    }

    private fun restoreClock() {
        val c = clockHiddenFor ?: return
        if (c.visibility == View.INVISIBLE) c.visibility = clockOriginalVisibility
        clockHiddenFor = null
    }

    private fun hideNotificationIcons() {
        val i = icons ?: return
        if (iconsHiddenFor !== i) {
            restoreNotificationIcons()
            iconsHiddenFor = i
            iconsOriginalVisibility = i.visibility
        }
        if (i.visibility != View.GONE) {
            i.visibility = View.GONE
            (i.parent as? View)?.requestLayout()
        }
    }

    private fun restoreNotificationIcons() {
        val i = iconsHiddenFor ?: return
        if (i.visibility == View.GONE) {
            i.visibility = iconsOriginalVisibility
            (i.parent as? View)?.requestLayout()
        }
        iconsHiddenFor = null
    }

    // ---------------- 视图查找 ----------------

    private fun findHost(root: View): ViewGroup? {
        val r = when (root) {
            is ViewGroup -> root
            else -> root.rootView as? ViewGroup ?: return null
        }
        var h: ViewGroup? = findById(r, "status_bar_contents") as? ViewGroup
        if (h == null) {
            val clk = findClock(r)
            h = clk?.parent as? ViewGroup
        }
        if (h == null) return null
        // 宿主太窄（只有左侧一小块）时往上找更宽的容器
        var p: ViewGroup = h
        var guard = 0
        while (p.width in 1..dp(120) && p.parent is ViewGroup && guard++ < 4) {
            p = p.parent as ViewGroup
        }
        return p
    }

    private fun findById(root: View, name: String): View? {
        val id = resId(name)
        if (id == 0) return null
        return runCatching { root.findViewById<View>(id) }.getOrNull()
    }

    private fun resId(name: String): Int {
        idCache[name]?.let { return it }
        val c = ctx ?: return 0
        var out = 0
        for (pkg in arrayOf("com.android.systemui", "com.oplus.systemui", "android")) {
            val id = runCatching { c.resources.getIdentifier(name, "id", pkg) }.getOrDefault(0)
            if (id != 0) {
                out = id
                break
            }
        }
        idCache[name] = out
        return out
    }

    private fun findClock(root: ViewGroup): TextView? {
        for (name in arrayOf("status_bar_clock", "clock")) {
            val id = resId(name)
            if (id != 0) {
                val v = runCatching { root.findViewById<View>(id) }.getOrNull()
                if (v is TextView) return v
            }
        }
        return findClockByClass(root, 0)
    }

    private fun findClockByClass(v: View, depth: Int): TextView? {
        if (depth > 30) return null
        if (v is TextView) {
            val n = v.javaClass.name
            if (n.endsWith(".Clock") || n.contains("ClockView") || n.contains("ClockText")) return v
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findClockByClass(v.getChildAt(i), depth + 1)?.let { return it }
            }
        }
        return null
    }

    private fun findIcons(root: ViewGroup): View? {
        for (name in arrayOf("notificationIcons", "notification_icon_area", "status_bar_notification_icons")) {
            val id = resId(name)
            if (id != 0) {
                val v = runCatching { root.findViewById<View>(id) }.getOrNull()
                if (v != null) return v
            }
        }
        return findByIdName(root, 0, "notificationicons", "notification_icon")
    }

    private fun findRightEnd(root: ViewGroup): View? =
        findByIdName(root, 0, "end_side", "system_icon_area", "status_bar_end")

    private fun findByIdName(v: View, depth: Int, vararg needles: String): View? {
        if (depth > 32) return null
        runCatching {
            if (v.id != View.NO_ID) {
                val entry = v.resources.getResourceEntryName(v.id)?.lowercase(Locale.ROOT)
                if (entry != null && needles.any { entry.contains(it) }) return v
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findByIdName(v.getChildAt(i), depth + 1, *needles)?.let { return it }
            }
        }
        return null
    }

    // ---------------- 坐标 / 流体云 ----------------

    private fun locX(v: View, host: View): Int {
        v.getLocationInWindow(locA)
        host.getLocationInWindow(locB)
        return locA[0] - locB[0]
    }

    private fun screenX(v: View): Int {
        v.getLocationOnScreen(locA)
        return locA[0]
    }

    private fun screenY(v: View): Int {
        v.getLocationOnScreen(locA)
        return locA[1]
    }

    private fun capsuleRect(): Rect? {
        val now = SystemClock.uptimeMillis()
        if (now - capsuleAt < 800L) return capsuleCache
        capsuleAt = now
        capsuleCache = scanCapsule()
        return capsuleCache
    }

    /** 扫描全部 SystemUI 窗口根，找流体云胶囊在屏幕上的矩形（只在状态栏附近取） */
    private fun scanCapsule(): Rect? {
        return runCatching {
            val wmg = Class.forName("android.view.WindowManagerGlobal")
            val inst = wmg.getMethod("getInstance").invoke(null) ?: return null
            val roots = wmg.getMethod("getWindowViews").invoke(inst) as? List<*> ?: return null
            var best: Rect? = null
            for (o in roots) {
                if (o !is View || !o.isAttachedToWindow || o.visibility != View.VISIBLE) continue
                val r = findCapsuleIn(o, 0) ?: continue
                if (best == null || r.width() * r.height() > best.width() * best.height()) best = r
            }
            best
        }.getOrNull()
    }

    private fun findCapsuleIn(v: View, depth: Int): Rect? {
        if (depth > 40) return null
        if (v.visibility != View.VISIBLE || v.alpha < 0.05f || v.width <= 0 || v.height <= 0) return null
        var identity = v.javaClass.name.lowercase(Locale.ROOT)
        runCatching {
            if (v.id != View.NO_ID) {
                val e = v.resources.getResourceEntryName(v.id)
                if (e != null) identity += " " + e.lowercase(Locale.ROOT)
            }
        }
        v.tag?.let { identity += " " + it.toString().lowercase(Locale.ROOT) }

        val capsule = identity.contains("fluid") || identity.contains("capsule") ||
            identity.contains("seedling") || identity.contains("smart_capsule") ||
            identity.contains("statusbarcapsule") || identity.contains("dynamicisland")

        var own: Rect? = null
        if (capsule) {
            val dm = v.resources.displayMetrics
            val wdp = v.width / dm.density
            val hdp = v.height / dm.density
            if (hdp <= 180f && wdp >= 24f && wdp <= dm.widthPixels / dm.density * 0.82f && hdp >= 18f) {
                v.getLocationOnScreen(locA)
                // 只看状态栏附近，别把屏幕中部的流体云卡片算进来
                if (locA[1] <= statusBarHeight() + dp(24)) {
                    own = Rect(locA[0], locA[1], locA[0] + v.width, locA[1] + v.height)
                }
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                val r = findCapsuleIn(v.getChildAt(i), depth + 1) ?: continue
                if (own == null || r.width() * r.height() > own.width() * own.height()) own = r
            }
        }
        return own
    }

    // ---------------- 尺寸 ----------------

    private fun dp(v: Int): Int {
        val c = ctx ?: return v
        return (v * c.resources.displayMetrics.density + 0.5f).toInt()
    }

    private fun statusBarHeight(): Int {
        val c = ctx ?: return dp(24)
        val id = runCatching {
            c.resources.getIdentifier("status_bar_height", "dimen", "android")
        }.getOrDefault(0)
        return if (id == 0) dp(24) else runCatching { c.resources.getDimensionPixelSize(id) }
            .getOrDefault(dp(24))
    }
}
