package com.oupao.wiz

/**
 * Sl$G：滑条 DOWN 时记录起点 rawX。
 *
 * 进程/调用方：模块 App。
 * 关键点：写入 Sl$C.fx，供后续计算偏移。
 */
class `Sl$G` : android.view.View.OnTouchListener {
    override fun onTouch(p4: android.view.View, p5: android.view.MotionEvent): Boolean {
        try {
            if (p5.actionMasked == 0) {
                `Sl$C`.fx = p5.rawX.toInt()
            }
        } catch (t: Throwable) {
            return false
        }
        return false
    }
}
