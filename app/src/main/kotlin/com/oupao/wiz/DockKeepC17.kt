package com.oupao.wiz

/**
 * 3377：C17 专用的「小窗贴边时继续播放 / 贴边小窗息屏后继续播放」。
 *
 * ## C16 与 C17 的差异（反编译 C17 services.jar / oplus-services.jar 实证）
 *
 * C16（SDK 36）的贴边/息屏暂停链路：
 *   - 贴边动画结束：`ExitFlexibleTaskToFloatStrategy.startToFloatAnimation()`
 *   - ActivityRecord.makeInvisible() → `TaskFragment.startPausing(Z, ActivityRecord, String)`
 *     → 4 参数重载
 *   - 息屏：`Task.goToSleepIfPossible` → `TaskFragment.sleepIfPossible`
 *     → `startPausing(Z, ActivityRecord, String)`
 *   - stop：`ActivityRecord.stopIfPossible()`
 *   所以 C16 的 Dock 挂 3 参数 / 4 参数 startPausing + stopIfPossible 就够了。
 *
 * C17（SDK 37，Android 17）新增了一个 **5 参数** 重载：
 *   `TaskFragment.startPausing(ZZ, ActivityRecord, ActivityRecord, String)`
 *   并且 `ActivityRecord.makeInvisible()` 在 RESUMED 状态下会先走
 *   `IActivityRecordExt.pauseSelfIfInvisibleResumedInFlexibleTask(TaskFragment, ActivityRecord)`，
 *   该方法 **直接调用 5 参数重载**（reason = "makeInvisible-invisibleResumed"），
 *   不再经过 C16 已挂的 3/4 参数入口 → 贴边时视频仍被 pause。
 *   5 参数重载是完整实现，不会回调 4 参数，所以 C16 的钩子拦不住。
 *
 * 另外 C17 的 `ActivityRecordExtImpl.pauseFlexibleResumedActivityIfNeeded`
 * 由 `ActivityRecord.addToStopping()` 调用（息屏/stop 链路），走 3 参数入口，
 * C16 的 3 参数钩子可以继续覆盖。
 *
 * ## 本文件的实现
 *   1. 复用 C16 已验证的标记/暂停 hook：`Dock.installC16Hooks()`；
 *   2. 新增 C17 的 5 参数 `startPausing` 钩子（贴边 makeInvisible 的真正入口）；
 *   3. 新增 `FloatHandleController.addFloatHandle` 钩子，按 FloatHandleInfo.taskId
 *      记录贴边任务（比只依赖 startToFloatAnimation 更早、更稳）；
 *   4. `isDocked()` 只认 `Dock.sTask` + taskId 是否还存在，不依赖
 *      `Hooks.sTask`（C17 贴边后 caption 可能释放 → 旧判断会误清）。
 */
object DockKeepC17 {

    /** C17 的 ActivityRecord class（解锁恢复时反射 resumeTopActivityInnerLocked 用） */
    @Volatile
    @JvmField
    var sActCls: Class<*>? = null

    // ---------- 贴边持久化（redock，参照 FreeShift 的 redock_execution） ----------

    /** FloatHandleController 实例（addFloatHandle 是实例方法） */
    @Volatile
    private var fcInstance: Any? = null

    /** 每个 taskId 最近一次 createFloatHandleInfo 产出的 FloatHandleInfo（重贴边要用） */
    private val infoByTid = HashMap<Int, Any?>()

    /** 当前仍有浮标的 taskId */
    private val liveHandles = java.util.HashSet<Int>()

    /** 息屏期间把浮标丢了、等亮屏补回来 */
    @Volatile
    private var lostWhileOffTid: Int = 0

    /** FloatHandleController.FLAG_ADD_FLOAT 的值（运行时读取） */
    @Volatile
    private var flagAddFloat: Int = -1

    /** 由 addFloatHandle / createFloatHandleInfo 钩子缓存控制器 */
    @JvmStatic
    fun onController(c: Any?) {
        if (c != null) fcInstance = c
    }

    /** createFloatHandleInfo 的 after 钩子把 info 缓存下来（按 tid） */
    @JvmStatic
    fun cacheInfo(tid: Int, info: Any?) {
        if (tid == 0 || info == null) return
        infoByTid[tid] = info
        liveHandles.add(tid)
    }

