package com.oupao.wiz

/**
 * Sl$C：滑条「关闭方式」弹窗的点击回调。
 *
 * 进程/调用方：模块 App。
 * 关键点：弹出三选项（关闭此功能/单击关闭/双击关闭），按触发点定位，选择由 Sl$E 处理。
 */
class `Sl$C`(private val ctx: android.content.Context, private val tv: android.widget.TextView) : android.view.View.OnClickListener {
    companion object {
        @JvmField
        var fx: Int = 0
        @JvmField
        var sx: Int = 0
        @JvmField
        var sy: Int = 0
    }

    override fun onClick(p13: android.view.View) {
        val ctx = try {
            this.ctx
        } catch (t: Throwable) {
            return
        }
        val linear = android.widget.LinearLayout(ctx)
        linear.orientation = 1
        val pad = Ui.dp(ctx, 6)
        linear.setPadding(pad, pad, pad, pad)
        val bg = android.graphics.drawable.GradientDrawable()
        bg.setColor(-1)
        bg.cornerRadius = Ui.dp(ctx, 16).toFloat()
        linear.background = bg
        val labels = arrayOf("关闭此功能", "单击关闭", "双击关闭")
        val dlg = android.app.Dialog(ctx)
        dlg.setContentView(linear)
        for (i in labels.indices) {
            val tv = Ui.t(ctx, labels[i], 16f, -14935012, false)
            tv.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 10), Ui.dp(ctx, 6), Ui.dp(ctx, 10))
            tv.setOnClickListener(`Sl$E`(i, this.tv, dlg))
            linear.addView(tv)
        }
        linear.measure(0, 0)
        val measuredH = linear.measuredHeight
        val measuredW = linear.measuredWidth
        val win = dlg.window
        if (win != null) {
            win.setFormat(-3)
            win.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            val lp = win.attributes
            lp.width = Ui.dp(ctx, 133)
            lp.height = -2
            lp.gravity = 51
            lp.dimAmount = 0.3f
            val loc = IntArray(2)
            p13.getLocationOnScreen(loc)
            var fx = Companion.fx
            Companion.fx = 0
            if (fx <= 0) fx = loc[0]
            var x = fx - measuredW / 2
            if (x < 0) x = 0
            lp.x = x
            sx = x
            SLog.i("SlC fx=$fx sx=$x")
            var y = loc[1] + p13.height + Ui.dp(ctx, 2)
            val screenH = ctx.resources.displayMetrics.heightPixels
            if (y + measuredH > screenH) {
                y = y - (y + measuredH - screenH) - measuredH
            }
            lp.y = y
            sy = y
            win.attributes = lp
            win.addFlags(2)
        }
        dlg.show()
        val win2 = dlg.window
        if (win2 != null) {
            val lp2 = win2.attributes
            lp2.x = sx
            lp2.y = sy
            lp2.gravity = 51
            win2.attributes = lp2
        }
    }
}
