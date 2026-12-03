package com.oupao.wiz

/**
 * Zoom：挂钩 OplusZoomWindowManagerService.startZoomWindow。
 *
 * 进程/调用方：system_server。
 * 关键点：安装 Zoom$H，标记 Diag。
 */
class Zoom {
    companion object {
        @JvmStatic
        fun install(p3: ClassLoader) {
            val v0 = try {
                Rt.cls(p3, "com.android.server.wm.OplusZoomWindowManagerService")
            } catch (t: Throwable) {
                return
            }
            if (v0 != null) {
                val m = Rt.methodByName(v0, "startZoomWindow", 4)
                if (m != null) {
                    XBridge.hookMethod(m, `Zoom$H`())
                    Diag.put("Zoom", "1")
                    SLog.i("Zoom: 已挂钩 startZoomWindow")
                }
            }
        }
    }
}
