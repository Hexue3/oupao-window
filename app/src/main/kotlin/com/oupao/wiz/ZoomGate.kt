package com.oupao.wiz

import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import java.lang.reflect.Method
import java.util.Collections

/**
 * 名称：小窗开窗总调度（串行化 + 数量上限收敛）
 *
 * 进程/调用方：system_server（挂在 WMS / ATMS 上），由 FlyH、Sug、通知气泡等调用 [request]。
 * 关键点：上限为 1 时"先关后开"串行执行；状态只在主线程读写；
 *        关旧窗优先走 ROM 的柔性退场，以保留退场动画。
 */
object ZoomGate {
    fun interface Opener {
        fun open()
    }

    const val DUP_WINDOW_MS = 3000L
    const val CLOSE_DEDUP_MS = 1500L

    class Req(
        @JvmField val pkg: String?,
        @JvmField val user: Int,
        @JvmField val opener: Opener,
        /** 4531：这次开窗来自哪个角区菜单：1=左 2=右 0=不是菜单（横屏转迷你时按它落同侧） */
        @JvmField val side: Int = 0
    ) {
        /** 406x：900ms 还没看到小窗时允许重试一次 */
        @JvmField var retried: Boolean = false
    }

    /**
     * 单飞状态：sBusy 期间后来的请求只保留最新一条（sPending），
     * 避免连点/连发时同时开出好几扇小窗。
     */
    @JvmField var sPending: Req? = null
    @JvmField var sBusy: Boolean = false
    @JvmField var sBusyPkg: String? = null
    @JvmField var sBusyUser: Int = -1
    @JvmField var sBusyAt: Long = 0L

    /** 去重：同一个 task 在 CLOSE_DEDUP_MS 内只关一次（close / closeToBack 两条路都会走到） */
    @JvmField var lastClosedTid: Int = 0
    @JvmField var lastClosedAt: Long = 0L

    /** 最近一次正常小窗的 Task bounds */
    @JvmField var sGoodBounds: Rect? = null
    /** 正常小窗的缩放比（退场后用来复位残留的迷你缩放） */
    @JvmField var sGoodScale: Float = 0f
    @JvmField var sGoodScreenW: Int = -1
    @JvmField var sGoodScreenH: Int = -1

    /** 3466：每次执行递增 */
    @JvmField var sSeq: Long = 0L

    /** 唯一入口 */
    @JvmStatic
    fun request(pkg: String?, user: Int, opener: Opener, side: Int = 0) {
        // 上限不是 1 时不需要串行，直接开；但仍要切到主线程，
        // 因为调用方可能来自 binder / 工作线程，而窗口操作只在主线程安全。
        if (!Cfg.zoomMaxSingle()) {
            val h0 = Hooks.main()
            if (h0 != null && Looper.myLooper() != Looper.getMainLooper()) {
                h0.post { opener.open() }
            } else {
                opener.open()
            }
            return
        }
        val h = Hooks.main()
        if (h == null) {
            opener.open()
            return
        }
        h.post {
            try {
                onRequest(Req(pkg, user, opener, side))
            } catch (t: Throwable) {
                SLog.e("Gate: 请求处理异常 pkg=" + pkg, t)
                sBusy = false
                sPending = null
            }
        }
    }

    private fun onRequest(r: Req) {
        val now = SystemClock.uptimeMillis()
        // 同一个包正在开窗时又来的请求：短时间内视为重复点击，直接丢弃
        if (sBusy && r.pkg != null && r.pkg == sBusyPkg &&
            (r.user < 0 || sBusyUser < 0 || r.user == sBusyUser) &&
            now - sBusyAt < DUP_WINDOW_MS
        ) {
            SLog.i("Gate: 丢弃重复请求(正在开) " + r.pkg)
            return
        }
        if (focusLive(r.pkg, r.user)) return
        // 忙：只记住最新一条，等 finish() 里接着执行
        if (sBusy) {
            sPending = r
            SLog.i("Gate: 忙，暂存最新请求 " + r.pkg)
            return
        }
        if (restoreExisting(r)) return
        execute(r)
    }

