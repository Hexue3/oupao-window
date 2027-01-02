package com.oupao.wiz

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Region
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import kotlin.math.roundToInt
import android.view.animation.DecelerateInterpolator

/**
 * 合并气泡：通知快照仍由 Sug 负责，本类只绘制和管理单个消息气泡。
 *
 * 圆形图标与信息面板由同一 Canvas 轮廓绘制；支持信息收展、消息历史切换、拖动记忆位置、
 * 常驻与超时、上下滑关闭/切换、左右滑收展和双击关闭。
 *
 * 接线：`Sug$S.run()` → `Sug.show(2)`；`Sug.show()` 末尾 `Bub.attach(snapshot)`。
 */
object Bub {

    // ================= 配置 =================

    const val K_V2 = "oupao_bub_v2"
    const val K_PERSIST = "oupao_bub_persist"
    const val K_INFO_SEC = "oupao_bub_info_sec"
    const val K_SEC = "oupao_bub_sec"

    private const val POS_KEY = "oupao_bub2_pos"
    private const val POS_KEY_LAND = "oupao_bub2_pos_land"
    private const val SYS_CFG_DIR = "/data/system/oupao_cfg"

    /** 双击判定窗口（ms）：两次点按间隔小于它 = 双击（= 关闭气泡） */
    private const val DOUBLE_TAP_MS = 200L

    @JvmStatic
    fun v2On(): Boolean = Cfg.getInt(K_V2, 0) == 1

    @JvmStatic
    fun persistOn(): Boolean = Cfg.getInt(K_PERSIST, 0) == 1

    @JvmStatic
    fun infoMs(): Long = (Cfg.getStr(K_INFO_SEC, "5").toIntOrNull() ?: 5).coerceIn(1, 30) * 1000L

    @JvmStatic
    fun bubbleMs(): Long = (Cfg.getStr(K_SEC, "4").toIntOrNull() ?: 4).coerceIn(1, 30) * 1000L

    // ================= 窗口集合 =================

    private val wins = ArrayList<Win>()
    /** 多应用分组：一列圆泡共用**一扇窗口**（子视图各画一颗，点击按落点分发）。 */
    private var groupWin: GroupWin? = null
    private val main = Handler(Looper.getMainLooper())
    /** 链接列自动收起计时（点击/新建议/超时都会清掉） */
    private var linkHide: Runnable? = null

    /** 多链接列存在时刷新 10 秒自动收起。 */
    @JvmStatic
    fun armLinkStackTimeout() {
        linkHide?.let { main.removeCallbacks(it) }
        val r = Runnable { linkHide = null; hideSuggestions() }
        linkHide = r
        main.postDelayed(r, 10_000L)
    }

    @JvmStatic
    fun cancelLinkStackTimeout() {
        linkHide?.let { main.removeCallbacks(it) }
        linkHide = null
    }

    /** 拖动中：暂缓一切"收起/销毁"请求，避免手指还按着气泡就整颗消失 */
    private var dragHold = false

    @JvmStatic
    fun setDragHold(b: Boolean) { dragHold = b }

    /** 最近消息环：**全局**的（通知气泡虽然每次替换窗口，但环要跨通知累积，上下滑才有得切） */
    private val ring = ArrayList<Snap>()
    private var cur = 0
    private var lastShowAt = 0L

    @JvmStatic
    fun mergedShown(): Boolean = wins.any { !it.isSuggestionUi() }

    /** 只收建议类气泡（圆泡/链接列/多应用分组），保留通知气泡。keepStack=true 时保留链接列。 */
    @JvmStatic
    fun hideSuggestions(keepStack: Boolean = false) {
        val act = {
            if (!keepStack) cancelLinkStackTimeout()
            groupWin?.destroy()
            groupWin = null
            for (w in wins.toList()) {
                if (w.isCompact() || (!keepStack && w.isLinkRow())) w.destroy()
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) act() else main.post { act() }
    }

    /** 当前单圆建议气泡的屏幕锚点 [circleLeft, windowTop]；没有就返回 null。 */
    @JvmStatic
    fun suggestionAnchor(): IntArray? = wins.lastOrNull { it.isCompact() }?.anchorScreen()


    /** 是否允许「多个气泡同时存在」（开启合并 + 常驻） */
    @JvmStatic
    fun coexistOn(): Boolean = v2On() && persistOn()

    /**
     * **只对「合并的通知气泡」**不理会输入法：键盘打开时也照样显示、也不再因为键盘弹起把它收起来。
     * 分离气泡 / 建议气泡（kind≠2）必须保持原有输入法行为（用户明确要求）。
     */
    @JvmStatic
    fun ignoreImeFor(kind: Int): Boolean = v2On() && kind == 2

    /** 由 `Sug.show()` 末尾调用（kind==2） */
    @JvmStatic
    fun attach(snapshot: NotificationSnapshot?): Boolean {
        if (!v2On()) { SLog.i("Bub: attach 跳过 v2Off"); return false }
        if (snapshot == null) { SLog.i("Bub: attach 跳过 snapshot=null"); return false }
        val ctx = Sug.ctx ?: run { SLog.i("Bub: attach 跳过 ctx=null"); return false }
        val wm = Sug.bubWm() ?: run { SLog.i("Bub: attach 跳过 wm=null"); return false }
        cancelPendingHide()   // 撤销 show() 开头那次 dismiss 的延时销毁
        cancelHideSoon()      // 撤销「通知被取消」触发的延时收气泡

        // ① 已有气泡 → **原地更新**：窗口只延长/缩短，绝不重建
        val exist = wins.lastOrNull { !it.isSuggestionUi() }
        if (exist != null) {
            runCatching { Sug.hideBanner() }
            if (exist.updateInPlace(Sug.bubView(), snapshot)) {
                Sug.cancelTimer()
                return true
            }
            SLog.i("Bub: 原地更新失败 → 退回重建")
        }

        // ② 没有气泡（或更新失败）→ 用 Sug 这次建好的窗口，换成我们自绘的
        val tv = Sug.bubView() ?: run { SLog.i("Bub: attach 跳过 view=null"); hide(); return false }
        val oldLp = tv.layoutParams as? WindowManager.LayoutParams
        if (oldLp == null) { SLog.i("Bub: attach 跳过 lp=" + tv.layoutParams); hide(); return false }

        return runCatching {
            // 重建路径：立即摘旧层，免得和新建的气泡动效叠在一起
            hideAll(animate = false)
            runCatching { Sug.hideBanner() }
            val w = Win(ctx, wm, tv, oldLp, wins.size)
            if (!w.show(snapshot)) return@runCatching false
            wins.add(w)
            Sug.cancelTimer()
            true
        }.onFailure { SLog.e("Bub: attach 异常", it); hide() }.getOrDefault(false)
    }

    /**
     * Aicy 建议气泡：使用通知气泡的玻璃圆泡外观与手势，但不展开任何文字。
     * 由 `Sug.show(kind != 2)` 调用；失败时返回 false，让 Sug 回落到旧文字气泡。
     */
    @JvmStatic
    fun attachSuggestion(seed: android.widget.TextView, seedLp: WindowManager.LayoutParams, kind: Int): Boolean =
        runCatching {
            val c = Sug.ctx ?: return false
            val w = Sug.bubWm() ?: return false
            val icon = Sug.bmp ?: textIcon(c, Sug.txt) ?: return false
            val snapshot = NotificationSnapshot(
                Sug.pkg, null, icon, Sug.uid, Sug.bubbleUser,
                Sug.kPkg, Sug.kChat, Sug.kUin, Sug.kType,
                Sug.kNi?.let { android.content.Intent(it) }, Sug.kPi
            )
            // 旧建议气泡同一时刻只保留一个；通知气泡不受影响。（重建路径：立即替换）
            for (old in wins.toList()) if (old.isSuggestionUi()) old.destroy(animate = false)
            val win = Win(c, w, seed, seedLp, wins.size)
            win.markSuggestion()
            if (!win.show(snapshot)) return false
            wins.add(win)
            Sug.cancelTimer()
            SLog.i("Bub: 建议气泡 kind=" + kind + " pkg=" + snapshot.pkg)
            true
        }.onFailure { SLog.e("Bub: 建议气泡异常", it) }.getOrDefault(false)

    /** 没有应用图标时，把建议自带的短文字（如 ☀）画成圆泡图标。 */
    private fun textIcon(ctx: Context, text: String?): Bitmap? = runCatching {
        val t = text?.trim().orEmpty()
        if (t.isEmpty()) return null
        val size = Ui.dp(ctx, 46)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = 0xFFFFFFFF.toInt()
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = size * 0.52f
        val fm = paint.fontMetrics
        canvas.drawText(t, size / 2f, size / 2f - (fm.ascent + fm.descent) / 2f, paint)
        bmp
    }.getOrNull()

    /** 系统状态栏高度（px）；取不到按 0 处理。 */
    private fun statusBarPx(ctx: Context): Int = runCatching {
        val id = ctx.resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) ctx.resources.getDimensionPixelSize(id) else 0
    }.getOrDefault(0)

    /** 一条"App + 它自己的链接"分组。 */
    class AppLinks(val pkg: String, val links: java.util.ArrayList<String>)

