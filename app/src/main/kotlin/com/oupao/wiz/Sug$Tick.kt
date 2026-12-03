package com.oupao.wiz

/**
 * 名称：气泡定时刷新任务
 *
 * 进程/调用方：system_server（Sug 的定时调度）
 * 关键点：执行一次 Sug.tick 后把自己重新挂回队列，形成周期节拍；
 *   异常吞掉，保证链条不断。
 */
class `Sug$Tick` : Runnable {
    override fun run() {
        try {
            Sug.tick()
        } catch (t: Throwable) {
        }
        Sug.repostTick(this)
    }
}