    private fun execute(r: Req) {
        sBusy = true
        sBusyPkg = r.pkg
        sBusyUser = r.user
        sBusyAt = SystemClock.uptimeMillis()
        val h = Hooks.main()
        if (h == null) {
            r.opener.open()
            finish()
            return
        }
        val seq = ++sSeq
        h.post {
            val open = Runnable {
                try {
                    r.opener.open()
                } catch (t: Throwable) {
                    SLog.e("Gate: 开窗异常 " + r.pkg, t)
                }
                finish()
                postOpenCheck(r, seq)
            }
            val closed = closeOthersLive(r.pkg, r.user)
            if (closed > 0) waitOthersGone(r.pkg, r.user, open) else open.run()
        }
    }

    /** 开窗成功后 900ms 记录 bounds + 兜底收敛 */
    private fun postOpenCheck(r: Req, seq: Long) {
        val h = Hooks.main() ?: return
        h.postDelayed({
            if (seq != sSeq) return@postDelayed
            val t = findLiveTask(r.pkg, r.user)
            if (t == null) {
                if (Hooks.closeCoolingPkg(r.pkg)) {
                    SLog.i("Gate: 900ms 未见小窗，但刚被关闭 → 不重试 " + r.pkg)
                    return@postDelayed
                }
                if (!r.retried) {
                    r.retried = true
                    SLog.i("Gate: 900ms 未见小窗 → 重试 " + r.pkg)
                    onRequest(r)
                } else {
                    SLog.i("Gate: 重试后仍未见小窗 " + r.pkg)
                }
                return@postDelayed
            }
            noteGoodBounds(t)
            // 4531：记下这扇窗是从哪个角区菜单开的 → 横屏转迷你时落在同一侧
            if (r.side == 1 || r.side == 2) {
                runCatching { MiniUI.setOpenSide(Win.taskId(t), r.side) }
            }
            trimToMax(Win.taskId(t))
        }, 900L)
    }

    /** 固定先关后开：等其它可见小窗都消失（最多 220ms）再执行 then。 */
    private fun waitOthersGone(pkg: String?, user: Int, then: Runnable) {
        val h = Hooks.main()
        if (h == null) {
            then.run()
            return
        }
        val start = SystemClock.uptimeMillis()
        val poll = arrayOfNulls<Runnable>(1)
        poll[0] = Runnable {
            val spent = SystemClock.uptimeMillis() - start
            if (!hasOtherLive(pkg, user) || spent >= 220L) {
                SLog.i("Gate: 旧窗已清(" + spent + "ms) → 再开新窗 " + pkg)
                then.run()
            } else {
                h.postDelayed(poll[0]!!, 16L)
            }
        }
        h.post(poll[0]!!)
    }

    /** 3870：关闭除目标包以外的活小窗 */
    private fun closeOthersLive(pkg: String?, user: Int): Int {
        var n = 0
        try {
            val live = liveWindows()
            SLog.r("Gate", "closeOthersLive live=" + live.size + " pkg=" + pkg + " before=" + sBusy, 800L)
            for (t in live) {
                if (matches(t, pkg, user)) continue
                val tid = Win.taskId(t)
                if (tid <= 0) continue
                if (closeToBack(t)) n++
            }
        } catch (ignore: Throwable) {
        }
        return n
    }

    private fun hasOtherLive(pkg: String?, user: Int): Boolean {
        try {
            for (t in liveWindows()) {
                if (matches(t, pkg, user)) continue
                val zs = Win.zoomState(t)
                if (zs != 0 && zs != 4) return true
            }
        } catch (ignore: Throwable) {
        }
        return false
    }

    /** 系统横幅 / 通知中心开的小窗事后收敛 */
    @JvmStatic
    fun trimExternal() {
        try {
            if (!Cfg.zoomMaxSingle()) return
            val live = liveWindows()
            if (live.size <= 1) return
            var keep = focusedTaskId()
            if (keep <= 0) {
                for (t in live) {
                    val id = Win.taskId(t)
                    if (id > keep) keep = id
                }
            }
            sortOldestFirst(live)
            var closed = 0
            for (t in live) {
                if (live.size - closed <= 1) break
                val tid = Win.taskId(t)
                if (tid <= 0 || tid == keep) continue
                if (closeToBack(t)) closed++
            }
            if (closed > 0) SLog.i("Gate: 系统窗收敛 closed=" + closed + " keep=" + keep)
        } catch (ignore: Throwable) {
        }
    }

