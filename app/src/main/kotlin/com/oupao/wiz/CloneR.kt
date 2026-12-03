package com.oupao.wiz

/**
 * 名称：克隆（分身）应用扫描任务
 *
 * 进程/调用方：system_server / SystemUI（异步执行）
 * 关键点：只调用 FlyH.cloneScan()，异常静默。
 */
class CloneR : Runnable {
    override fun run() {
        try { FlyH.cloneScan() } catch (t: Throwable) {}
    }
}
