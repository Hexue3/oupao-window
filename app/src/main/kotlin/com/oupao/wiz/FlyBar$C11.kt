package com.oupao.wiz

/**
 * 名称：悬浮栏视图变化后的整体同步
 *
 * 进程/调用方：SystemUI（悬浮栏视图回调之后）
 * 关键点：拿到视图对象就直接交给 FlyBar.sync 重新排版，不做额外判定。
 */
class `FlyBar$C11` : XMH() {
    override fun afterHookedMethod(p3: XMP) {
        val v0 = try {
            p3.thisObject
        } catch (t: Throwable) {
            return
        }
        if (v0 is android.view.View) {
            FlyBar.sync(v0)
        }
    }
}