    /**
     * C17 的“当前贴边任务”判断。
     *
     * 不能用 `Hooks.task()`：C17 贴边后 caption 可能被释放，Hooks.sTask 会变 null。
     * 这里用 Dock.mark 记录的 task + taskId 查找，任务真的被移除才清除。
     */
    @JvmStatic
    fun isDocked(task: Any?): Boolean {
        try {
            if (task == null || Dock.sTask == null) {
                return false
            }
            if (!Win.sameTask(Dock.sTask, task)) {
                Dock.sMiss = 0
                return false
            }
            // 贴边窗口虽然不可见，但 Task 必须还在任务栈里；否则是旧状态。
            if (Dock.sId != 0 && FlyH.taskById(Dock.sId) == null) {
                SLog.i("DockKeepC17 自动清除(窗口已不在)")
                Dock.clear("DockKeepC17 自动清除(窗口已不在)")
                return false
            }
            Dock.sMiss = 0
            return true
        } catch (t: Throwable) {
            return false
        }
    }

    /**
     * 安装 C17 版的「贴边保活 / 息屏保活」。
     *
     * @return 本函数实际挂上的 hook 数
     */
    @JvmStatic
    fun install(cl: ClassLoader?): Int {
        val before = XBridge.hookCount

        // 1) C16 已验证的 3/4 参数 startPausing、stopIfPossible、
        //    以及 startToFloatAnimation / onFloatOpenAnimationStartInner 标记。
        try {
            Dock.installC16Hooks(cl)
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: 安装 C16 基础 hook 异常", t)
        }

        // 2) C17 新增：5 参数 startPausing（makeInvisible 直调，C16 的 3/4 参数覆盖不到）
        hookPause5(cl)

        // 3) C17 贴边浮标出现时记录任务（补充 startToFloatAnimation 的时机）
        hookAddFloatHandle(cl)
        hookCreateFloatHandleInfo(cl)

        // 4) 解锁恢复：息屏时按开关暂停了贴边任务，解锁后系统不会自动恢复
        //    （浮标不是前台任务），这里在解锁/亮屏后手动 resume。
        hookUnlock(cl)
        hookKeyguard(cl)
        hookScreenAwake(cl)

        // 5) 贴边持久化：记录浮标生命周期 + 息屏期间不许推进 STOPPING
        hookRemoveFloat(cl)
        hookAddToStopping(cl)
        readAddFlag(cl)

        val n = XBridge.hookCount - before
        SLog.i("DockKeepC17: 安装完成 hooks=" + n)
        return n
    }

    /** C17：FloatHandleController.createFloatHandleInfo(FlexibleTaskInfo, int, int, Task) */
    private fun hookCreateFloatHandleInfo(cl: ClassLoader?): Boolean {
        try {
            val fhc = Rt.cls(cl, "com.android.server.wm.FloatHandleController")
            val fti = Rt.cls(cl, "com.android.server.wm.FlexibleTaskInfo")
            val task = Rt.cls(cl, "com.android.server.wm.Task")
            if (fhc == null || fti == null || task == null) {
                SLog.i("DockKeepC17: createFloatHandleInfo 依赖类缺失")
                return false
            }
            val m = Rt.method(fhc, "createFloatHandleInfo", arrayOf<Class<*>>(fti, Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!, task))
            if (m == null) {
                SLog.i("DockKeepC17: 未找到 createFloatHandleInfo")
                return false
            }
            XBridge.hookMethod(m, `DockKeepC17$T`())
            SLog.i("DockKeepC17: 已挂 createFloatHandleInfo")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookCreateFloatHandleInfo 异常", t)
            return false
        }
    }

