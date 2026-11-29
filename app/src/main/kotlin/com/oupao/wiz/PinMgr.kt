package com.oupao.wiz

/**
 * PinMgr：固定应用「管理模式」切换点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：翻转 Pins.appMgr 后重建。
 */
class PinMgr : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        try {
            Pins.appMgr = !Pins.appMgr
        } catch (t: Throwable) {
            return
        }
        Pins.build()
    }
}
