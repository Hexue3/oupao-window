package com.oupao.wiz

/**
 * 名称：FlyDiag$C1 —— 小窗手势结果的「上滑转迷你窗」判定
 *
 * 进程/调用方：system_server（挂在小窗手势处理方法的 after 阶段）
 * 关键点：只有迷你窗 + 简易手势开关都开、且输入法未弹出时才接管；
 *         结果码 -1/6 且纵向位移占优（|dy| > 1.2·|dx|）并超过阈值时改写为 0；
 *         最后无论如何都交给 Hooks.onGestureMode 继续后续判定。
 */
class `FlyDiag$C1` : XMH() {
    companion object {
        /** 历史阈值常量（当前判定实际用 Cfg.miniSwipe()，此值仅保留占位） */
        @JvmField
        var TH: Int = 150
    }

    override fun afterHookedMethod(p9: XMP) {
        try {
            if (Cfg.flyMini() && Cfg.flyMiniEasy() && !Hooks.imeShown()) {
                val result = p9.result
                if (result is Int) {
                    val v2 = result
                    val dy = Hooks.sMoveDy
                    val dx = Hooks.sMoveDx
                    val thr = Cfg.miniSwipe()
                    val up = dy < 0f && kotlin.math.abs(dy) > kotlin.math.abs(dx) * 1.2f && kotlin.math.abs(dy) > thr
                    if ((v2 == -1 || v2 == 6) && up) {
                        p9.result = 0
                        SLog.i("FlyMini: 上滑(dy=${dy.toInt()} dx=${dx.toInt()} thr=$thr) → 转迷你窗")
                    }
                }
            }
        } catch (t: Throwable) {
            return
        }
        Hooks.onGestureMode(p9)
    }
}
