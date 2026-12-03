package com.oupao.wiz

/**
 * 名称：悬浮元素的自由拖动
 *
 * 进程/调用方：模块 App（设置页的预览元素）
 * 关键点：移动事件里按手指位置减去自身半宽高与父容器屏幕坐标，改写 leftMargin/topMargin；
 *   只有父布局参数是 FrameLayout.LayoutParams 时生效，首次成功拖动打一条日志。
 */
class PosDrag : android.view.View.OnTouchListener {
    companion object {
        @JvmField var logged = false
    }

    override fun onTouch(v: android.view.View, e: android.view.MotionEvent): Boolean {
        try {
            if (e.actionMasked == 2) {
                val loc = IntArray(2)
                (v.parent as android.view.View).getLocationOnScreen(loc)
                val px = loc[0]
                val py = loc[1]
                var x = e.rawX.toInt() - v.width / 2 - px
                var y = e.rawY.toInt() - v.height / 2 - py
                if (x < 0) x = 0
                if (y < 0) y = 0
                val lp = v.layoutParams
                if (lp is android.widget.FrameLayout.LayoutParams) {
                    lp.leftMargin = x
                    lp.topMargin = y
                    v.layoutParams = lp
                    if (!logged) {
                        logged = true
                        SLog.i("Pos: drag to $x,$y parent=$px,$py w/h=${v.width}/${v.height}")
                    }
                } else if (!logged) {
                    logged = true
                    SLog.i("Pos: drag lp=$lp")
                }
            }
        } catch (t: Throwable) {
            return true
        }
        return true
    }
}
