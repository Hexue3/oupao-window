package com.oupao.wiz

/**
 * MA$RS：恢复滚动位置的 Runnable。
 *
 * 进程/调用方：模块 App。
 * 关键点：MainActivity.restoreScroll(p)。
 */
class `MA$RS`(private val p: Int) : Runnable {
    override fun run() {
        try {
            MainActivity.restoreScroll(p)
        } catch (t: Throwable) {
        }
    }
}
