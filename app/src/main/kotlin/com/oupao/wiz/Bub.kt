package com.oupao.wiz

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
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
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator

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
    private val main = Handler(Looper.getMainLooper())
    /** 拖动中：暂缓一切"收起/销毁"请求，避免手指还按着气泡就整颗消失 */
    private var dragHold = false

    @JvmStatic
    fun setDragHold(b: Boolean) { dragHold = b }

    /** 最近消息环：**全局**的（通知气泡虽然每次替换窗口，但环要跨通知累积，上下滑才有得切） */
    private val ring = ArrayList<Snap>()
    private var cur = 0
    private var lastShowAt = 0L

    @JvmStatic
    fun mergedShown(): Boolean = wins.isNotEmpty()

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
        val exist = wins.lastOrNull()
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
            hideAll()
            runCatching { Sug.hideBanner() }
            val w = Win(ctx, wm, tv, oldLp, wins.size)
            if (!w.show(snapshot)) return@runCatching false
            wins.add(w)
            Sug.cancelTimer()
            true
        }.onFailure { SLog.e("Bub: attach 异常", it); hide() }.getOrDefault(false)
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

    private fun hideAll() {
        pendingHide = null
        for (w in wins.toList()) w.destroy()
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

    private fun savePosAt(x: Int, y: Int, ctx: Context) {
        runCatching {
            val val_ = x.toString() + "," + y.toString()
            val primary = SYS_CFG_DIR + "/" + posKey(ctx)
            Cfg.writeStr(primary, val_)
            // 读回校验：目录里若留着别的 uid 建的旧文件，system_server 覆盖不了且不抛异常 → 位置记不住
            if (Cfg.getStrFresh(posKey(ctx), "") != val_) {
                runCatching { java.io.File(primary).delete() }
                Cfg.writeStr(primary, val_)
                SLog.i("Bub: 位置写回不一致 -> 删除重写")
            }
            SLog.i("Bub: 位置已保存 " + posKey(ctx) + "=" + val_)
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

    /** 输入法显示/隐藏：让所有气泡刷新裁切与触摸状态（事件驱动，不轮询） */
    @JvmStatic
    fun onImeChanged() {
        main.post {
            for (w in wins.toList()) {
                runCatching { w.onImeChangedPublic() }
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
        private var circleLeft = 0
        private var screenW = 0
        private var screenH = 0

        private var hideRunnable: Runnable? = null
        private var collapseRunnable: Runnable? = null
        private var collapseStep: Runnable? = null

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

        private var gen = 0
        private var lastToggleAt = 0L
        private var resizeSeq = 0
        private var maxTextW = 0
        private var currentMessage: NotificationSnapshot? = null
        private var edgeSnapRun: Runnable? = null
        private val edgeSnapGap = Ui.dp(ctx, 28)
        private var tucked = false
        private var tuckAnim: ValueAnimator? = null
        private val imeLoc = IntArray(2)
        private var imeSettle: Runnable? = null

        /** 键盘显示/隐藏或落定后刷新：裁切由 onDraw 读 imeHeight 完成，这里只更新触摸标志 */
        private fun refreshImeState() {
            val v = view ?: return
            val p = lp ?: return
            val ime = imeHeight(ctx, true)
            var covered = false
            if (ime > 0 && !v.draggingNow()) {
                v.getLocationOnScreen(imeLoc)
                val sh = if (screenH > 0) screenH else ctx.resources.displayMetrics.heightPixels
                covered = imeLoc[1] >= sh - ime
            }
            SLog.i("Bub: 键盘高度=" + ime + " 完全盖住=" + covered)
            val flag = 0x10 // FLAG_NOT_TOUCHABLE
            val has = (p.flags and flag) != 0
            if (covered != has) {
                p.flags = if (covered) p.flags or flag else p.flags and flag.inv()
                runCatching { wm.updateViewLayout(v, p) }
                SLog.i("Bub: 键盘完全盖住=" + covered)
            }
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
            gen++
            armInfoClock()   // 没文字的分支也要有起点，否则 left 会算成负数
            if (SystemClock.uptimeMillis() - lastShowAt > 60_000L) ring.clear()
            lastShowAt = SystemClock.uptimeMillis()
            ring.add(Snap(snapshot))
            while (ring.size > 6) ring.removeAt(0)
            cur = ring.size - 1

            runCatching { wm.removeView(sugView) }
            val v = BubView(ctx)
            v.owner = this
            v.pad = Ui.dp(ctx, 6)
            v.circle = Ui.dp(ctx, 46)
            v.setItem(snapshot.bmp, snapshot.txt)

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

            val saved = loadPos(ctx)
            p.x = saved?.get(0) ?: topX.coerceAtLeast(0)
            p.y = saved?.get(1) ?: topY.coerceAtLeast(0)
            if (saved == null) savePosAt(p.x, p.y, ctx)
            // 多气泡时错开，避免完全重叠
            if (index > 0) {
                val dy = (v.minH() + Ui.dp(ctx, 10)) * index
                p.y = (p.y - dy).coerceAtLeast(0)
            }
            circleLeft = p.x + v.pad
            v.baseX = p.x

            val sw = if (screenW > 0) screenW else ctx.resources.displayMetrics.widthPixels
            val leftSpace = p.x - Ui.dp(ctx, 4)
            val rightSpace = sw - (p.x + v.circle) - Ui.dp(ctx, 4)
            v.dir = if (rightSpace >= leftSpace) 1 else -1
            v.limitText((if (v.dir > 0) rightSpace else leftSpace) - v.pad)
            maxTextW = v.textW.toInt()   // 4111：窗口宽度按这个一次定死

            v.setClosedInstant()
            // ★ 4111（参考 Free 的 BubbleSurfaceView）：窗口宽度**一次定死、永不再改**。
            // Free 的气泡窗口就是 viewSize×viewSize 固定尺寸，x/y 与宽度完全解耦 → 天生无抽搐。
            // 我们把「圆泡 + 最大可用文字宽」一次给足，之后 expand/收起只动画绘制宽度，
            // 不再 updateViewLayout 改宽 —— x 从 addView 起就永远不变。
            // 窗外透明部分不挡点击：hitVisible 只认可见泡体，范围外 ignore=true 直接放行。
            p.width = v.minW() + (if (Sug.infoOn()) maxTextW else 0)
            v.winW = p.width
            // 4107：窗口定位唯一入口（gravity 锚定，x 不随宽度变 → 不抽搐）
            applyWindowX(p, v)

            wm.addView(v, p)
            lp = p
            view = v
            SLog.i(
                "Bub: 形态合并 kind=" + Sug.kind + " pkg=" + snapshot.pkg + " idx=" + index +
                    " dir=" + v.dir + " x=" + p.x + " y=" + p.y + " w=" + p.width +
                    " txt=" + (snapshot.txt ?: "")
            )

            runCatching { v.popFromCenter() }
            if (Sug.infoOn() && !snapshot.txt.isNullOrEmpty()) expand(true)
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
            gen++
            if (SystemClock.uptimeMillis() - lastShowAt > 60_000L) ring.clear()
            lastShowAt = SystemClock.uptimeMillis()
            ring.add(Snap(snapshot))
            while (ring.size > 6) ring.removeAt(0)
            cur = ring.size - 1

            // Sug 这次又新建了一个自己的气泡窗口，收掉它（不显示），我们只留自己这一个
            runCatching { if (newSugView != null) wm.removeView(newSugView) }

            val oldExtra = v.curExtra()          // ★必须在换内容之前取旧宽度
            v.setItem(snapshot.bmp, snapshot.txt)
            if (screenW <= 0) screenW = ctx.resources.displayMetrics.widthPixels
            val leftSpace = circleLeft - v.pad - Ui.dp(ctx, 4)
            val rightSpace = screenW - (circleLeft + v.circle) - Ui.dp(ctx, 4)
            v.dir = if (rightSpace >= leftSpace) 1 else -1
            v.limitText((if (v.dir > 0) rightSpace else leftSpace) - v.pad)

            val showTxt = Sug.infoOn() && !snapshot.txt.isNullOrEmpty()
            if (showTxt) v.setShownInstant() else v.setClosedInstant()
            val newExtra = v.curExtra()
            // 窗口先撑到两者较大值（窗口透明），再让**气泡本身**原地延长/缩短
            resizeWindow(forceWide = showTxt)
            v.animateExtra(oldExtra, newExtra, 360L)
            if (newExtra < oldExtra) {
                val seq = ++resizeSeq
                main.postDelayed({
                    if (seq == resizeSeq) resizeWindow()
                }, 400L)
            }
            runCatching { v.popFromCenter() }   // 来信息弹一下（弹簧，无 alpha 闪烁）
            SLog.i("Bub: 原地更新 txt=" + (snapshot.txt ?: "") + " oldW=" + oldExtra.toInt() + " newW=" + newExtra.toInt() + " winW=" + (lp?.width ?: -1))
            armInfoClock()   // 新消息：两个计时器一起从头算
            if (showTxt) scheduleCollapse() else scheduleBubbleHide()
            true
        }.onFailure { SLog.e("Bub: 原地更新异常", it) }.getOrDefault(false)

        /** 销毁窗口并注销，避免关闭后仍被当作可用气泡。 */
        fun destroy() {
            gen++
            cancelTimers()
            cancelEdgeSnap()
            tuckAnim?.cancel()
            tuckAnim = null
            imeSettle?.let { main.removeCallbacks(it) }
            imeSettle = null
            val v = view
            val w = lp
            view = null
            if (v != null && w != null) runCatching { wm.removeView(v) }
            lp = null
            wins.remove(this)
        }

        // ---------- 动画 / 布局 ----------

        private fun expand(open: Boolean, seedVel: Float = Float.NaN) {
            val v = view ?: return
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
                    resizeWindow()
                    applyPosition()
                    if (open) { armInfoClock(); scheduleCollapse() } else scheduleBubbleHide()
                    if (!open) scheduleEdgeSnap()
                }
            )
        }

        private fun collapseForDrag() {
            val v = view ?: return
            // 4117：必须走 animateOpen(false) 接管 oTarget 展开弹簧。
            // 原来用 setOpenFrac 逐步把 open 减到 0，但 releaseSpring 只清宽度弹簧、
            // 清不掉 oTarget —— stepSprings 每帧看到 oTarget>=0 又把 open 往 1 推，
            // 收起和展开互相打架 = 用户看到的"收回/展开反复横跳"。
            // animateOpen 内部会 cancel 旧动画并自己接管 oTarget，一条弹簧收到 0。
            v.animateOpen(
                false,
                onFrame = { v.invalidate() },
                onEnd = { collapseStep = null; cancelTimers() },
            )
        }

        /** 只移动，不改窗口尺寸（拖动专用） */
        private fun applyPosition() {
            val v = view ?: return
            val p = lp ?: return
            if (screenW > 0) {
                circleLeft = circleLeft.coerceIn(v.pad, (screenW - v.pad - v.circle).coerceAtLeast(v.pad))
                p.y = p.y.coerceIn(0, (screenH - p.height).coerceAtLeast(0))
            }
            // 4115：拖动中不翻 dir（换成 4116 用户口径：拖动时信息自动收起，
            // dir 锁定为收起后的方向 —— 窗口只剩圆泡宽，怎么拖都不会出屏，
            // 也避开了 4113 "拖动中途切 gravity 不同步" 的卡边问题）。
            // 方向与展开都推迟到松手 savePosPublic → showFixPublic 里一次性做。
            applyWindowX(p, v)
            v.baseX = circleLeft - v.pad
            runCatching { wm.updateViewLayout(v, p) }
        }

        /**
         * 4107：窗口定位**唯一入口**——gravity 锚定，x 不随宽度变：
         *  - 文字朝右（dir=1）：窗口从圆泡左缘向右伸展，TOP|START，x = 圆泡左缘；
         *  - 文字朝左（dir=-1）：窗口从圆泡右缘向左伸展，TOP|RIGHT，x = 屏宽 − 圆泡右缘。
         * 宽度增减时被锚定的那条边不动 → 永不抽搐；文字朝空侧伸展，不会超出屏幕。
         */
        private fun applyWindowX(p: WindowManager.LayoutParams, v: BubView) {
            if (v.dir > 0) {
                p.gravity = Gravity.TOP or Gravity.START
                p.x = circleLeft - v.pad
            } else {
                p.gravity = Gravity.TOP or Gravity.RIGHT
                val sw = if (screenW > 0) screenW else ctx.resources.displayMetrics.widthPixels
                p.x = sw - (circleLeft + v.circle + v.pad)
            }
        }

        /**
         * 展开时撑开窗口、收起时缩回圆泡大小。
         * 收起后如果不缩回，预留的长条宽度会变成一大片透明区域继续吃触摸，
         * 导致"有气泡时点其他地方失效"。
         * 窗口用 gravity 锚定在圆泡那一侧，改宽度不会移动圆泡。
         */
        private fun resizeWindow(forceWide: Boolean = false) {
            val v = view ?: return
            val p = lp ?: return
            val wide = forceWide || (Sug.infoOn() && v.openFrac() > 0.5f)
            val target = v.minW() + (if (wide) v.reserveExtra() else 0)
            if (target == p.width) { v.invalidate(); return }
            p.width = target
            v.winW = target
            applyWindowX(p, v)              // 锚定边不变，圆泡不动
            runCatching { wm.updateViewLayout(v, p) }
            v.invalidate()
        }

        private fun applySize(full: Boolean) {
            if (full) resizeWindow(forceWide = true)
            view?.invalidate()
        }

        private fun showFix() {
            val v = view ?: return
            if (screenW <= 0) screenW = ctx.resources.displayMetrics.widthPixels
            val leftSpace = circleLeft - v.pad - Ui.dp(ctx, 4)
            val rightSpace = screenW - (circleLeft + v.circle) - Ui.dp(ctx, 4)
            // 4116：松手后按新位置重算方向（拖动中 dir 被锁定为收起方向）
            v.dir = if (rightSpace >= leftSpace) 1 else -1
            v.limitText((if (v.dir > 0) rightSpace else leftSpace) - v.pad)
            v.setClosedInstant()
            runCatching { v.updatePivot() }
            // 换锚定边要立刻落一次窗口参数（可能需要换 gravity），再进展开动画
            lp?.let { p -> applyWindowX(p, v); runCatching { wm.updateViewLayout(v, p) } }
            val text = currentMessage?.txt
            applySize(Sug.infoOn() && !text.isNullOrEmpty())
            if (Sug.infoOn() && !text.isNullOrEmpty()) expand(true)
            else { armInfoClock(); scheduleBubbleHide() }
        }

        private fun scheduleCollapse() {
            cancelTimers()
            // 从「信息阶段起点」算，而不是「从现在再等 infoMs」：
            // 这样信息收起与气泡消失是同一个刻度（两个滑杆设成一样时同时消失）
            val left = (shownAt + infoMs() - SystemClock.uptimeMillis()).coerceAtLeast(0L)
            val r = Runnable { SLog.i("Bub: 超时 → 收起信息"); expand(false) }
            collapseRunnable = r
            main.postDelayed(r, left)
        }

        private fun scheduleBubbleHide() {
            cancelTimers()
            if (persistOn()) { SLog.i("Bub: 常驻 → 不自动消失"); return }
            // 气泡总寿命：与「信息显示时间」同一时刻起算。
            // 有文字 → 至少活到信息收完那一刻（取两者较大值）；
            // 没文字 → 就按「气泡停留时间」。
            val total = if (hasText()) maxOf(infoMs(), bubbleMs()) else bubbleMs()
            val left = (shownAt + total - SystemClock.uptimeMillis()).coerceAtLeast(0L)
            val r = Runnable {
                SLog.i("Bub: 超时 → 气泡消失")
                destroy()
            }
            hideRunnable = r
            SLog.i("Bub: 气泡计时 total=" + total + " left=" + left + " 有文字=" + hasText())
            main.postDelayed(r, left)
        }

        /** 有没有要显示的信息文字（决定气泡要不要活到信息结束） */
        private fun hasText(): Boolean = Sug.infoOn() && !currentMessage?.txt.isNullOrEmpty()

        /** 信息阶段开始：把计时起点对齐到「文字开始显示」这一刻 */
        private fun armInfoClock() {
            shownAt = SystemClock.uptimeMillis()
        }

        private fun cancelTimers() {
            hideRunnable?.let { main.removeCallbacks(it) }
            collapseRunnable?.let { main.removeCallbacks(it) }
            collapseStep?.let { main.removeCallbacks(it) }
            hideRunnable = null
            collapseRunnable = null
            collapseStep = null
        }

        // ---------- 手势 ----------

        private fun onTap() {
            SLog.i("Bub: 点击 → Sug.fire() pkg=" + Sug.pkg)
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
            if (!Sug.infoOn()) {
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
            if (ring.size <= 1) return
            cur = if (next) (cur + 1) % ring.size else (cur - 1 + ring.size) % ring.size
            val s = ring[cur].message
            SLog.i("Bub: 切换消息 cur=" + cur + "/" + ring.size + " txt=" + s.txt)
            haptic()
            annotateCur()
            val v = view ?: return
            val oldExtra = v.curExtra()
            v.setItem(s.bmp, s.txt)
            if (screenW <= 0) screenW = ctx.resources.displayMetrics.widthPixels
            val leftSpace = circleLeft - v.pad - Ui.dp(ctx, 4)
            val rightSpace = screenW - (circleLeft + v.circle) - Ui.dp(ctx, 4)
            v.dir = if (rightSpace >= leftSpace) 1 else -1
            v.limitText((if (v.dir > 0) rightSpace else leftSpace) - v.pad)
            // ★ 4060：信息气泡关着 → 切消息也只换头像，不展开文字
            val wasOpen = v.openFrac() > 0.5f
            if (Sug.infoOn() && wasOpen) v.setShownInstant()
            else if (!Sug.infoOn()) v.setClosedInstant()
            val newExtra = v.curExtra()
            if (Sug.infoOn() && !wasOpen) {
                resizeWindow(forceWide = true)
                expand(true)
            } else {
                resizeWindow(forceWide = Sug.infoOn() && wasOpen)
                v.animateExtra(oldExtra, newExtra, 300L)   // 长则延长、短则缩短（原地）
            }
            if (newExtra < oldExtra) {
                val seq = ++resizeSeq
                main.postDelayed({ if (seq == resizeSeq) resizeWindow() }, 380L)
            }
            armInfoClock()   // 换了一条消息：重新从头计时
            if (Sug.infoOn()) scheduleCollapse() else scheduleBubbleHide()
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

        /** 收起成圆、停在屏幕边缘附近 → 3 秒后把泡体滑进边缘，只留 1/3（窗口不动） */
        private fun scheduleEdgeSnap() {
            cancelEdgeSnap()
            val v = view ?: return
            if (v.isOpen() || tucked) return
            val sw = if (screenW > 0) screenW else ctx.resources.displayMetrics.widthPixels
            val leftGap = circleLeft - v.pad
            val rightGap = sw - (circleLeft + v.circle + v.pad)
            if (minOf(leftGap, rightGap) > edgeSnapGap) return
            val r = Runnable {
                edgeSnapRun = null
                val vv = view ?: return@Runnable
                if (vv.isOpen()) return@Runnable
                val sw2 = if (screenW > 0) screenW else ctx.resources.displayMetrics.widthPixels
                val lg = circleLeft - vv.pad
                val rg = sw2 - (circleLeft + vv.circle + vv.pad)
                val left = lg <= edgeSnapGap && lg <= rg
                val right = !left && rg <= edgeSnapGap
                if (!left && !right) return@Runnable
                val sb = IntArray(2)
                vv.screenBounds(sb)
                val shift = if (left) (-vv.circle * 2f / 3f) - sb[0]
                else (sw2 + vv.circle * 2f / 3f) - sb[1]
                tucked = true
                SLog.i("Bub: 边缘停留 3s → 藏进屏幕 " + (if (left) "左" else "右"))
                animateTuck(shift, 0.55f)
            }
            edgeSnapRun = r
            main.postDelayed(r, 3000L)
        }

        private fun cancelEdgeSnap() {
            edgeSnapRun?.let { main.removeCallbacks(it) }
            edgeSnapRun = null
        }

        private fun untuck() {
            if (!tucked) return
            tucked = false
            animateTuck(0f, 1f)
        }

        private fun animateTuck(toShift: Float, toAlpha: Float) {
            val v = view ?: return
            val fromShift = v.tuckShift
            val fromAlpha = v.alpha
            tuckAnim?.cancel()
            val a = ValueAnimator.ofFloat(0f, 1f)
            a.duration = 240L
            a.interpolator = DecelerateInterpolator()
            a.addUpdateListener {
                val f = it.animatedValue as Float
                v.tuckShift = fromShift + (toShift - fromShift) * f
                v.alpha = fromAlpha + (toAlpha - fromAlpha) * f
                v.invalidate()
            }
            a.addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    tuckAnim = null
                    v.tuckShift = toShift
                    v.alpha = toAlpha
                    v.invalidate()
                }
            })
            tuckAnim = a
            a.start()
        }

        private fun savePos() {
            val p = lp ?: return
            val v = view ?: return
            savePosAt(circleLeft - v.pad, p.y, ctx)
            scheduleEdgeSnap()
        }

        private fun moveBy(dx: Int, dy: Int) {
            val p = lp ?: return
            cancelEdgeSnap()
            view?.noteDrag(dx.toFloat(), dy.toFloat())
            view?.invalidate()
            circleLeft += dx
            p.y += dy
            applyPosition()
        }

        // ---------- 自绘泡体 ----------

        class BubView(ctx: Context) : View(ctx) {

            var owner: Win? = null
            var pad = 0
            var circle = 0
            var dir = 1
            var baseX = 0
            /**
             * 我们自己设置的窗口宽度。
             * `width`（View 布局宽）在 resizeWindow 之后要等一帧布局才更新，
             * dir=-1 时圆心 = drawW() - pad - r 会先用旧值 → popFromCenter 缩放枢轴
             * 偏左一帧，气泡被往左拽一下再弹回（右半边气泡"抽搐"的真因）。
             * 绘制/枢轴一律用这个值，不等 View 布局。
             */
            var winW = 0
            private fun drawW(): Int = if (winW > 0) winW else width

            private var avatar: Bitmap? = null
            private var text: String? = null
            private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val frostPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val innerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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
            private val ringBounds = RectF()
            private val locTmp = IntArray(2)
            private var fillShader: LinearGradient? = null
            private var rimShader: LinearGradient? = null
            private var sheenShader: LinearGradient? = null
            private var glowShader: RadialGradient? = null
            private var frostShader: BitmapShader? = null
            private var innerShadowShader: LinearGradient? = null
            private var glowTint = -1
            private var shaderCy = -1f
            private var tint = 0
            /** 真实屏幕高度（由 Win 建窗时给进来）：键盘裁切不能只看 displayMetrics */
            var screenHpx = 0
            private var lastSlot = 1
            private var cacheMsg1: String? = null
            private var cacheAvail1 = 0
            private var cacheLayout1: StaticLayout? = null
            private var cacheMsg2: String? = null
            private var cacheAvail2 = 0
            private var cacheLayout2: StaticLayout? = null

            private var open = 0f
            private var textAlpha = 0f
            private var iconP = 0f
            private var iconV = 0f
            private var landP = 0f
            private var landV = 0f
            private var dragVX = 0f
            private var dragVY = 0f
            /** 贴边时泡体在画布里的横向位移（窗口本身不动） */
            var tuckShift = 0f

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
            private var pendingCollapse = false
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
            /** 收起时图标不铺满整颗圆，留一圈玻璃泡体。 */
            private val iconCollapsed = Ui.dp(ctx, 36).toFloat()
            /** 展开后图标缩到这个尺寸，腾出的空间交给玻璃条。 */
            private val iconSmall = Ui.dp(ctx, 30).toFloat()
            private val iconGap = Ui.dp(ctx, 6).toFloat()
            private val textPadEnd = Ui.dp(ctx, 6).toFloat()
            var textW = 0f
                private set

            init {
                txtPaint.color = 0xFF000000.toInt()
                txtPaint.textSize = Ui.dp(ctx, 15).toFloat()
                bmpPaint.isFilterBitmap = true
                rimPaint.style = Paint.Style.STROKE
                rimPaint.strokeWidth = Ui.dp(ctx, 1).toFloat().coerceAtLeast(1f)
                ringPaint.style = Paint.Style.STROKE
                ringPaint.strokeWidth = Ui.dp(ctx, 1).toFloat().coerceAtLeast(1f)
                ringPaint.color = 0xFFFFFFFF.toInt()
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
                textW = if (msg.isNullOrEmpty()) 0f else {
                    val maxW = Ui.dp(context, 220).toFloat()
                    minOf(txtPaint.measureText(msg) + Ui.dp(context, 6), maxW)
                }
                runCatching { updatePivot() }
                invalidate()
            }

            fun limitText(maxPx: Int) {
                if (maxPx <= 0) { textW = 0f; return }
                val m = maxPx - Ui.dp(context, 8)
                if (textW > m) textW = m.coerceAtLeast(0).toFloat()
            }

            fun minW(): Int = circle + pad * 2
            fun minH(): Int = circle + pad * 2
            fun isOpen(): Boolean = open > 0.5f
            fun openFrac(): Float = open
            fun draggingNow(): Boolean = dragging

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

            /** 当前泡体在屏幕上的左右边缘（未贴边时的真实位置） */
            fun screenBounds(out: IntArray) {
                getLocationOnScreen(locTmp)
                val r = circle / 2f
                val cx = circleCx()
                out[0] = (locTmp[0] + cx - r).toInt()
                out[1] = (locTmp[0] + cx + r).toInt()
            }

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
                if (!Sug.infoOn()) { clearPreview(); return }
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
                releaseSpring()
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

            /** 从 from 弹到 to（单位 = 像素宽度）；给一点初速度，起手就有劲 */
            /** 把宽度交还给 open 动画（展开/收起时用），清掉弹簧状态 */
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
            fun curExtra(): Float = targetExtra() * open.coerceIn(0f, 1f)

            /** 原地延长/缩短：只动画绘制宽度，窗口尺寸另外调（更省） */
            fun animateExtra(from: Float, to: Float, dur: Long) {
                springExtraTo(from, to)
            }

            fun setOpenFrac(f: Float) {
                releaseSpring()
                open = f.coerceIn(0f, 1f)
                textAlpha = ((open - 0.35f) / 0.65f).coerceIn(0f, 1f)
                invalidate()
            }

            fun setClosedInstant() {
                releaseSpring()
                open = 0f; textAlpha = 0f
                iconP = 0f; iconV = 0f
                invalidate()
            }

            /** 缩放枢轴钉在圆心（否则按下/放大时整个泡体朝窗口中心收一下） */
            fun updatePivot() {
                pivotX = circleCx()
                pivotY = height / 2f
            }

            override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
                super.onSizeChanged(w, h, ow, oh)
                updatePivot()
            }

            /** 气泡被销毁（或窗口被摘掉）：撤掉挂着的「单击打开」和长按拖动 */
            override fun onDetachedFromWindow() {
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
                releaseSpring()          // 宽度弹簧让位：open 是宽度的唯一主人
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
                    drawMsg(c, text, 1f - p)
                    drawMsg(c, prevText, p)
                } else {
                    drawBubbleBg(c)
                    drawAvatar(c, avatar, 1f)
                    drawMsg(c, text, 1f)
                }
                c.restoreToCount(save0)

                if (active) postInvalidateOnAnimation()
            }

            /** 圆心在窗口内固定，左右展开只改变绘制方向。 */
            private fun circleCx(): Float = if (dir > 0) pad + circle / 2f else drawW() - pad - circle / 2f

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

            /** 玻璃填充、边缘高光、扫光只创建一次 */
            private fun ensureShaders(cy: Float) {
                if (fillShader != null && shaderCy == cy) return
                shaderCy = cy
                val half = circle / 2f
                val top = blendColor(0xFFFFDEE1.toInt(), tint, 0.03f)
                val bottom = blendColor(0xFFFFC3C9.toInt(), tint, 0.02f)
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
                innerShadowShader = LinearGradient(
                    0f, cy - half, 0f, cy + half,
                    intArrayOf(0x00000000, 0x00000000, 0x2AB0535D),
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

            private fun drawBubbleBg(c: Canvas) {
                val cy = height / 2f
                val cx = circleCx()
                ensureShaders(cy)
                val extra = buildFluidPath()
                val barR = barRadius()
                val save = c.save()
                if (dir < 0) c.scale(-1f, 1f, cx, cy)
                c.drawPath(fluidPath, bgPaint)
                c.drawPath(fluidPath, frostPaint)
                glowMatrix.setTranslate(cx, cy)
                glowShader?.setLocalMatrix(glowMatrix)
                c.drawPath(fluidPath, glowPaint)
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
                c.drawPath(fluidPath, rimPaint)
                val innerSave = c.save()
                c.clipPath(fluidPath)
                c.drawPath(fluidPath, innerShadowPaint)
                c.restoreToCount(innerSave)
                glintBounds.set(circleBounds)
                val gi = Ui.dp(context, 2).toFloat()
                glintBounds.inset(gi, gi)
                c.drawArc(glintBounds, 202f, 62f, false, glintPaint)
                c.restoreToCount(save)
            }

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

                iconClip.reset()
                iconClip.addOval(box, Path.Direction.CW)
                val save = c.save()
                c.clipPath(iconClip)
                bmpPaint.alpha = (alphaMul * 255).toInt().coerceIn(0, 255)
                runCatching { c.drawBitmap(bmp, null, box, bmpPaint) }
                bmpPaint.alpha = 255
                c.restoreToCount(save)

                ringPaint.alpha = ((0x38 + 0x18 * eased()) * alphaMul).toInt().coerceIn(0, 255)
                val rr = Ui.dp(context, 1).toFloat()
                ringBounds.set(icx - halfW - rr, cy - halfH - rr, icx + halfW + rr, cy + halfH + rr)
                c.drawOval(ringBounds, ringPaint)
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
                if (alphaMul < 1f) txtPaint.alpha = (a0 * alphaMul).toInt().coerceIn(0, 255)
                val layout = layoutFor(msg, avail)
                val save = c.save()
                val halfH = layout.height / 2f + Ui.dp(context, 1)
                c.clipRect(clipLeft, cy - halfH, clipRight, cy + halfH)
                c.translate(x, cy - layout.height / 2f)
                layout.draw(c)
                c.restoreToCount(save)
                txtPaint.alpha = a0
            }

            /** 双槽布局缓存：命中必须**文字和宽度都一致**，否则会串（之前就是这里串了） */
            private fun layoutFor(msg: String, avail: Int): StaticLayout {
                cacheLayout1?.let { if (cacheMsg1 == msg && cacheAvail1 == avail) return it }
                cacheLayout2?.let { if (cacheMsg2 == msg && cacheAvail2 == avail) return it }
                val built = StaticLayout.Builder
                    .obtain(msg, 0, msg.length, txtPaint, avail)
                    .setMaxLines(2)
                    .setEllipsize(TextUtils.TruncateAt.END)
                    .setLineSpacing(0f, 1.05f)
                    .setIncludePad(false)
                    .build()
                if (lastSlot == 2) {
                    cacheMsg1 = msg; cacheAvail1 = avail; cacheLayout1 = built; lastSlot = 1
                } else {
                    cacheMsg2 = msg; cacheAvail2 = avail; cacheLayout2 = built; lastSlot = 2
                }
                return built
            }

            private fun hitVisible(x: Float, y: Float): Boolean {
                val cy = height / 2f
                val cx = circleCx()
                // 贴边时泡体在画布上整体平移了 tuckShift，命中要反向补偿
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
                        secondTap = Cfg.bubDblClose() &&
                            (lastTapAt != 0L) && (downT - lastTapAt <= DOUBLE_TAP_MS)
                        if (secondTap) {
                            tapRunnable?.let { removeCallbacks(it) }
                            tapRunnable = null
                            lastTapAt = 0L
                            SLog.i("Bub: 第二下 → 准备关闭气泡")
                        }
                        runCatching { Bar.press(this, true) }
                        val r = Runnable {
                            if (!dragging) {
                                // 长按要拖动了：撤掉可能挂着的「单击打开」
                                tapRunnable?.let { removeCallbacks(it) }
                                tapRunnable = null
                                lastTapAt = 0L
                                dragging = true
                                Bub.setDragHold(true)
                                lastRawX = curRawX; lastRawY = curRawY
                                wasOpenBeforeDrag = isOpen()
                                owner?.cancelTimersPublic()
                                pendingCollapse = wasOpenBeforeDrag
                                owner?.hapticPublic()
                                // 4116（用户口径）：拖动时信息显示不参与定位 ——
                                // 立即收起成圆泡（和主动收起一样），dir 锁定为收起方向，
                                // 窗口只剩圆泡宽 → 拖动全程不会出屏、也不会因中途换
                                // gravity 锚定边而卡在原地。松手由 showFix 按新位置
                                // 重算方向并自动展开。
                                if (wasOpenBeforeDrag) owner?.collapseForDragPublic()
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
                            if (pendingCollapse) { pendingCollapse = false; owner?.collapseForDragPublic() }
                            val ddx = (e.rawX - lastRawX).toInt()
                            val ddy = (e.rawY - lastRawY).toInt()
                            lastRawX = e.rawX; lastRawY = e.rawY
                            if (ddx != 0 || ddy != 0) owner?.moveByPublic(ddx, ddy)
                        }
                        return true
                    }

                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        arm?.let { removeCallbacks(it) }
                        arm = null
                        if (ignore) { ignore = false; return true }
                        runCatching { Bar.press(this, false) }
                        if (dragging) {
                            dragging = false
                            Bub.setDragHold(false)
                            pendingCollapse = false
                            owner?.cancelTimersPublic()
                            land()
                            owner?.savePosPublic()
                            SLog.i("Bub: 拖动结束 → 已保存位置 open=" + wasOpenBeforeDrag)
                            // 拖动期间旧计时可能已到期：重置起点，避免松手立刻被销毁
                            owner?.armInfoClockPublic()
                            if (wasOpenBeforeDrag) owner?.showFixPublic() else owner?.scheduleHidePublic()
                            owner?.refreshImePublic()
                            return true
                        }
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        val adx = kotlin.math.abs(dx)
                        val ady = kotlin.math.abs(dy)
                        SLog.i("Bub: touch up dx=" + adx.toInt() + " dy=" + dy.toInt() + " moved=" + moved)
                        clearPreview()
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
                            adx > thSwipe && adx > ady -> owner?.toggleInfoPublic(velX)
                            !moved && SystemClock.uptimeMillis() - downT < 600 -> {
                                if (secondTap) {
                                    // 双击 → 关闭气泡
                                    secondTap = false
                                    lastTapAt = 0L
                                    SLog.i("Bub: 双击 → 关闭气泡")
                                    owner?.hapticPublic()
                                    owner?.destroyPublic()
                                } else if (!Cfg.bubDblClose()) {
                                    // ★ 3081：关了「双击关闭」→ 单击**立刻**打开，不等那 200ms
                                    SLog.i("Bub: 单击 → 立刻打开（双击关闭已关）")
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
        fun armInfoClockPublic() = armInfoClock()
        fun refreshImePublic() = refreshImeState()
        fun hapticPublic() = haptic()
        fun collapseForDragPublic() = collapseForDrag()
        fun moveByPublic(dx: Int, dy: Int) = moveBy(dx, dy)
        fun savePosPublic() = savePos()
        fun showFixPublic() = showFix()
        fun scheduleHidePublic() = scheduleBubbleHide()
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
            if (Sug.infoOn()) scheduleCollapse() else scheduleBubbleHide()
        }

        fun expandForPreviewPublic() {
            // ★ 4060：信息气泡关着时不展开（预览路径原先绕过了这个开关）
            if (!Sug.infoOn()) return
            val v = view ?: return
            cancelTimers()
            v.setShownInstant()
            resizeWindow(forceWide = true)
        }

        /** 预览没切成时：回到收起态 */
        fun collapseAfterPreviewPublic() {
            val v = view ?: return
            armInfoClock()
            if (!Sug.infoOn()) { expand(false); return }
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
