package com.oupao.wiz

import android.view.MotionEvent

/**
 * 名称：角落手势指针事件的唯一入口（4.0-4293）
 *
 * 只有一路来源：WMS 指针旁听（[FlyH.reg] 注册的 `PointerEventDispatcher0`）。
 * 它是 `SPY | DO_NOT_PILFER` —— 只收副本、不消费、抢流也打断不了，
 * 所以不管手势被 App / Launcher / 系统手势服务持有，菜单都能拿到完整的手势流。
 *
 * [CornerPilfer] 的监视通道只用来决定"何时抢流（防滚）"，**不再驱动菜单**。
 */
object CornerInput {

    @JvmStatic
    fun post(e: MotionEvent) {
        try {
            CornerGesture.post(e.actionMasked, e.rawX, e.rawY)
        } catch (t: Throwable) {
            SLog.e("CornerInput: post 失败", t)
        }
    }
}
