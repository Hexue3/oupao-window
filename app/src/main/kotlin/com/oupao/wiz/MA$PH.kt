package com.oupao.wiz

/**
 * MA$PH：指定页导航按钮点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：MainActivity.navTo(pg)。
 */
class `MA$PH`(private val pg: Int) : android.view.View.OnClickListener {
    override fun onClick(p2: android.view.View) {
        try {
            MainActivity.navTo(pg)
        } catch (t: Throwable) {
        }
    }
}
