package com.oupao.wiz

import android.os.Binder
import android.os.SystemClock
import android.view.InputChannel
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent

/**
 * system_server 的角区防滚通道。菜单仍由 WMS 旁听驱动；
 * monitor 使用主 Looper，兼容三参及旧版 monitorGestureInput 签名。
 * pilfer 只代表本次调用完成，不能阻止 ROM 随后重新注入一条流。
 */
object CornerPilfer {

    private const val MONITOR_NAME = "Oupao-corner"

    /** 监视通道是否已经建好 */
    @Volatile
    var active: Boolean = false
        private set

    /** 本通道最近一次收到事件的时刻（诊断用） */
    @Volatile
    var lastEvAt: Long = 0L
        private set

    /** 本通道累计收到多少事件 */
    @Volatile
    private var seen = 0L

    /** 抢流发生的时刻（uptimeMillis，0 = 没有）；300ms 内不重复抢 */
    @Volatile
    private var pilferedAt: Long = 0L

    private fun pilferedRecently(now: Long): Boolean =
        pilferedAt != 0L && now - pilferedAt < 300L

    private var monitor: Any? = null
    private var pilferMethod: java.lang.reflect.Method? = null
    private var receiver: InputEventReceiver? = null

    // 只用于"何时抢流"的最小几何状态
    private var tracking = false
    private var side = 0
    private var downX = 0f
    private var downY = 0f
    private var pointerId = -1
    private var postPilfer = 0

    private var injectionHooked = false
    private var systemUiUid = -1

    /** monitorToken 必须保活：它死了 IMS 会把通道一起回收 */
    private var token: Binder? = null

    @Volatile
    private var retried = 0

    @JvmStatic
    fun start() {
        if (active) return
        val ok = tryStart()
        if (!ok && retried < 40) {
            retried++
            // 不要用主线程重试：Binder.getCallingUid() 在 Binder 事务里会读到调用方的 uid，
            // MONITOR_INPUT 的权限检查会因此误判。独立线程 + clearCallingIdentity 双保险。
            runCatching {
                val t = java.lang.Thread {
                    try {
                        Thread.sleep(2000L)
                    } catch (_: Throwable) {
                    }
                    runCatching { start() }
                }
                t.name = "Oupao-corner-retry"
                t.isDaemon = true
                t.start()
            }.onFailure { SLog.e("CornerPilfer: 重试排队失败", it) }
        }
    }

    @Synchronized
    private fun tryStart(): Boolean {
        if (active) return true
        val created = acquire() ?: return false
        val channel = runCatching {
            created.javaClass.getMethod("getInputChannel").invoke(created) as InputChannel
        }.onFailure { SLog.e("CornerPilfer: getInputChannel 失败", it) }.getOrNull() ?: run {
            SLog.e("CornerPilfer: " + created.javaClass.name + " 没有 InputChannel", null)
            return false
        }
        // 4.0-4287：接收器挂**主线程 Looper**（Free 的 InputMonitorCompat.getInputReceiver 同款；
        //   本机实测 HandlerThread 上抢流后收不到后续事件）。
        pilferMethod = runCatching {
            created.javaClass.getMethod("pilferPointers").apply { isAccessible = true }
        }.getOrNull()
        val looper = runCatching { Hooks.main()?.looper }.getOrNull() ?: android.os.Looper.getMainLooper()
        receiver = object : InputEventReceiver(channel, looper) {
            override fun onInputEvent(event: InputEvent) {
                try {
                    (event as? MotionEvent)?.let { handle(it) }
                } catch (ex: Throwable) {
                    SLog.e("CornerPilfer: 事件异常", ex)
                } finally {
                    finishInputEvent(event, false)
                }
            }
        }
        runCatching {
            receiver?.javaClass?.getMethod("setBatchingEnabled", Boolean::class.javaPrimitiveType)
                ?.invoke(receiver, false)
        }
        monitor = created
        active = true
        SLog.i(
            "CornerPilfer: 已启动 monitor=" + created.javaClass.name + " ch=" + channel.name
        )
        return true
    }

