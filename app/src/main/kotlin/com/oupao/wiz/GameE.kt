package com.oupao.wiz

/**
 * GameE：游戏入口点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：MainActivity.navTo(10)。
 */
class GameE : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        try {
            MainActivity.navTo(10)
        } catch (t: Throwable) {
            // 原实现里 catch 后直接 return
        }
    }
}
