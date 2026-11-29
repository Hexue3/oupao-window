package com.oupao.wiz

/**
 * 名称：应用扫描耗时统计
 *
 * 进程/调用方：模块 App
 * 关键点：enter/exit 累计扫描耗时与次数，log 时打印距上次 mark 的总耗时（毫秒）。
 */
object Tm {
    @JvmField var aN: Int = 0
    @JvmField var aS: Long = 0L
    @JvmField var aT: Long = 0L
    @JvmField var t0: Long = 0L

    @JvmStatic fun enter() {
        aS = android.os.SystemClock.uptimeMillis()
        aN++
    }

    @JvmStatic fun exit() {
        aT += android.os.SystemClock.uptimeMillis() - aS
    }

    @JvmStatic fun log(tag: String) {
        try {
            val dt = android.os.SystemClock.uptimeMillis() - t0
            MainActivity.dlog("$tag dt=${dt}ms appsN=$aN appsT=$aT")
        } catch (t: Throwable) {
        }
    }

    @JvmStatic fun mark() {
        t0 = android.os.SystemClock.uptimeMillis()
    }

    @JvmStatic fun reset() {
        aT = 0
        aN = 0
    }
}