    private fun acquire(): Any? {
        val wms = runCatching { Hooks.wms() }.getOrNull() ?: FlyH.wms ?: run {
            SLog.r("r-pilfer-nw", "CornerPilfer: WMS 还没捕获到，稍后重试", 10000L)
            return null
        }
        val ims = fieldOf(wms, "mInputManager") ?: fieldOf(wms, "mBaseIms") ?: run {
            SLog.e("CornerPilfer: " + wms.javaClass.name + " 里没有 mInputManager", null)
            return null
        }
        installInjectionHook(ims.javaClass)
        // 1) 三参数（本机唯一存在的那个）
        findMethod(ims.javaClass, "monitorGestureInput", 3)?.let { m ->
            val r = invokeIms(ims, m, true)
            if (r != null) return r
        }
        // 2) 两参数／一参数（跨版本兼容）
        findMethod(ims.javaClass, "monitorGestureInput", 2)?.let { m ->
            val r = invokeIms(ims, m, false)
            if (r != null) return r
        }
        findMethod(ims.javaClass, "monitorGestureInput", 1)?.let { m ->
            val r = invokeIms(ims, m, false)
            if (r != null) return r
        }
        SLog.e(
            "CornerPilfer: " + ims.javaClass.name + " 拿不到 InputMonitor；候选=" +
                ims.javaClass.declaredMethods.filter { it.name.contains("monitor", true) }
                    .joinToString(",") { it.name + "/" + it.parameterCount },
            null
        )
        return null
    }

    private fun installInjectionHook(cls: Class<*>) {
        if (injectionHooked) return
        var c: Class<*>? = cls
        var method: java.lang.reflect.Method? = null
        while (c != null && method == null) {
            method = c.declaredMethods.firstOrNull {
                it.name == "injectInputEventToTarget" &&
                    it.parameterTypes.contentEquals(arrayOf(InputEvent::class.java,
                        Integer.TYPE, Integer.TYPE)) && it.returnType == java.lang.Boolean.TYPE
            }
            c = c.superclass
        }
        val m = method ?: return
        injectionHooked = XBridge.hookMethod(m, object : XMH() {
            override fun beforeHookedMethod(param: XMP) {
                val e = param.args.getOrNull(0) as? MotionEvent ?: return
                if (e.edgeFlags and CornerInput.REPLAY_EDGE == 0) return
                val ctx = Cfg.sysContext() ?: return
                if (systemUiUid < 0) systemUiUid = runCatching {
                    ctx.packageManager.getApplicationInfo("com.android.systemui", 0).uid
                }.getOrDefault(-1)
                val uid = Binder.getCallingUid()
                if (systemUiUid < 0 || uid != systemUiUid || Binder.getCallingPid() == android.os.Process.myPid()) return
                val packages = ctx.packageManager.getPackagesForUid(uid) ?: return
                if (packages.size != 1 || packages[0] != "com.android.systemui") return
                if (CornerInput.suppressReplay(e)) param.setResult(true)
            }
        }) != null
        SLog.i("CornerPilfer: IMS replay hook=$injectionHooked method=${m.declaringClass.name}")
    }

    private fun invokeIms(ims: Any, m: java.lang.reflect.Method, three: Boolean): Any? {
        runCatching { m.isAccessible = true }
        val ident = runCatching { Binder.clearCallingIdentity() }.getOrDefault(0L)
        try {
            val r = if (three) {
                val b = Binder()
                token = b
                m.invoke(ims, b, MONITOR_NAME, 0)
            } else {
                m.invoke(ims, MONITOR_NAME, 0)
            }
            if (r == null) {
                SLog.e("CornerPilfer: monitorGestureInput/" + m.parameterCount + " 返回 null", null)
            }
            return r
        } catch (t: Throwable) {
            SLog.e("CornerPilfer: monitorGestureInput/" + m.parameterCount + " 失败", t)
            token = null
            return null
        } finally {
            runCatching { Binder.restoreCallingIdentity(ident) }
        }
    }

    private fun findMethod(cls: Class<*>, name: String, params: Int): java.lang.reflect.Method? {
        var c: Class<*>? = cls
        while (c != null) {
            val hit = c.declaredMethods.firstOrNull { it.name == name && it.parameterCount == params }
            if (hit != null) return hit
            c = c.superclass
        }
        return null
    }

    private fun fieldOf(inst: Any, name: String): Any? {
        var c: Class<*>? = inst.javaClass
        var depth = 0
        while (c != null && depth < 8) {
            val f = runCatching { c!!.getDeclaredField(name) }.getOrNull()
            if (f != null) {
                runCatching { f.isAccessible = true }
                return runCatching { f.get(inst) }.getOrNull()
            }
            c = c.superclass
            depth++
        }
        return null
    }

