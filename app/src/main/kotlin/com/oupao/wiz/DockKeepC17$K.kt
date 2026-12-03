package com.oupao.wiz

/**
 * DockKeepC17$K：C17 解锁（keyguardGoingAway）后恢复贴边。
 *
 * 进程/调用方：system_server。
 * 关键点：after 钩子 → DockKeepC17.onUnlock()。
 */
class `DockKeepC17$K` : XMH() {
    override fun afterHookedMethod(p: XMP) {
        DockKeepC17.onUnlock()
    }
}
