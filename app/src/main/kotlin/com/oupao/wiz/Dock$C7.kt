package com.oupao.wiz

/**
 * 名称：贴边保活——拦下 startPausing（4 参重载）
 *
 * 进程/调用方：system_server（TaskFragment.startPausing 之前）
 * 关键点：目标 Activity 未 finishing 且属于贴边任务时返回 false 阻止暂停；
 *   开关判定统一走 Dock.keepOn（C16/C17 语义不同）。
 */
class `Dock$C7` : XMH() {
    override fun beforeHookedMethod(p5: XMP) {
        try {
            if (Dock.keepOn()) {
                val v0 = Win.fragAct(p5.thisObject)
                if (v0 != null && java.lang.Boolean.TRUE != Rt.get(v0, "finishing") &&
                    Dock.isDocked(Win.actTask(v0))
                ) {
                    p5.setResult(java.lang.Boolean.FALSE)
                    SLog.i("DockKeep 贴边/息屏拦下暂停: ${Dock.info()}")
                }
            }
        } catch (t: Throwable) {
            SLog.e("Dock: sleepPause 异常", t)
        }
    }
}
