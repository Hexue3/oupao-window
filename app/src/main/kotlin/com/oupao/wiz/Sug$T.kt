package com.oupao.wiz

/**
 * Sug$T：等待 boot_completed 的初始化线程。
 *
 * 进程/调用方：system_server。
 * 关键点：每 15s 轮询，最多 40 次（10min），完成后 Sug.init()。
 */
class `Sug$T` : Runnable {
    companion object {
        @JvmField
        var tries: Int = 0
    }

    override fun run() {
        do {
            val v0 = tries
            if (v0 < 40) {
                tries = v0 + 1
                try {
                    Thread.sleep(15000)
                } catch (t: Throwable) {
                    SLog.e("Sug: boot检查异常", t)
                }
            } else {
                SLog.i("Sug: boot等待超时(10min), 放弃初始化")
                return
            }
        } while ("1" != FrameworkExt.sysProp("sys.boot_completed"))
        try {
            SLog.i("Sug: boot完成，开始初始化(线程)")
            Sug.init()
        } catch (t: Throwable) {
            SLog.e("Sug: init异常(线程)", t)
        }
    }
}
