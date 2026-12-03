package com.oupao.wiz

/**
 * Sug$Boot：开机后延迟初始化气泡。
 *
 * 进程/调用方：system_server。
 * 关键点：sleep 15s 后 Sug.init()。
 */
class `Sug$Boot` : Runnable {
    override fun run() {
        try {
            Thread.sleep(15000)
        } catch (t: Throwable) {
        }
        Sug.init()
    }
}
