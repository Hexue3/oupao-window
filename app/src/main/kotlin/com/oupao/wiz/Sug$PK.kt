package com.oupao.wiz

/**
 * Sug$PK：安装/卸载广播接收器。
 *
 * 进程/调用方：system_server。
 * 关键点：按开关 sugInstall 决定处理，转交 Sug.onPkg。
 */
class `Sug$PK` : android.content.BroadcastReceiver() {
    override fun onReceive(p4: android.content.Context, p5: android.content.Intent) {
        try {
            SLog.i("Inst: 广播到达")
        } catch (t: Throwable) {
            SLog.e("Inst: onReceive 异常", t)
            return
        }
        if (p5 == null) {
            SLog.i("Inst: intent null")
        } else {
            SLog.i("Inst: data=${p5.dataString}")
        }
        val on = Cfg.sugInstall()
        SLog.i("Inst: sw=$on")
        Sug.onPkg(p5)
    }
}
