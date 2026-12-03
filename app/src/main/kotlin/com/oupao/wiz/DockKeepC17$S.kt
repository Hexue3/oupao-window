package com.oupao.wiz

/**
 * DockKeepC17$S：C17 亮灭屏回调（无锁屏时兜底）。
 *
 * 进程/调用方：system_server。
 * 关键点：参数为 true（亮屏）时 onUnlock()。
 */
class `DockKeepC17$S` : XMH() {
    override fun afterHookedMethod(p: XMP) {
        try {
            if (p.args.isNotEmpty() && java.lang.Boolean.TRUE == p.args[0]) {
                SLog.i("DockKeepC17: onScreenAwakeChanged true")
                DockKeepC17.onUnlock()
            }
        } catch (ignore: Throwable) {
        }
    }
}
