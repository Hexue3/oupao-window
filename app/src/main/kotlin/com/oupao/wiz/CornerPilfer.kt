package com.oupao.wiz

import android.os.Binder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.InputChannel
import android.view.InputDevice
import android.view.InputEvent
import android.view.InputEventReceiver
import android.view.MotionEvent

/**
 * 名称：角区抢流监视通道（InputMonitor）
 *
 * 进程／调用方：system_server
 *
 * 只做一件事：申请一条手势监视通道（monitorGestureInput），位移达到"这确实是一条角区
 * 呼出手势"的判据时 `pilferPointers()` 抢流，让底层 App 不再跟着滚。
 *
 * **不驱动菜单**：菜单的事件源是 WMS 旁听（`PointerEventDispatcher0`，`SPY|DO_NOT_PILFER`），
 * 抢流打断不了它。所以这里抢流成功与否、之后本通道还收不收事件，都不影响菜单。
 * （4.0-4285~4292 曾用本通道驱动菜单，边缘起手时抢流会把整条流掐断 → 菜单只剩一闪，
 *   这就是"范围内能呼出、屏幕外起手不行"的根因。）
 *
 * 接收器挂**主线程 Looper**（Free 的 InputMonitorCompat.getInputReceiver 同款；
 * 本机实测 HandlerThread 上抢流后收不到后续事件）。
 *
 * ColorOS 17 上 `monitorGestureInput` 是三参数
 *   `(IBinder monitorToken, String name, int displayId)`；
 * 下面 3/2/1 参数三种签名都试一遍，跨版本兼容。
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

    /**
     * 这条手势是否起手于系统手势带内（左右各 24dp / 底部 77px）。
     *
     * ★ 带内起手**绝不抢流**：本机实测（15:13 日志）边带/底部带内的手势一旦 pilfer，
     *   InputDispatcher 会把整条流（连同我们的旁听通道）一起 CANCEL → 菜单只能闪一下。
     *   这类手势本来就被系统的输入消费者持有，App 收不到事件、不会滚，不需要抢流。
     */
    private var inBand = false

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

    private fun handle(e: MotionEvent) {
        if (!e.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) return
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
        val dm = Cfg.sysContext()?.resources?.displayMetrics
            ?: android.content.res.Resources.getSystem().displayMetrics
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                tracking = false
                side = 0
                pointerId = -1
                postPilfer = 0
                inBand = false
                // 抢流时间不在这里清：屏幕外起手会被系统重新下发 DOWN，清了就认不出 CANCEL 副本
                if (e.pointerCount != 1) return
                if (e.getToolType(0) != MotionEvent.TOOL_TYPE_FINGER) return
                if (runCatching { CornerGesture.blockedNow() }.getOrDefault(false)) return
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
                inBand = inSystemGestureBand(e.rawX, e.rawY, dm)
                if (inBand) {
                    SLog.r(
                        "r-pilfer-band",
                        "CornerPilfer: 带内起手 → 不抢流（系统消费者持有，App 不会滚）", 1000L
                    )
                    return
                }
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
                var slop = 8.0f * dm.density
                runCatching {
                    Cfg.sysContext()?.let { slop = android.view.ViewConfiguration.get(it).scaledTouchSlop.toFloat() }
                }
                val x = e.rawX
                val y = e.rawY
                val claimed = FlyGeom.claimed(side, downX, downY, x, y, slop, dm.density)
                val upward = downY - y
                val vertical = upward >= FlyGeom.upwardThreshold(slop, dm.density) &&
                    upward >= Math.abs(x - downX) * 2f
                if (claimed || vertical) pilferNow()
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
        if (inBand) return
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

    /**
     * 起手点是否在系统手势带里（左右各 24dp、底部 28dp）。
     * 本机实测带值：左右 67px、底部 77px（屏 1216×2640）；用 dp 覆盖略大一点更安全。
     */
    private fun inSystemGestureBand(x: Float, y: Float, dm: DisplayMetrics): Boolean {
        val d = dm.density
        val edge = 24f * d
        val bottom = 28f * d
        return x <= edge || x >= dm.widthPixels - edge || y >= dm.heightPixels - bottom
    }
}
