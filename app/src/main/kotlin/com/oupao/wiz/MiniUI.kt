package com.oupao.wiz

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Vibrator
import android.os.VibrationEffect
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator

/**
 * 名称：MiniUI —— 小窗「迷你态」叠层按钮的控制器（全部为静态方法 + 静态状态）
 *
 * 进程/调用方：system_server（由小窗侧的 hook / FlyH 等调用；View 与 WindowManager 操作要求主线程）
 * 关键点：叠层是一个覆盖在迷你窗上的普通 View，靠 32ms 定时器逐帧跟随窗口矩形；
 *         状态集中放在 companion object 的静态字段里（跨调用共享，非线程安全，注意主线程约束）。
 */
class MiniUI {
    companion object {
        /** 当前叠层绑定的 caption / 窗口 */
        @JvmField var bigger: Boolean = false
        @JvmField var cap: Any? = null
        @JvmField var hideR: MiniR? = null
        @JvmField var hold: MiniR? = null
        @JvmField var idle: Int = 0
        @JvmField var lastAct: Long = 0L
        /** 3389：转迷你窗震动去重（内外两层 hook 同一手势只震一次） */
        @JvmField var lastBuzzAt: Long = 0L
        /** 缩放会话与菜单引用分离。主线程推进；hook 只读 volatile 快照，失效可跨线程清引用。 */
        private enum class SizePhase { MINI, EXPANDING, BIG, SHRINKING }

        private class SizeRun(val target: Rect, val scale: Float, val toBig: Boolean) {
            var reboundSet: Any? = null
        }

        private class SizeSession(
            val owner: Any, val id: Int, val caption: Any, val controller: Any,
            val animator: Any, val reboundSets: Map<Any?, Any?>, val base: Rect,
            val bigWidth: Int, val orientation: Int, val rotation: Int
        ) {
            @Volatile var phase = SizePhase.MINI
            @Volatile var desiredBig = false
            @Volatile var run: SizeRun? = null
            var observer: Runnable? = null
        }

        /** 暂停在同一扇窗上的原始基线；换到另一扇窗操作时不把已放大的几何当成新基线。 */
        private class SavedSize(
            val caption: Any, val controller: Any, val animator: Any,
            val reboundSets: Map<Any?, Any?>, val base: Rect, val bigWidth: Int,
            val orientation: Int, val rotation: Int, val big: Boolean
        )

        private val savedSizes = java.util.HashMap<Int, SavedSize>()

        /** 系统原生迷你视觉宽度（未叠乘时由 getCurrentRatioMiniVisualWidth 上报）。
         *  只用于识别「旧版本留下的放大几何」，避免把放大尺寸当成新的迷你基线。 */
        @Volatile private var nativeMiniW = 0

        @JvmStatic
        fun noteNativeMiniWidth(w: Int) {
            if (w in 1..4000) nativeMiniW = w
        }

        private val sessionRef = java.util.concurrent.atomic.AtomicReference<SizeSession?>(null)
        private var sizeSession: SizeSession?
            get() = sessionRef.get()
            set(value) { sessionRef.set(value) }
        @JvmField var muted: Boolean = false
        @JvmField var on: Boolean = false
        /** 4467：pin() 的节流时刻 */
        @JvmField var pinAt: Long = 0L
        @JvmField var prev: Rect? = null
        @JvmField var rmR: MiniR? = null
        @JvmField var task: Any? = null
        @JvmField var tick: MiniR? = null
        @JvmField var tid: Int = 0
        @JvmField var tmp: Rect? = null
        @JvmField var v: MiniView? = null
        @JvmField var wm: WindowManager? = null

        // 3188：拖动"预测矩形"
        @JvmField var predBase: Rect? = null
        @JvmField var predRect: Rect? = null
        @JvmField var predX: Float = 0f
        @JvmField var predY: Float = 0f
        @JvmField var predTid: Int = 0
        @JvmField var predAt: Long = 0L
        @JvmField var obsLast: Rect? = null
        @JvmField var obsAt: Long = 0L
        @JvmField var dnX: Float = -1f
        @JvmField var dnY: Float = -1f
        /** rectBest 走预测分支的日志节流（32ms 一帧，逐帧写盘没意义） */
        @JvmField var predLogAt: Long = 0L

        // 3164
        @JvmField var revealed: Boolean = false
        @JvmField var lastSig: Long = 0L
        @JvmField var stableCnt: Int = 0
        @JvmField var showAt: Long = 0L
        @JvmField var lastDragAt: Long = 0L
        @JvmField var revealMinMs: Long = 200L
        @JvmField var lastShownRect: Rect? = null

        /** 撤销 [arm] 挂下的延时任务（长按没进入迷你态时不该再弹叠层） */
        @JvmStatic
        fun abort() {
            var v0_0: MiniR? = null
            try {
                v0_0 = hold
            } catch (__e_v0_1: Throwable) {
                ex(__e_v0_1)
                return
            }
            if (v0_0 != null) {
                lg("MiniUI: abort")
                val v1 = Hooks.main()
                hold = null
                if (v1 != null) v1.removeCallbacks(v0_0)
            }
        }

        /** 叠层上的动作：1 = 静音开关，2 = 切换大小，其余值只收起；执行完一律 [hide] */
        @JvmStatic
        fun act(p3: Int) {
            idle = 0
            try {
                if (p3 != 1) {
                    if (p3 == 2) size()
                } else {
                    mute()
                }
            } catch (__e_v0_6: Throwable) {
                ex(__e_v0_6)
                hide()
                return
            }
            val v0_2 = StringBuilder()
            v0_2.append("MiniUI: act ")
            v0_2.append(p3)
            lg(v0_2.toString())
            hide()
        }

        /**
         * 把「迷你目标尺寸 p14」贴到「锚点矩形 p15」的左上/右上角：
         * 锚点在屏幕右半边就右对齐，最后整体夹进屏幕范围内。
         * 拿不到屏幕尺寸或参数为空时原样返回 p14。
         */
        @JvmStatic
        fun anchor(p14: Rect?, p15: Rect?): Rect? {
            try {
                if (p14 != null && p15 != null) {
                    FlyH.dims()
                    val v0 = FlyH.sw
                    val v1 = FlyH.sh
                    if (v0 > 0 && v1 > 0) {
                        val v2 = p14.width()
                        val v3 = p14.height()
                        var v6_0 = p15.left
                        if (p15.centerX() > v0 / 2) v6_0 = p15.right - v2
                        var v7 = p15.top
                        if (v6_0 < 0) v6_0 = 0
                        if (v6_0 + v2 > v0) {
                            v6_0 = v0 - v2
                            if (v6_0 < 0) v6_0 = 0
                        }
                        if (v7 < 0) v7 = 0
                        if (v7 + v3 > v1) {
                            v7 = v1 - v3
                            if (v7 < 0) v7 = 0
                        }
                        val v10_1 = Rect(v6_0, v7, v6_0 + v2, v7 + v3)
                        val v12_1 = StringBuilder()
                        v12_1.append("MiniUI: anc ")
                        v12_1.append(p15)
                        v12_1.append(" -> ")
                        v12_1.append(v10_1)
                        lg(v12_1.toString())
                        return v10_1
                    }
                }
            } catch (__e_v0: Throwable) {
                return p14
            }
            return p14
        }

        /**
         * 长按触发入口：只有「已处于迷你态」且开着放大/直接静音时才记下 caption 与窗口，
         * 并在 400ms 后弹叠层（等长按手势稳定，避免刚按下就闪出来）。
         */
        @JvmStatic
        fun arm(p4: Any?) {
            idle = 0
            try {
                if ((Cfg.miniBig() || Cfg.muteDirect()) && p4 != null) {
                    val v0_1 = Win.capTask(p4)
                    val capMini = Rt.callNoArgQ(p4, "isMiniZoomState")
                    val mini = if (capMini is Boolean) capMini else isMini(v0_1)
                    if (v0_1 != null && mini) {
                        cap = p4
                        task = v0_1
                        tid = Win.taskId(v0_1)
                        val v1_2 = Hooks.main()
                        if (v1_2 != null) {
                            abort()
                            val v2_1 = MiniR(1)
                            hold = v2_1
                            v1_2.postDelayed(v2_1, 400)
                            lg("MiniUI: arm")
                        }
                    }
                }
            } catch (__e_v0_4: Throwable) {
                ex(__e_v0_4)
                return
            }
        }

        /** 惰性创建叠层 View 与 WindowManager 引用（只在第一次 [show] 时真正执行一次） */
        @JvmStatic
        fun build() {
            try {
                if (v == null || tmp == null) {
                    var v0_3: Context? = Cfg.sysContext()
                    if (v0_3 != null) v0_3 = FlyH.ctx
                    if (v0_3 != null) {
                        var v1_1 = v0_3.getSystemService("window") as WindowManager?
                        if (v1_1 != null) v1_1 = FlyH.wm
                        if (v1_1 != null) {
                            wm = v1_1
                            v = MiniView(v0_3)
                            tmp = Rect()
                        }
                    }
                    return
                } else {
                    return
                }
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
        }

        /** 震动反馈：250ms 内只震一次（同一手势会被内外两层 hook 各调一次） */
        @JvmStatic
        fun buzz() {
            try {
                val now = SystemClock.uptimeMillis()
                if (now - lastBuzzAt < 250L) return
                lastBuzzAt = now
                SLog.i("MiniUI: buzz")
                if (Cfg.vibOn()) {
                    val v0_2 = Cfg.sysContext()
                    if (v0_2 != null) {
                        val v0_3 = v0_2.getSystemService("vibrator")
                        if (v0_3 is Vibrator) {
                            v0_3.vibrate(
                                VibrationEffect.createOneShot(
                                    Sug.vibDurMs(Cfg.vibLevel()).toLong(),
                                    Cfg.sysHapticAmp()
                                )
                            )
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        /** 按期望会话撤销模块状态；不取消 ROM 已启动的 spring。 */
        private fun clearSession(expected: SizeSession) {
            if (!sessionRef.compareAndSet(expected, null)) return
            expected.observer?.let { Hooks.main()?.removeCallbacks(it) }
            lg("MiniUI: 缩放会话失效")
        }

        @JvmStatic
        fun onCaptionGone(caption: Any?, owner: Any?) {
            synchronized(savedSizes) {
                if (owner != null) savedSizes.remove(Win.taskId(owner))
                else if (caption != null) savedSizes.entries.removeAll { it.value.caption === caption }
            }
            val s = sizeSession ?: return
            if (s.caption === caption || (caption == null && s.owner === owner)) clearSession(s)
        }

        /** 取回同一扇窗暂停的基线；Task 实例/方向/旋转任一变化就作废。 */
        private fun savedFor(owner: Any): SavedSize? {
            val id = Win.taskId(owner)
            if (id <= 0) return null
            synchronized(savedSizes) {
                val rec = savedSizes[id] ?: return null
                if (Win.capTask(rec.caption) !== owner || rec.orientation != orientNow() ||
                    rec.rotation != rotationNow(owner)
                ) {
                    savedSizes.remove(id)
                    return null
                }
                savedSizes.remove(id)
                return rec
            }
        }

        private fun rotationNow(t: Any): Int =
            (Rt.callNoArg(Rt.callNoArg(t, "getDisplayContent"), "getRotation") as? Number)?.toInt() ?: -1

        @Volatile private var bigOnAt = 0L
        @Volatile private var bigOnVal = false

        /** 保留触摸热路径的一秒配置缓存，避免 pin/display getter 反复访问 prefs/文件。 */
        private fun miniBigOn(): Boolean {
            val now = SystemClock.uptimeMillis()
            if (now - bigOnAt < 1000L) return bigOnVal
            val enabled = Cfg.miniBig()
            bigOnVal = enabled
            bigOnAt = now
            return enabled
        }

        private fun validSession(s: SizeSession): Boolean =
            sizeSession === s && miniBigOn() && Win.taskId(s.owner) == s.id &&
                Win.capTask(s.caption) === s.owner &&
                s.orientation == orientNow() && s.rotation == rotationNow(s.owner) &&
                Rt.callNoArg(s.controller, "getInOrientationChanging") != true

        /** 所有保大消费者共用此门槛。expanding/shrinking 均交给原生动画独占几何。
         *  普通小窗期间暂停叠乘，但会话/基线保留：转回迷你后还能按原基线缩小。 */
        @JvmStatic
        fun keepBig(owner: Any? = null): Boolean {
            val s = sizeSession ?: return false
            return (owner == null || s.owner === owner) && s.phase == SizePhase.BIG &&
                isMini(s.owner) && validSession(s)
        }

        @JvmStatic
        fun bigWidth(): Int = if (keepBig()) sizeSession?.bigWidth ?: 0 else 0

        /** 仅匹配本次模块调用，避免停靠/记位置 hook 改写它的原生 spring 目标。 */
        @JvmStatic
        fun ownsSizeStart(owner: Any?, target: Rect?, scale: Float): Boolean {
            val s = sizeSession ?: return false
            val r = s.run ?: return false
            return s.owner === owner && r.target == target && Math.abs(r.scale - scale) < 0.0001f &&
                validSession(s)
        }

        @JvmStatic
        fun bigTarget(current: Rect, owner: Any?): Rect? {
            val s = sizeSession ?: return null
            if (!keepBig(owner)) return null
            return anchor(Hooks.clampRect(Hooks.miniRect(s.base) ?: return null), current)
        }

        private fun observeSession(s: SizeSession, delay: Long) {
            if (sizeSession !== s) return
            val h = Hooks.main() ?: return
            var observer = s.observer
            if (observer == null) {
                observer = Runnable { checkSession(s) }
                s.observer = observer
            }
            h.removeCallbacks(observer)
            h.postDelayed(observer, delay)
        }

        private fun atTarget(s: SizeSession, r: SizeRun): Boolean {
            val actual = Rect()
            if (!rectOf(s.owner, actual)) return false
            return Math.abs(actual.left - r.target.left) <= 4 &&
                Math.abs(actual.top - r.target.top) <= 4 &&
                Math.abs(actual.width() - r.target.width()) <= 4 &&
                Math.abs(actual.height() - r.target.height()) <= 4 &&
                Math.abs(Hooks.scaleOf(s.owner) - r.scale) <= 0.005f
        }

        /** 单一完成观察路径：ROM end 在 resize/refresh/relayout 后 remove(tid, 本次 set)。
         * 仅停止运行不算成功；set 身份被替换、取消后几何不符都不能清掉基线或补 resize。
         */
        private fun checkSession(s: SizeSession) {
            if (sizeSession !== s) return
            try {
                if (!validSession(s)) {
                    clearSession(s)
                    return
                }
                val r = s.run
                if (r != null) {
                    if (!isMini(s.owner)) {
                        // 动画途中转成普通小窗：本次 spring 不再可信，但基线要保留。
                        s.run = null
                        s.phase = SizePhase.MINI
                        s.desiredBig = r.toBig
                        lg("MiniUI: 转出迷你态，保留基线")
                        observeSession(s, 300L)
                        return
                    }
                    val active = s.reboundSets[s.id]
                    if (active === r.reboundSet) {
                        observeSession(s, 32L)
                        return
                    }
                    if (active != null || !atTarget(s, r)) {
                        s.run = null
                        s.phase = SizePhase.MINI
                        // 保留基线供下次重试；不在不确定几何上开启保大或追发反向动画。
                        s.desiredBig = !r.toBig
                        lg("MiniUI: 原生缩放未到目标，保留基线")
                        observeSession(s, 150L)
                        return
                    }
                    if (!validSession(s)) {
                        clearSession(s)
                        return
                    }
                    // 原生已经落位。只同步 mini 状态/位置元数据，不再执行第二次 resize。
                    Rt.callLoose(s.controller, "updateTaskExtraInfo",
                        arrayOf(s.owner, 2, Rect(r.target), Rect(r.target), r.scale))
                    val info = Rt.callLoose(s.controller, "getFlexibleInfoManager", arrayOf(s.owner))
                    Rt.callLoose(info, "markVisibleBoundsManuallyChanged", arrayOf(true))
                    if (!validSession(s)) {
                        clearSession(s)
                        return
                    }
                    s.run = null
                    s.phase = if (r.toBig) SizePhase.BIG else SizePhase.MINI
                    lg("MiniUI: 原生缩放完成 big=" + r.toBig)
                    if (s.desiredBig != r.toBig) {
                        startSize(s, s.desiredBig)
                        return
                    }
                    if (!r.toBig) {
                        clearSession(s)
                        return
                    }
                } else if (s.phase == SizePhase.BIG) {
                    restore(s.caption, s.owner)
                }
                observeSession(s, 150L)
            } catch (e: Throwable) {
                // 不把观察异常解释成成功，不清基线、不强行落位。
                ex(e)
                if (sizeSession === s) {
                    s.run = null
                    s.phase = SizePhase.MINI
                }
            }
        }

        private fun startSize(s: SizeSession, toBig: Boolean) {
            if (s.run != null) return
            if (!validSession(s)) {
                clearSession(s)
                return
            }
            val previous = s.phase
            try {
                val current = Rect()
                val bounds = Rt.callNoArg(s.owner, "getBounds") as? Rect
                val scaled = if (toBig) Hooks.miniRect(s.base) else Rect(s.base)
                if (bounds == null || bounds.width() <= 0 || scaled == null || !rectOf(s.owner, current)) {
                    s.desiredBig = !toBig
                    observeSession(s, 150L)
                    return
                }
                val target = if (toBig) anchor(Hooks.clampRect(scaled), current) else Hooks.clampRect(scaled)
                if (target == null) {
                    s.desiredBig = !toBig
                    observeSession(s, 150L)
                    return
                }
                val r = SizeRun(Rect(target), target.width().toFloat() / bounds.width(), toBig)
                s.run = r
                s.phase = if (toBig) SizePhase.EXPANDING else SizePhase.SHRINKING
                s.desiredBig = toBig
                val accepted = Rt.callLoose(s.animator, "startBottomHandleReboundTaskSpringAnim",
                    arrayOf(Rect(current), Rect(r.target), s.owner, r.scale, 0, 0)) == true
                if (sizeSession !== s) return
                val set = if (accepted) s.reboundSets[s.id] else null
                if (!accepted || set == null) {
                    s.run = null
                    s.phase = if (accepted) SizePhase.MINI else previous
                    s.desiredBig = !toBig
                    lg("MiniUI: 原生缩放未受理，保留基线")
                    observeSession(s, 150L)
                    return
                }
                r.reboundSet = set
                lastAct = SystemClock.uptimeMillis()
                lg("MiniUI: 原生缩放开始 big=" + toBig + " target=" + r.target)
                observeSession(s, 32L)
            } catch (e: Throwable) {
                ex(e)
                if (sizeSession === s) {
                    s.run = null
                    s.phase = previous
                    s.desiredBig = !toBig
                    observeSession(s, 150L)
                }
            }
        }

        /** 统一异常日志出口：吞掉异常只留一行日志，避免各方法重复拼串 */
        @JvmStatic
        fun ex(p2: Throwable) {
            try {
                val v0_1 = StringBuilder()
                v0_1.append("MiniUI: EX ")
                v0_1.append(p2)
                SLog.i(v0_1.toString())
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        /** 淡出并移除叠层，同时清掉当前 caption / 窗口引用；非主线程调用会转投主线程 */
        @JvmStatic
        fun hide() {
            var v0_0: Handler? = null
            // 3795：View 只能在创建它的线程（main）上动
            if (Looper.myLooper() != Looper.getMainLooper()) {
                try {
                    val h = Hooks.main()
                    if (h != null) h.post { hide() }
                } catch (__e_v0_3: Throwable) {
                    ex(__e_v0_3)
                }
                return
            }
            try {
                v0_0 = Hooks.main()
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
            if (v0_0 != null) {
                val v1_7 = tick
                if (v1_7 != null) v0_0.removeCallbacks(v1_7)
            }
            if (v0_0 != null) {
                val v1_9 = hideR
                if (v1_9 != null) v0_0.removeCallbacks(v1_9)
            }
            val v0_1 = v
            if (v0_1 != null && on) {
                on = false
                lg("MiniUI: hide")
                v0_1.animate().alpha(0f).setDuration(150)
                    .setInterpolator(AccelerateInterpolator()).start()
                val v1_8 = Hooks.main()
                if (v1_8 != null) {
                    var v2_4 = rmR
                    if (v2_4 == null) {
                        v2_4 = MiniR(5)
                        rmR = v2_4
                    }
                    v1_8.removeCallbacks(v2_4)
                    v1_8.postDelayed(v2_4, 200)
                }
            }
            cap = null
            task = null
            dnX = -1f
            dnY = -1f
        }

        /** 3797：只把长按叠层淡出，但保留 task / predBase / 预测矩形。 */
        @JvmStatic
        private fun hideKeepTrack() {
            if (!on) return
            on = false
            val h = Hooks.main() ?: return
            h.post {
                if (tick != null) h.removeCallbacks(tick!!)
                if (hideR != null) h.removeCallbacks(hideR!!)
                val vv = v ?: return@post
                lg("MiniUI: 拖动 → 收起按钮(保留跟随)")
                vv.animate().alpha(0f).setDuration(150)
                    .setInterpolator(AccelerateInterpolator()).start()
                var r = rmR
                if (r == null) {
                    r = MiniR(5)
                    rmR = r
                }
                h.removeCallbacks(r)
                h.postDelayed(r, 200)
            }
        }

        /** 菜单只显示当前菜单 Task 自己会话的最新期望，不借用其它窗口的会话。 */
        @JvmStatic
        fun isBig(): Boolean {
            val owner = task ?: return false
            val s = sizeSession ?: return false
            return owner === s.owner && validSession(s) && s.desiredBig
        }

        /** 当前屏幕方向（Configuration.orientation）；拿不到时按竖屏处理 */
        private fun orientNow(): Int = try {
            android.content.res.Resources.getSystem().configuration.orientation
        } catch (_: Throwable) {
            android.content.res.Configuration.ORIENTATION_PORTRAIT
        }

        /** 迷你态判定：Win.zoomState 返回 2 或 3 时视为迷你态（具体含义见 Win.zoomState） */
        @JvmStatic
        fun isMini(p4: Any?): Boolean {
            try {
                if (p4 == null) return false
                val zs = Win.zoomState(p4)
                return zs == 2 || zs == 3
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return false
            }
        }

        @JvmStatic
        fun lg(p0: String?) {
            try {
                SLog.v(p0 ?: "null")
                return
            } catch (__e_v0_1: Throwable) {
                ex(__e_v0_1)
                return
            }
        }

        /** 长按前的判定：当前触摸命中的窗口是否处于迷你态（决定要不要弹叠层） */
        @JvmStatic
        fun lp(): Boolean {
            var v2_0 = 0
            var v0_1: Any? = null
            try {
                v0_1 = Tap.cap()
            } catch (__e_v0_0: Throwable) {
                ex(__e_v0_0)
                return false
            }
            if (v0_1 != null) {
                val v1 = Win.capTask(v0_1)
                if (v1 != null && isMini(v1)) v2_0 = 1
            }
            return v2_0 != 0
        }

        /**
         * 叠层窗口参数：type=2024（应用覆盖层）、flags=1312（NOT_TOUCH_MODAL | LAYOUT_IN_SCREEN |
         * LAYOUT_INSET_DECOR）、全屏、透明格式、不参与 insets。
         */
        @JvmStatic
        fun mkLp(): WindowManager.LayoutParams? {
            try {
                val v0_1 = WindowManager.LayoutParams()
                v0_1.type = 2024
                v0_1.flags = 1312
                v0_1.width = -1
                v0_1.height = -1
                v0_1.format = -3
                v0_1.setFitInsetsTypes(0)
                v0_1.setTitle("oupao_mini_ui")
                FlyS.trust2(v0_1)
                return v0_1
            } catch (__e_v1: Throwable) {
                return null
            }
        }

        /** 切换当前小窗 App 的静音：先取 task 的 uid，取不到再按包名反查 uid */
        @JvmStatic
        fun mute() {
            try {
                if (Cfg.muteDirect()) {
                    val v0_1 = task
                    if (v0_1 != null) {
                        val v1 = pkgOf(v0_1)
                        if (v1 == null) {
                            lg("MiniUI: mute bail: 无包名")
                        } else {
                            var v4_0 = Win.taskUid(v0_1)
                            if (v4_0 < 0) v4_0 = uidOf(v1)
                            if (v4_0 < 0) {
                                val v5_1 = StringBuilder()
                                v5_1.append("MiniUI: mute bail 无 uid pkg=")
                                v5_1.append(v1)
                                v5_1.append(" u=")
                                v5_1.append(v4_0)
                                lg(v5_1.toString())
                            } else {
                                val v5_4 = StringBuilder()
                                v5_4.append("MiniUI: mute uid=")
                                v5_4.append(v4_0)
                                v5_4.append(" pkg=")
                                v5_4.append(v1)
                                lg(v5_4.toString())
                                Mute.toggle(v4_0, v1)
                                muted = !muted
                            }
                        }
                    }
                }
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
        }

        /** 取 task 包名：taskPkg → affinity → baseIntent.component → baseIntent.getPackage */
        @JvmStatic
        fun pkgOf(p7: Any?): String? {
            var v0_0: Any? = null
            if (p7 != null) {
                val v0_1 = Win.taskPkg(p7)
                if (v0_1 == null) {
                    val v0_2 = Rt.get(p7, "affinity") as? String
                    if (v0_2 !is String) {
                        v0_0 = null
                        val v1_1 = Rt.callNoArg(p7, "getBaseIntent")
                        if (v1_1 != null) {
                            val v2_1 = Rt.callNoArg(v1_1, "getComponent")
                            if (v2_1 != null) {
                                Rt.callNoArg(v2_1, "getPackageName")
                                v0_0 = "getPackageName"
                                if ("getPackageName" !is String) {
                                    lg("MiniUI: pkgOf cmp.pkg 非字符串")
                                    v0_0 = null
                                }
                            } else {
                                lg("MiniUI: pkgOf cmp=null")
                            }
                            if (v0_0 == null) {
                                lg("MiniUI: pkgOf 用 baseIntent.getPackage")
                                val v1_2 = Rt.callNoArg(v1_1, "getPackage")
                                if (v1_2 is String) v0_0 = v1_2
                            }
                        } else {
                            lg("MiniUI: pkgOf bi=null")
                        }
                    } else {
                        lg("MiniUI: pkgOf by affinity")
                        return v0_2
                    }
                } else {
                    lg("MiniUI: pkgOf by taskPkg")
                    return v0_1
                }
            }
            return v0_0 as String?
        }

        /** 3171：竖屏双击小白条 → 把当前小窗吸附到最近的左/右边缘。 */
        @JvmStatic
        fun dockNow(): Boolean = dockTask(task, cap, 0)

        /** 3175：dir>0 贴右、dir<0 贴左、0 = 按离哪边近自动选 */
        @JvmStatic
        fun dockTask(t: Any?, c: Any?, dir: Int): Boolean {
            try {
                if (t == null) return false
                FlyH.dims()
                var sw = FlyH.sw
                val r = Rect()
                if (!rectOf(t, r)) return false
                if (sw <= 0) sw = r.right
                val toRight = if (dir > 0) 1 else if (dir < 0) 0 else if (r.centerX() > sw / 2) 1 else 0
                var sc2 = Hooks.scaleOf(t)
                if (sc2 <= 0f || sc2 > 1f) sc2 = 1f
                val bw = Math.round(r.width() / sc2)
                val bh = Math.round(r.height() / sc2)
                val cx = if (toRight != 0) sw - r.width() / 2 else r.width() / 2
                val left = cx - bw / 2
                val top = r.centerY() - bh / 2
                val nr = Rect(left, top, left + bw, top + bh)
                var ctrl: Any? = null
                if (c != null) ctrl = Rt.get(c, "mFlexibleTaskController")
                Hooks.applyMiniRect(nr, t, ctrl, sc2)
                lg("MiniUI: dock vis=" + r + " bounds=" + nr + " sw=" + sw + " sc=" + sc2)
                return true
            } catch (__e: Throwable) {
                ex(__e)
            }
            return false
        }

        /**
         * 取 task 的可见矩形写进 p7。
         * 缩放比在 (0,1) 之间时用 Hooks.shrinkTo 换算成「视觉矩形」，否则直接用 getBounds。
         * @return 是否成功取到
         */
        @JvmStatic
        fun rectOf(p6: Any?, p7: Rect?): Boolean {
            var v3 = 0
            try {
                if (p6 != null && p7 != null) {
                    val v0_4 = Rt.callNoArg(p6, "getBounds")
                    if (v0_4 is Rect) {
                        val v0_5 = v0_4
                        val v1_0 = Hooks.scaleOf(p6)
                        if (v1_0 > 0 && v1_0 < 1.0f) {
                            val v0_0 = Hooks.shrinkTo(v0_5, v1_0)
                            if (v0_0 != null) {
                                p7.set(v0_0)
                                v3 = 1
                            }
                        } else {
                            p7.set(v0_5)
                            v3 = 1
                        }
                    }
                }
            } catch (__e_v0_1: Throwable) {
                ex(__e_v0_1)
                return false
            }
            return v3 != 0
        }

        /**
         * 4467：底部上滑手势一开始，ROM 就会把迷你窗"收拢"回默认迷你尺寸（随后轮询再放大，
         * 就是用户看到的"缩一下再放大"）。在系统手势事件里把窗口同步钉回放大尺寸，
         * 绕过 restore 的 1500ms 冷却，25ms 节流。
         */
        @JvmStatic
        fun pin() {
            try {
                val s = sizeSession ?: return
                val t = s.owner
                val w = s.bigWidth
                if (!keepBig(t)) return
                val now = SystemClock.uptimeMillis()
                if (now - pinAt < 25L) return
                val cur = Rect()
                if (!rectOf(t, cur)) return
                if (cur.width() >= w - 16) return
                val ctrl = s.controller
                val bw = (Rt.callNoArg(t, "getBounds") as? Rect)?.width() ?: return
                if (bw <= 0) return
                val big = bigTarget(cur, t) ?: return
                pinAt = now
                Hooks.applyMiniRect(big, t, ctrl, big.width().toFloat() / bw.toFloat())
                lg("MiniUI: pin " + big)
            } catch (e: Throwable) {
                ex(e)
            }
        }

        /** 4467：记住每个窗口的迷你窗位置（tid → 可见矩形），窗口关闭时清除 */
        @JvmField
        val miniPos = java.util.HashMap<Int, Rect>()

        /** 4671：位置记录绑定的 Task 实例。系统会复用 taskId，只按 id 取会把上一扇窗的
         *  位置套到新开的窗口上（表现为"重新打开小窗后偏移到别处"）。 */
        private val miniPosTask = java.util.HashMap<Int, Any>()

        /** 4531：这扇小窗是从哪个角区菜单开的（tid → 1=左 2=右）；横屏转迷你落同侧 */
        @JvmField
        val openSides = java.util.HashMap<Int, Int>()

        @JvmStatic
        fun setOpenSide(tid: Int, side: Int) {
            if (tid <= 0 || (side != 1 && side != 2)) return
            if (openSides.size > 32) openSides.clear()
            openSides[tid] = side
        }

        /** 0 = 不是从角区菜单打开（或已忘记） */
        @JvmStatic
        fun openSideOf(t: Any?): Int {
            if (t == null) return 0
            val tid = runCatching { Win.taskId(t) }.getOrDefault(0)
            if (tid <= 0) return 0
            return openSides[tid] ?: 0
        }

        /** 记录一次迷你窗位置（仅"迷你尺寸"的矩形，拖动的最后一帧会成为最终值） */
        @JvmStatic
        fun rememberPos(t: Any?, r: Rect?) {
            try {
                if (!Cfg.miniKeepPos()) return
                if (t == null || r == null) return
                if (r.width() <= 0 || r.height() <= 0) return
                // 4526：用**该窗口布局宽的比例**判断迷你（横屏屏宽 2640，按屏宽 35% 会把正常小窗
                //   也当成迷你收进来，之后拿去当动画目标就是"跳顶部"）。迷你≈0.25~0.32，正常小窗≈0.8+
                val bw = (com.oupao.wiz.Rt.callNoArg(t, "getBounds") as? Rect)?.width() ?: 0
                if (bw <= 0) return
                if (r.width() > bw * 0.45f) return
                // 4523：只收**迷你态**（2=迷你 / 5=超小 / 8=ready）。
                val zs = Win.zoomState(t)
                if (zs != 2 && zs != 5 && zs != 8) return
                // 4526：屏外/越界矩形一律不收。横竖屏切换时 displayMetrics 可能还是旧方向，
                //   所以用长短边里的**较长边**做上界，避免把横屏合法矩形误判成越界。
                val c = Cfg.sysContext() ?: return
                val dm = c.resources.displayMetrics
                val maxDim = maxOf(dm.widthPixels, dm.heightPixels)
                if (maxDim <= 0) return
                if (r.left < 0 || r.top < 0 || r.right > maxDim || r.bottom > maxDim) return
                val tid = Win.taskId(t)
                if (tid <= 0) return
                if (miniPos.size > 32) {
                    miniPos.clear()
                    miniPosTask.clear()
                }
                miniPos[tid] = Rect(r)
                miniPosTask[tid] = t
            } catch (_: Throwable) {
            }
        }

        /** 取该窗口记住的迷你位置（越界/尺寸不对的记录直接丢弃，避免拿去当动画目标） */
        @JvmStatic
        fun posOf(t: Any?): Rect? {
            if (!Cfg.miniKeepPos() || t == null) return null
            val tid = Win.taskId(t)
            // 4671：只认**同一扇窗**（Task 实例）的记录，taskId 被系统复用时不串窗
            val owner = runCatching { miniPosTask[tid] }.getOrNull()
            if (owner == null || owner !== t) {
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                }
                return null
            }
            val r = runCatching { miniPos[tid] }.getOrNull() ?: return null
            // 4526：记录时按布局宽比例过滤；读取时再按当前窗口校验一次（旋转后布局宽会变）
            val bw = (com.oupao.wiz.Rt.callNoArg(t, "getBounds") as? Rect)?.width() ?: 0
            if (bw > 0 && r.width() > bw * 0.45f) {
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                }
                return null
            }
            val c = Cfg.sysContext() ?: return Rect(r)
            val dm = c.resources.displayMetrics
            val maxDim = maxOf(dm.widthPixels, dm.heightPixels)
            if (maxDim <= 0) return Rect(r)
            if (r.left < 0 || r.top < 0 || r.right > maxDim || r.bottom > maxDim) {
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                }
                return null
            }
            return Rect(r)
        }

        /** 窗口关闭：忘记它的迷你位置和来源侧别（下次重开必须回默认） */
        @JvmStatic
        fun clearPos(t: Any?) {
            if (t == null) return
            runCatching {
                val tid = Win.taskId(t)
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                    openSides.remove(tid)
                }
            }
        }

        /** 稳定 BIG 态才恢复 ROM 后续收拢；操作期由原生 spring 独占。 */
        @JvmStatic
        fun restore(caption: Any?, owner: Any?) {
            try {
                val s = sizeSession ?: return
                if (owner !== s.owner) return
                if (!validSession(s)) {
                    clearSession(s)
                    return
                }
                if (caption !== s.caption || !keepBig(owner)) return
                if (SystemClock.uptimeMillis() - lastAct < 1500L) return
                val current = Rect()
                if (!rectOf(owner, current) || current.width() >= s.bigWidth - 16) return
                val bounds = Rt.callNoArg(owner, "getBounds") as? Rect ?: return
                if (bounds.width() <= 0) return
                val target = bigTarget(current, owner) ?: return
                Hooks.applyMiniRect(target, owner, s.controller, target.width().toFloat() / bounds.width())
                lastAct = SystemClock.uptimeMillis()
            } catch (e: Throwable) {
                ex(e)
            }
        }

        @JvmStatic
        fun rm() {
            var v0_0: MiniView? = null
            try {
                v0_0 = v
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
            if (v0_0 != null && !on) {
                val v1_1 = wm
                if (v1_1 != null) {
                    v1_1.removeView(v0_0)
                    lg("MiniUI: rm")
                }
            }
        }

        /**
         * 显示叠层：取窗口当前可见矩形 → 建 View → 加窗 → 先缩小+透明再淡入。
         * 同时挂两条定时器：32ms 的跟随（tick）与 5000ms 的自动隐藏（hideR）。
         * 800ms 后仍未稳定则强制露面（若位置不成立则放弃本次露面，避免停在错位的矩形上）。
         */
        @JvmStatic
        fun show() {
            try {
                if (cap != null) {
                    val v0_3 = task
                    if (v0_3 != null && isMini(v0_3)) {
                        lg("show: 3mini ok")
                        build()
                        val v0_1 = v
                        if (v0_1 != null) {
                            lg("show: 4build ok")
                            val v1_2 = tmp
                            if (v1_2 != null) {
                                lg("show: 5tmp ok")
                                if (rectBest(task, v1_2)) {
                                    lg("show: 6rect ok")
                                    val v3_1 = isBig()
                                    bigger = v3_1
                                    v0_1.setState(muted, v3_1)
                                    v0_1.setMini(v1_2)
                                    if (on) {
                                        v0_1.alpha = 1.0f
                                        v0_1.scaleX = 1.0f
                                        v0_1.scaleY = 1.0f
                                        lg("MiniUI: show keep")
                                    } else {
                                        lg("show: 7isBig ok")
                                        val v3_5 = wm
                                        if (v3_5 == null) {
                                        } else {
                                            lg("show: 8wm ok")
                                            val v4_1 = mkLp()
                                            if (v4_1 == null) {
                                            } else {
                                                lg("show: 9lp ok")
                                                v3_5.addView(v0_1, v4_1)
                                                on = true
                                                buzz()
                                                v0_1.alpha = 0f
                                                v0_1.scaleX = 0.86f
                                                v0_1.scaleY = 0.86f
                                                v0_1.pivotX = v1_2.centerX().toFloat()
                                                v0_1.pivotY = v1_2.centerY().toFloat()
                                                revealed = false
                                                stableCnt = 0
                                                lastSig = 0L
                                                showAt = SystemClock.uptimeMillis()
                                                revealMinMs = 100L
                                                lastShownRect = Rect(v1_2)
                                                lg("MiniUI: revealMin=" + revealMinMs + " rect=" + v1_2)
                                                lg("MiniUI: show add")
                                                prev = null
                                                idle = 0
                                                for (d in longArrayOf(0, 50, 100, 160, 240, 340, 460, 600, 780, 1000, 1100)) {
                                                    resync(d)
                                                }
                                                v0_1.postDelayed({
                                                    if (!revealed) {
                                                        val rr = tmp
                                                        if (!hitOK(rr)) {
                                                            lg("MiniUI: 兜底位置不成立 → 放弃本次露面")
                                                            hide()
                                                            return@postDelayed
                                                        }
                                                        revealed = true
                                                        try {
                                                            if (rr != null) {
                                                                v0_1.pivotX = rr.centerX().toFloat()
                                                                v0_1.pivotY = rr.centerY().toFloat()
                                                            }
                                                        } catch (ignore: Throwable) {
                                                        }
                                                        v0_1.scaleX = 1.0f
                                                        v0_1.scaleY = 1.0f
                                                        v0_1.animate().alpha(1.0f).setDuration(120).start()
                                                        lg("MiniUI: 超时强制露面")
                                                    }
                                                }, 800)
                                            }
                                        }
                                    }
                                    v0_1.invalidate()
                                    val v0_4 = Hooks.main()
                                    if (v0_4 != null) {
                                        var v1_4 = tick
                                        if (v1_4 == null) {
                                            v1_4 = MiniR(2)
                                            tick = v1_4
                                        }
                                        v0_4.removeCallbacks(v1_4)
                                        v0_4.postDelayed(v1_4, 32)
                                        var v1_1 = hideR
                                        if (v1_1 == null) {
                                            v1_1 = MiniR(3)
                                            hideR = v1_1
                                        }
                                        v0_4.removeCallbacks(v1_1)
                                        v0_4.postDelayed(v1_1, 5000)
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
        }

        /** 同一 Task 的反向点击只更新期望，当前 set 结束后才启动下一次。 */
        @JvmStatic
        fun size() {
            val owner = task ?: return
            val caption = cap ?: return
            if (Looper.myLooper() != Looper.getMainLooper()) {
                Hooks.main()?.post { toggleSize(owner, caption) }
            } else toggleSize(owner, caption)
        }

        private fun toggleSize(owner: Any, caption: Any) {
            try {
                if (!Cfg.miniBig() || !isMini(owner) || Win.capTask(caption) !== owner) return
                bigOnVal = true
                bigOnAt = SystemClock.uptimeMillis()
                var s = sizeSession
                if (s != null && !validSession(s)) {
                    clearSession(s)
                    s = null
                }
                if (s != null && s.owner !== owner) {
                    // 全局保大只管理一个 owner；旧原生动画未结束时不并发另一个会话。
                    if (s.run != null) return
                    // 换窗前暂存旧窗的原始基线：回来再点大小仍应缩回它自己的迷你尺寸。
                    synchronized(savedSizes) {
                        savedSizes[s.id] = SavedSize(s.caption, s.controller, s.animator,
                            s.reboundSets, Rect(s.base), s.bigWidth, s.orientation, s.rotation,
                            s.phase == SizePhase.BIG)
                    }
                    clearSession(s)
                    s = null
                }
                if (s == null) {
                    val saved = savedFor(owner)
                    val controller = saved?.controller
                        ?: Rt.get(caption, "mFlexibleTaskController") ?: return
                    if (Rt.callNoArg(controller, "getInOrientationChanging") == true) return
                    val animator = saved?.animator ?: Rt.callNoArg(controller, "getAnimator") ?: return
                    val sets = saved?.reboundSets
                        ?: (Rt.get(animator, "mTaskIdToReboundSet") as? Map<Any?, Any?>) ?: return
                    val id = Win.taskId(owner)
                    if (id <= 0 || sets[id] != null) return
                    val base: Rect
                    var migratedBig = false
                    if (saved != null) {
                        base = Rect(saved.base)
                    } else {
                        base = Rect()
                        if (!rectOf(owner, base)) return
                        // 旧版本可能把放大后的几何留成新基线：按当前倍数同中心反推回默认迷你尺寸。
                        val k = Cfg.miniScale() / 100f
                        val hint = nativeMiniW
                        if (hint > 0 && k > 1.001f && base.width() > (hint * 1.08f).toInt()) {
                            val mw = Math.round(base.width() / k)
                            val mh = Math.round(base.height() / k)
                            val cx = base.centerX()
                            val cy = base.centerY()
                            base.set(cx - mw / 2, cy - mh / 2, cx + mw / 2, cy + mh / 2)
                            migratedBig = true
                        }
                    }
                    val big = saved?.bigWidth ?: Hooks.miniRect(base)?.width() ?: return
                    val rotation = saved?.rotation ?: rotationNow(owner)
                    if (rotation < 0) return
                    s = SizeSession(owner, id, caption, controller, animator, sets, Rect(base),
                        big, orientNow(), rotation)
                    if (saved != null) {
                        s.phase = if (saved.big) SizePhase.BIG else SizePhase.MINI
                        s.desiredBig = saved.big
                    } else if (migratedBig) {
                        s.phase = SizePhase.BIG
                        s.desiredBig = true
                    }
                    sizeSession = s
                }
                s.desiredBig = !s.desiredBig
                if (s.run == null) startSize(s, s.desiredBig)
            } catch (e: Throwable) {
                ex(e)
                val s = sizeSession
                if (s != null && s.owner === owner) {
                    // 异常不能留下 in-flight；基线仍可重试，保大先关闭。
                    s.run = null
                    s.phase = SizePhase.MINI
                }
            }
        }

        /** 3145：叠层立刻按当前窗口矩形重新对齐一次。 */
        @JvmStatic
        fun resync(p5: Long) {
            try {
                val v0 = Hooks.main() ?: return
                v0.postDelayed(MiniR(7), p5)
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /** 按下 caption：记下按下点与当时的可见矩形，作为拖动预测的基点。 */
        @JvmStatic
        fun dragDown(x: Float, y: Float) {
            try {
                dnX = x
                dnY = y
                val t = task ?: return
                val obs = Rect()
                if (!rectOf(t, obs)) return
                val now = SystemClock.uptimeMillis()
                if (obsLast == null) {
                    obsLast = Rect(obs)
                    obsAt = 0L
                } else if (obsLast != obs) {
                    obsLast = Rect(obs)
                    obsAt = now
                }
                val tid2 = tid
                if (predRect != null && predTid == tid2 && predAt > obsAt && now - predAt < 3000L) {
                    predBase = Rect(predRect)
                    predAt = now
                    lg("MiniUI: 长按续用拖动预测 " + predBase)
                } else {
                    predBase = obs
                    predRect = null
                }
                predX = x
                predY = y
                predTid = tid2
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /** 拖动中：窗口跟手指 1:1 平移 → 按位移推当前可见矩形。 */
        @JvmStatic
        fun dragMove(x: Float, y: Float) {
            try {
                if (on) {
                    val hx = x - dnX
                    val hy = y - dnY
                    if (Math.abs(hx) > 6f || Math.abs(hy) > 6f) hideKeepTrack()
                }
                if (predBase == null || task == null) return
                if (tid != predTid) return
                val dx = x - predX
                val dy = y - predY
                if (Math.abs(dx) < 6f && Math.abs(dy) < 6f) return
                dnX = x
                dnY = y
                var r = Rect(predBase)
                r.offset(Math.round(dx), Math.round(dy))
                val clamped = Hooks.clampRect(r)
                if (clamped != null) r = clamped
                predRect = r
                predAt = SystemClock.uptimeMillis()
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /** 取"当前可见矩形"：系统上报比预测新就用系统的，否则用预测的。 */
        @JvmStatic
        fun rectBest(t: Any?, out: Rect?): Boolean {
            try {
                val actual = out ?: return false
                if (!rectOf(t, actual)) return false
                val now = SystemClock.uptimeMillis()
                val observed = obsLast
                if (observed == null) {
                    obsLast = Rect(actual)
                    obsAt = now
                } else if (observed.left != actual.left || observed.top != actual.top ||
                    observed.right != actual.right || observed.bottom != actual.bottom
                ) {
                    observed.set(actual)
                    obsAt = now
                }
                if (predRect != null && predTid == Win.taskId(t) && predAt > obsAt && now - predAt < 3000L) {
                    actual.set(predRect!!)
                    if (now - predLogAt >= 1000L) {
                        predLogAt = now
                        lg("MiniUI: rectBest 用预测 " + actual + " (系统值还停在拖动前)")
                    }
                }
                return true
            } catch (__e: Throwable) {
                ex(__e)
                return false
            }
        }

        /** 叠层矩形至少要把"按下点"包住。 */
        @JvmStatic
        fun hitOK(r: Rect?): Boolean {
            try {
                if (dnX < 0f || dnY < 0f || r == null) return true
                return Rect(r.left - 12, r.top - 12, r.right + 12, r.bottom + 12)
                    .contains(dnX.toInt(), dnY.toInt())
            } catch (__e: Throwable) {
                return true
            }
        }

        /**
         * 首次露面判定：叠层贴到窗口当前矩形后，要求位置至少稳定 1 帧且矩形包住按下点才淡入。
         * 「信任拖动预测」时只需等 48ms，否则等 revealMinMs（首次 100ms / 默认 200ms）。
         */
        private fun syncRect(vv: MiniView, r: Rect) {
            vv.setMini(r)
            if (prev == null) prev = Rect(r) else prev!!.set(r)
            idle = 0
            val sig = (r.left.toLong() shl 48) xor (r.top.toLong() shl 32) xor
                    (r.right.toLong() shl 16) xor r.bottom.toLong()
            if (sig == lastSig) {
                stableCnt++
            } else {
                stableCnt = 0
                lastSig = sig
            }
            val trusted = predRect != null && predTid == tid && predAt > obsAt
            val need = if (trusted) 48L else revealMinMs
            if (!revealed && stableCnt >= 1 && hitOK(r) &&
                SystemClock.uptimeMillis() - showAt >= need
            ) {
                revealed = true
                vv.scaleX = 1.0f
                vv.scaleY = 1.0f
                vv.pivotX = r.centerX().toFloat()
                vv.pivotY = r.centerY().toFloat()
                vv.animate().alpha(1.0f).setDuration(120).start()
                lg("MiniUI: 位置稳定 → 淡入 " + r)
            }
        }

        @JvmStatic
        fun syncNow() {
            try {
                if (!on) return
                val t = task
                val vv = v
                val r = tmp
                if (t == null || vv == null || r == null) return
                if (rectBest(t, r)) syncRect(vv, r)
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /**
         * 32ms 跟随循环：叠层贴到窗口当前矩形；矩形变了 idle 递增、没变就归零
         * （外部据此判断窗口是否已静止）。每帧结束后重新 post 自己，直到 [hide] 移除回调。
         */
        @JvmStatic
        fun step() {
            try {
                if (on) {
                    val v0_1 = task
                    val v1_0 = v
                    val v2 = tmp
                    if (v0_1 != null && v1_0 != null && v2 != null && rectBest(v0_1, v2)) {
                        // 未露面时沿用 syncNow 的稳定判定，但复用本次已读取的矩形。
                        if (!revealed) syncRect(v1_0, v2) else v1_0.setMini(v2)
                        val v4_0 = prev
                        var v5_0 = 1
                        if (v4_0 != null) {
                            if (v2.left != v4_0.left) {
                                if (v2.top != v4_0.top) {
                                    if (v2.right != v4_0.right) {
                                        if (v2.bottom != v4_0.bottom) {
                                            v5_0 = 0
                                        }
                                    }
                                }
                            }
                        }
                        if (v4_0 == null) prev = Rect(v2) else v4_0.set(v2)
                        if (v5_0 == 0) idle = idle + 1 else idle = 0
                        val v6_4 = 32
                        val v0_2 = Hooks.main()
                        if (v0_2 != null) {
                            val v1_1 = tick
                            if (v1_1 != null) v0_2.postDelayed(v1_1, v6_4.toLong())
                        }
                    }
                }
            } catch (__e_v0_3: Throwable) {
                ex(__e_v0_3)
                return
            }
        }

        /** 包名查 uid：有 Context 走 PackageManager（含 instant app 兜底），没有就走进程表 / 包名列表 */
        @JvmStatic
        fun uidOf(p4: String?): Int {
            var v0_0 = 0
            try {
                if (p4 != null) {
                    var v1_2: Context? = FlyH.ctx
                    if (v1_2 == null) v1_2 = Cfg.sysContext()
                    if (v1_2 == null) {
                        v0_0 = UChk.procUid(p4)
                        if (v0_0 < 0) v0_0 = UChk.uidFromList(p4)
                    } else {
                        v0_0 = UChk.pmUid(v1_2, p4)
                        if (v0_0 < 0) {
                            v0_0 = UChk.aiUid(v1_2, p4)
                        }
                    }
                    val v1_1 = StringBuilder()
                    v1_1.append("MiniUI: uidOf ")
                    v1_1.append(p4)
                    v1_1.append(" -> ")
                    v1_1.append(v0_0)
                    lg(v1_1.toString())
                }
            } catch (__e_v1: Throwable) {
                lg("MiniUI: uidOf EX")
                return -1
            }
            return v0_0
        }
    }
}