    private fun displayMetricsNow(): android.util.DisplayMetrics =
        Cfg.sysContext()?.resources?.displayMetrics
            ?: android.content.res.Resources.getSystem().displayMetrics

    private fun handle(e: MotionEvent) {
        if (!e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return
        CornerInput.observe(e, monitor = true)
        if (e.edgeFlags and CornerInput.REPLAY_EDGE != 0) return
        lastEvAt = SystemClock.uptimeMillis()
        if (seen == 0L && e.actionMasked == MotionEvent.ACTION_DOWN) {
            SLog.i("CornerPilfer: 监视通道已通，收到首个事件")
        }
        seen++
        if (pilferedAt != 0L) postPilfer++
        decidePilfer(e)
    }

    /**
     * 位移达到"这确实是一条角区呼出手势"时抢流，唯一目的是让底层 App 不再滚。
     * 抢流后本通道还能不能继续收事件，由上面挂主线程 Looper 保证（4287 验证点）。
     */
    private fun decidePilfer(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = false
                side = 0
                pointerId = -1
                postPilfer = 0
                // 每条原始流独立决定抢流；回注已在 IMS 入口按原流身份处理。
                pilferedAt = 0L
                if (e.pointerCount != 1) return
                if (e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) return
                if (runCatching { CornerGesture.blockedNow() }.getOrDefault(false)) return
                if (runCatching { CornerGesture.ocrBusy() }.getOrDefault(false)) return
                val dm = displayMetricsNow()
                val sd = FlyGeom.side(
                    e.rawX, e.rawY,
                    dm.widthPixels.toFloat(), dm.heightPixels.toFloat(),
                    FlyS.radiusNow().toFloat(), FlyS.lrNow()
                )
                if (sd == FlyGeom.SIDE_NONE) return
                side = sd
                pointerId = e.getPointerId(0)
                downX = e.rawX
                downY = e.rawY
                tracking = true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!tracking) return
                if (e.pointerCount != 1 || e.getPointerId(0) != pointerId) {
                    tracking = false
                    return
                }
                if (runCatching { CornerGesture.blockedNow() }.getOrDefault(false)) {
                    tracking = false
                    return
                }
                if (runCatching { CornerGesture.ocrBusy() }.getOrDefault(false)) {
                    tracking = false
                    return
                }
                val dm = displayMetricsNow()
                var slop = 8.0f * dm.density
                runCatching {
                    Cfg.sysContext()?.let { slop = android.view.ViewConfiguration.get(it).scaledTouchSlop.toFloat() }
                }
                val x = e.rawX
                val y = e.rawY
                val claimed = FlyGeom.claimed(side, downX, downY, x, y, slop, dm.density)
                // 只有两轴都达标的真·角区手势才抢流。
                // 带内普通竖向拖动/长按漂移不抢：那样会掐断其他输入旁听者（如大爆炸）的指针流。
                if (claimed) pilferNow()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (pilferedAt != 0L) {
                    SLog.i("CornerPilfer: 抢流后本通道又收到 " + postPilfer + " 条事件")
                }
                tracking = false
                side = 0
                pointerId = -1
                // 只有真正的 UP 才算手势结束；CANCEL 可能是抢流副本
                if (e.actionMasked == MotionEvent.ACTION_UP) pilferedAt = 0L
            }
        }
    }

    private fun pilferNow() {
        val now = SystemClock.uptimeMillis()
        if (pilferedRecently(now)) return
        val mon = monitor ?: return
        val pm = pilferMethod ?: return
        if (seen <= 1L) {
            SLog.r("r-pilfer-dead", "CornerPilfer: 监视通道没有事件，跳过抢流", 10000L)
            return
        }
        val ok = runCatching { pm.invoke(mon); true }
            .onFailure { SLog.e("CornerPilfer: pilferPointers 失败", it) }
            .getOrDefault(false)
        if (!ok) return
        pilferedAt = now
        postPilfer = 0
        tracking = false
        SLog.i(
            "CornerPilfer: 已抢流 side=" + side + " d=" + downX.toInt() + "," + downY.toInt() +
                " seen=" + seen
        )
    }
}
