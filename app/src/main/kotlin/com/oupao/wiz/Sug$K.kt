package com.oupao.wiz

/**
 * 名称：气泡展示任务（场景 3）
 *
 * 进程/调用方：system_server（Sug 内部调度）
 * 关键点：调用 Sug.show(3) 走统一展示收敛点，异常静默。
 */
class `Sug$K` : Runnable {
    override fun run() {
        try {
            Sug.show(3)
        } catch (t: Throwable) {
        }
    }
}
