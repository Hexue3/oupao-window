package com.oupao.wiz

/**
 * 名称：MA$BA —— 设置页返回的「跟手」回调（Android 13+ 的预测性返回）
 *
 * 进程/调用方：模块App（MainActivity 注册的 OnBackAnimationCallback）
 * 关键点：started/progressed 阶段按手势进度驱动页面位移，cancelled 时回弹，
 *         invoked 时才真正结束导航；四个回调都由 MainActivity 统一处理状态。
 */
class `MA$BA` : android.window.OnBackAnimationCallback {
    override fun onBackCancelled() {
        MainActivity.animCancel()
    }

    override fun onBackInvoked() {
        MainActivity.animEnd()
    }

    override fun onBackProgressed(p1: android.window.BackEvent) {
        MainActivity.animProg(p1)
    }

    override fun onBackStarted(p1: android.window.BackEvent) {
        MainActivity.animStart(p1)
    }
}
