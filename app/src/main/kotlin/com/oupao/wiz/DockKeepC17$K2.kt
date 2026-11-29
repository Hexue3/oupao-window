package com.oupao.wiz

/**
 * 名称：C17 锁屏状态变化的旁听
 *
 * 进程/调用方：system_server（OPLUS 锁屏通知链路）
 * 关键点：notifyKeyguardStateChanged 拿到 false（已解锁/锁屏消失）时，
 *   通知 DockKeepC17.onUnlock 恢复贴边任务。
 */
class `DockKeepC17$K2` : XMH() {
    override fun afterHookedMethod(p: XMP) {
        try {
            if (p.args.isNotEmpty()) {
                val showing = p.args[0]
                if (java.lang.Boolean.FALSE == showing) {
                    SLog.i("DockKeepC17: notifyKeyguardStateChanged keyguard=false")
                    DockKeepC17.onUnlock()
                }
            }
        } catch (ignore: Throwable) {
        }
    }
}
