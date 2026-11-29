package com.oupao.wiz

/**
 * FlyBar$C3：FlyBar 刷新相关 after 钩子。
 *
 * 进程/调用方：system_server / SystemUI。
 * 关键点：把 mFloatIconListAnimationLayout 设为 INVISIBLE 并同步。
 */
class `FlyBar$C3` : XMH() {
    override fun afterHookedMethod(p5: XMP) {
        try {
            SLog.i("FlyBar REFRESH")
        } catch (t: Throwable) {
            SLog.e("REFRESH-EX", t)
            return
        }
        if (Cfg.flyUi() && Cfg.flyUiBar()) {
            val v0 = p5.thisObject
            if (v0 != null) {
                val v1 = Rt.get(v0, "mFloatIconListAnimationLayout")
                if (v1 is android.view.View) {
                    v1.visibility = android.view.View.INVISIBLE
                    if (v1.parent is android.view.ViewGroup) {
                        FlyBar.sync(v1)
                    }
                }
            }
        }
    }
}