    /**
     * 单窗口多泡：一列 App 圆泡全部画在**同一扇窗口**里。
     *
     * 原来一颗泡一扇窗口，N 颗就要 N 次 addView/relayout/遍历，弹出那一下明显卡；
     * 现在一扇窗口 + N 个 [Win.BubView] 子视图（各自画一颗、只认单击），
     * 窗口只有 1 个，点击按落点分发到对应的 App 链接列。
     * 窗口宽 = 一颗泡（rowW），高 = 整列；子视图按 step 重叠排（可见间距 8dp~0）。
     */
    private class GroupWin(
        private val ctx: Context,
        private val wm: WindowManager,
        private val groups: List<AppLinks>,
        private val icons: List<Bitmap?>,
        private val lp: WindowManager.LayoutParams,
        private val step: Int,
        private val rowH: Int,
        private val rowW: Int,
        private val pad: Int,
        private val circle: Int,
        private val screenH: Int
    ) {
        private var root: android.widget.FrameLayout? = null
        private val kids = ArrayList<Win.BubView>()
        private var hideRun: Runnable? = null
        private var anim: android.animation.ValueAnimator? = null

        fun show(): Boolean = runCatching {
            val fl = android.widget.FrameLayout(ctx)
            for ((i, _) in groups.withIndex()) {
                val v = Win.BubView(ctx)
                v.manageTouchRegion = false
                v.pad = pad
                v.circle = circle
                v.dir = 1
                v.screenHpx = screenH
                v.setItem(icons.getOrNull(i), null)
                v.setClosedInstant()
                v.tapOnly = { tap(i) }
                val clp = android.widget.FrameLayout.LayoutParams(rowW, rowH)
                clp.topMargin = i * step
                fl.addView(v, clp)
                kids.add(v)
            }
            root = fl
            wm.addView(fl, lp)
            kids.forEachIndexed { i, v ->
                if (i == 0) runCatching { v.popFromCenter() }
                else main.postDelayed({ runCatching { v.popFromCenter() } }, i * 26L)
            }
            armHide()
            onImeChanged()
            true
        }.onFailure {
            SLog.e("Bub: 分组窗口异常", it)
            destroy(false)
        }.getOrDefault(false)

        /**
         * 4729：键盘弹起 → 整列圆泡上移到键盘上方；键盘收起后保持原位。
         * 子视图的 onDraw 会按屏幕位置裁掉键盘区域，整列掉进键盘里就什么都不画（看着像“消失”），
         * 所以这里必须搬窗口本身。
         */
        fun onImeChanged() {
            val v = root ?: return
            val ime = imeHeight(ctx, true)
            if (ime <= 0) {
                v.invalidate()
                return
            }
            val sh = if (screenH > 0) screenH else ctx.resources.displayMetrics.heightPixels
            val imeTop = sh - ime
            val bottom = lp.y + (groups.size - 1) * step + rowH
            val margin = imeLiftGap(ctx)
            if (bottom > imeTop - margin) {
                lp.y -= (bottom - imeTop + margin)
                if (lp.y < 0) lp.y = 0
                runCatching { wm.updateViewLayout(v, lp) }
                SLog.i("Bub: 分组气泡上移 y=" + lp.y + " ime=" + ime)
            }
            v.invalidate()
        }

        private fun tap(i: Int) {
            val g = groups.getOrNull(i) ?: return
            Sug.pkg = g.pkg
            Sug.kPkg = g.pkg
            Sug.kChat = null
            Sug.kUin = null
            Sug.kType = null
            Sug.kNi = null
            Sug.kPi = null
            Sug.kind = 4
            val anchor = intArrayOf(lp.x + pad, lp.y + i * step)
            destroy(false)
            if (g.links.size > 1) {
                Sug.linkList = g.links
                Sug.link = g.links[0]
                SLog.i("Bub: 分组窗口点击 -> 链接列 pkg=" + g.pkg + " n=" + g.links.size)
                if (showLinkStack(anchor, g.links, g.pkg)) Sug.markKeepLinkStack()
                else Sug.openPicked(g.links[0], g.pkg)
            } else {
                Sug.linkList = null
                Sug.link = g.links[0]
                SLog.i("Bub: 分组窗口点击 -> 打开 pkg=" + g.pkg)
                runCatching { Sug.fire() }
            }
        }

        private fun armHide() {
            hideRun?.let { main.removeCallbacks(it) }
            val r = Runnable { hideRun = null; destroy(true) }
            hideRun = r
            main.postDelayed(r, bubbleMs())
        }

        fun destroy(animate: Boolean = true) {
            hideRun?.let { main.removeCallbacks(it) }
            hideRun = null
            anim?.cancel()
            anim = null
            val v = root ?: return
            root = null
            if (groupWin === this) groupWin = null
            if (!animate) {
                runCatching { wm.removeViewImmediate(v) }
                return
            }
            runCatching {
                anim = android.animation.ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = 140L
                    addUpdateListener { v.alpha = it.animatedValue as Float }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: android.animation.Animator) {
                            runCatching { wm.removeViewImmediate(v) }
                        }
                    })
                    start()
                }
            }.onFailure { runCatching { wm.removeViewImmediate(v) } }
        }
    }

    /**
     * 多应用链接：同一个 App 的链接合成一颗圆泡，按原文里 App 首次出现的顺序竖直排列。
     * 点某颗圆泡才展开它自己的链接列（>1 条）或直接打开（1 条）。
     * 布局算法与 [showLinkStack] 完全一致（优先向下、不够向上、可见外沿间距）。
     */
    @JvmStatic
    @JvmOverloads
    fun showAppStack(
        anchor: IntArray?,
        groups: List<AppLinks>,
        icons: List<Bitmap?>? = null
    ): Boolean {
        if (anchor == null || groups.size < 2) return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { showAppStack(anchor, groups, icons) }
            return true
        }
        val c = Sug.ctx ?: return false
        val w = Sug.bubWm() ?: return false
        val scr = runCatching { BubPos.screen(c) }.getOrNull() ?: return false
        val sh = scr[1]
        val pad = Ui.dp(c, 6)
        val circle = Ui.dp(c, 46)
        val rowH = circle + pad * 2
        val gapMax = Ui.dp(c, 8)
        val margin = Ui.dp(c, 8)
        val baseLeft = anchor[0]
        val baseTop = anchor[1]
        val topLimit = statusBarPx(c) + Ui.dp(c, 4)
        val bottomLimit = sh - margin
        val circleTop = baseTop + pad
        val anchorBottom = circleTop + circle
        val downStart = Math.max(circleTop, topLimit)
        val downAvail = (bottomLimit - downStart).coerceAtLeast(circle)
        val upAvail = (anchorBottom - topLimit).coerceAtLeast(0)
        val stepMax = circle + gapMax
        fun need(step: Int, count: Int): Int = (count - 1) * step + circle

        var items = groups
        var n = items.size
        var step: Int
        var down: Boolean
        var firstTop: Int
        if (need(stepMax, n) <= downAvail) {
            down = true
            step = stepMax
            firstTop = downStart
        } else if (upAvail >= circle && need(stepMax, n) <= upAvail) {
            down = false
            step = stepMax
            firstTop = anchorBottom - need(step, n)
        } else {
            down = downAvail >= upAvail
            val sideAvail = if (down) downAvail else upAvail
            step = if (n > 1) ((sideAvail - circle) / (n - 1)).coerceIn(circle, stepMax) else circle
            if (need(step, n) <= sideAvail) {
                firstTop = if (down) downStart else anchorBottom - need(step, n)
            } else {
                down = true
                val full = (bottomLimit - topLimit).coerceAtLeast(circle)
                val maxRows = (full / circle).coerceAtLeast(1)
                if (items.size > maxRows) items = items.take(maxRows)
                n = items.size
                step = if (n > 1) ((full - circle) / (n - 1)).coerceIn(0, stepMax) else circle
                firstTop = topLimit
            }
        }
        val startTop = firstTop - pad
        groupWin?.destroy(false)
        for (old in wins.toList()) if (old.isSuggestionUi()) old.destroy(animate = false)
        // 图标没预传就在主线程补算（异步路径通常已经算好）
        val ic = if (icons != null && icons.size >= items.size) icons else
            items.map { g ->
                runCatching { Sug.circleFitIcon(c.packageManager.getApplicationIcon(g.pkg), circle) }
                    .getOrNull()
            }
        val rowW = circle + pad * 2
        val lp = WindowManager.LayoutParams().apply {
            type = 2003
            // 和单气泡 Win.show 完全同口径：必须 LAYOUT_IN_SCREEN + NO_LIMITS，
            // 否则 y 会被当成状态栏以下内容区坐标，整列下移一个状态栏高度（用户实测偏移）。
            flags = 40 or 0x100 or 0x200
            format = 1
            gravity = Gravity.TOP or Gravity.LEFT
            x = baseLeft - pad
            y = startTop
            width = rowW
            height = (n - 1) * step + rowH
        }
        val gw = GroupWin(c, w, items, ic, lp, step, rowH, rowW, pad, circle, sh)
        if (!gw.show()) return false
        groupWin = gw
        SLog.i("Bub: 多应用单窗口 n=" + n + " step=" + step + " top=" + startTop +
            " pkgs=" + items.joinToString(",") { it.pkg + ":" + it.links.size })
        return true
    }

    /**
     * 多链接展开：从原建议圆泡位置长出 N 条玻璃条，每条显示一条链接并点击打开。
     * 优先向下排；下面放不下改向上。列表中从上到下始终按原文顺序编号。
     */
    @JvmStatic
    fun showLinkStack(anchor: IntArray?, links: List<String>, hintPkg: String?): Boolean {
        if (anchor == null || links.size < 2) return false
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { showLinkStack(anchor, links, hintPkg) }
            return true
        }
        val c = Sug.ctx ?: return false
        val w = Sug.bubWm() ?: return false
        val scr = runCatching { BubPos.screen(c) }.getOrNull() ?: return false
        val sh = scr[1]
        val pad = Ui.dp(c, 6)
        val circle = Ui.dp(c, 46)
        val rowH = circle + pad * 2
        val gapMax = Ui.dp(c, 8)
        val margin = Ui.dp(c, 8)
        val baseLeft = anchor[0]
        val baseTop = anchor[1]
        // 链接列必须从状态栏下方开始，不能压到状态栏。
        val topLimit = statusBarPx(c) + Ui.dp(c, 4)
        val bottomLimit = sh - margin
        // 间距按“可见气泡外沿”算：窗口高度里含 pad 的透明留白，不能算进视觉间距。
        val circleTop = baseTop + pad
        val anchorBottom = circleTop + circle
        val downStart = Math.max(circleTop, topLimit)
        val downAvail = (bottomLimit - downStart).coerceAtLeast(circle)
        val upAvail = (anchorBottom - topLimit).coerceAtLeast(0)
        val stepMax = circle + gapMax
        fun need(step: Int, count: Int): Int = (count - 1) * step + circle

        var items = links
        var n = items.size
        var step: Int
        var down: Boolean
        var firstTop: Int
        if (need(stepMax, n) <= downAvail) {
            down = true
            step = stepMax
            firstTop = downStart
        } else if (upAvail >= circle && need(stepMax, n) <= upAvail) {
            down = false
            step = stepMax
            firstTop = anchorBottom - need(step, n)
        } else {
            // 两侧都放不下：按空间较大的一侧压缩可见间距（8dp -> 0）。
            down = downAvail >= upAvail
            val sideAvail = if (down) downAvail else upAvail
            step = if (n > 1) ((sideAvail - circle) / (n - 1)).coerceIn(circle, stepMax) else circle
            if (need(step, n) <= sideAvail) {
                firstTop = if (down) downStart else anchorBottom - need(step, n)
            } else {
                // 单侧贴满仍不够：用状态栏以下的整屏高度；极极端数量才截断。
                down = true
                val full = (bottomLimit - topLimit).coerceAtLeast(circle)
                val maxRows = (full / circle).coerceAtLeast(1)
                if (items.size > maxRows) items = items.take(maxRows)
                n = items.size
                step = if (n > 1) ((full - circle) / (n - 1)).coerceIn(0, stepMax) else circle
                firstTop = topLimit
            }
        }
        val visualGap = step - circle
        val startTop = firstTop - pad
        for (old in wins.toList()) if (old.isSuggestionUi()) old.destroy(animate = false)
        for ((i, url) in items.withIndex()) {
            val pkg = Sug.resolveLinkPkg(url, hintPkg)
            var bmp = Sug.bmp
            runCatching {
                if (pkg != null) {
                    val d = c.packageManager.getApplicationIcon(pkg)
                    val b = Sug.circleFitIcon(d, Ui.dp(c, 46))
                    if (b != null) bmp = b
                }
            }
            val seed = android.widget.TextView(c)
            val lp = WindowManager.LayoutParams().apply {
                type = 2003
                flags = 40
                format = 1
                gravity = Gravity.TOP or Gravity.LEFT
                x = baseLeft - pad
                y = startTop + i * step
                width = circle + pad * 2
                height = rowH
            }
            val win = Win(c, w, seed, lp, 0)
            win.markLinkRow(url, hintPkg)
            val text = (i + 1).toString() + ". " + Sug.prettyLink(url)
            val snap = NotificationSnapshot(
                pkg, text, bmp, 0, 0, pkg, null, null, null, null, null
            )
            if (win.show(snap)) wins.add(win)
        }
        val shown = wins.any { it.isLinkRow() }
        if (shown) armLinkStackTimeout()
        SLog.i("Bub: 链接列 shown=" + shown + " n=" + n + " step=" + step + " vGap=" + visualGap +
            " down=" + down + " top=" + startTop + " downAvail=" + downAvail + " upAvail=" + upAvail)
        return shown
    }

    /** 由 `Sug.dismiss()` 调用：收掉全部气泡 */
    private var hideSoonRun: Runnable? = null

    /** 通知被取消时用：延时收气泡；期间来新消息会撤销（避免来消息就拆窗口） */
    @JvmStatic
    fun hideSoon(delayMs: Long) {
        main.post {
            hideSoonRun?.let { main.removeCallbacks(it) }
            val r = object : Runnable {
                override fun run() {
                    if (dragHold) { main.postDelayed(this, 300L); return }
                    hideSoonRun = null
                    hideAll()
                }
            }
            hideSoonRun = r
            main.postDelayed(r, delayMs.coerceIn(0L, 5000L))
        }
    }

    private fun cancelHideSoon() {
        val r = hideSoonRun ?: return
        hideSoonRun = null
        main.post { main.removeCallbacks(r) }
    }

    private var pendingHide: Runnable? = null
    private var hideSeq = 0

    /** 撤销「延时销毁」（show() 紧接着会 attach，这中间不能把窗口拆了） */
    private fun cancelPendingHide() {
        pendingHide?.let { main.removeCallbacks(it) }
        pendingHide = null
    }

    @JvmStatic
    fun hide() {
        // 原来这里是**立刻**销毁：Sug.show() 第一件事就是 dismiss()->hide()，
        // 等 attach() 跑到时窗口已经没了 → 每次都重建。这里改成短暂延时 + 可取消。
        cancelPendingHide()
        val seq = ++hideSeq
        val doIt = object : Runnable {
            override fun run() {
                if (seq != hideSeq) return
                if (dragHold) { main.postDelayed(this, 300L); return }
                pendingHide = null
                hideAll()
            }
        }
        pendingHide = doIt
        main.postDelayed(doIt, 180L)
    }

    private fun hideAll(animate: Boolean = true) {
        pendingHide = null
        groupWin?.destroy(animate)
        groupWin = null
        for (w in wins.toList()) w.destroy(animate)
        wins.clear()
    }

    // ================= 位置（合并气泡独立一份） =================

    private fun posKey(ctx: Context): String =
        if (runCatching { BubPos.land(ctx) }.getOrDefault(false)) POS_KEY_LAND else POS_KEY

    private fun loadPos(ctx: Context): IntArray? = runCatching {
        val raw = Cfg.getStrFresh(posKey(ctx), "")
        if (raw.isNullOrEmpty()) return@runCatching null
        val xy = BubPos.parse(raw) ?: return@runCatching null
        val scr = runCatching { BubPos.screen(ctx) }.getOrNull() ?: return@runCatching xy
        val w = Ui.dp(ctx, 46) + Ui.dp(ctx, 12)
        val h = Ui.dp(ctx, 46) + Ui.dp(ctx, 12)
        intArrayOf(
            xy[0].coerceIn(0, (scr[0] - w).coerceAtLeast(0)),
            xy[1].coerceIn(0, (scr[1] - h).coerceAtLeast(0))
        )
    }.getOrNull()

    private fun savePosAt(x: Int, y: Int, ctx: Context, key: String = posKey(ctx)) {
        runCatching {
            val val_ = x.toString() + "," + y.toString()
            val primary = SYS_CFG_DIR + "/" + key
            Cfg.writeStr(primary, val_)
            // 读回校验：目录里若留着别的 uid 建的旧文件，system_server 覆盖不了且不抛异常 → 位置记不住
            if (Cfg.getStrFresh(key, "") != val_) {
                runCatching { java.io.File(primary).delete() }
                Cfg.writeStr(primary, val_)
                SLog.i("Bub: 位置写回不一致 -> 删除重写")
            }
            SLog.i("Bub: 位置已保存 " + key + "=" + val_)
        }.onFailure { SLog.e("Bub: 保存位置失败", it) }
    }

    /**
     * 给 `Sug.applyPos()` 用：只有本次 show 是消息气泡(kind==2)且开启合并时，才用合并气泡自己的位置；
     * 其它 kind 继续用旧键 → 两类气泡位置互不影响。
     */
    @JvmStatic
    fun posForSug(): IntArray? = runCatching {
        if (Sug.showKind != 2) return null
        if (!v2On()) return null
        val ctx = Sug.ctx ?: return null
        loadPos(ctx)
    }.getOrNull()

    // ================= 输入法区域 =================

    private var imeH = 0
    private var imeAt = 0L

    /** 当前输入法高度（px）。200ms 缓存；force=true 时强制重读。 */
    @JvmStatic
    fun imeHeight(ctx: Context, force: Boolean = false): Int {
        val now = SystemClock.uptimeMillis()
        if (!force && now - imeAt < 200L) return imeH
        imeAt = now
        var h = 0
        val shown = Sug.imeVis != 0
        runCatching {
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE)
                as android.view.inputmethod.InputMethodManager
            val m = android.view.inputmethod.InputMethodManager::class.java
                .getDeclaredMethod("getInputMethodWindowVisibleHeight")
            m.isAccessible = true
            h = (m.invoke(imm) as? Int) ?: 0
        }.onFailure {
            h = runCatching {
                val wm = ctx.getSystemService(android.view.WindowManager::class.java)
                wm.currentWindowMetrics.windowInsets
                    .getInsets(android.view.WindowInsets.Type.ime()).bottom
            }.getOrDefault(0)
        }
        // system_server 里 IMM 拿不到真实高度（恒 0）：键盘可见时按屏幕 45% 估算
        if (h <= 0 && shown) h = (ctx.resources.displayMetrics.heightPixels * 0.45f).toInt()
        imeH = h
        return imeH
    }

    /** 键盘上沿额外留出的高度：聊天类 App（QQ 等）键盘上方还有一行工具栏，气泡要越过它 */
    private fun imeLiftGap(ctx: Context): Int = Ui.dp(ctx, 64)

    /** 输入法显示/隐藏：让所有气泡刷新裁切与触摸状态（事件驱动，不轮询） */
    @JvmStatic
    fun onImeChanged() {
        main.post {
            for (w in wins.toList()) {
                runCatching { w.onImeChangedPublic() }
            }
            // 4729：多 App 合并链接列也要上移（子视图掉进键盘区会整列不画）
            groupWin?.let { g ->
                runCatching { g.onImeChanged() }
                main.postDelayed({ runCatching { g.onImeChanged() } }, 400L)
            }
        }
    }

    /** 用户正在碰气泡：撤销「通知被取消」和「延时销毁」的定时器，避免拖动中途整颗消失 */
    @JvmStatic
    fun keepAlive() {
        cancelHideSoon()
        cancelPendingHide()
    }

    // ================= 单个气泡窗口 =================

    private class Snap(val message: NotificationSnapshot)

    private class Win(
        val ctx: Context,
        val wm: WindowManager,
        val sugView: android.widget.TextView,
        val oldLp: WindowManager.LayoutParams,
        private val index: Int
    ) {
        private var lp: WindowManager.LayoutParams? = null
        private var view: BubView? = null
        // 屏幕坐标保留小数；只有提交窗口参数/保存位置时取整。
        private var circleLeft = 0f
        private var top = 0f
        private var screenW = 0
        private var screenH = 0
        private var positionKey = posKey(ctx)
        private var messagePending = false
        /** Aicy 建议气泡：只画圆泡，不参与通知历史、不展开文字。 */
        private var compact = false
        /** 多链接展开行：一条链接一个玻璃条，点击打开自己的链接。 */
        private var linkUrl: String? = null
        private var linkHint: String? = null

        fun markSuggestion() {
            compact = true
        }

        fun markLinkRow(url: String, hint: String?) {
            linkUrl = url
            linkHint = hint
        }

        fun isLinkRow(): Boolean = linkUrl != null

        /** 建议类气泡（单圆泡 / 多链接条）：不吃通知历史和展开逻辑。 */
        fun isSuggestionUi(): Boolean = compact || linkUrl != null

        /** 当前窗口里圆泡的屏幕锚点：圆左缘 x、窗口顶 y。 */
        fun anchorScreen(): IntArray =
            intArrayOf(circleLeft.roundToInt(), top.roundToInt())

        fun isCompact(): Boolean = compact

        private var hideRunnable: Runnable? = null
        private var collapseRunnable: Runnable? = null

        /**
         * 「信息阶段」的计时起点（uptimeMillis）。
         *
         * ★ 信息收起与气泡消失**都从这一刻算**。
         * 以前是串行的两个定时器：信息收完 → 再等 bubbleMs 才销毁，
         * 所以两个滑杆设成一样的值时，仍然是「信息先消失、气泡还要再过一会才没」。
         * 现在：信息 = 起点 + infoMs；气泡 = 起点 + max(infoMs, bubbleMs)
         * （有文字时气泡至少活到信息收完，没文字时就按气泡停留时间）。
         */
        private var shownAt = 0L

        private var lastToggleAt = 0L
        private var currentMessage: NotificationSnapshot? = null
        private var edgeSnapRun: Runnable? = null
        private val edgeSnapGap = Ui.dp(ctx, 28)
        private var tucked = false
        private var tuckAnim: ValueAnimator? = null
        private var imeSettle: Runnable? = null

        /**
         * 4729：键盘弹起时不再把气泡藏起来，而是交给 [commitGeometry] 把圆泡压到键盘上方；
         * 键盘收起后保持被推上去的位置，下一次新气泡仍按设置里的位置弹。
         */
        private fun refreshImeState() {
            val v = view ?: return
            val p = lp ?: return
            val ime = imeHeight(ctx, true)
            if (!v.draggingNow()) {
                // 旧版本「完全盖住」时会挂 NOT_TOUCHABLE，这里顺手清掉
                val flag = 0x10 // FLAG_NOT_TOUCHABLE
                if ((p.flags and flag) != 0) p.flags = p.flags and flag.inv()
                commitGeometry()
            }
            SLog.i("Bub: 键盘高度=" + ime + " top=" + top.roundToInt())
            v.invalidate()
        }

        fun onImeChangedPublic() {
            refreshImeState()
            imeSettle?.let { main.removeCallbacks(it) }
            val r = Runnable { imeSettle = null; refreshImeState() }
            imeSettle = r
            main.postDelayed(r, 400L)
        }

        fun show(snapshot: NotificationSnapshot): Boolean = runCatching {
        // 2975：灭屏/锁屏不弹气泡
        if (Cfg.sleepingNow()) return false
            currentMessage = snapshot
            armInfoClock()
            if (!compact) {
                if (SystemClock.uptimeMillis() - lastShowAt > 60_000L) ring.clear()
                lastShowAt = SystemClock.uptimeMillis()
                ring.add(Snap(snapshot))
                while (ring.size > 6) ring.removeAt(0)
                cur = ring.size - 1
            }

            runCatching { wm.removeView(sugView) }
            val v = BubView(ctx)
            v.owner = this
            v.pad = Ui.dp(ctx, 6)
            v.circle = Ui.dp(ctx, 46)
            v.setItem(avatarOf(snapshot), snapshot.txt)

            val scr = runCatching { BubPos.screen(ctx) }.getOrNull()
            if (scr != null) { screenW = scr[0]; screenH = scr[1]; v.screenHpx = scr[1] }

            val p = oldLp
            p.height = v.minH()

            var topX = p.x
            var topY = p.y
            if (scr != null) {
                val vg = p.gravity and Gravity.VERTICAL_GRAVITY_MASK
                val hg = p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK
                if (vg == Gravity.BOTTOM) topY = scr[1] - p.y - p.height
                if (hg == Gravity.RIGHT) topX = scr[0] - p.x - p.width
            }
            p.gravity = Gravity.TOP or Gravity.START
            p.flags = p.flags or 0x100 or 0x200      // IN_SCREEN + NO_LIMITS（后者拖动必需）

            // 建议气泡沿用 Aicy 自己的位置键（设置页“气泡位置”仍可调）；通知气泡用独立键。
            positionKey = if (compact) BubPos.key(ctx) else posKey(ctx)
            val suggestionUi = isSuggestionUi()
            val saved = if (suggestionUi) null else loadPos(ctx)
            p.x = saved?.get(0) ?: topX.coerceAtLeast(0)
            p.y = saved?.get(1) ?: topY.coerceAtLeast(0)
            if (saved == null && !suggestionUi) savePosAt(p.x, p.y, ctx)
            // 多气泡时错开，避免完全重叠
            if (index > 0 && !suggestionUi) {
                val dy = (v.minH() + Ui.dp(ctx, 10)) * index
                p.y = (p.y - dy).coerceAtLeast(0)
            }
            circleLeft = (p.x + v.pad).toFloat()
            top = p.y.toFloat()
            v.setClosedInstant()
            p.width = v.minW()
            lp = p
            view = v
            // 首次显示也走同一判据和窗口提交，避免中线附近首次/更新方向不同。
            commitGeometry(forceWide = hasText(), updateWindow = false)
            wm.addView(v, p)
            SLog.i(
                "Bub: 形态合并 kind=" + Sug.kind + " pkg=" + snapshot.pkg + " idx=" + index +
                    " dir=" + v.dir + " x=" + p.x + " y=" + p.y + " w=" + p.width +
                    " txt=" + (snapshot.txt ?: "")
            )

            runCatching { v.popFromCenter() }
            if (hasText()) expand(true)
            else { scheduleBubbleHide(); scheduleEdgeSnap() }
            true
        }.onFailure { SLog.e("Bub: Win.show 异常", it) }.getOrDefault(false)

        /** 前台是否就是「这条气泡对应的应用/会话」 */
        fun matchesFg(fg: String): Boolean {
            val message = ring.getOrNull(cur)?.message ?: return false
            val p = message.pkg ?: return false
            if (p != fg) return false

            // 聊天类应用：只要前台是**聊天页**就收。
            // 之前用 Sug.sameChatId()（依赖 startActivity 的 Intent 里带会话 id），
            // 应用内自己导航过去时判不出来 → 用户反馈「进了聊天页气泡还在」。
            val cls = runCatching { Sug.fgActivityClass() }.getOrNull()
            if (cls != null) {
                val lc = cls.lowercase()
                if (lc.contains("chatting") || lc.contains("chatactivity") || lc.contains("chatscreen")) {
                    SLog.i("Bub: 前台是聊天页 " + cls + " → 收气泡")
                    return true
                }
            }
            if (p == "com.tencent.mm" || p == "com.tencent.mobileqq") {
                val same = runCatching {
                    Sug.sameChatId(p, message.kChat, message.kUin)
                }.getOrDefault(false)
                if (!same) SLog.i("Bub: 前台=" + fg + " 类=" + cls + " 不是同一会话 → 暂不收")
                return same
            }
            return true
        }

        /**
         * **原地**更新已有气泡（不销毁/不新建窗口）：
         * 换内容 → 窗口宽度就地延长到新文本需要的大小 → 文字从圆泡逐渐显示出来 → 弹一下。
         * 位置（圆心）保持不动。
         */
        fun updateInPlace(newSugView: android.widget.TextView?, snapshot: NotificationSnapshot): Boolean = runCatching {
            val v = view ?: return false
            currentMessage = snapshot
            if (SystemClock.uptimeMillis() - lastShowAt > 60_000L) ring.clear()
            lastShowAt = SystemClock.uptimeMillis()
            ring.add(Snap(snapshot))
            while (ring.size > 6) ring.removeAt(0)
            cur = ring.size - 1

            // Sug 这次又新建了一个自己的气泡窗口，收掉它（不显示），我们只留自己这一个
            runCatching { if (newSugView != null) wm.removeView(newSugView) }

            cancelTimers()
            if (v.draggingNow()) {
                // 消息/历史照常接收；本次手势的方向、锚点、宽度和展示状态不被通知抢走。
                messagePending = true
                return@runCatching true
            }
            presentMessage(pop = true)
            true
        }.onFailure { SLog.e("Bub: 原地更新异常", it) }.getOrDefault(false)

        /**
         * 销毁窗口并注销，避免关闭后仍被当作可用气泡。
         *
         * [animate] = true 时先播一段"向圆心收缩 + 淡出"的关闭动效再摘窗口；
         * 重建/换内容这种内部替换（hideAll(animate=false)）走立即摘除，避免新旧两层重叠。
         */
        fun destroy(animate: Boolean = true) {
            cancelTimers()
            cancelEdgeSnap()
            tuckAnim?.cancel()
            tuckAnim = null
            imeSettle?.let { main.removeCallbacks(it) }
            imeSettle = null
            val v = view
            val w = lp
            v?.cancelTouchForConfiguration()
            view = null
            lp = null
            wins.remove(this)
            if (v == null || w == null) return
            if (animate && v.isAttachedToWindow) {
                // 关闭期间别再吃点击：窗口先置 NOT_TOUCHABLE，动效只是视觉
                runCatching {
                    w.flags = w.flags or 0x10 // FLAG_NOT_TOUCHABLE
                    wm.updateViewLayout(v, w)
                }
                runCatching {
                    v.animate().cancel()
                    v.animate()
                        .scaleX(0.55f).scaleY(0.55f).alpha(0f)
                        .setDuration(160L)
                        .withEndAction {
                            runCatching { wm.removeView(v) }
                        }
                        .start()
                }.onFailure {
                    runCatching { wm.removeView(v) }
                }
            } else {
                runCatching { wm.removeView(v) }
            }
        }

        // ---------- 动画 / 布局 ----------

        private fun expand(open: Boolean, seedVel: Float = Float.NaN) {
            val v = view ?: return
            if (v.draggingNow()) return
            cancelTimers()
            cancelEdgeSnap()
            if (open) untuck()
            // 先给窗口留出目标宽度，否则展开过程会被窗口裁掉
            if (open) resizeWindow(forceWide = true)
            v.animateOpen(
                open,
                seedVel,
                onFrame = { v.invalidate() },
                onEnd = {
                    if (!v.draggingNow()) {
                        if (open) {
                            // 链接列常驻到点击/超时；通知气泡按信息时长收起。
                            if (linkUrl != null) Bub.armLinkStackTimeout()
                            else { armInfoClock(); scheduleCollapse() }
                        } else {
                            // 收起动画结束再把窗口缩回圆泡宽；动画中缩会把文字硬裁掉。
                            commitGeometry()
                            scheduleBubbleHide()
                            scheduleEdgeSnap()
                        }
                    }
                }
            )
        }

        private fun collapseForDrag() {
            val v = view ?: return
            cancelTimers()
            cancelEdgeSnap()
            v.dropPreviewState()
            v.animateOpen(false, onFrame = { v.invalidate() }, onEnd = {})
        }

        /** 左右两侧都从圆泡最小窗口的外沿算空间，所有显示路径只用这一判据。 */
        private fun commitGeometry(forceWide: Boolean = false, updateWindow: Boolean = true) {
            val v = view ?: return
            val p = lp ?: return
            if (screenW <= 0 || screenH <= 0) {
                val scr = BubPos.screen(ctx)
                screenW = scr[0]
                screenH = scr[1]
            }
            // 只保留原有圆泡边界约束，窗口透明部分允许依 NO_LIMITS 越界。
            circleLeft = circleLeft.coerceIn(v.pad.toFloat(),
                (screenW - v.pad - v.circle).coerceAtLeast(v.pad).toFloat())
            top = top.coerceIn(0f, (screenH - v.minH()).coerceAtLeast(0).toFloat())
            val dragging = v.draggingNow()
            // 4729：键盘弹着时把圆泡压到键盘上方；只上移，键盘收起后不回落。
            if (!dragging) {
                val ime = imeHeight(ctx)
                if (ime > 0) {
                    val limit = (screenH - ime - v.minH() - imeLiftGap(ctx))
                        .coerceAtLeast(0).toFloat()
                    if (top > limit) top = limit
                }
            }
            val leftSpace = circleLeft - v.pad - Ui.dp(ctx, 4)
            val rightSpace = screenW - (circleLeft + v.circle + v.pad) - Ui.dp(ctx, 4)
            val dir = if (dragging) {
                if ((p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT) -1 else 1
            } else if (rightSpace >= leftSpace) 1 else -1
            if (!dragging) {
                v.limitText((if (dir > 0) rightSpace else leftSpace).toInt())
                val wide = forceWide || (infoOn() && v.openFrac() > 0.5f)
                // 窗口宽度只增不减：收起时缩宽那一帧圆泡的局部坐标会跳变（右侧会被拽到条那边），
                // 透明区域的点击交给 BubView 的触摸区限制（touchable region）处理。
                p.width = maxOf(p.width, v.minW() + if (wide) v.reserveExtra() else 0)
            }
            applyWindowX(p, v, dir)
            p.y = top.roundToInt()
            v.screenHpx = screenH
            if (updateWindow) wm.updateViewLayout(v, p)
            v.invalidate()
        }

        private fun applyPosition() = commitGeometry()

        /** p.x 的右锚值是距屏幕右缘的偏移；不得与窗口左缘混用。 */
        private fun applyWindowX(p: WindowManager.LayoutParams, v: BubView, dir: Int) {
            val left = circleLeft.roundToInt()
            if (dir > 0) {
                p.gravity = Gravity.TOP or Gravity.LEFT
                p.x = left - v.pad
            } else {
                p.gravity = Gravity.TOP or Gravity.RIGHT
                p.x = screenW - (left + v.circle + v.pad)
            }
        }

        private fun resizeWindow(forceWide: Boolean = false) = commitGeometry(forceWide)

        private fun infoOn(): Boolean = currentMessage?.pkg?.let { Cfg.sugInfoAppOn(it) } == true

        /** 通知与历史切换共用内容/几何提交；不保留会在以后突然改宽的延时任务。 */
        private fun presentMessage(pop: Boolean) {
            val v = view ?: return
            val message = currentMessage ?: return
            cancelTimers()
            cancelEdgeSnap()
            untuck()
            val oldExtra = v.curExtra()
            v.dropPreviewState()
            v.setItem(avatarOf(message), message.txt)
            val showText = hasText()
            if (showText) v.setShownInstant() else v.setClosedInstant()
            commitGeometry(forceWide = showText)
            v.animateExtra(oldExtra, v.curExtra(), 360L)
            if (pop) v.popFromCenter()
            armInfoClock()
            if (showText) scheduleCollapse() else { scheduleBubbleHide(); scheduleEdgeSnap() }
        }

        private fun showFix(reopen: Boolean) {
            val v = view ?: return
            val message = currentMessage ?: return
            cancelTimers()
            cancelEdgeSnap()
            v.dropPreviewState()
            v.setItem(avatarOf(message), message.txt)
            v.setClosedInstant()
            val showText = reopen && hasText()
            commitGeometry(forceWide = showText)
            armInfoClock()
            if (showText) expand(true)
            else { scheduleBubbleHide(); scheduleEdgeSnap() }
        }

        private fun finishDrag(reopen: Boolean) {
            val showText = reopen || messagePending
            messagePending = false
            showFix(showText)
            savePos()
            refreshImeState()
        }

        /** 只在实际布局可绘制时换算圆心；窗口原点要扣掉 View 自身的按压矩阵。 */
        fun syncGeometryPublic(): Boolean {
            val v = view ?: return true
            val p = lp ?: return true
            if (v.width <= 0 || v.height <= 0 || v.width != p.width) return false
            v.dir = if ((p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT) -1 else 1
            v.syncCenter(circleLeft.roundToInt() + v.circle / 2f)
            return true
        }

        fun configurationChangedPublic() {
            val v = view ?: return
            // 链接列按屏幕高度排布，旋转后直接收起，避免半列留在屏外。
            if (linkUrl != null) {
                Bub.hideSuggestions()
                return
            }
            val scr = BubPos.screen(ctx)
            val key = if (compact) BubPos.key(ctx) else posKey(ctx)
            if (scr[0] == screenW && scr[1] == screenH && key == positionKey) return
            val reopen = v.wantsOpen() || v.reopenAfterDrag() || messagePending
            v.cancelTouchForConfiguration()
            cancelTimers()
            cancelEdgeSnap()
            tuckAnim?.cancel()
            tuckAnim = null
            tucked = false
            v.tuckShift = 0f
            v.alpha = 1f
            screenW = scr[0]
            screenH = scr[1]
            positionKey = key
            if (compact) {
                BubPos.parse(BubPos.raw(ctx))?.let {
                    circleLeft = (it[0] + v.pad).toFloat()
                    top = it[1].toFloat()
                }
            } else {
                loadPos(ctx)?.let {
                    circleLeft = (it[0] + v.pad).toFloat()
                    top = it[1].toFloat()
                }
            }
            messagePending = false
            showFix(reopen)
            refreshImeState()
        }

        private fun scheduleCollapse() {
            cancelTimers()
            if (view?.draggingNow() != false) return
            // 从「信息阶段起点」算，而不是「从现在再等 infoMs」：
            // 这样信息收起与气泡消失是同一个刻度（两个滑杆设成一样时同时消失）
            val left = (shownAt + infoMs() - SystemClock.uptimeMillis()).coerceAtLeast(0L)
            val r = Runnable {
                if (view?.draggingNow() != false) return@Runnable
                SLog.i("Bub: 超时 → 收起信息")
                expand(false)
            }
            collapseRunnable = r
            main.postDelayed(r, left)
        }

        private fun scheduleBubbleHide() {
            cancelTimers()
            if (view?.draggingNow() != false) return
            if (!compact && persistOn()) { SLog.i("Bub: 常驻 → 不自动消失"); return }
            // 气泡总寿命：与「信息显示时间」同一时刻起算。
            // 有文字 → 至少活到信息收完那一刻（取两者较大值）；
            // 没文字 → 就按「气泡停留时间」。
            val total = if (hasText()) maxOf(infoMs(), bubbleMs()) else bubbleMs()
            val left = (shownAt + total - SystemClock.uptimeMillis()).coerceAtLeast(0L)
            val r = Runnable {
                if (view?.draggingNow() != false) return@Runnable
                SLog.i("Bub: 超时 → 气泡消失")
                destroy()
            }
            hideRunnable = r
            SLog.i("Bub: 气泡计时 total=" + total + " left=" + left + " 有文字=" + hasText())
            main.postDelayed(r, left)
        }

        /** 通知气泡头像：微信/QQ 叠应用小图标，分身再叠系统角标；建议类原样。 */
        private fun avatarOf(msg: NotificationSnapshot?): Bitmap? {
            val b = msg?.bmp ?: return null
            if (isSuggestionUi()) return b
            return Sug.notifAvatar(b, msg.pkg, msg.bubbleUser) ?: b
        }

        /** 有没有要显示的信息文字（建议圆泡没有；多链接行有） */
        private fun hasText(): Boolean {
            if (linkUrl != null) return true
            return !compact && infoOn() && !currentMessage?.txt.isNullOrEmpty()
        }

        /** 信息阶段开始：把计时起点对齐到「文字开始显示」这一刻 */
        private fun armInfoClock() {
            shownAt = SystemClock.uptimeMillis()
        }

        private fun cancelTimers() {
            hideRunnable?.let { main.removeCallbacks(it) }
            collapseRunnable?.let { main.removeCallbacks(it) }
            hideRunnable = null
            collapseRunnable = null
        }

        // ---------- 手势 ----------

        private fun onTap() {
            val url = linkUrl
            if (url != null) {
                SLog.i("Bub: 点击链接条 → " + url)
                Sug.openPicked(url, linkHint)
                Bub.hideSuggestions()
                return
            }
            SLog.i("Bub: 点击 → Sug.fire() pkg=" + Sug.pkg)
            if (compact) {
                // 建议气泡点完即消失；不去动通知历史。
                runCatching { Sug.fire() }
                destroy()
                return
            }
            annotateCur()
            runCatching { Sug.fire() }
            ring.clear(); cur = 0; lastShowAt = 0L
        }

        private fun toggleInfo(vxPx: Float = 0f) {
            val v = view ?: return
            val nowOpen = v.isOpen()
            SLog.i("Bub: toggleInfo open=" + nowOpen)
            view?.dropPreviewState()      // 清掉可能的预览残留（否则会互相打架）
            val nowMs = android.os.SystemClock.uptimeMillis()
            if (nowMs - lastToggleAt < 150L) return
            lastToggleAt = nowMs
            haptic()                                  // 手势反馈先给，别让横滑"像死了一样"
            if (!infoOn()) {
                // 信息气泡总开关关着 → 没有内容可展开，但也给一个轻微脉搏当反馈
                view?.popFromCenter()
                SLog.i("Bub: toggleInfo 跳过，信息气泡开关=off")
                return
            }
            // 手指速度 → open 弹簧初始速度（进度/秒）：滑得越快弹得越狠（handfeel §2）
            val w = if (v.textW > 1f) v.textW else 1f
            val seed = (kotlin.math.abs(vxPx) / w).coerceIn(0.4f, 7f) *
                (if (vxPx >= 0f) 1f else -1f)
            SLog.i("Bub: toggle 速度 vx=" + vxPx.toInt() + "px/s seed=" + String.format("%.2f", seed))
            expand(!nowOpen, seed)
        }

        private fun switchItem(next: Boolean) {
            if (ring.size <= 1 || view?.draggingNow() == true) return
            cur = if (next) (cur + 1) % ring.size else (cur - 1 + ring.size) % ring.size
            haptic()
            annotateCur()
            presentMessage(pop = false)
        }

        private fun annotateCur() {
            val s = ring.getOrNull(cur)?.message ?: return
            currentMessage = s
            Sug.applyNotificationSnapshot(s)
            Sug.kind = 2
        }

        private fun haptic() {
            runCatching {
                if (Cfg.vibMaster() && Cfg.vibOn()) {
                    Sug.vib(Cfg.vibLevel())
                    SLog.i("Bub: haptic lv=" + Cfg.vibLevel())
                }
            }
        }

        /** 收起成圆、停在屏幕边缘附近 → 3 秒后把窗口滑进边缘，只留 1/3 圆泡可见 */
        private fun scheduleEdgeSnap() {
            cancelEdgeSnap()
            // 建议气泡/链接列只存活片刻，不做贴边收缩（否则会在消失前先滑出屏幕）。
            if (compact || linkUrl != null) return
            val v = view ?: return
            if (v.draggingNow() || v.isOpen() || tucked) return
            val sw = if (screenW > 0) screenW else ctx.resources.displayMetrics.widthPixels
            val leftGap = circleLeft - v.pad
            val rightGap = sw - (circleLeft + v.circle + v.pad)
            if (minOf(leftGap, rightGap) > edgeSnapGap) return
            val r = Runnable {
                edgeSnapRun = null
                val vv = view ?: return@Runnable
                if (vv.draggingNow() || vv.isOpen()) return@Runnable
                val sw2 = if (screenW > 0) screenW else ctx.resources.displayMetrics.widthPixels
                val lg = circleLeft - vv.pad
                val rg = sw2 - (circleLeft + vv.circle + vv.pad)
                val left = lg <= edgeSnapGap && lg <= rg
                val right = !left && rg <= edgeSnapGap
                if (!left && !right) return@Runnable
                tucked = true
                SLog.i("Bub: 边缘停留 3s → 藏进屏幕 " + (if (left) "左" else "右"))
                animateTuck(left)
            }
            edgeSnapRun = r
            main.postDelayed(r, 3000L)
        }

        private fun cancelEdgeSnap() {
            edgeSnapRun?.let { main.removeCallbacks(it) }
            edgeSnapRun = null
        }

        /**
         * 从贴边状态恢复：窗口直接放回锚点、画布补偿清零（不做动画）。
         * 收起/展开、来新消息都会立刻提交几何，动画和这些提交会互相打架（先跳回再滑走）。
         */
        private fun untuck() {
            if (!tucked) return
            tucked = false
            tuckAnim?.cancel()
            tuckAnim = null
            val v = view ?: return
            val p = lp ?: return
            if (screenW <= 0) screenW = ctx.resources.displayMetrics.widthPixels
            val target = anchoredWindowLeft()
            p.x = if ((p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT)
                screenW - (target + p.width) else target
            v.tuckShift = 0f
            v.alpha = 1f
            runCatching { wm.updateViewLayout(v, p) }
            v.invalidate()
        }

        /** 未贴边时窗口左缘应在的位置（circleLeft 是权威锚点，窗口左缘 = 圆泡左缘 - pad） */
        private fun anchoredWindowLeft(): Int {
            val v = view ?: return 0
            return circleLeft.roundToInt() - v.pad
        }

        /**
         * 贴边藏起：窗口和画布**同步**移动同样的屏幕距离。
         *
         * 窗口内容画不出自己的边界外；BubView 又每帧把泡体钉在 `circleLeft` 的屏幕锚点上。
         * 只移动窗口 → 泡体被算到窗口外裁掉（以前就是「看着消失了、窗口还在吃点击」）。
         * 窗口移 dx + 画布补偿 dx → 局部坐标不变，泡体完整可见，屏幕位置跟窗口走到屏幕外，
         * 最终只剩 1/3 圆泡 + pad 留在屏幕内。位移按圆泡算，与窗口宽度无关。
         */
        private fun animateTuck(leftSide: Boolean) {
            val v = view ?: return
            val p = lp ?: return
            if (screenW <= 0) screenW = ctx.resources.displayMetrics.widthPixels
            tuckAnim?.cancel()
            val rightG = (p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT
            // 圆泡要往外走多少（屏幕坐标）：让 1/3 留在屏幕内
            val dxScreen = (if (leftSide) (-v.circle * 2f / 3f) - circleLeft
            else (screenW + v.circle * 2f / 3f) - (circleLeft + v.circle)).roundToInt()
            // RIGHT 重力的 p.x 是右缘偏移，窗口往右走时 p.x 要变小
            val dxP = if (rightG) -dxScreen else dxScreen
            val fromX = p.x
            val toX = fromX + dxP
            val fromShift = v.tuckShift
            val toShift = fromShift + dxScreen
            val fromAlpha = v.alpha
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = 240L
            a.interpolator = DecelerateInterpolator()
            a.addUpdateListener {
                val f = it.animatedValue as Float
                p.x = (fromX + dxP * f).roundToInt()
                v.tuckShift = fromShift + dxScreen * f
                v.alpha = fromAlpha + (0.55f - fromAlpha) * f
                runCatching { wm.updateViewLayout(v, p) }
                v.invalidate()
            }
            a.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    tuckAnim = null
                    p.x = toX
                    v.tuckShift = toShift
                    v.alpha = 0.55f
                    runCatching { wm.updateViewLayout(v, p) }
                    v.invalidate()
                }
            })
            tuckAnim = a
            a.start()
        }

        private fun savePos() {
            val v = view ?: return
            savePosAt((circleLeft - v.pad).roundToInt(), top.roundToInt(), ctx, positionKey)
            scheduleEdgeSnap()
        }

        private fun moveBy(dx: Float, dy: Float) {
            cancelEdgeSnap()
            view?.noteDrag(dx, dy)
            circleLeft += dx
            top += dy
            applyPosition()
        }

        // ---------- 自绘泡体 ----------

        class BubView(ctx: Context) : View(ctx) {

            var owner: Win? = null
            private fun infoOn(): Boolean = owner?.infoOnPublic() == true
            var pad = 0
            var circle = 0
            var dir = 1
            // 本帧局部圆心只由实际窗口位置换算；不使用尚未落布局的目标宽。
            private var layoutCx = Float.NaN
            private val matrixOrigin = FloatArray(2)
            private val preDraw = ViewTreeObserver.OnPreDrawListener {
                owner?.syncGeometryPublic() ?: true
            }

            /**
             * 只把泡体本身作为可触摸区。
             *
             * 窗口宽度保持"只增不减"（缩宽那一帧圆泡局部坐标会跳变，右侧像被拽一下）；
             * 收起后窗口里剩下的透明部分若跟着收点击，那块区域就点不动。
             * 这里把 touchable region 限制成「圆泡 + 当前露出的文字条」，透明部分直接透传。
             *
             * OnComputeInternalInsetsListener 是 @hide：编译期不能引用，运行时反射挂载。
             */
            private var insetsProxy: Any? = null
            private var insetsListenerCls: Class<*>? = null
            private var mSetTouchableInsets: java.lang.reflect.Method? = null
            private var fTouchableRegion: java.lang.reflect.Field? = null

            private fun installTouchRegion() {
                if (!manageTouchRegion) return
                runCatching {
                    val cls = Class.forName("android.view.ViewTreeObserver\$OnComputeInternalInsetsListener")
                    val infoCls = Class.forName("android.view.ViewTreeObserver\$InternalInsetsInfo")
                    // 这版 ROM 里 touchableInsets 不是公开字段，只有 setTouchableInsets(int)
                    mSetTouchableInsets = infoCls.getMethod("setTouchableInsets", Integer.TYPE)
                    fTouchableRegion = runCatching { infoCls.getField("touchableRegion") }
                        .getOrElse {
                            infoCls.getDeclaredField("touchableRegion").apply { isAccessible = true }
                        }
                    val proxy = java.lang.reflect.Proxy.newProxyInstance(
                        cls.classLoader, arrayOf<Class<*>>(cls)
                    ) { p, method, args ->
                        when (method.name) {
                            "onComputeInternalInsets" -> {
                                applyTouchRegion(args?.firstOrNull())
                                null
                            }
                            "equals" -> p === args?.firstOrNull()
                            "hashCode" -> System.identityHashCode(p)
                            "toString" -> "BubTouchInsets"
                            else -> null
                        }
                    }
                    ViewTreeObserver::class.java
                        .getMethod("addOnComputeInternalInsetsListener", cls)
                        .invoke(viewTreeObserver, proxy)
                    insetsProxy = proxy
                    insetsListenerCls = cls
                    SLog.i("Bub: 触摸区挂载成功")
                }.onFailure { SLog.e("Bub: 触摸区挂载失败", it) }
            }

            private fun removeTouchRegion() {
                val cls = insetsListenerCls ?: return
                val proxy = insetsProxy ?: return
                runCatching {
                    ViewTreeObserver::class.java
                        .getMethod("removeOnComputeInternalInsetsListener", cls)
                        .invoke(viewTreeObserver, proxy)
                }
                insetsProxy = null
            }

            /** TOUCHABLE_INSETS_REGION = 3；区域用窗口坐标，按当前形态算圆泡/条的范围。 */
            private var touchLogDone = false

            private fun applyTouchRegion(info: Any?) {
                if (info == null || circle <= 0 || height <= 0) return
                runCatching {
                    mSetTouchableInsets?.invoke(info, 3)
                    val region = fTouchableRegion?.get(info) as? android.graphics.Region
                        ?: throw IllegalStateException("touchableRegion 取不到")
                    val r = circle / 2f + pad * 0.5f
                    val cxv = circleCx() + tuckShift
                    val cy = height / 2f
                    val extra = drawExtra()
                    val l = if (dir > 0) cxv - r else cxv - r - extra
                    val rt = if (dir > 0) cxv + r + extra else cxv + r
                    region.set(
                        kotlin.math.floor(l).toInt(),
                        kotlin.math.floor(cy - r).toInt(),
                        kotlin.math.ceil(rt).toInt() + 1,
                        kotlin.math.ceil(cy + r).toInt() + 1
                    )
                    if (!touchLogDone) {
                        touchLogDone = true
                        SLog.i("Bub: 触摸区已下发 " + region.bounds.toShortString())
                    }
                }.onFailure {
                    if (!touchLogDone) {
                        touchLogDone = true
                        SLog.e("Bub: 触摸区下发失败", it)
                    }
                }
            }

            fun syncCenter(screenCx: Float) {
                getLocationOnScreen(locTmp)
                matrixOrigin[0] = 0f
                matrixOrigin[1] = 0f
                matrix.mapPoints(matrixOrigin)
                val windowX = locTmp[0] - matrixOrigin[0]
                layoutCx = screenCx - windowX
                updatePivot()
            }

            private var avatar: Bitmap? = null
            private var text: String? = null
            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val innerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val glazePaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val specPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val iconEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val txtPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
            private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val box = RectF()
            private val circleBounds = RectF()
            private val endBounds = RectF()
            private val glintBounds = RectF()
            private val fluidPath = Path()
            private val iconClip = Path()
            private val bubbleRegion = Region()
            private val regionClip = Region()
            private val sheenMatrix = Matrix()
            private val glowMatrix = Matrix()
            private val locTmp = IntArray(2)
            private var fillShader: LinearGradient? = null
            private var rimShader: LinearGradient? = null
            private var sheenShader: LinearGradient? = null
            private var glowShader: RadialGradient? = null
            private var glazeShader: LinearGradient? = null
            private var specShader: LinearGradient? = null
            private var frostShader: BitmapShader? = null
            private var innerShadowShader: LinearGradient? = null
            private var filterSrc: Bitmap? = null
            private var iconFilter: ColorMatrixColorFilter? = null
            /** 当前玻璃配色签名（自定义色 + 图标色）：变化时重建渐变 */
            private var shaderColorSig = -1
            /** 当前玻璃底色（不透明 RGB），供文字自动配色与图标边缘羽化取色 */
            private var glassBaseRgb = 0xFFDEE1
            private var glassShadowRgb = 0xB0535D
            private var glowTint = -1
            private var shaderCy = -1f
            private var tint = 0
            /** 真实屏幕高度（由 Win 建窗时给进来）：键盘裁切不能只看 displayMetrics */
            var screenHpx = 0
            private var lastSlot = 1
            private var cacheMsg1: String? = null
            private var cacheAvail1 = 0
            private var cacheCol1 = 0
            private var cacheLayout1: StaticLayout? = null
            private var cacheMsg2: String? = null
            private var cacheAvail2 = 0
            private var cacheCol2 = 0
            private var cacheLayout2: StaticLayout? = null

            private var open = 0f
            private var textAlpha = 0f
            private var iconP = 0f
            private var iconV = 0f
            private var landP = 0f
            private var landV = 0f
            private var dragVX = 0f
            private var dragVY = 0f
            /**
             * 贴边藏起时画布的额外横移量，数值等于窗口移动的 dx。
             *
             * 为什么要它：BubView 每帧用 syncCenter 把泡体钉在 `circleLeft` 对应的屏幕锚点上，
             * 只移动窗口时泡体会被算到窗口边界外裁掉。窗口移 dx、画布再偏 dx，
             * 局部坐标恰好不变（不会被裁），屏幕位置跟着窗口走。
             */
            var tuckShift = 0f

            /**
             * 作为「单窗口多泡」的子视图时：
             * - [manageTouchRegion] = false：不给自己装 insets 触摸区（宿主窗口只由一扇窗口负责）；
             * - [tapOnly] 非空：只认单击（不拖、不展开、不双击），抬手时执行回调。
             */
            var manageTouchRegion = true
            var tapOnly: (() -> Unit)? = null
            private var tapX = 0f
            private var tapY = 0f
            private var tapMoved = false

            private var downX = 0f
            private var downY = 0f
            private var downT = 0L
            private var moved = false
            private var dragging = false
            private var lastRawX = 0f
            private var lastRawY = 0f
            private var curRawX = 0f
            private var curRawY = 0f
            private var arm: Runnable? = null
            private var wasOpenBeforeDrag = false
            private var ignore = false

            /** 双击关闭：单击 = 打开小窗，但要等 DOUBLE_TAP_MS 确认没有第二下才执行 */
            private var lastTapAt = 0L
            private var tapRunnable: Runnable? = null
            private var secondTap = false

            // 上下滑「跟手预览」：0 = 只看当前条，1 = 下一条完全显示
            private var prevP = 0f
            private var prevNext = false
            private var prevText: String? = null
            private var prevBmp: Bitmap? = null
            private val thMoved = Ui.dp(ctx, 18)
            private val thCancel = Ui.dp(ctx, 30)
            private val thSwipe = Ui.dp(ctx, 16)

            /** 展开后泡体半径略小于收起时的圆：圆被拉长时上下收一点，像液体被拉伸。 */
            private val barInset = Ui.dp(ctx, 2).toFloat()
            /** 收起时图标嵌在玻璃里，四周留一圈玻璃壁。 */
            private val iconCollapsed = Ui.dp(ctx, 36).toFloat()
            /** 展开后图标缩进玻璃条里（玻璃内圈直径 42dp，上下各留 6dp）。 */
            private val iconSmall = Ui.dp(ctx, 30).toFloat()
            private val iconGap = Ui.dp(ctx, 6).toFloat()
            private val textPadEnd = Ui.dp(ctx, 6).toFloat()
            var textW = 0f
                private set

            init {
                txtPaint.color = 0xFF000000.toInt()
                txtPaint.textSize = Ui.dp(ctx, 15).toFloat()
                bmpPaint.isFilterBitmap = true
                iconEdgePaint.isFilterBitmap = true
                rimPaint.style = Paint.Style.STROKE
                rimPaint.strokeWidth = Ui.dp(ctx, 1).toFloat().coerceAtLeast(1f)
                innerShadowPaint.style = Paint.Style.STROKE
                innerShadowPaint.strokeWidth = Ui.dp(ctx, 3).toFloat()
                glintPaint.style = Paint.Style.STROKE
                glintPaint.strokeWidth = (Ui.dp(ctx, 1) * 1.2f).coerceAtLeast(1f)
                glintPaint.color = 0x8AFFFFFF.toInt()
            }

            fun setItem(bmp: Bitmap?, msg: String?) {
                avatar = bmp
                text = msg
                tint = runCatching {
                    val src = bmp ?: return@runCatching 0
                    val w = src.width
                    val h = src.height
                    if (w <= 0 || h <= 0) return@runCatching 0
                    var r = 0
                    var g = 0
                    var b = 0
                    var n = 0
                    val xs = intArrayOf(w / 2, w / 4, w * 3 / 4, w / 2)
                    val ys = intArrayOf(h / 2, h / 4, h / 4, h * 3 / 4)
                    for (i in 0 until 4) {
                        val c = src.getPixel(xs[i].coerceIn(0, w - 1), ys[i].coerceIn(0, h - 1))
                        if (((c ushr 24) and 0xFF) < 24) continue
                        r += (c ushr 16) and 0xFF
                        g += (c ushr 8) and 0xFF
                        b += c and 0xFF
                        n++
                    }
                    if (n == 0) 0 else (0xFF shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
                }.getOrDefault(0)
                shaderCy = -1f
                runCatching {
                    txtPaint.textSize = Ui.dp(context, if ((msg?.length ?: 0) > 7) 14 else 15).toFloat()
                }
                textW = fullTextWidth()
                invalidate()
            }

            private fun fullTextWidth(): Float = text?.takeIf { it.isNotEmpty() }?.let {
                minOf(txtPaint.measureText(it) + Ui.dp(context, 6), Ui.dp(context, 220).toFloat())
            } ?: 0f

            fun limitText(maxPx: Int) {
                textW = minOf(fullTextWidth(), (maxPx - Ui.dp(context, 8)).coerceAtLeast(0).toFloat())
            }

            fun minW(): Int = circle + pad * 2
            fun minH(): Int = circle + pad * 2
            fun isOpen(): Boolean = open > 0.5f
            fun openFrac(): Float = open
            fun draggingNow(): Boolean = dragging
            fun wantsOpen(): Boolean = if (oTarget >= 0f) oTarget > 0.5f else isOpen()
            fun reopenAfterDrag(): Boolean = dragging && wasOpenBeforeDrag

            fun cancelTouchForConfiguration() {
                dragging = false
                Bub.setDragHold(false)
                arm?.let { removeCallbacks(it) }
                arm = null
                tapRunnable?.let { removeCallbacks(it) }
                tapRunnable = null
                lastTapAt = 0L
                secondTap = false
                ignore = true
                animate().cancel()
                scaleX = 1f
                scaleY = 1f
            }

            /** 0 = 圆，1 = 完全展开的玻璃条 */
            private fun eased(): Float {
                val p = open.coerceIn(0f, 1f)
                return p * p * (3f - 2f * p)
            }

            private fun barRadius(): Float = circle / 2f - barInset * eased()

            /** 图标尺寸：收起时留一圈玻璃，展开时缩进玻璃条里（跟着自己的弹簧走） */
            private fun iconSize(): Float {
                val p = iconP.coerceIn(-0.045f, 1.045f)
                return iconCollapsed + (iconSmall - iconCollapsed) * p
            }

            /** 完全展开时，右端圆心到图标圆心的距离 */
            private fun targetExtra(): Float {
                if (textW <= 0f) return 0f
                return iconSmall / 2f + iconGap + textW + textPadEnd - (circle / 2f - barInset)
            }

            /** 窗口为条形预留的额外宽度 */
            fun reserveExtra(): Int =
                if (textW <= 0f) 0 else (targetExtra() * 1.14f).toInt() + Ui.dp(context, 8)


            /** 长按拿起：轻轻一提 */
            fun liftForDrag() { landP = 0.045f; landV = 0f; invalidate() }
            /** 松手落地：先压扁再弹回 */
            fun land() { landP = -0.10f; landV = 2.6f; invalidate() }
            /** 拖动速度：让泡体沿用力方向被拉长 */
            fun noteDrag(dx: Float, dy: Float) {
                dragVX = dragVX * 0.55f + dx * 0.45f
                dragVY = dragVY * 0.55f + dy * 0.45f
            }

            /** 手指上下滑动时：按进度 p（0~1）把相邻那条消息「逐渐」淡入/滑入 */
            fun setPreview(p: Float, next: Boolean) {
                // ★ 4060：信息气泡关着时不允许竖滑展开预览（用户实测：合并气泡开了、
                //   信息气泡关了，上下滑仍会展开显示相邻消息文字）。
                if (!infoOn()) { clearPreview(); return }
                if (p <= 0.02f) { clearPreview(); return }
                if (prevText == null || prevNext != next) {
                    prevNext = next
                    prevText = owner?.neighborTextPublic(next)
                    prevBmp = owner?.neighborBmpPublic(next)
                }
                if (prevText == null) { clearPreview(); return }
                // 收起状态（只有圆泡）时看不到文字，先展开，这样滑动过程中才能看到文字渐隐渐现
                if (open < 0.95f) {
                    wasCollapsed = true
                    owner?.expandForPreviewPublic()
                }
                prevP = p.coerceIn(0f, 1f)
                if ((dbgN++ % 8) == 0) {
                    SLog.i("Bub: 预览 p=" + String.format("%.2f", prevP) + " next=" + next +
                        " cur=" + (text ?: "-") + " 邻居=" + (prevText ?: "-") + " open=" + open)
                }
                invalidate()
            }

            private var wasCollapsed = false
            private var dbgN = 0
            // 手势速度（px/s，指数平滑），用于把"滑得快"喂给弹簧当初始速度
            private var velX = 0f
            private var lastVX = 0f
            private var lastVT = 0L

            /** 预览被打断（没切）时恢复原状 */
            fun restoreIfCollapsed() {
                if (!wasCollapsed) return
                wasCollapsed = false
                owner?.collapseAfterPreviewPublic()
            }

            /** 横滑展开/收起前调用：清掉竖滑预览状态，两边别打架 */
            fun dropPreviewState() {
                clearPreview()
                wasCollapsed = false
            }

            fun clearPreview() {
                if (prevP == 0f && prevText == null) return
                prevP = 0f
                prevText = null
                prevBmp = null
                invalidate()
            }

            /** 立即处于"已展开、文字全不透明"状态（原地更新时用，配合宽度动画） */
            fun setShownInstant() {
                takeOpen()
                open = 1f
                textAlpha = 1f
                iconP = 1f
                iconV = 0f
                invalidate()
            }

            // ===== 弹簧动画（motion-web / handfeel.md §1 欠阻尼弹簧 + §2 速度耦合 + §4 次级动作）=====
            private var sx = -1f          // 当前"文字露出宽度"（弹簧位移）
            private var sv = 0f           // 速度
            private var sxTarget = -1f
            private var pulseX = 1f       // 整体缩放（果冻）
            private var pulseV = 0f
            private var lastT = 0L
            private var springOn = false
            private var oTarget = -1f     // open 的弹簧目标
            private var ov = 0f
            private var oFrame: (() -> Unit)? = null
            private var oEnd: (() -> Unit)? = null

            /** 系统关了动画（无障碍/开发者选项）时直接到位，别做弹簧 */
            private var animOk = -1
            private fun animationsEnabled(): Boolean {
                if (animOk < 0) {
                    animOk = runCatching {
                        val f = android.provider.Settings.Global.getFloat(
                            context.contentResolver,
                            android.provider.Settings.Global.ANIMATOR_DURATION_SCALE
                        )
                        if (f <= 0.01f) 0 else 1
                    }.getOrDefault(1)
                }
                return animOk == 1
            }

            /** 来消息/切换时的"弹一下"：从圆心放大，欠阻尼回弹（替掉 Bar.jelly 的 5 关键帧 + alpha 闪） */
            fun popFromCenter() {
                alpha = 1f
                if (!animationsEnabled()) { pulseX = 1f; pulseV = 0f; return }
                pulseX = 0.62f
                pulseV = 3.6f
                springOn = true
                lastT = 0L
                invalidate()
            }

            /** 即时状态和新动画统一接管 open，旧目标/完成回调不得再复活。 */
            private fun takeOpen() {
                oTarget = -1f
                ov = 0f
                oFrame = null
                oEnd = null
                releaseSpring()
            }

            /** 把宽度交还给 open 动画，清掉独立宽度弹簧。 */
            fun releaseSpring() {
                sx = -1f
                sv = 0f
                sxTarget = -1f
            }

            fun springExtraTo(from: Float, to: Float) {
                alpha = 1f                       // 防止任何残留 alpha=0 导致"看不见"
                if (!animationsEnabled()) { sx = to; sv = 0f; sxTarget = to; invalidate(); return }
                sx = from; sv = (to - from) * 2.2f; sxTarget = to
                springOn = true
                lastT = android.os.SystemClock.uptimeMillis()
                invalidate()
            }

            /** 新消息"从中心点弹一下"：给一个负位移 + 向上初速度，欠阻尼回 1 */
            fun pulseJelly() {
                pulseX = 0.86f
                pulseV = 2.6f
                springOn = true
                lastT = android.os.SystemClock.uptimeMillis()
                invalidate()
            }

            private fun springActive(): Boolean =
                kotlin.math.abs(sv) > 0.6f || kotlin.math.abs(sxTarget - sx) > 0.6f ||
                kotlin.math.abs(pulseV) > 0.004f || kotlin.math.abs(1f - pulseX) > 0.004f ||
                oTarget >= 0f ||
                kotlin.math.abs(iconV) > 0.003f ||
                kotlin.math.abs(iconP - open.coerceIn(0f, 1f)) > 0.003f ||
                kotlin.math.abs(landV) > 0.002f || kotlin.math.abs(landP) > 0.002f ||
                kotlin.math.abs(dragVX) > 0.2f || kotlin.math.abs(dragVY) > 0.2f

            /** 每帧推进；dt 夹在 1/120~1/30，保证 30/60/120Hz 手感一致（handfeel §7.1） */
            private fun stepSprings(): Boolean {
                val now = android.os.SystemClock.uptimeMillis()
                var dt = if (lastT == 0L) 1f / 60f else (now - lastT) / 1000f
                lastT = now
                dt = dt.coerceIn(1f / 120f, 1f / 30f)
                if (sx < 0f) { sx = sxTarget; sv = 0f }
                // 宽度：stiffness 90 / 每帧阻尼 0.90（≈果冻感）
                sv += (sxTarget - sx) * 90f * dt
                sv *= Math.pow(0.90f.toDouble(), (dt * 60f).toDouble()).toFloat()
                sx += sv * dt
                // 缩放：临界阻尼附近（k=200 的尺寸生长，handfeel §7.4）
                pulseV += (1f - pulseX) * 200f * dt
                pulseV *= Math.pow(0.86f.toDouble(), (dt * 60f).toDouble()).toFloat()
                pulseX += pulseV * dt
                // open 弹簧：展开 0→1 / 收起 1→0（文字透明度跟着 open）
                if (oTarget >= 0f) {
                    ov += (oTarget - open) * 95f * dt
                    ov *= Math.pow(0.87f.toDouble(), (dt * 60f).toDouble()).toFloat()
                    open = (open + ov * dt).coerceIn(0f, 1.12f)
                    textAlpha = ((open - 0.30f) / 0.55f).coerceIn(0f, 1f)
                    oFrame?.invoke()
                    if (kotlin.math.abs(oTarget - open) < 0.004f && kotlin.math.abs(ov) < 0.03f) {
                        open = oTarget
                        ov = 0f
                        oTarget = -1f
                        textAlpha = if (open > 0.5f) 1f else 0f
                        val e = oEnd; oEnd = null; oFrame = null
                        e?.invoke()
                    }
                }
                // 图标弹簧：更软、稍慢半拍，末端轻微过冲
                val iconTarget = open.coerceIn(0f, 1f)
                iconV += (iconTarget - iconP) * 150f * dt
                iconV *= Math.pow(0.82f.toDouble(), (dt * 60f).toDouble()).toFloat()
                iconP += iconV * dt
                if (!iconP.isFinite() || iconP < -0.3f || iconP > 1.3f) { iconP = iconTarget; iconV = 0f }
                // 落地弹簧
                landV += (0f - landP) * 260f * dt
                landV *= Math.pow(0.80f.toDouble(), (dt * 60f).toDouble()).toFloat()
                landP += landV * dt
                if (!landP.isFinite() || landP < -0.25f || landP > 0.25f) { landP = 0f; landV = 0f }
                val dragDecay = Math.pow(0.78f.toDouble(), (dt * 60f).toDouble()).toFloat()
                dragVX *= dragDecay
                dragVY *= dragDecay
                // ★兜底：任何 NaN/离谱值都可能让整帧画不出来（"动效消失"的元凶之一）
                if (!sx.isFinite() || sx > 20000f || sx < -1f) { sx = sxTarget.coerceAtLeast(0f); sv = 0f }
                if (!sv.isFinite()) sv = 0f
                if (!pulseX.isFinite() || pulseX < 0.2f || pulseX > 3f) { pulseX = 1f; pulseV = 0f }
                return springActive()
            }

            /** 当前应有的展开长度（不含原地更新的宽度弹簧） */
            fun curExtra(): Float = drawExtra()

            /** 原地延长/缩短：只动画绘制宽度，窗口尺寸另外调（更省） */
            fun animateExtra(from: Float, to: Float, dur: Long) {
                springExtraTo(from, to)
            }

            fun setOpenFrac(f: Float) {
                takeOpen()
                open = f.coerceIn(0f, 1f)
                textAlpha = ((open - 0.35f) / 0.65f).coerceIn(0f, 1f)
                invalidate()
            }

            fun setClosedInstant() {
                takeOpen()
                open = 0f; textAlpha = 0f
                iconP = 0f; iconV = 0f
                invalidate()
            }

            /** 缩放枢轴钉在圆心（否则按下/放大时整个泡体朝窗口中心收一下） */
            fun updatePivot() {
                pivotX = circleCx()
                pivotY = height / 2f
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                viewTreeObserver.addOnPreDrawListener(preDraw)
                installTouchRegion()
            }

            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
                super.onConfigurationChanged(newConfig)
                owner?.configurationChangedPublic()
            }

            /** 气泡被销毁（或窗口被摘掉）：撤掉挂着的「单击打开」和长按拖动 */
            override fun onDetachedFromWindow() {
                viewTreeObserver.removeOnPreDrawListener(preDraw)
                removeTouchRegion()
                if (dragging) {
                    dragging = false
                    Bub.setDragHold(false)
                }
                tapRunnable?.let { removeCallbacks(it) }
                tapRunnable = null
                arm?.let { removeCallbacks(it) }
                arm = null
                lastTapAt = 0L
                secondTap = false
                springOn = false
                oTarget = -1f
                ov = 0f
                oFrame = null
                oEnd = null
                releaseSpring()
                animate().cancel()
                scaleX = 1f
                scaleY = 1f
                super.onDetachedFromWindow()
            }

            fun animateOpen(
                toOpen: Boolean,
                seedVel: Float = Float.NaN,
                onFrame: () -> Unit,
                onEnd: () -> Unit
            ) {
                takeOpen()
                alpha = 1f
                if (!animationsEnabled()) {
                    open = if (toOpen) 1f else 0f
                    textAlpha = if (toOpen) 1f else 0f
                    onFrame(); onEnd(); return
                }
                val from = open
                val to = if (toOpen) 1f else 0f
                if (from == to) { textAlpha = to; onFrame(); onEnd(); return }
                // 弹簧驱动 open（handfeel §1）：起手给初速度，落点轻微过冲
                oTarget = to
                // 默认冲量与宽度弹簧一致；横滑时改用**手指速度**（越快越弹）
                ov = if (seedVel.isNaN()) (to - from) * 3.0f
                     else if (toOpen) kotlin.math.abs(seedVel) * 1.25f
                     else -kotlin.math.abs(seedVel) * 1.25f
                oFrame = onFrame
                oEnd = onEnd
                springOn = true
                lastT = 0L
                invalidate()
            }

            override fun onDraw(c: Canvas) {
                // 气泡压在键盘上时，按键盘顶边裁掉——视觉上就是"被键盘盖住"
                // 拖动中不裁：手指还按着的时候不能让气泡突然消失
                val ime = if (dragging) 0 else imeHeight(context)
                if (ime > 0) {
                    getLocationOnScreen(locTmp)
                    val sh = if (screenHpx > 0) screenHpx else resources.displayMetrics.heightPixels
                    val imeTop = (sh - ime - locTmp[1]).toFloat()
                    if (imeTop <= 0f) return
                    if (imeTop < height) c.clipRect(0f, 0f, width.toFloat(), imeTop)
                }
                val active = stepSprings()
                val cy = height / 2f
                val cx = circleCx()
                val stretch = (ov * 0.008f).coerceIn(-0.025f, 0.025f)
                val dragSX = (dragVX * 0.004f).coerceIn(-0.045f, 0.045f)
                val dragSY = (dragVY * 0.004f).coerceIn(-0.045f, 0.045f)
                val landSX = 1f - landP * 0.55f
                val landSY = 1f + landP
                val baseSc = pulseX

                val save0 = c.save()
                c.scale(
                    baseSc * (1f + stretch + dragSX) * landSX,
                    baseSc * (1f - stretch + dragSY) * landSY,
                    cx, cy
                )
                if (tuckShift != 0f) c.translate(tuckShift, 0f)

                if (prevP > 0f && prevText != null) {
                    val p = prevP
                    drawBubbleBg(c)
                    drawAvatar(c, avatar, 1f - p)
                    drawAvatar(c, prevBmp, p)
                    drawGlassCover(c)
                    drawMsg(c, text, 1f - p)
                    drawMsg(c, prevText, p)
                } else {
                    drawBubbleBg(c)
                    drawAvatar(c, avatar, 1f)
                    drawGlassCover(c)
                    drawMsg(c, text, 1f)
                }
                c.restoreToCount(save0)

                if (active) postInvalidateOnAnimation()
            }

            /** 绘制、触摸、Canvas 缩放与 View pivot 使用同一帧的实际局部圆心。 */
            private fun circleCx(): Float = if (layoutCx.isFinite()) layoutCx
                else if (dir > 0) pad + circle / 2f else width - pad - circle / 2f

            /** 当前泡体长度：原地更新时走宽度弹簧，否则跟随展开进度 */
            private fun drawExtra(): Float {
                val target = targetExtra()
                if (target <= 0f) return 0f
                if (sx >= 0f && open > 0.99f) return sx.coerceAtLeast(0f)
                return target * open.coerceIn(0f, 1.12f)
            }

            private fun withAlpha(color: Int, alpha: Int): Int =
                (alpha.coerceIn(0, 255) shl 24) or (color and 0xFFFFFF)

            private fun blendColor(base: Int, over: Int, f: Float): Int {
                if (over == 0) return base
                val k = f.coerceIn(0f, 1f)
                val inv = 1f - k
                val r = (((base shr 16) and 0xFF) * inv + ((over shr 16) and 0xFF) * k).toInt().coerceIn(0, 255)
                val g = (((base shr 8) and 0xFF) * inv + ((over shr 8) and 0xFF) * k).toInt().coerceIn(0, 255)
                val b = ((base and 0xFF) * inv + (over and 0xFF) * k).toInt().coerceIn(0, 255)
                return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            }

            /** 相对亮度（0~1，简化 sRGB 亮度），用于深色底自动切白字 */
            private fun luminanceOf(rgb: Int): Float {
                val r = ((rgb shr 16) and 0xFF) / 255f
                val g = ((rgb shr 8) and 0xFF) / 255f
                val b = (rgb and 0xFF) / 255f
                return 0.299f * r + 0.587f * g + 0.114f * b
            }

            /** 当前气泡文字颜色：指定了自定义文字色就用它；auto 时默认粉保持黑字、自定义深色底切白字 */
            private fun bubbleTextColor(): Int {
                runCatching { Cfg.bubTextColorInt() }.getOrNull()?.let { return it }
                if (!runCatching { Cfg.bubColorOn() }.getOrDefault(false)) return 0xFF000000.toInt()
                return if (luminanceOf(glassBaseRgb) < 0.52f) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
            }

            /** 玻璃填充、边缘高光、扫光：尺寸或配色变化时重建 */
            private fun ensureShaders(cy: Float) {
                val custom = runCatching { Cfg.bubCustomColorInt() }.getOrNull()
                val sig = (cy.toBits() * 31) xor (custom ?: 0) xor (tint * 131)
                if (fillShader != null && shaderCy == cy && shaderColorSig == sig) return
                shaderCy = cy
                shaderColorSig = sig
                val half = circle / 2f
                val top: Int
                val bottom: Int
                if (custom != null) {
                    val rgb = custom and 0xFFFFFF
                    glassBaseRgb = rgb
                    val lum = luminanceOf(rgb)
                    // 深色底少提白保持饱和，浅色底微提亮出玻璃通透感
                    val mixWTop = if (lum < 0.45f) 0.14f else 0.20f
                    val mixWBot = if (lum < 0.45f) 0.02f else 0.05f
                    top = blendColor(rgb, 0xFFFFFF, mixWTop)
                    bottom = blendColor(rgb, 0xFFFFFF, mixWBot)
                    glassShadowRgb = blendColor(rgb, 0x000000, 0.28f) and 0xFFFFFF
                } else {
                    top = blendColor(0xFFFFDEE1.toInt(), tint, 0.03f)
                    bottom = blendColor(0xFFFFC3C9.toInt(), tint, 0.02f)
                    glassBaseRgb = top and 0xFFFFFF
                    glassShadowRgb = 0xB0535D
                }
                fillShader = LinearGradient(
                    0f, cy - half, 0f, cy + half,
                    intArrayOf(withAlpha(top, 0xEE), withAlpha(bottom, 0xE8)),
                    floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
                )
                rimShader = LinearGradient(
                    0f, cy - half, 0f, cy + half,
                    intArrayOf(0xB4FFFFFF.toInt(), 0x38FFFFFF, 0x10FFFFFF),
                    floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
                )
                val shadowColor = if (custom != null) {
                    withAlpha(glassShadowRgb, 0x38)
                } else {
                    0x2AB0535D
                }
                innerShadowShader = LinearGradient(
                    0f, cy - half, 0f, cy + half,
                    intArrayOf(0x00000000, 0x00000000, shadowColor),
                    floatArrayOf(0f, 0.58f, 1f), Shader.TileMode.CLAMP
                )
                bgPaint.shader = fillShader
                rimPaint.shader = rimShader
                innerShadowPaint.shader = innerShadowShader
                if (frostShader == null) {
                    val n = 48
                    val grain = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
                    val px = IntArray(n * n)
                    val rnd = java.util.Random(7L)
                    for (i in px.indices) {
                        val v = 0x58 + rnd.nextInt(0x58)
                        px[i] = (0x0E shl 24) or (v shl 16) or (v shl 8) or v
                    }
                    grain.setPixels(px, 0, n, 0, 0, n, n)
                    frostShader = BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                    frostPaint.shader = frostShader
                }
                if (sheenShader == null) {
                    val band = Ui.dp(context, 64).toFloat()
                    sheenShader = LinearGradient(
                        0f, 0f, band, 0f,
                        intArrayOf(0x00FFFFFF, 0x26FFFFFF, 0x00FFFFFF),
                        floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
                    )
                    sheenPaint.shader = sheenShader
                }
                if (glowShader == null || glowTint != tint) {
                    glowTint = tint
                    val color = 0xFFFF9AA6.toInt()
                    glowShader = RadialGradient(
                        0f, 0f, circle * 1.55f,
                        intArrayOf(withAlpha(color, 0x38), withAlpha(color, 0x00)),
                        floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
                    )
                    glowPaint.shader = glowShader
                }
                // 玻璃表层：上半部凸面釉光（盖住图标顶部，产生厚度感）
                if (glazeShader == null) {
                    glazeShader = LinearGradient(
                        0f, cy - half, 0f, cy + half,
                        intArrayOf(0x5CFFFFFF, 0x24FFFFFF, 0x00FFFFFF, 0x10FFFFFF),
                        floatArrayOf(0f, 0.28f, 0.52f, 1f), Shader.TileMode.CLAMP
                    )
                    glazePaint.shader = glazeShader
                }
                // 玻璃表层：斜向镜面反光带（固定在玻璃上，不随图标移动）
                if (specShader == null) {
                    val span = circle * 2.6f
                    specShader = LinearGradient(
                        0f, 0f, span, span * 0.62f,
                        intArrayOf(
                            0x00FFFFFF,
                            0x38FFFFFF,
                            0x52FFFFFF,
                            0x14FFFFFF,
                            0x00FFFFFF,
                            0x16FFFFFF,
                            0x00FFFFFF
                        ),
                        floatArrayOf(0f, 0.12f, 0.20f, 0.28f, 0.38f, 0.46f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    specPaint.shader = specShader
                }
            }

            /** 泡体轮廓：左端圆盖 + 右端圆盖 + 两条直边；extra=0 时两盖重合就是正圆 */
            private fun buildFluidPath(): Float {
                val r = barRadius()
                val cy = height / 2f
                val cx = circleCx()
                val extra = drawExtra()
                circleBounds.set(cx - r, cy - r, cx + r, cy + r)
                endBounds.set(cx + extra - r, cy - r, cx + extra + r, cy + r)
                fluidPath.reset()
                fluidPath.moveTo(cx, cy - r)
                fluidPath.lineTo(cx + extra, cy - r)
                fluidPath.arcTo(endBounds, -90f, 180f)
                fluidPath.lineTo(cx, cy + r)
                fluidPath.arcTo(circleBounds, 90f, 180f)
                fluidPath.close()
                return extra
            }

            /** 底层玻璃：底色渐变 + 霜面噪点 + 底部内阴影（图标下面的一层） */
            private fun drawBubbleBg(c: Canvas) {
                val cy = height / 2f
                val cx = circleCx()
                ensureShaders(cy)
                buildFluidPath()
                val save = c.save()
                if (dir < 0) c.scale(-1f, 1f, cx, cy)
                c.drawPath(fluidPath, bgPaint)
                c.drawPath(fluidPath, frostPaint)
                val innerSave = c.save()
                c.clipPath(fluidPath)
                c.drawPath(fluidPath, innerShadowPaint)
                c.restoreToCount(innerSave)
                c.restoreToCount(save)
            }

            /**
             * 上层玻璃盖：画在图标之上、文字之下，让图标真正被封在玻璃里面。
             * 图标透过这层看到凸面釉光、斜向镜面反光、展开扫光和外沿 rim/glint。
             */
            private fun drawGlassCover(c: Canvas) {
                val cy = height / 2f
                val cx = circleCx()
                val extra = drawExtra()
                val barR = barRadius()
                val save = c.save()
                if (dir < 0) c.scale(-1f, 1f, cx, cy)

                glowMatrix.setTranslate(cx, cy)
                glowShader?.setLocalMatrix(glowMatrix)
                c.drawPath(fluidPath, glowPaint)

                c.save()
                c.clipPath(fluidPath)
                c.drawPath(fluidPath, glazePaint)
                c.drawRect(circleBounds.left - barR, cy - barR * 2f, endBounds.right + barR, cy + barR * 2f, specPaint)
                if (extra > Ui.dp(context, 3)) {
                    val band = Ui.dp(context, 64).toFloat()
                    val left = cx - barR
                    val right = cx + extra + barR
                    val pos = 0.30f + 0.40f * eased()
                    val px = left + (right - left) * pos - band / 2f
                    sheenMatrix.setTranslate(px, 0f)
                    sheenShader?.setLocalMatrix(sheenMatrix)
                    c.drawPath(fluidPath, sheenPaint)
                }
                c.restore()
                c.restoreToCount(save)

                // rim 和左上高光属于玻璃外表面，不跟着 dir 镜像翻转，保持受光方向一致
                c.drawPath(fluidPath, rimPaint)
                glintBounds.set(circleBounds)
                val gi = Ui.dp(context, 2).toFloat()
                glintBounds.inset(gi, gi)
                c.drawArc(glintBounds, 202f, 62f, false, glintPaint)
            }

            /**
             * 玻璃里的图标：不做贴纸式不透明圆裁+白圈，而是
             * ① 饱和度降到 0.84 并略提亮、alpha 0.88，让底层粉玻璃微微透上来；
             * ② 外沿一圈粉雾羽化环，把图标边缘揉进玻璃底色；
             * ③ 尺寸略小于玻璃圆，由上层 drawGlassCover 再盖一层玻璃反光。
             */
            private fun drawAvatar(c: Canvas, bmp: Bitmap?, alphaMul: Float) {
                if (bmp == null || alphaMul <= 0.01f) return
                val s = iconSize()
                val cy = height / 2f
                val cx = circleCx()
                val pull = (kotlin.math.abs(iconV) * 0.022f).coerceIn(0f, 0.05f)
                val halfW = (s / 2f) * (1f + pull * 1.5f)
                val halfH = (s / 2f) * (1f - pull)
                val shift = (if (dir > 0) 1f else -1f) * pull * Ui.dp(context, 3)
                val icx = cx + shift
                box.set(icx - halfW, cy - halfH, icx + halfW, cy + halfH)

                if (filterSrc != bmp || iconFilter == null) {
                    filterSrc = bmp
                    val cm = ColorMatrix().apply { setSaturation(0.92f) }
                    // 极轻微提亮 (+2)，保留图标本色，只靠玻璃盖反光做包裹感
                    cm.postConcat(ColorMatrix(floatArrayOf(
                        1f, 0f, 0f, 0f, 2f,
                        0f, 1f, 0f, 0f, 2f,
                        0f, 0f, 1f, 0f, 2f,
                        0f, 0f, 0f, 1f, 0f
                    )))
                    iconFilter = ColorMatrixColorFilter(cm)
                }

                iconClip.reset()
                iconClip.addOval(box, Path.Direction.CW)
                val save = c.save()
                c.clipPath(iconClip)
                val iconAlpha = (alphaMul * 0.94f * 255f).toInt().coerceIn(0, 255)
                bmpPaint.alpha = iconAlpha
                bmpPaint.colorFilter = iconFilter
                runCatching { c.drawBitmap(bmp, null, box, bmpPaint) }
                bmpPaint.colorFilter = null
                bmpPaint.alpha = 255

                // 只柔化最外圈 14% 半径的切口（86% 以内完全不动，不吃头像内容）
                val customOn = runCatching { Cfg.bubColorOn() }.getOrDefault(false)
                val c0: Int
                val c1: Int
                val c2: Int
                if (customOn) {
                    val base = glassBaseRgb
                    c0 = 0x00000000 or base
                    c1 = (0x42 shl 24) or base
                    c2 = (0x7A shl 24) or base
                } else {
                    c0 = 0x00FFD8DD
                    c1 = 0x42F6CBD0
                    c2 = 0x7AF5C2C8
                }
                val fadeR = maxOf(halfW, halfH)
                iconEdgePaint.shader = RadialGradient(
                    icx, cy, fadeR,
                    intArrayOf(c0, c0, c1, c2),
                    floatArrayOf(0f, 0.86f, 0.95f, 1f), Shader.TileMode.CLAMP
                )
                iconEdgePaint.alpha = (alphaMul * 255).toInt().coerceIn(0, 255)
                c.drawCircle(icx, cy, fadeR, iconEdgePaint)
                iconEdgePaint.alpha = 255
                c.restoreToCount(save)
            }

            /** 圆心（view 坐标），给缩放动画当 pivot */
            fun centerX(): Float = circleCx()
            fun centerY(): Float = height / 2f

            /** 文字按最终宽度排版，随玻璃条从图标一侧向外揭示 */
            private fun drawMsg(c: Canvas, msg: String?, alphaMul: Float) {
                if (open <= 0.06f || msg.isNullOrEmpty() || alphaMul <= 0.01f) return
                val layoutW = textW.toInt()
                if (layoutW <= 0) return
                val extra = drawExtra()
                val cy = height / 2f
                val cx = circleCx()
                val s = iconSize()
                val textX: Float
                val clipLeft: Float
                val clipRight: Float
                if (dir > 0) {
                    textX = cx + s / 2f + iconGap
                    clipLeft = textX
                    clipRight = cx + extra + barRadius() - textPadEnd
                } else {
                    textX = cx - extra - barRadius() + textPadEnd
                    clipLeft = textX
                    clipRight = cx - s / 2f - iconGap
                }
                if (clipRight - clipLeft < Ui.dp(context, 4)) return
                drawTextLayout(c, msg, textX, cy, layoutW, clipLeft, clipRight, alphaMul * textAlpha)
            }

            private fun drawTextLayout(
                c: Canvas, msg: String, x: Float, cy: Float, avail: Int,
                clipLeft: Float, clipRight: Float, alphaMul: Float
            ) {
                if (avail <= 0 || clipRight <= clipLeft) return
                val a0 = txtPaint.alpha
                val c0 = txtPaint.color
                val targetC = bubbleTextColor()
                if (targetC != c0) txtPaint.color = targetC
                if (alphaMul < 1f) txtPaint.alpha = (a0 * alphaMul).toInt().coerceIn(0, 255)
                val layout = layoutFor(msg, avail)
                val save = c.save()
                val halfH = layout.height / 2f + Ui.dp(context, 1)
                c.clipRect(clipLeft, cy - halfH, clipRight, cy + halfH)
                c.translate(x, cy - layout.height / 2f)
                layout.draw(c)
                c.restoreToCount(save)
                txtPaint.color = c0
                txtPaint.alpha = a0
            }

            /** 双槽布局缓存：命中必须**文字和宽度都一致**，否则会串（之前就是这里串了） */
            private fun layoutFor(msg: String, avail: Int): StaticLayout {
                val col = txtPaint.color
                cacheLayout1?.let { if (cacheMsg1 == msg && cacheAvail1 == avail && cacheCol1 == col) return it }
                cacheLayout2?.let { if (cacheMsg2 == msg && cacheAvail2 == avail && cacheCol2 == col) return it }
                val built = StaticLayout.Builder
                    .obtain(msg, 0, msg.length, txtPaint, avail)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setLineSpacing(0f, 1.05f)
                    .setIncludePad(false)
                    .build()
                if (lastSlot == 2) {
                    cacheMsg1 = msg; cacheAvail1 = avail; cacheCol1 = col; cacheLayout1 = built; lastSlot = 1
                } else {
                    cacheMsg2 = msg; cacheAvail2 = avail; cacheCol2 = col; cacheLayout2 = built; lastSlot = 2
                }
                return built
            }

            private fun hitVisible(x: Float, y: Float): Boolean {
                val cy = height / 2f
                val cx = circleCx()
                // 贴边时画布整体平移了 tuckShift，命中要反向补偿
                val tx = x - tuckShift
                val dx = tx - cx
                val dy = y - cy
                val touchR = circle / 2f + pad * 0.5f
                if (dx * dx + dy * dy <= touchR * touchR) return true
                buildFluidPath()
                val barR = barRadius()
                val extra = drawExtra()
                regionClip.set(
                    kotlin.math.floor(cx - barR).toInt(),
                    kotlin.math.floor(cy - barR).toInt(),
                    kotlin.math.ceil(cx + extra + barR).toInt(),
                    kotlin.math.ceil(cy + barR).toInt()
                )
                bubbleRegion.setPath(fluidPath, regionClip)
                val pathX = if (dir > 0) tx else 2f * cx - tx
                return bubbleRegion.contains(pathX.toInt(), y.toInt())
            }

            override fun onTouchEvent(e: MotionEvent): Boolean {
                val tapCb = tapOnly
                if (tapCb != null) {
                    // 单窗口多泡里的子视图：只认单击，不做拖动/双击/展开
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            tapX = e.rawX; tapY = e.rawY; tapMoved = false
                            return true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            if (!tapMoved) {
                                val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
                                if (kotlin.math.abs(e.rawX - tapX) > slop ||
                                    kotlin.math.abs(e.rawY - tapY) > slop
                                ) tapMoved = true
                            }
                            return true
                        }
                        MotionEvent.ACTION_UP -> {
                            if (!tapMoved) runCatching { tapCb() }
                            return true
                        }
                        MotionEvent.ACTION_CANCEL -> return true
                    }
                    return true
                }
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        if (!hitVisible(e.x, e.y)) { ignore = true; return true }
                        Bub.keepAlive()
                        owner?.cancelEdgeSnapPublic()
                        owner?.untuckPublic()
                        ignore = false
                        downX = e.rawX; downY = e.rawY
                        curRawX = e.rawX; curRawY = e.rawY
                        velX = 0f; lastVX = e.rawX; lastVT = SystemClock.uptimeMillis()
                        downT = SystemClock.uptimeMillis()
                        moved = false; dragging = false
                        lastRawX = e.rawX; lastRawY = e.rawY
                        // 双击判定：这一下和上一拍的间隔够近 → 这是第二下，
                        // 立刻撤掉「单击打开」，抬手时直接关气泡
                        // ★ 3081：开关关掉时**完全不认双击** → 单击不用等 200ms
                        // 建议气泡/链接列不认双击关闭，保持旧的“单击执行/下滑关闭”。
                        secondTap = owner?.isSuggestionUi() != true && Cfg.bubDblClose() &&
                            (lastTapAt != 0L) && (downT - lastTapAt <= DOUBLE_TAP_MS)
                        if (secondTap) {
                            tapRunnable?.let { removeCallbacks(it) }
                            tapRunnable = null
                            lastTapAt = 0L
                            SLog.i("Bub: 第二下 → 准备关闭气泡")
                        }
                        runCatching { Bar.press(this, true) }
                        // 建议气泡/链接列不支持长按拖动：只保留单击/下滑。
                        if (owner?.isSuggestionUi() == true) {
                            arm?.let { removeCallbacks(it) }
                            arm = null
                            return true
                        }
                        val r = Runnable {
                            if (!dragging) {
                                // 长按要拖动了：撤掉可能挂着的「单击打开」
                                tapRunnable?.let { removeCallbacks(it) }
                                tapRunnable = null
                                lastTapAt = 0L
                                dragging = true
                                Bub.setDragHold(true)
                                lastRawX = curRawX; lastRawY = curRawY
                                wasOpenBeforeDrag = wantsOpen()
                                owner?.cancelTimersPublic()
                                owner?.hapticPublic()
                                // 只收绘制的泡体，不缩窗口、不翻方向；新通知等松手统一提交。
                                owner?.collapseForDragPublic()
                                liftForDrag()
                                SLog.i("Bub: 进入可拖动（长按 500ms）open=" + wasOpenBeforeDrag)
                            }
                        }
                        arm = r
                        postDelayed(r, 500)
                        return true
                    }

                    MotionEvent.ACTION_MOVE -> {
                        if (ignore) return true
                        run {
                            val nowV = SystemClock.uptimeMillis()
                            if (lastVT != 0L && nowV > lastVT) {
                                val inst = (e.rawX - lastVX) / (nowV - lastVT) * 1000f
                                velX = velX * 0.55f + inst * 0.45f
                            }
                            lastVX = e.rawX; lastVT = nowV
                        }
                        curRawX = e.rawX; curRawY = e.rawY
                        val dx0 = e.rawX - downX
                        val dy0 = e.rawY - downY
                        if (!moved && (kotlin.math.abs(dx0) > thMoved ||
                                kotlin.math.abs(dy0) > thMoved)) moved = true
                        if (!dragging) {
                            if (kotlin.math.abs(dx0) > thCancel ||
                                kotlin.math.abs(dy0) > thCancel) {
                                arm?.let { removeCallbacks(it) }
                                arm = null
                            }
                            // 竖向滑动 → 相邻消息跟手渐显；会关闭气泡的方向不预览
                            val adx = kotlin.math.abs(dx0)
                            val ady = kotlin.math.abs(dy0)
                            val closingDir = when (Cfg.bubSwipeMode()) {
                                1 -> dy0 > 0
                                2 -> dy0 < 0
                                3 -> true
                                else -> false
                            }
                            if (!closingDir && ady > thSwipe && ady >= adx &&
                                (owner?.ringSizePublic() ?: 0) > 1
                            ) {
                                val commitPx = Ui.dp(context, 48).toFloat()
                                setPreview(ady / commitPx, dy0 < 0)
                            } else if (prevP > 0f && ady <= thSwipe) {
                                clearPreview()
                                owner?.restoreIfCollapsedPublic()
                            }
                        }
                        if (dragging) {
                            val ddx = e.rawX - lastRawX
                            val ddy = e.rawY - lastRawY
                            lastRawX = e.rawX; lastRawY = e.rawY
                            if (ddx != 0f || ddy != 0f) owner?.moveByPublic(ddx, ddy)
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        arm?.let { removeCallbacks(it) }
                        arm = null
                        if (ignore) { ignore = false; return true }
                        runCatching { Bar.press(this, false) }
                        if (dragging) {
                            // UP 也可能带最后一段位移；CANCEL 不把取消坐标算成一次拖动。
                            if (e.actionMasked == MotionEvent.ACTION_UP) {
                                owner?.moveByPublic(e.rawX - lastRawX, e.rawY - lastRawY)
                            }
                            dragging = false
                            Bub.setDragHold(false)
                            owner?.cancelTimersPublic()
                            land()
                            owner?.finishDragPublic(wasOpenBeforeDrag)
                            return true
                        }
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        val adx = kotlin.math.abs(dx)
                        val ady = kotlin.math.abs(dy)
                        SLog.i("Bub: touch up dx=" + adx.toInt() + " dy=" + dy.toInt() + " moved=" + moved)
                        clearPreview()
                        if (owner?.isSuggestionUi() == true && ady > thSwipe && ady >= adx) {
                            // 建议气泡没有信息可收起：竖向滑动一律关闭（链接列整列关闭）。
                            owner?.hapticPublic()
                            Bub.hideSuggestions()
                            return true
                        }
                        when {
                            // 1=下滑关闭 2=上滑关闭 3=上下滑都关 0=切换相邻消息
                            ady > thSwipe && ady >= adx -> {
                                val close = when (Cfg.bubSwipeMode()) {
                                    1 -> dy > 0
                                    2 -> dy < 0
                                    3 -> true
                                    else -> false
                                }
                                if (close) {
                                    SLog.i("Bub: 竖向滑动(" + (if (dy > 0) "下" else "上") + ") → 关闭气泡（模式=" + Cfg.bubSwipeMode() + "）")
                                    owner?.hapticPublic()
                                    owner?.destroyPublic()
                                } else {
                                    owner?.switchItemPublic(dy < 0)
                                }
                            }
                            adx > thSwipe && adx > ady -> if (owner?.isSuggestionUi() != true) owner?.toggleInfoPublic(velX)
                            !moved && SystemClock.uptimeMillis() - downT < 600 -> {
                                if (secondTap) {
                                    // 双击 → 关闭气泡
                                    secondTap = false
                                    lastTapAt = 0L
                                    SLog.i("Bub: 双击 → 关闭气泡")
                                    owner?.hapticPublic()
                                    owner?.destroyPublic()
                                } else if (!Cfg.bubDblClose() || owner?.isSuggestionUi() == true) {
                                    // ★ 3081：关了「双击关闭」→ 单击**立刻**打开，不等那 200ms
                                    // 建议气泡没有双击语义，同样立刻执行。
                                    SLog.i("Bub: 单击 → 立刻打开（双击关闭已关/建议气泡）")
                                    owner?.onTapPublic()
                                } else {
                                    // 单击 → 延时确认没有第二下，再打开小窗
                                    lastTapAt = SystemClock.uptimeMillis()
                                    val tr = Runnable {
                                        tapRunnable = null
                                        lastTapAt = 0L
                                        owner?.onTapPublic()
                                    }
                                    tapRunnable = tr
                                    postDelayed(tr, DOUBLE_TAP_MS)
                                }
                            }
                        }
                        // 只有"既不是竖滑切换、也不是横滑展开"的动作才恢复预览状态，
                        // 否则会把刚刚启动的展开/收起动画立刻掐掉（横滑"偶尔没动效"就是这个）
                        val verticalGesture = ady > thSwipe && ady >= adx
                        val horizontalGesture = adx > thSwipe && adx > ady
                        secondTap = false    // 兜底：任何一条路径走完都别把「第二下」留到下次
                        if (!verticalGesture && !horizontalGesture) owner?.restoreIfCollapsedPublic()
                        return true
                    }
                }
                return true
            }
        }

        // ----- 供 BubView 回调（Kotlin private 内部类互访的公开桥） -----
        fun cancelTimersPublic() = cancelTimers()
        fun cancelEdgeSnapPublic() = cancelEdgeSnap()
        fun untuckPublic() = untuck()
        fun hapticPublic() = haptic()
        fun infoOnPublic() = infoOn()
        fun collapseForDragPublic() = collapseForDrag()
        fun moveByPublic(dx: Float, dy: Float) = moveBy(dx, dy)
        fun finishDragPublic(reopen: Boolean) = finishDrag(reopen)
        fun toggleInfoPublic(vx: Float) = toggleInfo(vx)
        fun switchItemPublic(next: Boolean) = switchItem(next)
        fun onTapPublic() = onTap()
        fun destroyPublic() = destroy()
        fun ringSizePublic(): Int = ring.size


        /** 上下滑预览时：把气泡展开（不带动画），好让文字参与渐隐渐现 */
        fun restoreIfCollapsedPublic() {
            view?.restoreIfCollapsed()
            // 预览过程中 cancelTimers() 过，这里补回收起定时器，否则会一直展开不收回
            armInfoClock()
            if (infoOn()) scheduleCollapse() else scheduleBubbleHide()
        }

        fun expandForPreviewPublic() {
            // ★ 4060：信息气泡关着时不展开（预览路径原先绕过了这个开关）
            if (!infoOn()) return
            val v = view ?: return
            cancelTimers()
            v.setShownInstant()
            resizeWindow(forceWide = true)
        }

        /** 预览没切成时：回到收起态 */
        fun collapseAfterPreviewPublic() {
            val v = view ?: return
            armInfoClock()
            if (!infoOn()) { expand(false); return }
            expand(false)
        }

        /** 上下滑预览用：下一条/上一条的文本与头像 */
        fun neighborTextPublic(next: Boolean): String? {
            if (ring.size <= 1) return null
            val i = if (next) (cur + 1) % ring.size else (cur - 1 + ring.size) % ring.size
            return ring[i].message.txt
        }

        fun neighborBmpPublic(next: Boolean): Bitmap? {
            if (ring.size <= 1) return null
            val i = if (next) (cur + 1) % ring.size else (cur - 1 + ring.size) % ring.size
            return ring[i].message.bmp
        }
    }

    // ================= 配置界面 =================
    // 旧「消息提醒」页的 View 版本（ui()/sliderRow()）已随该页迁到 Compose 而删除；
    // 四个开关/滑杆现在由 Pages.kt 的 page 12 规格渲染，写入路径仍是 Cfg.save/saveStr。

}
