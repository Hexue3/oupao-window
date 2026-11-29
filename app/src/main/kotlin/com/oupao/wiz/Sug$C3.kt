package com.oupao.wiz

/**
 * Sug$C3：dismiss 的 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：Sug.dismiss()。
 */
class `Sug$C3` : Runnable {
    override fun run() {
        try {
            Sug.dismiss()
        } catch (t: Throwable) {
        }
    }
}
