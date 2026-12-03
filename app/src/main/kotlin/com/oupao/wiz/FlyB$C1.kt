package com.oupao.wiz

/**
 * 名称：小窗边框颜色钩子（关边框时返回透明）
 *
 * 进程/调用方：system_server（FlexibleTaskIndicatorWindowManager.getBorderColor 之后）
 * 关键点：功能与「关闭边框」开关都打开时，把返回的颜色值压成 0（透明），
 *   否则保持系统原值。
 */
class `FlyB$C1` : XMH() {
    override fun afterHookedMethod(p2: XMP) {
        try {
            if (Cfg.flyUi() && Cfg.flyBordOff() && p2.result is Int) {
                p2.result = 0
            }
        } catch (t: Throwable) {
        }
    }
}
