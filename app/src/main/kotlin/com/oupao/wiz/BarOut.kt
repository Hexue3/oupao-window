package com.oupao.wiz

/**
 * BarOut：延迟移除窗口的 Runnable（post 后安全移除 View）。
 *
 * 进程/调用方：通用（窗口管理工具）。
 * 关键点：removeView 包 try，取字段失败静默返回。
 */
class BarOut(
    private val m: android.view.WindowManager,
    private val v: android.view.View,
) : Runnable {
    override fun run() {
        try {
            m.removeView(v)
        } catch (t: Throwable) {
            // 原实现里取字段失败就 return
        }
    }
}