    private fun finish() {
        sBusy = false
        sBusyPkg = null
        sBusyUser = -1
        val next = sPending
        sPending = null
        if (next != null) {
            SLog.i("Gate: 执行排队请求 " + next.pkg)
            execute(next)
        }
    }

    /** 开窗后：收敛到 want，保留刚打开的那扇（keepId）+ 焦点窗口。 */
    private fun trimToMax(keepIdIn: Int): Int {
        try {
            if (!Cfg.zoomMaxOn()) return 0
            val want = Cfg.zoomMax()
            if (want <= 0) return 0
            val live = liveWindows()
            if (live.size <= want) {
                if (SLog.dbgOn()) {
                    SLog.v("Gate: 收敛检查 live=" + live.size + " want=" + want + " → 正常")
                }
                return 0
            }
            var keepId = keepIdIn
            if (keepId <= 0) keepId = focusedTaskId()
            sortOldestFirst(live)
            var closed = 0
            for (t in live) {
                if (live.size - closed <= want) break
                val tid = Win.taskId(t)
                if (keepId > 0 && tid == keepId) continue
                if (closeToBack(t)) closed++
            }
            SLog.i("Gate: 收敛 closed=" + closed + " live=" + live.size + " want=" + want + " keep=" + keepId)
            return closed
        } catch (ignore: Throwable) {
            return 0
        }
    }

    /** startZoomWindow 的返回码语义：0/2/3 都是成功 */
    @JvmStatic
    fun zoomRetOk(ret: Any?): Boolean {
        if (ret !is Number) return true
        val code = ret.toInt()
        return code == 0 || code == 2 || code == 3
    }

    /** C17 通知气泡打开小窗时的默认 LaunchBounds */
    @JvmStatic
    fun notificationLaunchBounds(): Rect? {
        try {
            if (!Cfg.isC17()) return null
            val dm: DisplayMetrics = Cfg.sysContext()!!.resources.displayMetrics
            val w = dm.widthPixels
            val h = dm.heightPixels
            if (w <= 0 || h <= 0) return null
            synchronized(ZoomGate::class.java) {
                if (sGoodBounds != null && sGoodScreenW == w && sGoodScreenH == h) {
                    return Rect(sGoodBounds)
                }
            }
            if (w < h) {
                val left = Math.round(w * 0.101f)
                val top = Math.round(h * 0.115f)
                return Rect(left, top, left + w, top + Math.round(h * 0.819f))
            }
        } catch (ignore: Throwable) {
        }
        return null
    }

    /** 记录一次正常小窗的 Task bounds */
    @JvmStatic
    fun noteGoodBounds(task: Any?) {
        try {
            val b = taskBounds(task) ?: return
            val dm: DisplayMetrics = Cfg.sysContext()!!.resources.displayMetrics
            val w = dm.widthPixels
            val h = dm.heightPixels
            if (w <= 0 || h <= 0) return
            val bw = b.width()
            val bh = b.height()
            if (bw < w * 0.75f || bh < h * 0.45f) return
            synchronized(ZoomGate::class.java) {
                sGoodBounds = Rect(b)
                sGoodScreenW = w
                sGoodScreenH = h
                val s = runCatching { Hooks.scaleOf(task) }.getOrDefault(0f)
                if (s > 0.05f && s < 0.99f) sGoodScale = s
            }
        } catch (ignore: Throwable) {
        }
    }

    private fun taskBounds(task: Any?): Rect? {
        try {
            val b = Rt.callNoArg(task, "getBounds")
            return if (b is Rect) Rect(b) else null
        } catch (ignore: Throwable) {
            return null
        }
    }

    /** 全屏应用转小窗前，先关掉上一个小窗 */
    @JvmStatic
    fun preCloseForFullscreenToZoom(keepTid: Int): Int {
        try {
            if (!Cfg.zoomMaxSingle()) return 0
            val live = liveWindows()
            if (live.isEmpty()) return 0
            sortOldestFirst(live)
            for (t in live) {
                val tid = Win.taskId(t)
                if (tid <= 0 || tid == keepTid) continue
                if (closeAnimated(t)) {
                    SLog.i("Gate: 全屏→小窗 先关旧窗 tid=" + tid + "（等退场结束再转）")
                    return tid
                }
            }
        } catch (ignore: Throwable) {
        }
        return 0
    }

