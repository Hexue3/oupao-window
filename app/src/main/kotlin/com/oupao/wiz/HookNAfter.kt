package com.oupao.wiz

/**
 * 名称：HookNAfter —— 通知入队完成后的二次取图
 *
 * 进程/调用方：system_server（挂在 enqueueNotificationInternal 之后）
 * 关键点：系统可能在入队过程中才补上 largeIcon（微信个人通知就是这种），
 *         所以 after 阶段再看一次；只观察，不改通知。
 */
class HookNAfter : XMH() {
    override fun afterHookedMethod(p1: XMP) {
        try {
            Hooks.onNotifyAfter(p1)
        } catch (ignore: Throwable) {
        }
    }
}
