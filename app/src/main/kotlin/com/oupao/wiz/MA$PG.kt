package com.oupao.wiz

/**
 * MA$PG：页面返回/关闭按钮点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：桌面已就绪则直接 finish，否则 navToSug(from)。
 */
class `MA$PG`(private val from: Int) : android.view.View.OnClickListener {
    override fun onClick(p2: android.view.View) {
        try {
            // 4.0-4324：desk 模式已移除，返回一律走 navToSug
            MainActivity.navToSug(from)
        } catch (t: Throwable) {
        }
    }
}