    const val EXIT_WAIT_MS = 1000L
    const val IDLE_WAIT_MS = 240L
    const val EXIT_POLL_MS = 40L

    /** 等旧窗的退场过渡真正结束再执行 then */
    @JvmStatic
    fun whenOldClosed(tid: Int, gen: Int, then: Runnable) {
        val h = Hooks.main()
        if (h == null) {
            then.run()
            return
        }
        val start = SystemClock.uptimeMillis()
        h.post { pollOldClosed(tid, gen, then, start) }
    }

    private fun pollOldClosed(tid: Int, gen: Int, then: Runnable, start: Long) {
        if (gen != FlyH.zoomGen) {
            SLog.i("Gate: 等旧窗退场时已被后一次呼出取代 tid=" + tid)
            return
        }
        val waited = SystemClock.uptimeMillis() - start
        val task = FlyH.taskById(tid)
        val exited = task == null || !taskVisible(task) || Win.zoomState(task) == 0
        val idle = !transitionBusy(task)
        if (exited && idle || waited >= EXIT_WAIT_MS) {
            SLog.i("Gate: 旧窗退场" + (if (exited && idle) "结束" else "等超时") +
                    " " + waited + "ms tid=" + tid + " exited=" + exited + " idle=" + idle)
            then.run()
            return
        }
        val h = Hooks.main()
        if (h == null) {
            then.run()
            return
        }
        h.postDelayed({ pollOldClosed(tid, gen, then, start) }, EXIT_POLL_MS)
    }

    /** 没有旧窗时，若 ROM 还有正在播的过渡，也稍等一下再发起。 */
    @JvmStatic
    fun whenTransitionsIdle(gen: Int, then: Runnable) {
        if (!transitionBusy(null)) {
            then.run()
            return
        }
        val h = Hooks.main()
        if (h == null) {
            then.run()
            return
        }
        val start = SystemClock.uptimeMillis()
        h.post { pollIdle(gen, then, start) }
    }

    private fun pollIdle(gen: Int, then: Runnable, start: Long) {
        if (gen != FlyH.zoomGen) {
            SLog.i("Gate: 等过渡空闲时已被后一次呼出取代")
            return
        }
        val waited = SystemClock.uptimeMillis() - start
        if (!transitionBusy(null) || waited >= IDLE_WAIT_MS) {
            if (waited > EXIT_POLL_MS) SLog.i("Gate: 过渡空闲 等了 " + waited + "ms")
            then.run()
            return
        }
        val h = Hooks.main()
        if (h == null) {
            then.run()
            return
        }
        h.postDelayed({ pollIdle(gen, then, start) }, EXIT_POLL_MS)
    }

    /** ROM 是否还有 collecting / playing / queued 的窗口过渡 */
    @JvmStatic
    fun transitionBusy(anyTask: Any?): Boolean {
        try {
            var tc = if (anyTask != null) Rt.get(anyTask, "mTransitionController") else null
            if (tc == null) {
                val t = FlyH.topTask()
                if (t != null) tc = Rt.get(t, "mTransitionController")
            }
            if (tc == null) return false
            if (Rt.get(tc, "mCollectingTransition") != null) return true
            if (nonEmpty(Rt.get(tc, "mPlayingTransitions"))) return true
            if (nonEmpty(Rt.get(tc, "mQueuedTransitions"))) return true
        } catch (ignore: Throwable) {
        }
        return false
    }

    private fun nonEmpty(list: Any?): Boolean =
        list is Collection<*> && !list.isEmpty()

