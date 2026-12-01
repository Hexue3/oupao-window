package com.oupao.wiz

/**
 * 角落手势期间吞掉「系统手势监听」的整条流（对齐 FreeShift / Hoerire-Free 的
 * `SystemGestureSuppressor`）。
 *
 * 为什么需要它：`com.android.server.wm.SystemGesturesPointerEventListener` 是 WMS
 * 自己的指针监听器，既不受 pilferPointers 影响，也不吃窗口手势排除区。全屏应用里
 * 从底角往上划时，它会先把这条流当成「上滑回桌面」接走 —— 我们的 CornerMonitor
 * 随后只收到 CANCEL，菜单来不及展开（表现为"全屏 App 里呼不出菜单"）。
 *
 * 做法：在它的 `onPointerEvent` 入口，把"按下点落在角落热区"的 DOWN 以及随后的
 * MOVE/UP/CANCEL 整条吞掉。它拿不到 DOWN 就记不下起点，后续也不会触发任何系统手势；
 * 应用侧的触摸不受影响（这里只改了系统手势监听器这一路）。
 */
object SystemGestureGate {

    private const val TARGET = "com.android.server.wm.SystemGesturesPointerEventListener"

    @Volatile
    private var suppressing = false

    @JvmStatic
    fun install(loader: ClassLoader?) {
        try {
            val cls = Rt.cls(loader, TARGET)
            if (cls == null) {
                SLog.i("SysGesture: 未找到 $TARGET")
                return
            }
            val m = cls.declaredMethods.firstOrNull {
                it.name == "onPointerEvent" && it.parameterCount == 1
            }
            if (m == null) {
                SLog.i("SysGesture: 未找到 onPointerEvent(1)")
                return
            }
            m.isAccessible = true
            val hooked = XBridge.hookMethod(m, object : XMH() {
                override fun beforeHookedMethod(p: XMP) {
                    try {
                        val e = p.args.getOrNull(0) as? android.view.MotionEvent ?: return
                        // 4467：放大态迷你窗在底部上滑手势期间被 ROM 收拢 → 缩一下再放大。
                        // 在手势事件里同步把窗口钉回放大尺寸，杜绝这一跳。
                        runCatching { MiniUI.pin() }
                        when (e.actionMasked) {
                            android.view.MotionEvent.ACTION_DOWN -> {
                                suppressing = inCorner(e.rawX, e.rawY)
                                if (suppressing) {
                                    p.setResult(null)
                                    SLog.r("SysGesture", "角落 DOWN 吞掉系统手势", 1000L)
                                }
                            }
                            android.view.MotionEvent.ACTION_MOVE -> {
                                if (suppressing) p.setResult(null)
                            }
                            android.view.MotionEvent.ACTION_UP,
                            android.view.MotionEvent.ACTION_CANCEL -> {
                                if (suppressing) {
                                    suppressing = false
                                    p.setResult(null)
                                }
                            }
                        }
                    } catch (ignore: Throwable) {
                    }
                }
            })
            if (hooked != null) {
                SLog.i("SysGesture: 已挂 onPointerEvent")
            } else {
                SLog.i("SysGesture: 挂钩失败")
            }
        } catch (t: Throwable) {
            SLog.e("SysGesture: 安装异常", t)
        }
    }

    private fun inCorner(x: Float, y: Float): Boolean {
        return try {
            if (Hooks.gameBlock() || Hooks.imeShown()) return false
            val c = Cfg.sysContext() ?: return false
            val dm = c.resources.displayMetrics
            FlyGeom.side(
                x, y,
                dm.widthPixels.toFloat(), dm.heightPixels.toFloat(),
                FlyS.radiusNow().toFloat(), FlyS.lrNow()
            ) != FlyGeom.SIDE_NONE
        } catch (_: Throwable) {
            false
        }
    }
}
