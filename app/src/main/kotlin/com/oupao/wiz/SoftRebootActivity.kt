package com.oupao.wiz

/**
 * 软重启的「唤醒」入口（SystemUI → startActivity → 模块 App 进程）。
 *
 * 为什么需要它：模块 App 在后台会被 ColorOS「应用速冻」(OplusHansManager) 冻住；冻结后
 * 发给它的广播被 BroadcastQueue defer 掉（logcat: setDeferPolicy … defer:true），
 * 电源菜单点「软重启」就没反应。现场日志里 OplusHansManager 的 unfreeze 只有
 * `reason: Activity` 这一种触发方式，所以 SystemUI 直接 startActivity 到这里来唤醒进程。
 *
 * 透明、无动画、不进最近任务：onCreate 里跑 [SoftReboot.runFromApp] 后立刻 finish。
 */
class SoftRebootActivity : android.app.Activity() {
    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        SLog.i("SoftReboot: SoftRebootActivity 唤醒")
        SoftReboot.runFromApp()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
