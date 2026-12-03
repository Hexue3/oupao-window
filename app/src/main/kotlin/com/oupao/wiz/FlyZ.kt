package com.oupao.wiz

/**
 * 名称：延迟触发热区同步的任务
 *
 * 进程/调用方：SystemUI / system_server（FlyS 的延时调度）
 * 关键点：run 里只做一件事——调 FlyS.sync（其内部会自行切到主线程）。
 */
class FlyZ : Runnable {
    override fun run() {
        try {
            SLog.i("FlyZ: run 进入")
            FlyS.sync()
        } catch (t: Throwable) {}
    }
}
