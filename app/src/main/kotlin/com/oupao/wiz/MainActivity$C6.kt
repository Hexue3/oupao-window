package com.oupao.wiz

/**
 * MainActivity$C6：诊断浮层按钮点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：首次注册 DIAG 广播接收器，再 showOverlay。
 */
class `MainActivity$C6` : android.view.View.OnClickListener {
    override fun onClick(p5: android.view.View) {
        try {
            if (!MainActivity.diagRx) {
                p5.context.registerReceiver(`Diag$Recv`(), android.content.IntentFilter("io.github.hexue3.oupao.ocr.DIAG"))
                MainActivity.diagRx = true
            }
        } catch (t: Throwable) {
            return
        }
        Diag.showOverlay(p5)
    }
}
