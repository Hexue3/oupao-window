package com.oupao.wiz

/**
 * 名称：HookNC —— 通知取消（cancel/remove）时的气泡收回
 *
 * 进程/调用方：system_server（挂在 NotificationManagerService 的取消方法上）
 * 关键点：微信/QQ 进聊天页会 cancel 自己的通知，正好当作「用户已读」信号收气泡；
 *         只在 before 阶段观察，不改变取消行为。
 */
class HookNC : XMH() {
    override fun beforeHookedMethod(p1: XMP) {
        try {
            Hooks.onNotifCancel(p1)
        } catch (t: Throwable) {
        }
    }
}
