package com.oupao.wiz

/**
 * 名称：Diag$Wait —— 诊断弹窗的延迟显示动作
 *
 * 进程/调用方：system_server / SystemUI（Diag 投递到主线程）
 * 关键点：诊断面板要等窗口可用才弹，所以延后执行；失败静默，诊断不能影响主流程。
 */
class `Diag$Wait` : Runnable {
    override fun run() {
        try {
            Diag.showPending()
        } catch (t: Throwable) {
        }
    }
}
