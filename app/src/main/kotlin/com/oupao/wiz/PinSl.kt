package com.oupao.wiz

/**
 * PinSl：字母引索条触摸。
 *
 * 进程/调用方：模块 App。
 * 关键点：按 y/h 算行，夹到 0..27，切字母并驱动 PinIdx。
 */
class PinSl(
    private val page: android.view.View,
    private val base: Int,
) : android.view.View.OnTouchListener {

    companion object {
        private var last = -1
    }

    override fun onTouch(v: android.view.View, e: android.view.MotionEvent): Boolean {
        val action = e.actionMasked
        if (action == 1 || action == 3) {
            last = -1
            return false
        }
        val y = e.y.toInt()
        val h = v.height
        val row = if (h > 0) {
            if (y >= 0) y / h else 0 - ((0 - y + h - 1) / h)
        } else 0
        var idx = row + base
        if (idx < 0) idx = 0
        if (idx > 27) idx = 27
        if (idx != last) {
            last = idx
            val letter = PinUI.letterAt(idx)
            SLog.i("slide idx=$idx letter=$letter")
            if (action != 0) PinIdx.go(page, letter) else PinIdx.goQ(page, letter)
        }
        return false
    }
}
