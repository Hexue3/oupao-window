package com.oupao.wiz

/**
 * 名称：待发工具动作的执行任务
 *
 * 进程/调用方：system_server / 模块 App（异步执行）
 * 关键点：调用 Tools.firePend() 执行挂起的工具动作，异常静默。
 */
class ToolR : Runnable {
    override fun run() {
        try { Tools.firePend() } catch (t: Throwable) {}
    }
}
