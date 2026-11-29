package com.oupao.wiz

/**
 * MA$W2：重建音乐列表的 Runnable。
 *
 * 进程/调用方：模块 App。
 * 关键点：go() 从任意线程 post 到主线程 buildMusic()。
 */
class `MA$W2` : Runnable {
    companion object {
        @JvmStatic
        fun go() {
            try {
                android.os.Handler(android.os.Looper.getMainLooper()).post(`MA$W2`())
            } catch (t: Throwable) {
            }
        }
    }

    override fun run() {
        try {
            MainActivity.buildMusic()
        } catch (t: Throwable) {
        }
    }
}
