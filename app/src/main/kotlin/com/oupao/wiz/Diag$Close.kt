package com.oupao.wiz

/**
 * Diag$Close：诊断浮层「关闭」按钮的点击回调。
 *
 * 进程/调用方：模块 App。
 * 关键点：从父容器移除 overlay，异常吞掉。
 */
class `Diag$Close`(private val overlay: android.view.View) : android.view.View.OnClickListener {
    override fun onClick(p4: android.view.View) {
        try {
            (overlay.parent as android.view.ViewGroup).removeView(overlay)
        } catch (t: Throwable) {
        }
    }
}