    /** C17：解锁后恢复贴边任务（keyguardGoingAway 回调 → 延迟 resume） */
    private fun hookUnlock(cl: ClassLoader?): Boolean {
        try {
            sActCls = Rt.cls(cl, "com.android.server.wm.ActivityRecord")
            val atms = Rt.cls(cl, "com.android.server.wm.ActivityTaskManagerService")
            if (atms == null) {
                SLog.i("DockKeepC17: ActivityTaskManagerService 缺失")
                return false
            }
            val m = Rt.method(atms, "keyguardGoingAway", arrayOf<Class<*>>(Int::class.javaPrimitiveType!!))
            if (m == null) {
                SLog.i("DockKeepC17: 未找到 keyguardGoingAway")
                return false
            }
            XBridge.hookMethod(m, `DockKeepC17$K`())
            SLog.i("DockKeepC17: 已挂 keyguardGoingAway(解锁恢复)")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookUnlock 异常", t)
            return false
        }
    }

    /** C17：OPLUS 自己的锁屏状态回调（keyguardShowing=false 即解锁） */
    private fun hookKeyguard(cl: ClassLoader?): Boolean {
        try {
            val ftc = Rt.cls(cl, "com.android.server.wm.FlexibleTaskController")
            if (ftc == null) {
                SLog.i("DockKeepC17: FlexibleTaskController 缺失")
                return false
            }
            val m = Rt.method(ftc, "notifyKeyguardStateChanged", arrayOf<Class<*>>(Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!))
            if (m == null) {
                SLog.i("DockKeepC17: 未找到 notifyKeyguardStateChanged")
                return false
            }
            XBridge.hookMethod(m, `DockKeepC17$K2`())
            SLog.i("DockKeepC17: 已挂 notifyKeyguardStateChanged(解锁恢复)")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookKeyguard 异常", t)
            return false
        }
    }

    /** C17：亮屏回调（无锁屏时靠这条） */
    private fun hookScreenAwake(cl: ClassLoader?): Boolean {
        try {
            val atms = Rt.cls(cl, "com.android.server.wm.ActivityTaskManagerService")
            if (atms == null) {
                return false
            }
            val m = Rt.method(atms, "onScreenAwakeChanged", arrayOf<Class<*>>(Boolean::class.javaPrimitiveType!!))
            if (m == null) {
                SLog.i("DockKeepC17: 未找到 onScreenAwakeChanged")
                return false
            }
            XBridge.hookMethod(m, `DockKeepC17$S`())
            SLog.i("DockKeepC17: 已挂 onScreenAwakeChanged(亮屏恢复)")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookScreenAwake 异常", t)
            return false
        }
    }

    /** 解锁回调：只有「息屏时按开关暂停」的场景才需要恢复 */
    @JvmStatic
    fun onUnlock() {
        try {
            if (!Cfg.isC17()) {
                return
            }
            // screenKeep 开：息屏时没暂停（播放没断），不需要 resume；
            // 但 ROM 可能在息屏链路把浮标撤了 → 亮屏时补回贴边（redock）。
            if (Cfg.screenKeep()) {
                redockIfLost()
                return
            }
            if (keyguardLocked()) {
                SLog.i("DockKeepC17: onUnlock 亮屏但仍锁屏，等待解锁")
                return
            }
            val id = Dock.sId
            SLog.i("DockKeepC17: onUnlock 触发 id=" + id + " screenKeep=" + Cfg.screenKeep())
            if (id == 0) {
                return
            }
            val h = Hooks.main()
            if (h == null) {
                return
            }
            h.postDelayed({ resumeDocked(id) }, 600L)
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: onUnlock 异常", t)
        }
    }

