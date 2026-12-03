package com.oupao.wiz

/**
 * FlyB：挂钩 FlexibleTaskIndicatorWindowManager.getBorderColor（边框颜色）。
 *
 * 进程/调用方：system_server。
 * 关键点：安装 FlyB$C1；类/方法缺失只记日志。
 */
class FlyB {
    companion object {
        @JvmStatic
        fun install(p3: ClassLoader) {
            val v0 = try {
                Rt.cls(p3, "com.android.server.wm.FlexibleTaskIndicatorWindowManager")
            } catch (t: Throwable) {
                SLog.e("FlyB: install fail", t)
                return
            }
            if (v0 != null) {
                val m = Rt.methodByName(v0, "getBorderColor", 2)
                if (m != null) {
                    XBridge.hookMethod(m, `FlyB$C1`())
                    SLog.i("FlyB: border color hooked")
                }
            } else {
                SLog.i("FlyB: no FlexibleTaskIndicatorWindowManager")
            }
        }
    }
}
