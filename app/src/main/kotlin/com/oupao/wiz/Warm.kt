package com.oupao.wiz

/**
 * 名称：Warm —— 后台预热固定应用的图标缓存
 *
 * 进程/调用方：模块App（WarmK 收到广播后调用）
 * 关键点：先起线程再逐个 Ico.d()，把冷启动时首次加载图标的耗时挪到后台；
 *         标签需剥掉 "\u0001" 之前与 "#" 之后的部分才是真实包名。
 */
object Warm {
    /** 由调用方注入的 Context；后台线程读取 */
    @JvmField var ctx: android.content.Context? = null

    @JvmStatic
    fun go(c: android.content.Context) {
        try {
            ctx = c
            Thread(WarmR()).start()
        } catch (t: Throwable) {
        }
    }

    @JvmStatic
    fun run() {
        val c = try {
            ctx
        } catch (t: Throwable) {
            SLog.e("warm fail", t)
            return
        }
        if (c != null) {
            val t0 = android.os.SystemClock.uptimeMillis()
            val apps = Pins.apps(c)
            if (apps != null) {
                val n = apps.size
                for (i in 0 until n) {
                    var tag = apps[i]
                    val u = tag.lastIndexOf('\u0001')
                    if (u >= 0) tag = tag.substring(u + 1)
                    val h = tag.indexOf('#')
                    if (h >= 0) tag = tag.substring(0, h)
                    Ico.d(c, tag)
                }
                val dt = android.os.SystemClock.uptimeMillis() - t0
                SLog.i("warm n=$n dt=$dt")
            }
        }
    }
}
