package com.oupao.wiz

/**
 * Sug$H：隐藏提示的 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：Sug.hideHint()。
 */
class `Sug$H` : Runnable {
    override fun run() {
        try {
            Sug.hideHint()
        } catch (t: Throwable) {
        }
    }
}
