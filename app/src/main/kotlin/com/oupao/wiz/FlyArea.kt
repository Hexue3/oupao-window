package com.oupao.wiz

/**
 * FlyArea：扇形菜单的扇形背景 View（自绘圆弧）。
 *
 * 进程/调用方：system_server（由 FlyFanH 创建）。
 * 关键点：arc() 按圆心相对屏幕的位置决定起始角（左 180°/右 -90°），绘制 90° 扇面。
 */
class FlyArea(ctx: android.content.Context) : android.view.View(ctx) {
    companion object {
        @JvmField
        var lv: Int = 0
        @JvmField
        var one: FlyArea? = null

        private fun arc(canvas: android.graphics.Canvas, paint: android.graphics.Paint, cx: Float, cy: Float, r: Float) {
            val path: android.graphics.Path
            val rect: android.graphics.RectF
            try {
                path = android.graphics.Path()
                path.moveTo(cx, cy)
                rect = android.graphics.RectF(cx - r, cy - r, cx + r, cy + r)
            } catch (t: Throwable) {
                return
            }
            val start = if (cx > 0) 180f else -90f
            path.arcTo(rect, start, 90f)
            try {
                path.close()
                canvas.drawPath(path, paint)
            } catch (t: Throwable) {
            }
        }

        @JvmStatic
        fun clear() {
            lv = 0
            hide()
        }

        @JvmStatic
        fun hide() {
            val v = try {
                one
            } catch (t: Throwable) {
                return
            }
            v?.visibility = android.view.View.GONE
        }

        @JvmStatic
        fun setLive(value: Int) {
            lv = value
            show()
        }

        @JvmStatic
        fun show() {
            val box: android.widget.FrameLayout? = try {
                SLog.i("show() 进入")
                MainActivity.pageBox
            } catch (t: Throwable) {
                SLog.i(t.toString())
                return
            }
            if (box != null) {
                var v = one
                if (v == null) {
                    v = FlyArea(box.context)
                    one = v
                    box.addView(v, android.widget.FrameLayout.LayoutParams(-1, -1))
                }
                SLog.i("show(): 视图就绪")
                v.visibility = android.view.View.VISIBLE
                v.translationZ = 100f
                v.bringToFront()
                v.invalidate()
            }
        }
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        var range = lv
        if (range == 0) range = Cfg.flyRange()
        val r = range * resources.displayMetrics.density
        val w = width
        val h = height
        val paint = android.graphics.Paint()
        paint.isAntiAlias = true
        paint.color = 872377088
        paint.style = android.graphics.Paint.Style.FILL
        // 3261：边条形状 → 预览画"贴上/下边的竖条"（宽 r、高 2r），和真实热区一致
        if (Cfg.flyZoneMode() == 1) {
            val bw = r
            val bh = r * 2f
            if (Cfg.flyLeft()) canvas.drawRect(0f, h - bh, bw, h.toFloat(), paint)
            if (Cfg.flyRight()) canvas.drawRect(w - bw, h - bh, w.toFloat(), h.toFloat(), paint)
            return
        }
        if (Cfg.flyLeft()) arc(canvas, paint, 0f, h.toFloat(), r)
        if (Cfg.flyRight()) arc(canvas, paint, w.toFloat(), h.toFloat(), r)
    }
}
