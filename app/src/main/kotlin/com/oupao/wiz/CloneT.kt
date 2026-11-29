package com.oupao.wiz

/**
 * 名称：CloneT —— 分身启动的轮询 tick
 *
 * 进程/调用方：system_server（FlyH.cloneLaunch 之后投递）
 * 关键点：分身应用启动较慢，需要反复确认目标 task 是否已出现；
 *         单次 tick 失败只吞异常，不影响后续轮询。
 */
class CloneT : Runnable {
    override fun run() {
        try { FlyH.cloneTick() } catch (t: Throwable) {}
    }
}
