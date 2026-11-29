package com.oupao.wiz

/**
 * FlyE：Flyme 小窗入口点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：MainActivity.navTo(8)。
 */
class FlyE : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        try {
            MainActivity.navTo(8)
        } catch (t: Throwable) {
            // 原实现里 catch 后直接 return
        }
    }
}