    /** 关旧窗但保留 ROM 的退场动画 */
    private fun closeAnimated(task: Any?): Boolean {
        try {
            if (task == null) return false
            val tid = Win.taskId(task)
            if (tid <= 0) return false
            val now = SystemClock.uptimeMillis()
            if (tid == lastClosedTid && now - lastClosedAt < CLOSE_DEDUP_MS) return false
            val ctrl = flexibleController() ?: return false
            val strat = Rt.cls(Hooks.CL, "com.android.server.wm.ExitFlexibleTaskToBackStrategy")
                ?: return false
            var st = Rt.newInstance(strat, arrayOf<Any?>(task, true))
            if (st == null) st = Rt.newInstance(strat, arrayOf<Any?>(task, true, false, false))
            if (st == null) return false
            Rt.callLoose(st, "setSourceFrom", arrayOf<Any?>(512))
            Rt.callLoose(ctrl, "exitFlexibleTaskWindowInnerLocked", arrayOf<Any?>(st))
            lastClosedTid = tid
            lastClosedAt = now
            try { ContactBar.onZoomClosed(tid) } catch (ignore: Throwable) {
            }
            SLog.i("Gate: 已先关旧窗 tid=" + tid)
            return true
        } catch (ignore: Throwable) {
            return false
        }
    }

    /** 该应用已经有普通小窗 → 提到前台 */
    private fun focusLive(pkg: String?, user: Int): Boolean {
        try {
            if (pkg == null) return false
            for (t in liveWindows()) {
                if (!matches(t, pkg, user)) continue
                // 迷你/贴边态交给 restoreExisting 切回小窗，这里只处理本来就是小窗的
                if (Win.zoomState(t) != 1) continue
                val tid = Win.taskId(t)
                val c = Class.forName("android.app.ActivityTaskManager")
                val svc = Rt.invoke(Rt.methodByName(c, "getService", 0), null, null)
                Rt.callLoose(svc, "moveTaskToFront", arrayOf<Any?>(tid, 0, null))
                SLog.i("Gate: 已有小窗 → 聚焦 tid=" + tid + " pkg=" + pkg)
                return true
            }
        } catch (t: Throwable) {
            SLog.e("Gate: 聚焦失败 pkg=" + pkg, t)
        }
        return false
    }

    /**
     * 该应用已有迷你/贴边/悬浮窗时，让 ROM 把它切回默认小窗并置前，
     * 不关掉重开 —— 省掉一次任务销毁/重建，也保留应用状态。
     * switchState(task, 1, …) 的 1 就是 ROM 里的"默认小窗"状态。
     */
    private fun restoreExisting(r: Req): Boolean {
        val pkg = r.pkg ?: return false
        try {
            // 贴边任务不在普通任务枚举里，先直接按包名查浮标列表
            val fhc = floatHandleController()
            val info = floatInfoFor(fhc, pkg, r.user)
            if (info != null) {
                // 走和手动点浮标完全相同的入口：FloatHandleView.startFlexibleFreeformFromHandleView。
                // 它比 startActivityByFloatInfo 多了前置检查/动画状态处理，少走一步白条就会跟错帧。
                var done = false
                runCatching {
                    val mgr = Rt.callNoArg(fhc, "getFloatManager")
                    val view = mgr?.let { Rt.callNoArg(it, "getView") }
                    if (view != null) {
                        val m = view.javaClass.getDeclaredMethod(
                            "startFlexibleFreeformFromHandleView", info.javaClass, String::class.java
                        )
                        m.isAccessible = true
                        m.invoke(view, info, "onSingleTapUp")
                        done = true
                    }
                }.onFailure { SLog.e("Gate: 浮标恢复入口失败", it) }
                if (!done) {
                    Rt.callLoose(fhc, "startActivityByFloatInfo", arrayOf<Any?>(info, "onSingleTapUp"))
                }
                SLog.i("Gate: 贴边浮标 → 恢复小窗 pkg=" + pkg)
                Hooks.main()?.postDelayed({
                    if (floatInfoFor(fhc, pkg, r.user) != null) {
                        SLog.i("Gate: 贴边恢复未生效 → 重开 pkg=" + pkg)
                        execute(r)
                    }
                }, 600L)
                return true
            }
            val cand = LinkedHashSet<Any>()
            for (t in liveWindows()) if (matches(t, pkg, r.user)) cand.add(t)
            Hooks.allRootTasks()?.forEach { if (it != null && matches(it, pkg, r.user)) cand.add(it) }
            for (t in cand) {
                val zs = Win.zoomState(t)
                if (zs == 0 || zs == 1 || zs == 9) continue
                val ctrl = flexibleController() ?: continue
                val tid = Win.taskId(t)
                Rt.callLoose(ctrl, "switchState", arrayOf<Any?>(t, 1, "oupao"))
                val c = Class.forName("android.app.ActivityTaskManager")
                val svc = Rt.invoke(Rt.methodByName(c, "getService", 0), null, null)
                Rt.callLoose(svc, "moveTaskToFront", arrayOf<Any?>(tid, 0, null))
                SLog.i("Gate: 已有迷你窗 → 切回小窗 tid=" + tid + " zs=" + zs)
                // 切不回来（例如 caption 已释放）就按原流程重开，避免什么都不发生
                Hooks.main()?.postDelayed({
                    if (Win.zoomState(t) != 1) {
                        SLog.i("Gate: 切回小窗未生效 → 重开 tid=" + tid)
                        execute(r)
                    }
                }, 450L)
                return true
            }
        } catch (t: Throwable) {
            SLog.e("Gate: 切回小窗失败 pkg=" + pkg, t)
        }
        return false
    }

