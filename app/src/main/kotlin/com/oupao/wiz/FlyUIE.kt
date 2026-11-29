package com.oupao.wiz

/**
 * FlyUIE：Flyme UI 入口点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：MainActivity.navTo(11)。
 */
class FlyUIE : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        try { MainActivity.navTo(11) } catch (t: Throwable) {}
    }
}
