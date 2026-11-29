package com.oupao.wiz

import android.os.IBinder
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.MotionEvent

/**
 * 触摸事件注入（把感应条吃掉的触摸还给下层 app）。
 *
 * 沿用的索引触发判定：
 * `ServiceManager.getService("input")` → `IInputManager$Stub.asInterface(binder)`
 * → `injectInputEvent(MotionEvent, 0)`。
 *
 * 它没有用 `InputManager.getInstance()`（那个在 system_server 里能取到实例，
 * 但注入链路上会走另一套策略；系统实现用的一直是 IInputManager binder 代理）。
 * 这里两种都备着：优先 IInputManager，失败再退 InputManager。
 *
 * 需要 INJECT_EVENTS 权限 —— 我们在 system_server 里，本来就有。
 */
object IdxTouch {

    private const val MODE_ASYNC = 0

    @Volatile
    private var probed = false
    private var target: Any? = null          // IInputManager 代理 或 InputManager 实例
    private var injectM: java.lang.reflect.Method? = null

    @JvmStatic
    @Synchronized
    fun ready(): Boolean {
        if (probed) {
            return target != null && injectM != null
        }
        probed = true
        // 1) 首选：IInputManager binder 代理（与系统实现一致）
        try {
            // android.os.ServiceManager 是 @hide，编译期看不到，只能反射
            val smc = Rt.cls(null, "android.os.ServiceManager")
            var b: IBinder? = null
            if (smc != null) {
                val get = smc.getDeclaredMethod("getService", String::class.java)
                get.isAccessible = true
                val r = get.invoke(null, "input")
                if (r is IBinder) {
                    b = r
                }
            }
            if (b != null) {
                val stub = Rt.cls(null, "android.hardware.input.IInputManager\$Stub")
                if (stub != null) {
                    val asInterface = stub.getDeclaredMethod("asInterface", IBinder::class.java)
                    asInterface.isAccessible = true
                    val iim = asInterface.invoke(null, b)
                    if (iim != null) {
                        val m = iim.javaClass.getMethod(
                            "injectInputEvent",
                            InputEvent::class.java, Int::class.javaPrimitiveType
                        )
                        m.isAccessible = true
                        target = iim
                        injectM = m
                        SLog.i("IdxTouch: 注入就绪(IInputManager)")
                        return true
                    }
                }
            }
        } catch (t: Throwable) {
            SLog.e("IdxTouch: IInputManager 不可用", t)
        }
        // 2) 兜底：InputManager.getInstance()
        try {
            val c = Rt.cls(null, "android.hardware.input.InputManager")
            if (c != null) {
                val gi = c.getDeclaredMethod("getInstance")
                gi.isAccessible = true
                val im = gi.invoke(null)
                if (im != null) {
                    val m = c.getDeclaredMethod(
                        "injectInputEvent",
                        InputEvent::class.java, Int::class.javaPrimitiveType
                    )
                    m.isAccessible = true
                    target = im
                    injectM = m
                    SLog.i("IdxTouch: 注入就绪(InputManager)")
                    return true
                }
            }
        } catch (t: Throwable) {
            SLog.e("IdxTouch: InputManager 不可用", t)
        }
        target = null
        injectM = null
        SLog.e("IdxTouch: 注入不可用，感应条保持不可触摸")
        return false
    }

    /**
     * 2807：注入一个按键（用来收起输入法 —— 键盘在时 BACK 只收键盘，不会关掉小窗）。
     */
    @JvmStatic
    fun sendKey(code: Int): Boolean {
        if (!ready()) {
            SLog.i("IdxTouch: 注入未就绪，按键放弃 code=$code")
            return false
        }
        return try {
            val t = SystemClock.uptimeMillis()
            val d = android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0)
            d.source = InputDevice.SOURCE_KEYBOARD   // 2822：不设源会被策略丢弃
            val r1 = injectM!!.invoke(target, d, MODE_ASYNC)
            val u = android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0)
            u.source = InputDevice.SOURCE_KEYBOARD
            val r2 = injectM!!.invoke(target, u, MODE_ASYNC)
            // 3202：把注入结果打出来（之前忽略返回值，注入被策略丢掉也看不出来）
            SLog.i(
                "IdxTouch: 注入按键 code=$code down=$r1 up=$r2 target=" +
                    (if (target == null) "null" else target!!.javaClass.simpleName)
            )
            true
        } catch (t: Throwable) {
            SLog.e("IdxTouch: 注入按键失败", t)
            false
        }
    }

    /** 注入一个事件（action 用 MotionEvent.ACTION_*） */
    @Volatile
    @JvmField
    var injectUntil: Long = 0L

    /** 2835：自己的重放注入刚发出（MODE_ASYNC，到达钩子有延迟）。FlyGate 要在这个窗口内放行。 */
    @JvmStatic
    fun injectingNow(): Boolean = SystemClock.uptimeMillis() < injectUntil

    @JvmStatic
    fun send(downTime: Long, eventTime: Long, action: Int, x: Float, y: Float): Boolean {
        if (!ready()) {
            return false
        }
        var e: MotionEvent? = null
        return try {
            e = MotionEvent.obtain(downTime, eventTime, action, x, y, 0)
            if (e == null) {
                return false
            }
            e.source = InputDevice.SOURCE_TOUCHSCREEN   // 0x1002
            injectUntil = SystemClock.uptimeMillis() + 400L   // 2835：这个窗口内不挞
            val r = injectM!!.invoke(target, e, MODE_ASYNC)
            r is Boolean && r
        } catch (t: Throwable) {
            SLog.e("IdxTouch: 注入失败 a=$action", t)
            false
        } finally {
            if (e != null) {
                try {
                    e.recycle()
                } catch (_: Throwable) {
                }
            }
        }
    }

    /**
     * 把一段被吃掉的触摸**原样重放**给下层：
     * DOWN → 若干 MOVE → UP，坐标和时间都用当前时刻重设。
     */
    @JvmStatic
    fun replay(xs: FloatArray, ys: FloatArray, n: Int): Boolean {
        if (!ready()) {
            return false
        }
        val down = SystemClock.uptimeMillis()
        val ok = send(down, down, MotionEvent.ACTION_DOWN, xs[0], ys[0])
        if (!ok) {
            return false
        }
        for (i in 1 until n) {
            send(down, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE, xs[i], ys[i])
        }
        send(down, SystemClock.uptimeMillis() + 1L, MotionEvent.ACTION_UP, xs[n - 1], ys[n - 1])
        return true
    }
}
