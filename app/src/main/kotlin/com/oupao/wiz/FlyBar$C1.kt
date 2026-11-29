package com.oupao.wiz

/**
 * 名称：系统悬浮图标条的接管（构建之后）
 *
 * 进程/调用方：SystemUI（悬浮栏视图构建回调）
 * 关键点：两个开关都打开时，先把系统自带的图标条设为不可见，
 *   再交给 FlyBar.sync 按我们自己的布局接管。
 */
class `FlyBar$C1` : XMH() {
    override fun afterHookedMethod(p5: XMP) {
        try {
            if (Cfg.flyUi() && Cfg.flyUiBar()) {
                val v = p5.thisObject
                if (v is android.view.View) {
                    v.visibility = android.view.View.INVISIBLE
                    if (v.parent is android.view.ViewGroup) {
                        FlyBar.sync(v)
                        SLog.i("STACK-AFTER")
                    }
                }
            }
        } catch (t: Throwable) {
            SLog.e("STACK-EX", t)
        }
    }
}
