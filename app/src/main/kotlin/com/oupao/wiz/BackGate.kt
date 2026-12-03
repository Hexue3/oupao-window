package com.oupao.wiz

/**
 * 角区手势的反向闸门（SystemUI 侧）。
 *
 * 为什么需要：ColorOS 17 的边缘返回手势由
 * `com.android.systemui.navigationbar.gestural.DisplayBackGestureHandlerImpl`
 * （dumpsys 里的 `DisplayBackGestureHandler 0`）作为 input consumer 接走。
 * 它的输入区域正好覆盖左右边带 `x∈[0,67] / [1149,1216]`，而我们的角区在
 * 底部两角与这条边带**相交**。真手指从最角落起手时，它先认领整条流 →
 * 我们这边"抢到流后立刻没了"，表现就是最角落呼不出菜单；桌面（Launcher）
 * 没有这个消费者，同一份代码在桌面就正常。
 *
 * 做法：按下点落在我方角区时，让它的 `onMotionEvent` 整条手势都不处理；
 * 手势结束后自动恢复，不影响边带中段/上段的正常返回手势。
 */
object BackGate {

    /** 候选类名：先 AOSP 名字，再 ColorOS 备用 */
    private val TARGETS = arrayOf(
        "com.android.systemui.navigationbar.gestural.DisplayBackGestureHandlerImpl",
        "com.android.systemui.navigationbar.gestural.EdgeBackGestureHandler",
    )

    /** 真正收事件的入口（内部类）：`inputEventReceiver$1.onInputEvent(InputEvent)` */
    private const val RECEIVER = "com.android.systemui.navigationbar.gestural.DisplayBackGestureHandlerImpl\$inputEventReceiver\$1"

    @Volatile
    private var suppressing = false

    @Volatile
    private var ctx: android.content.Context? = null

    @JvmStatic
    fun install(cl: ClassLoader?): Int {
        ctx = runCatching {
            Class.forName("android.app.ActivityThread")
                .getMethod("currentApplication").invoke(null) as? android.content.Context
        }.getOrNull() ?: Cfg.sysContext()
        var n = 0
        // 1) 直接挂 onMotionEvent(MotionEvent)
        for (name in TARGETS) {
            val cls = runCatching { Rt.cls(cl, name) }.getOrNull()
            if (cls == null) {
                SLog.i("BackGate: 未找到类 " + name.substringAfterLast('.'))
                continue
            }
            val m = runCatching {
                cls.declaredMethods.firstOrNull {
                    it.name == "onMotionEvent" &&
                        it.parameterCount == 1 &&
                        it.parameterTypes[0] == android.view.MotionEvent::class.java
                }
            }.getOrNull()
            if (m == null) {
                SLog.i("BackGate: ${name.substringAfterLast('.')} 没有 onMotionEvent(MotionEvent)")
                continue
            }
            m.isAccessible = true
            if (XBridge.hookMethod(m, CB()) != null) {
                n++
                SLog.i("BackGate: 已挂 ${name.substringAfterLast('.')}.onMotionEvent")
            } else {
                SLog.i("BackGate: 挂钩失败 ${name.substringAfterLast('.')}.onMotionEvent")
            }
        }
        // 2) 兜底：内部 InputEventReceiver 的 onInputEvent(InputEvent)
        val rcls = runCatching { Rt.cls(cl, RECEIVER) }.getOrNull()
        if (rcls == null) {
            SLog.i("BackGate: 未找到 inputEventReceiver")
        } else {
            val m = runCatching {
                rcls.declaredMethods.firstOrNull {
                    it.name == "onInputEvent" &&
                        it.parameterCount == 1 &&
                        it.parameterTypes[0] == android.view.InputEvent::class.java
                }
            }.getOrNull()
            if (m == null) {
                SLog.i("BackGate: inputEventReceiver 没有 onInputEvent(InputEvent)")
            } else {
                m.isAccessible = true
                if (XBridge.hookMethod(m, CB()) != null) {
                    n++
                    SLog.i("BackGate: 已挂 inputEventReceiver.onInputEvent")
                } else {
                    SLog.i("BackGate: 挂钩失败 inputEventReceiver.onInputEvent")
                }
            }
        }
        return n
    }

    /** 这个点是不是在我方角区（底部两角，按配置的热区开关） */
    private fun inCorner(e: android.view.MotionEvent): Boolean {
        return try {
            if (Hooks.gameBlock() || Hooks.imeShown()) return false
            val c = ctx ?: Cfg.sysContext() ?: return false
            val dm = c.resources.displayMetrics
            FlyGeom.side(
                e.rawX, e.rawY,
                dm.widthPixels.toFloat(), dm.heightPixels.toFloat(),
                FlyS.radiusNow().toFloat(), FlyS.lrNow()
            ) != FlyGeom.SIDE_NONE
        } catch (_: Throwable) {
            false
        }
    }

    class CB : XMH() {
        override fun beforeHookedMethod(p: XMP) {
            try {
                // onMotionEvent(MotionEvent) 与 onInputEvent(InputEvent) 两种入口都走这里
                val e = p.args.getOrNull(0) as? android.view.MotionEvent ?: return
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        suppressing = inCorner(e)
                        // 4181：把"钩子到底有没有收到 DOWN、判没判进角区"都打出来，
                        //   否则失败时看不出是没收到还是判掉了。
                        SLog.r("BackGate", "DOWN ${e.rawX.toInt()},${e.rawY.toInt()} corner=$suppressing gb=" + (if (Hooks.gameBlock()) 1 else 0) + " im=" + (if (Hooks.imeShown()) 1 else 0), 500L)
                        if (suppressing) {
                            p.setResult(null)
                        }
                    }
                    android.view.MotionEvent.ACTION_MOVE -> if (suppressing) p.setResult(null)
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> if (suppressing) {
                        suppressing = false
                        p.setResult(null)
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}
