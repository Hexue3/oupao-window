package com.oupao.wiz

/**
 * 名称：MA$B —— 设置页「返回」的旧式回调（无跟手动画的那条路）
 *
 * 进程/调用方：模块App（MainActivity 注册的 OnBackInvokedCallback）
 * 关键点：只负责触发关闭动画；Android 13+ 若注册的是 OnBackAnimationCallback
 *         （见 MA$BA），系统优先走带进度的那条，本类不会同时被调用。
 */
class `MA$B` : android.window.OnBackInvokedCallback {
    override fun onBackInvoked() {
        MainActivity.backAnim()
    }
}
