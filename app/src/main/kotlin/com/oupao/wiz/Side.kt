package com.oupao.wiz

/**
 * Side：侧边栏（中转站）安装入口。
 *
 * 进程/调用方：system_server。
 * 关键点：安装 SideDock，并挂钩 EdgePanelUtils.isAlreadyOpenedInTop。
 */
class Side {
    companion object {
        @JvmStatic
        fun install(p4: ClassLoader?) {
            val v0: Class<*>?
            try {
                SLog.i("Side: install 进入")
                // 中转站呼出通道（扇形菜单 → 广播 → 这里）
                try {
                    SideDock.install(p4)
                } catch (t: Throwable) {
                    SLog.e("Side: SideDock.install 异常", t)
                }
                v0 = Rt.cls(p4, "com.coloros.edgepanel.utils.EdgePanelUtils")
            } catch (t: Throwable) {
                SLog.e("Side: install 异常", t)
                return
            }
            if (v0 == null) {
                SLog.i("Side: 类未找到 EdgePanelUtils")
            } else {
                val params = arrayOf<Class<*>>(String::class.java, Int::class.javaPrimitiveType!!, android.os.Bundle::class.java)
                val m = Rt.method(v0, "isAlreadyOpenedInTop", params)
                if (m == null) {
                    SLog.i("Side: 方法未找到 isAlreadyOpenedInTop")
                } else {
                    SLog.i("Side: 已挂钩 isAlreadyOpenedInTop hook=${XBridge.hookMethod(m, `Side$H`())}")
                }
            }
        }
    }
}