    /** 贴边浮标列表里按包名+用户找一条 */
    private fun floatInfoFor(fhc: Any?, pkg: String?, user: Int): Any? {
        if (fhc == null || pkg == null) return null
        val list = Rt.callNoArg(fhc, "getFloatHandleInfoList") as? List<*> ?: return null
        return list.firstOrNull { o ->
            if (o == null) return@firstOrNull false
            val p = Rt.get(o, "packageName") as? String
            val u = (Rt.get(o, "userId") as? Number)?.toInt() ?: 0
            p == pkg && (user < 0 || u == user)
        }
    }

    /** 贴边浮标控制器（FloatHandleController 单例） */
    private fun floatHandleController(): Any? = runCatching {
        val cls = Rt.cls(Hooks.CL, "com.android.server.wm.FloatHandleController") ?: return null
        Rt.invoke(Rt.methodByName(cls, "getInstance", 0), null, null)
    }.getOrNull()

    private fun findLiveTask(pkg: String?, user: Int): Any? {
        try {
            if (pkg == null) return null
            for (t in liveWindows()) {
                if (matches(t, pkg, user)) return t
            }
        } catch (ignore: Throwable) {
        }
        return null
    }

    /** 当前真实可见的小窗任务 */
    @JvmStatic
    fun liveWindows(): ArrayList<Any> {
        val out = ArrayList<Any>()
        val seen = HashSet<Int>()
        try {
            val all = Hooks.allRootTasks()
            if (all != null) {
                for (t in all) addLive(out, seen, t)
            }
        } catch (ignore: Throwable) {
        }
        try {
            val svc = atms()
            val list = Rt.callLoose(svc, "getTasks", arrayOf<Any?>(30))
            if (list is List<*>) {
                for (info in list) {
                    val ido = Rt.get(info, "taskId")
                    if (ido !is Number) continue
                    val id = ido.toInt()
                    if (seen.contains(id)) continue
                    addLive(out, seen, FlyH.taskById(id))
                }
            }
        } catch (ignore: Throwable) {
        }
        return out
    }

    private fun addLive(out: ArrayList<Any>, seen: HashSet<Int>, t: Any?) {
        if (t == null) return
        val id = Win.taskId(t)
        if (id <= 0) return
        if (Hooks.isDockedZoom(t)) return
        if (!isFlexibleWindow(t)) return
        if (!taskVisible(t)) return
        if (!seen.add(id)) return
        out.add(t)
    }

    /** ROM 自己的"这是小窗"判定；取不到时退回 zoomState */
    private fun isFlexibleWindow(t: Any?): Boolean {
        try {
            val ctrl = flexibleController()
            if (ctrl != null) {
                val list = Rt.get(ctrl, "mFlexibleTasks")
                if (list is List<*>) return list.contains(t)
                val r = Rt.callLoose(ctrl, "isFlexibleTaskAndHasCaption", arrayOf<Any?>(t))
                if (r is Boolean) return r
            }
        } catch (ignore: Throwable) {
        }
        return Win.zoomState(t) != 0
    }

    private fun taskVisible(t: Any?): Boolean {
        try {
            val r = Rt.callNoArg(t, "isVisible")
            if (r is Boolean) return r
        } catch (ignore: Throwable) {
        }
        return true
    }

