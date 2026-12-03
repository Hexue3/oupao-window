package com.oupao.wiz

/**
 * 名称：PushR —— 配置推送的执行体
 *
 * 进程/调用方：模块App / system_server（Cfg 内部投递）
 * 关键点：把内存里的配置刷到权威源；推失败静默，等下一次变更或广播再补。
 */
class PushR : Runnable {
    override fun run() {
        try { Cfg.push() } catch (t: Throwable) {}
    }
}
