package com.oupao.wiz

/**
 * Dock$C9：贴边保活里「停止」相关方法的 before 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：贴边任务且未 finishing 时 setResult(null) 拦下停止。
 */
class `Dock$C9` : XMH() {
    override fun beforeHookedMethod(p5: XMP) {
        try {
            if (Dock.keepOn()) {
                val v0 = p5.thisObject
                if (v0 != null && java.lang.Boolean.TRUE != Rt.get(v0, "finishing") &&
                    Dock.isDocked(Win.actTask(v0))
                ) {
                    p5.setResult(null)
                    SLog.i("DockKeep 贴边/息屏拦下停止: ${Dock.info()}")
                }
            }
        } catch (t: Throwable) {
            SLog.e("Dock: sleepStop 异常", t)
        }
    }
}