    /**
     * FlexibleWindowManagerService 的 controller 实例。
     *
     * trimExternal 每秒扫一次 liveWindows，每个任务都会问「是不是灵活窗口」；
     * 原来每次都 Class.forName + 反射 getInstance + getFlexibleTaskController。
     * 服务实例在 system_server 生命周期内稳定，缓存到进程结束。
     */
    @Volatile
    private var fwmController: Any? = null

    @JvmStatic
    fun flexibleController(): Any? {
        val cached = fwmController
        if (cached != null) {
            return cached
        }
        try {
            val svcCls = Rt.cls(Hooks.CL, "com.android.server.wm.FlexibleWindowManagerService")
                ?: return null
            val gi = Rt.methodByName(svcCls, "getInstance", 1)
            val svc = if (gi == null) null else Rt.invoke(gi, null, arrayOf<Any?>(null))
            val c = Rt.callNoArg(svc, "getFlexibleTaskController") ?: return null
            fwmController = c
            return c
        } catch (ignore: Throwable) {
            return null
        }
    }

    private fun focusedTaskId(): Int {
        try {
            val svc = atms() ?: return -1
            val info = Rt.callNoArg(svc, "getFocusedRootTaskInfo")
            val id = Rt.get(info, "taskId")
            return if (id is Number) id.toInt() else -1
        } catch (ignore: Throwable) {
            return -1
        }
    }

    private fun matches(t: Any?, pkg: String?, user: Int): Boolean {
        if (t == null || pkg == null) return false
        if (pkg != Win.taskPkg(t)) return false
        val tu = Win.taskUid(t) / 100000
        return if (user >= 0) tu == user else tu == 0
    }

    private fun sortOldestFirst(live: ArrayList<Any>) {
        Collections.sort(live) { a, b -> Integer.compare(Win.taskId(a), Win.taskId(b)) }
    }

    /** 关掉指定小窗 */
    @JvmStatic
    fun close(task: Any?): Boolean {
        try {
            if (task == null) return false
            val tid = Win.taskId(task)
            if (tid <= 0) return false
            val now = SystemClock.uptimeMillis()
            if (tid == lastClosedTid && now - lastClosedAt < CLOSE_DEDUP_MS) return false
            val a = atms()
            var r: Any? = null
            if (a != null) {
                val rm: Method? = Rt.method(a.javaClass, "removeTask", arrayOf<Class<*>>(Integer.TYPE))
                if (rm != null) r = Rt.invoke(rm, a, arrayOf<Any?>(tid))
            }
            val ok = r is Boolean && r
            if (ok) {
                lastClosedTid = tid
                lastClosedAt = now
                try { HandBar.onZoomClosed(tid) } catch (ignore: Throwable) {
                }
                try { ContactBar.onZoomClosed(tid) } catch (ignore: Throwable) {
                }
                SLog.i("Gate: 已移除旧窗 tid=" + tid + " pkg=" + Win.taskPkg(task))
                return true
            }
            SLog.i("Gate: removeTask 未生效 tid=" + tid + " ret=" + r + " → 退回柔性退场")
            return closeViaStrategy(task, tid, now)
        } catch (e: Throwable) {
            SLog.e("Gate: 移除旧窗失败", e)
            return false
        }
    }

    /** 限制=1 连续切换：把旧小窗退回后台，保留 task/应用进程 */
    private fun closeToBack(task: Any?): Boolean {
        try {
            if (task == null) return false
            val tid = Win.taskId(task)
            if (tid <= 0) return false
            val now = SystemClock.uptimeMillis()
            if (tid == lastClosedTid && now - lastClosedAt < CLOSE_DEDUP_MS) return false
            if (closeViaStrategy(task, tid, now)) {
                SLog.i("Gate: 退后台(保留 task) tid=" + tid + " pkg=" + Win.taskPkg(task))
                return true
            }
            SLog.i("Gate: 柔性退场不可用 → removeTask tid=" + tid)
            return close(task)
        } catch (e: Throwable) {
            SLog.e("Gate: 退后台失败", e)
            return false
        }
    }

