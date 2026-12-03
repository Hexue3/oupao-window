package com.oupao.wiz

/**
 * 名称：音乐应用扫描的后台任务
 *
 * 进程/调用方：模块 App（独立线程）
 * 关键点：在自建线程里执行 scanMusic，再触发 MA$W2.go 刷新界面，避免卡主线程。
 */
class `MA$W` : Runnable {
    companion object {
        @JvmStatic
        fun start() {
            try {
                Thread(`MA$W`()).start()
            } catch (t: Throwable) {
            }
        }
    }

    override fun run() {
        try {
            MainActivity.scanMusic()
            `MA$W2`.go()
        } catch (t: Throwable) {
        }
    }
}
