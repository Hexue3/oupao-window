package com.oupao.wiz

import android.os.SystemClock
import android.view.MotionEvent

/**
 * 名称：角区滑动 → 扇形菜单的唯一状态机（4.0-4293 重构）
 *
 * ## 事件源（唯一）
 * 只用 WMS 的指针旁听（[FlyH.reg] 注册的 `WindowManagerPolicyConstants.PointerEventListener`，
 * 内部是 `PointerEventDispatcher0`）。它是 `SPY | DO_NOT_PILFER`：
 * 收到屏幕触摸的副本，不消费，点击照常落到 App。
 * `DO_NOT_PILFER` 不保证不会收到 `CANCEL`；取消时仅清理，不启动选择。
 *
 * ## 抢流（与菜单解耦）
 * [CornerPilfer] 自己拿一条 InputMonitor 通道，只在"这确实是一条角区呼出手势"时
 * `pilferPointers()`，目的是让底层 App 别跟着滚。抢流成功与否、之后那条通道还收不收事件，
 * 都不影响菜单 —— 菜单只认旁听。
 *
 * ## 状态机
 *   IDLE  --DOWN 落在角区且门禁放行-->  TRACK
 *   TRACK --位移达到呼出判据-------->  show + 振动  -->  MENU
 *   TRACK/MENU --UP----------------->  选中→启动；否则按「松手自动收起」收起/停留
 *   TRACK/MENU --CANCEL------------->  收起并清理，不启动选择
 *
 * 硬约束：
 *   ① 输入法弹出 / 游戏 / 锁屏时整条手势不接：不振动、不建菜单；
 *   ② 松手一定收尾（不会出现"菜单挂在屏幕上"）。
 */
object CornerGesture {

    private const val PHASE_IDLE = 0
    private const val PHASE_TRACK = 1
    private const val PHASE_MENU = 2
    private const val PHASE_BLOCKED = 3

    /** 手指"还在屏上"的判定窗口：持续这么久没有任何事件就不再认为它按着 */
    private const val STALE_MS = 3000L

    /** 当前手势的边（1 左 / 2 右 / 0 无）。FlyFanH 据此判断手势是否还在进行 */
    @Volatile
    var side: Int = 0
        private set

    /** 最近一次角区呼出的边（不随手势结束清零）。MorePanel 用它选左右两侧的数据 */
    @Volatile
    var lastCornerSide: Int = 0
        private set

    @Volatile
    private var phase = PHASE_IDLE
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private var lastSel = -1
    private var lastEventAt = 0L
    private var fingerDown = false

    /** 手指仍按在屏上（且我们还在跟这条手势） */
    @JvmStatic
    fun fingerStillDown(): Boolean =
        fingerDown && (SystemClock.uptimeMillis() - lastEventAt) < STALE_MS

    /**
     * 投递入口（任意线程）——统一切到主线程，窗口操作必须在主线程。
     */
    @JvmStatic
    fun post(a: Int, x: Float, y: Float) {
        if (a < MotionEvent.ACTION_DOWN || a > MotionEvent.ACTION_CANCEL) return
        // 没有在跟踪的手势时，MOVE 直接丢掉：省掉每个触摸事件一次 Handler 投递
        // （WMS 指针监听是整屏旁听，普通滑动也会每帧进来）。
        if (a == MotionEvent.ACTION_MOVE && (phase == PHASE_IDLE || phase == PHASE_BLOCKED)) return
        val h = runCatching { Hooks.main() }.getOrNull() ?: return
        pendA.set(a)
        pendX = x
        pendY = y
        if (a == MotionEvent.ACTION_MOVE && pendPosted) {
            return   // 已有一帧待投递：用最新坐标合并，不再入队
        }
        pendPosted = true
        h.post(deliver)
    }

    /** 待投递的手势事件（用同一份坐标合并 MOVE，避免每个触摸事件都分配 Runnable/Message）。 */
    private val pendA = java.util.concurrent.atomic.AtomicInteger(-1)
    @Volatile
    private var pendX = 0f
    @Volatile
    private var pendY = 0f
    @Volatile
    private var pendPosted = false

