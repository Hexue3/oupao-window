package com.oupao.wiz

/**
 * 名称：动画清理任务
 *
 * 进程/调用方：模块 App（主线程 Handler）
 * 关键点：执行 MainActivity.animClean()，清理页面上残留的动画/临时视图。
 */
class `MA$BC` : Runnable {
    override fun run() {
        MainActivity.animClean()
    }
}
