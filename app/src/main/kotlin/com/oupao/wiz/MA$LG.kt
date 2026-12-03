package com.oupao.wiz

/**
 * 名称：日志模式的选择处理
 *
 * 进程/调用方：模块 App（设置页日志入口）
 * 关键点：l=0 打开调试日志，l=2 打开「安静模式」，选完刷新日志页。
 */
class `MA$LG`(private val l: Int) : android.view.View.OnClickListener {
    override fun onClick(p5: android.view.View) {
        var v0 = 0
        var v1 = 0
        var v2 = 0
        try {
            v0 = l
            v1 = 0
            v2 = 0
        } catch (t: Throwable) {
            MainActivity.buildLog()
            return
        }
        if (v0 != 0) {
            if (v0 == 2) {
                v2 = 1
            }
        } else {
            v1 = 1
        }
        Cfg.save("oupao_dbg", v1 != 0)
        Cfg.save("oupao_log_quiet", v2 != 0)
        MainActivity.buildLog()
    }
}
