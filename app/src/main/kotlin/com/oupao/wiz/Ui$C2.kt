package com.oupao.wiz

/**
 * Ui$C2：导航按钮点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：MainActivity.navTo(3)。
 */
class `Ui$C2` : android.view.View.OnClickListener {
    override fun onClick(p2: android.view.View) {
        try {
            MainActivity.navTo(3)
        } catch (t: Throwable) {
        }
    }
}