    private val deliver = object : Runnable {
        override fun run() {
            pendPosted = false
            val a = pendA.getAndSet(-1)
            if (a < 0) return
            runCatching { onEvent(a, pendX, pendY) }
                .onFailure { SLog.e("CornerGesture: 事件异常", it) }
        }
    }

    @Synchronized
    private fun onEvent(a: Int, x: Float, y: Float) {
        lastEventAt = SystemClock.uptimeMillis()
        when (a) {
            MotionEvent.ACTION_DOWN -> onDown(x, y)
            MotionEvent.ACTION_MOVE -> onMove(x, y)
            MotionEvent.ACTION_UP -> onUp(x, y)
            MotionEvent.ACTION_CANCEL -> onCancel()
        }
    }

    /** 输入法 / 游戏 / 锁屏：任一命中就整条手势不接（不抢流、不振动、不建菜单） */
    internal fun blockedNow(): Boolean = blocked()

    /**
     * 两指长按识屏进行中 / 刚触发（触发后 1.2s 内）：角区手势让路。
     * 只在 `Cfg.ownScreenOcr()` 开着时生效；单指手势期间恒 false（只有两指同按才会置位）。
     */
    @JvmStatic
    fun ocrBusy(): Boolean =
        runCatching { Cfg.ownScreenOcr() && OcrGestureTrigger.isTwoFingerActive() }.getOrDefault(false)

    /** 门禁缓存：DOWN 与首次 MOVE 各问一次，内部是三次反射/状态查询，300ms 内复用 */
    @Volatile
    private var blockedAt = 0L
    @Volatile
    private var blockedVal = false

    private fun blocked(): Boolean {
        val now = SystemClock.uptimeMillis()
        if ((now - blockedAt) < 300L) {
            return blockedVal
        }
        val v = runCatching { Hooks.imeShown() }.getOrDefault(false) ||
                runCatching { Hooks.gameBlock() }.getOrDefault(false) ||
                runCatching { Guard.keyguardLocked() }.getOrDefault(false)
        blockedVal = v
        blockedAt = now
        return v
    }

    private fun onDown(x: Float, y: Float) {
        fingerDown = true
        // 菜单已经在屏上（且不是停留态）：不收、不重建，后续 MOVE 继续驱动它
        if (runCatching { FlyFanH.alive() && !FlyFanH.staying() }.getOrDefault(false)) {
            phase = PHASE_MENU
            moved = true
            lastSel = -1
            downX = x
            downY = y
            return
        }
        phase = PHASE_IDLE
        side = 0
        moved = false
        lastSel = -1
        downX = x
        downY = y

        // 菜单停留在等选择：不吃新手势（点选交给菜单窗口自己处理）
        if (runCatching { FlyFanH.staying() }.getOrDefault(false)) {
            phase = PHASE_BLOCKED
            return
        }
        if (blocked()) {
            phase = PHASE_BLOCKED
            SLog.r("r-cg-gate", "CornerGesture: 门禁拦下（输入法/游戏/锁屏）", 1000L)
            return
        }
        // 两指长按识屏进行中/刚触发：不跟踪角区手势（不抢流、不弹扇形菜单）
        if (ocrBusy()) {
            phase = PHASE_BLOCKED
            SLog.r("r-cg-gate", "CornerGesture: 两指长按识屏进行中，角区让路", 1000L)
            return
        }
        val c = Cfg.sysContext() ?: run {
            phase = PHASE_BLOCKED
            return
        }
        val dm = c.resources.displayMetrics
        val r = FlyS.radiusNow()
        val lr = FlyS.lrNow()
        if (r <= 0 || lr == 0) {
            phase = PHASE_BLOCKED
            return
        }
        val sd = FlyGeom.side(
            x, y,
            dm.widthPixels.toFloat(), dm.heightPixels.toFloat(),
            r.toFloat(), lr
        )
        if (sd == FlyGeom.SIDE_NONE) {
            phase = PHASE_BLOCKED
            return
        }
        phase = PHASE_TRACK
        side = sd
        lastCornerSide = sd
        SLog.r("r-cg-down", "CornerGesture: DOWN side=$sd ${x.toInt()},${y.toInt()}", 500L)
    }

