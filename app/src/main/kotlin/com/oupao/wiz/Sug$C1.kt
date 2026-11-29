package com.oupao.wiz

/**
 * Sug$C1：气泡窗口的触摸处理。
 *
 * 进程/调用方：system_server。
 * 关键点：DOWN 记录起点；UP 触发 fire；竖向滑动 >60px 且以竖向为主则 dismiss。
 */
class `Sug$C1` : android.view.View.OnTouchListener {
    private var downX = 0f
    private var downY = 0f

    override fun onTouch(p8: android.view.View, p9: android.view.MotionEvent): Boolean {
        val action = try {
            p9.actionMasked
        } catch (t: Throwable) {
            return true
        }
        when (action) {
            0 -> {
                downX = p9.rawX
                downY = p9.rawY
                Sug.press()
            }
            1 -> {
                Sug.press()
                Sug.fire()
                // 4.0-fix：被点的窗口必须消失，不能依赖 Sug.view 是否还指向它
                Sug.dropView(p8)
            }
            3 -> Sug.press()
            else -> {
                val dx = p9.rawX - downX
                val dy = kotlin.math.abs(p9.rawY - downY)
                if (dy > 60f && dy > kotlin.math.abs(dx)) {
                    Sug.press()
                    Sug.dismiss()
                    // 4.0-fix：状态错位时 dismiss 可能删不到这个窗口 → 直接删"被滑的这个"
                    Sug.dropView(p8)
                }
            }
        }
        return true
    }
}
