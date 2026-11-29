package com.oupao.wiz

/**
 * FlyBar$C2：多图标展开后的 after 钩子。
 *
 * 进程/调用方：system_server / SystemUI。
 * 关键点：开启 Flyme 栏时把布局设为 VISIBLE 并同步。
 */
class `FlyBar$C2` : XMH() {
    override fun afterHookedMethod(p5: XMP) {
        try {
            if (Cfg.flyUi() && Cfg.flyUiBar()) {
                val v = p5.thisObject
                if (v is android.view.View) {
                    v.visibility = android.view.View.VISIBLE
                    if (v.parent is android.view.ViewGroup) {
                        FlyBar.sync(v)
                        SLog.i("EXPAND-AFTER")
                    }
                }
            }
        } catch (t: Throwable) {
            SLog.e("EXPAND-EX", t)
        }
    }
}