    private fun onMove(x: Float, y: Float) {
        if (phase == PHASE_IDLE || phase == PHASE_BLOCKED) return
        fingerDown = true

        if (phase == PHASE_TRACK && !moved) {
            // 第一指按下后才落第二指（两指长按识屏）：直接作废本条角区手势，不再判位移/呼出菜单
            if (ocrBusy()) {
                phase = PHASE_BLOCKED
                side = 0
                SLog.r("r-cg-gate", "CornerGesture: 两指长按识屏进行中，取消角区跟踪", 1000L)
                return
            }
            val c = Cfg.sysContext() ?: return
            val dm = c.resources.displayMetrics
            var slop = 8.0f * dm.density
            runCatching {
                slop = android.view.ViewConfiguration.get(c).scaledTouchSlop.toFloat()
            }
            val claimed = FlyGeom.claimed(side, downX, downY, x, y, slop, dm.density)
            val upward = downY - y
            val vertical = upward >= FlyGeom.upwardThreshold(slop, dm.density) &&
                upward >= Math.abs(x - downX) * 2f
            if (!claimed && !vertical) return
            // 按下之后输入法可能才弹出来：呼出前再判一次
            if (blocked()) {
                phase = PHASE_BLOCKED
                return
            }
            moved = true
            runCatching { FlyFanH.show(c, side, x, y) }
            if (!runCatching { FlyFanH.alive() }.getOrDefault(false)) {
                phase = PHASE_BLOCKED
                return
            }
            phase = PHASE_MENU
            lastSel = -1
            runCatching { FlyH.buzz() }
            SLog.r("r-cg-show", "CornerGesture: 呼出菜单 side=$side", 500L)
        }

        if (phase == PHASE_MENU) {
            if (!runCatching { FlyFanH.alive() }.getOrDefault(false)) {
                reset()
                return
            }
            runCatching {
                FlyFanH.move(x, y, true)
                val cur = FlyFanH.sel()
                if (cur != lastSel) {
                    lastSel = cur
                    if (cur >= 0) FlyH.buzz()
                }
            }.onFailure { SLog.e("CornerGesture: move 异常", it) }
        }
    }

    private fun onUp(x: Float, y: Float) {
        if (phase == PHASE_BLOCKED || phase == PHASE_IDLE) {
            reset()
            return
        }
        finish(x, y, "松手")
    }

    private fun onCancel() {
        if (phase == PHASE_BLOCKED || phase == PHASE_IDLE) {
            reset()
            return
        }
        // DO_NOT_PILFER 不保证不会收到 CANCEL；取消只清理，不启动选择。
        try {
            FlyFanH.hide(true)
        } catch (t: Throwable) {
            SLog.e("CornerGesture: 取消异常", t)
        } finally {
            runCatching { FlyState.setOpen(false) }
            reset()
        }
    }

    /**
     * 收尾：选中了 → 启动；没选 → 「松手自动收起」开就收起，关就停留。
     */
    private fun finish(x: Float, y: Float, why: String) {
        try {
            if (!runCatching { FlyFanH.alive() }.getOrDefault(false)) return
            if (!x.isNaN()) runCatching { FlyFanH.hitUp(x, y) }
            val sel = runCatching { FlyFanH.sel() }.getOrDefault(-1)
            if (sel >= 0) {
                SLog.r("r-cg-end", "CornerGesture: $why → 启动选中项", 300L)
                FlyFanH.release()
            } else {
                val stayOff = runCatching { Cfg.flyStayOff() }.getOrDefault(false)
                SLog.r("r-cg-end", "CornerGesture: $why → " + (if (stayOff) "收起" else "停留"), 300L)
                if (stayOff) FlyFanH.hide(true) else FlyFanH.stay()
            }
        } catch (t: Throwable) {
            SLog.e("CornerGesture: 收尾异常", t)
        } finally {
            runCatching { FlyState.setOpen(false) }
            reset()
        }
    }

    private fun reset() {
        phase = PHASE_IDLE
        side = 0
        moved = false
        lastSel = -1
        fingerDown = false
    }
}
