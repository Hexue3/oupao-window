package com.oupao.wiz

/**
 * Sug$C4：按模式 show 的 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：Sug.show(k)。
 */
class `Sug$C4`(private val k: Int) : Runnable {
    override fun run() {
        try {
            Sug.show(k)
        } catch (t: Throwable) {
        }
    }
}
