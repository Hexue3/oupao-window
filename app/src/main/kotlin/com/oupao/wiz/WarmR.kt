package com.oupao.wiz

/**
 * 名称：WarmR —— 后台预热图标的执行体
 *
 * 进程/调用方：模块App（Warm.go 起工作线程后执行）
 * 关键点：预热会逐个加载应用图标，耗时较长，所以必须离开主线程；
 *         异常吞掉，避免预热失败影响设置页本身。
 */
class WarmR : Runnable {
    override fun run() {
        try { Warm.run() } catch (t: Throwable) {}
    }
}
