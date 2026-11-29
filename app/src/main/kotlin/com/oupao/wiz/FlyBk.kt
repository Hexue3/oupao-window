package com.oupao.wiz

/**
 * FlyBk：返回键回调。
 *
 * 进程/调用方：通用。
 * 关键点：onBackInvoked → FlyH.close()。
 */
class FlyBk : android.window.OnBackInvokedCallback {
    override fun onBackInvoked() {
        try { FlyH.close() } catch (t: Throwable) {}
    }
}