    /** 当前是否仍锁屏（system_server 里通过 KeyguardManager 判断） */
    private fun keyguardLocked(): Boolean {
        try {
            val c = Ctx.get()
            if (c == null) {
                return false
            }
            val km = c.getSystemService(android.content.Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
            return km != null && km.isKeyguardLocked
        } catch (t: Throwable) {
            return false
        }
    }

    /** 恢复暂停前的非全屏 bounds（贴边小窗尺寸/位置） */
    private fun restoreBounds(task: Any?) {
        try {
            val b = Rt.get(task, "mLastNonFullscreenBounds")
            SLog.i("DockKeepC17: restoreBounds lastNonFull=" + b)
            if (b is android.graphics.Rect) {
                Rt.callLoose(task, "resize", arrayOf<Any?>(b, 2, false))
                SLog.i("DockKeepC17: 已恢复 bounds=" + b)
            }
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: restoreBounds 异常", t)
        }
    }

    /** 对贴边 Task 调 resumeTopActivityInnerLocked，把它从 PAUSED 拉回 RESUMED */
    private fun resumeDocked(id: Int) {
        try {
            val task = FlyH.taskById(id)
            if (task == null) {
                Dock.clear("DockKeepC17 解锁时窗口已不在")
                return
            }
            if (Dock.sTask != null && !Win.sameTask(Dock.sTask, task)) {
                return
            }
            val ar = Win.taskAct(task)
            if (ar != null) {
                val state = Rt.callNoArg(ar, "getState")
                if (state != null && "RESUMED" == state.toString()) {
                    SLog.i("DockKeepC17: 解锁恢复跳过(已 RESUMED) tid=" + id)
                    return
                }
            }
            val m = Rt.method(task.javaClass, "resumeTopActivityInnerLocked", arrayOf<Class<*>>(sActCls!!, android.app.ActivityOptions::class.java, Boolean::class.javaPrimitiveType!!))
            val ret = Rt.invoke(m, task, arrayOf<Any?>(null, null, false))
            restoreBounds(task)
            SLog.i("DockKeepC17: 解锁恢复 tid=" + id + " ret=" + ret + " state=" +
                (if (ar == null) "null" else java.lang.String.valueOf(Rt.callNoArg(ar, "getState"))))
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: 解锁恢复异常 tid=" + id, t)
        }
    }

    /** C17：`TaskFragment.startPausing(ZZ, ActivityRecord, ActivityRecord, String)Z` */
    private fun hookPause5(cl: ClassLoader?): Boolean {
        try {
            val tf = Rt.cls(cl, "com.android.server.wm.TaskFragment")
            val ar = Rt.cls(cl, "com.android.server.wm.ActivityRecord")
            if (tf == null || ar == null) {
                SLog.i("DockKeepC17: 5参数 startPausing 依赖类缺失")
                return false
            }
            val m = Rt.method(tf, "startPausing", arrayOf<Class<*>>(Boolean::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!, ar, ar, String::class.java))
            if (m == null) {
                SLog.i("DockKeepC17: 未找到 5参数 startPausing")
                return false
            }
            XBridge.hookMethod(m, `Dock$C7`())
            SLog.i("DockKeepC17: 已挂 5参数 startPausing")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookPause5 异常", t)
            return false
        }
    }

    /** C17：FloatHandleController.addFloatHandle(FloatHandleInfo, int, boolean) */
    private fun hookAddFloatHandle(cl: ClassLoader?): Boolean {
        try {
            val fhc = Rt.cls(cl, "com.android.server.wm.FloatHandleController")
            val info = Rt.cls(cl, "com.android.server.wm.floathandle.FloatHandleInfo")
            if (fhc == null || info == null) {
                SLog.i("DockKeepC17: FloatHandleController 依赖类缺失")
                return false
            }
            val m = Rt.method(fhc, "addFloatHandle", arrayOf<Class<*>>(info, Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!))
            if (m == null) {
                SLog.i("DockKeepC17: 未找到 addFloatHandle")
                return false
            }
            XBridge.hookMethod(m, `DockKeepC17$H`())
            SLog.i("DockKeepC17: 已挂 addFloatHandle")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookAddFloatHandle 异常", t)
            return false
        }
    }

    /** C17：removeFloatHandleInner(int taskId, boolean, int) —— 记录"息屏期间浮标被撤" */
    private fun hookRemoveFloat(cl: ClassLoader?): Boolean {
        try {
            val fhc = Rt.cls(cl, "com.android.server.wm.FloatHandleController") ?: return false
            val m = Rt.methodByName(fhc, "removeFloatHandleInner", 3) ?: run {
                SLog.i("DockKeepC17: 未找到 removeFloatHandleInner(3)")
                return false
            }
            XBridge.hookMethod(m, object : XMH() {
                override fun beforeHookedMethod(p: XMP) {
                    try {
                        val tid = (p.args.getOrNull(0) as? Number)?.toInt() ?: return
                        liveHandles.remove(tid)
                        if (tid != Dock.sId || Dock.sTask == null) return
                        val off = Dock.screenOff()
                        SLog.i("DockKeepC17: 浮标被移除 tid=$tid screenOff=$off")
                        if (off) lostWhileOffTid = tid
                    } catch (ignore: Throwable) {
                    }
                }
            })
            SLog.i("DockKeepC17: 已挂 removeFloatHandleInner")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookRemoveFloat 异常", t)
            return false
        }
    }

    /** C17：ActivityRecord.addToStopping(Z, String) —— 息屏期间给贴边任务一个"最短契约" */
    private fun hookAddToStopping(cl: ClassLoader?): Boolean {
        try {
            val ar = Rt.cls(cl, "com.android.server.wm.ActivityRecord") ?: return false
            val m = Rt.methodByName(ar, "addToStopping", 2) ?: run {
                SLog.i("DockKeepC17: 未找到 addToStopping(2)")
                return false
            }
            XBridge.hookMethod(m, object : XMH() {
                override fun beforeHookedMethod(p: XMP) {
                    try {
                        if (!Dock.keepOn() || !Dock.screenOff()) return
                        val t = Win.actTask(p.thisObject) ?: return
                        if (Dock.sTask == null || !Win.sameTask(Dock.sTask, t)) return
                        p.setResult(null)
                        SLog.i("DockKeepC17: addToStopping 契约拦下 tid=${Win.taskId(t)}")
                    } catch (ignore: Throwable) {
                    }
                }
            })
            SLog.i("DockKeepC17: 已挂 addToStopping(契约)")
            return true
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: hookAddToStopping 异常", t)
            return false
        }
    }

    /** 读取 FloatHandleController.FLAG_ADD_FLOAT（重贴边时传的 flag） */
    private fun readAddFlag(cl: ClassLoader?) {
        try {
            val fhc = Rt.cls(cl, "com.android.server.wm.FloatHandleController") ?: return
            val f = fhc.getDeclaredField("FLAG_ADD_FLOAT").apply { isAccessible = true }
            flagAddFloat = f.getInt(null)
            SLog.i("DockKeepC17: FLAG_ADD_FLOAT=$flagAddFloat")
        } catch (t: Throwable) {
            SLog.i("DockKeepC17: 读 FLAG_ADD_FLOAT 失败 " + t.javaClass.simpleName)
        }
    }

    /**
     * 重新贴边：息屏期间 ROM 撤掉了浮标、亮屏时任务还在 → 用之前缓存的
     * FloatHandleInfo 重新 addFloatHandle。
     *
     * 只在 screenKeep 开启（也就是"息屏保播放"路径）且确实是息屏期间丢的才做，
     * 用户主动打开/拖出（会先走 Dock.clear）不会触发。
     */
    @JvmStatic
    fun redockIfLost() {
        try {
            if (!Cfg.isC17() || !Dock.keepOn()) return
            if (lostWhileOffTid == 0) return
            val tid = Dock.sId
            if (tid == 0 || tid != lostWhileOffTid) return
            val task = FlyH.taskById(tid) ?: run {
                lostWhileOffTid = 0
                return
            }
            if (Dock.sTask != null && !Win.sameTask(Dock.sTask, task)) {
                lostWhileOffTid = 0
                return
            }
            val fc = fcInstance ?: run {
                SLog.i("DockKeepC17: redock 缺 controller")
                return
            }
            // 浮标还在就不用补
            val exists = runCatching {
                Rt.callLoose(fc, "getFloatHandleInfo", arrayOf<Any?>(tid))
            }.getOrNull()
            if (exists != null) {
                liveHandles.add(tid)
                lostWhileOffTid = 0
                return
            }
            val info = infoByTid[tid] ?: run {
                SLog.i("DockKeepC17: redock 无缓存 info tid=$tid")
                return
            }
            val m = Rt.methodByName(fc.javaClass, "addFloatHandle", 3) ?: return
            val flag = if (flagAddFloat >= 0) flagAddFloat else 1
            val ret = Rt.invoke(m, fc, arrayOf<Any?>(info, flag, true))
            liveHandles.add(tid)
            lostWhileOffTid = 0
            SLog.i("DockKeepC17: redock 重新贴边 tid=$tid flag=$flag ret=$ret")
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: redock 异常", t)
        }
    }
}
