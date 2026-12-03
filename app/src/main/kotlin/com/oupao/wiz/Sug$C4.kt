package com.oupao.wiz

/**
 * Sug$C4：按模式 show 的 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：通知模式先恢复暂挂快照，再调用 Sug.show(k)。
 */
class `Sug$C4`(
    private val k: Int,
    private val snapshot: NotificationSnapshot?
) : Runnable {
    override fun run() {
        try {
            Sug.resumePending(k, snapshot)
        } catch (t: Throwable) {
        }
    }
}
