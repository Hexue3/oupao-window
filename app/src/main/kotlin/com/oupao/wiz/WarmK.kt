package com.oupao.wiz

/**
 * 名称：WarmK —— 模块 App 的广播接收器（预热图标 / 软重启两个入口）
 *
 * 进程/调用方：模块App（由 Manifest 注册，接收模块自己发的广播）
 * 关键点：软重启广播优先处理并立即返回，其余广播一律当作「预热图标」请求；
 *         预热要读配置/加载图标，必须离开主线程（见 Warm.go）。
 */
class WarmK : android.content.BroadcastReceiver() {
    override fun onReceive(p2: android.content.Context, p3: android.content.Intent) {
        try {
            if (p3.action == SoftReboot.ACTION) {
                SoftReboot.runFromApp()
                return
            }
            Warm.go(p2)
        } catch (t: Throwable) {
        }
    }
}