    /** 退回路径：ROM 原生的柔性退场 */
    private fun closeViaStrategy(task: Any?, tid: Int, now: Long): Boolean {
        try {
            val ctrl = flexibleController() ?: return false
            val strat = Rt.cls(Hooks.CL, "com.android.server.wm.ExitFlexibleTaskToBackStrategy")
                ?: return false
            // 保持原来的快速退场（不插转场），残留缩放值在退场后单独复位。
            var st = Rt.newInstance(strat, arrayOf<Any?>(task, true, false, false))
            if (st == null) st = Rt.newInstance(strat, arrayOf<Any?>(task, true))
            if (st == null) return false
            Rt.callLoose(st, "setSourceFrom", arrayOf<Any?>(512))
            // 先作废白条会话，再退场：退场会释放 caption，若此时会话还活着，
            // "从没显示过"的白条会在重建回调里被重挂出来（迷你窗本来就没有白条，
            // 残留的就是这一根）。普通小窗的条已经显示过，所以不会走到这条重挂路径。
            try { HandBar.onZoomClosed(tid) } catch (ignore: Throwable) {
            }
            try { ContactBar.onZoomClosed(tid) } catch (ignore: Throwable) {
            }
            Rt.callLoose(ctrl, "exitFlexibleTaskWindowInnerLocked", arrayOf<Any?>(st))
            clearZoomStateIfExited(task, tid)
            resetStaleScale(task, tid)
            lastClosedTid = tid
            lastClosedAt = now
            SLog.i("Gate: 已柔性退场 tid=" + tid)
            return true
        } catch (ignore: Throwable) {
            return false
        }
    }

    /** 3476：退场后清掉 TaskExt 里残留的 mFlexibleZoomState */
    private fun clearZoomStateIfExited(task: Any?, tid: Int) {
        try {
            if (task == null) return
            val ctrl = flexibleController() ?: return
            val list = Rt.get(ctrl, "mFlexibleTasks")
            if (list !is List<*>) return
            if (list.contains(task)) return
            val w = Rt.callNoArg(task, "getWrapper")
            val ext = Rt.callNoArg(w, "getExtImpl") ?: return
            val cur = Rt.callNoArg(ext, "getFlexibleZoomState")
            val zs = if (cur is Number) cur.toInt() else 0
            if (zs == 0) return
            Rt.callLoose(ext, "setFlexibleZoomState", arrayOf<Any?>(0))
            SLog.i("Gate: 已清残留小窗状态 tid=" + tid + " was=" + zs)
        } catch (ignore: Throwable) {
        }
    }

    /**
     * 快速退场不会做几何复位，任务的 bounds/scale 会停在迷你档；
     * 下次复用这个任务开窗就变成"迷你尺寸"或"底部半屏"。
     * 退场后把 bounds 和缩放都写回最近一次正常小窗的值。
     */
    private fun resetStaleScale(task: Any?, tid: Int) {
        try {
            if (task == null) return
            val goodB = synchronized(ZoomGate::class.java) { sGoodBounds?.let { Rect(it) } }
            val good = synchronized(ZoomGate::class.java) { sGoodScale }
            if (goodB != null && goodB.width() > 0) {
                val cur = taskBounds(task)
                if (cur != null && cur != goodB) {
                    Rt.callLoose(task, "resize", arrayOf<Any?>(Rect(goodB), 2, false))
                    SLog.i("Gate: 复位残留位置 tid=" + tid + " " + cur + " -> " + goodB)
                }
            }
            if (good <= 0.05f || good >= 0.99f) return
            val w = Rt.callNoArg(task, "getWrapper") ?: return
            val ext = Rt.callNoArg(w, "getExtImpl") ?: return
            val curS = (Rt.callNoArgQ(ext, "getScale") as? Number)?.toFloat() ?: return
            if (curS >= good * 0.95f) return
            Rt.callLoose(ext, "setScale", arrayOf<Any?>(good))
            Rt.callLoose(ext, "setCurrentScale", arrayOf<Any?>(good))
            SLog.i("Gate: 复位残留缩放 tid=" + tid + " " + curS + " -> " + good)
        } catch (ignore: Throwable) {
        }
    }

    /** system_server 内的 ATMS 实例 */
    private fun atms(): Any? {
        try {
            val w = Hooks.wms()
            var a = Rt.get(w, "mAtms")
            if (a == null) a = Rt.get(w, "mAtmService")
            return a
        } catch (ignore: Throwable) {
            return null
        }
    }
}
