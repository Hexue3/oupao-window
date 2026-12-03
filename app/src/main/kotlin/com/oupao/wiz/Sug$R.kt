package com.oupao.wiz

/**
 * 名称：息屏广播接收器
 *
 * 进程/调用方：system_server / SystemUI（注册在 Sug 的广播接收链上）
 * 关键点：收到息屏事件就通知 Sug.onScreenOff（重置气泡/建议状态）。
 */
class `Sug$R` : android.content.BroadcastReceiver() {
    override fun onReceive(p1: android.content.Context, p2: android.content.Intent) {
        Sug.onScreenOff()
    }
}
