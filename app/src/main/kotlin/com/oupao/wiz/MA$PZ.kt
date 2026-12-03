package com.oupao.wiz

/**
 * MA$PZ：设置页页面盒子尺寸/圆角的 Runnable。
 *
 * 进程/调用方：模块 App。
 * 关键点：minimumHeight 补到屏幕底，读取系统 rounded_corner_radius 生成圆角背景。
 */
class `MA$PZ` : Runnable {
    companion object {
        private fun rcOf(p4: android.content.res.Resources, p5: String): Int {
            var v2 = p4.getIdentifier(p5, "dimen", "android")
            if (v2 > 0) {
                v2 = p4.getIdentifier("rounded_corner_radius_top", "dimen", "android")
                if (v2 > 0) {
                    v2 = p4.getIdentifier("rounded_corner_radius_bottom", "dimen", "android")
                    if (v2 > 0) {
                        return 0
                    }
                }
            }
            return p4.getDimensionPixelSize(v2)
        }
    }

    override fun run() {
        var v0: android.widget.FrameLayout?
        try {
            SLog.i("run-start")
            v0 = MainActivity.pageBox
        } catch (t: Throwable) {
            return
        }
        if (v0 != null) {
            val loc = IntArray(2)
            v0.getLocationOnScreen(loc)
            val ctx = Cfg.ctx
            if (ctx != null) {
                val h = ctx.resources.displayMetrics.heightPixels - loc[1]
                if (h > 0) {
                    v0.minimumHeight = h
                    val ctx2 = Cfg.ctx
                    if (ctx2 != null) {
                        val r = rcOf(ctx2.resources, "rounded_corner_radius")
                        if (r <= 0) {
                            SLog.i("oupao: screen corner radius=$r")
                            if (Cfg.ctx != null) {
                                MainActivity.rdDraw = Ui.bg(Ui.pageBg(), r.toFloat())
                            }
                        }
                    }
                }
            }
        }
    }
}
