package com.oupao.wiz

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable

/**
 * 4.0-4302：自绘小图标（搜索 / 手电筒 / 计时器 / 上一首 / 下一首）。
 *
 * 系统里这些 drawable 风格不统一（有的带底色、尺寸也不一致），面板里很丑，
 * 所以按 24dp 网格自绘线性图标，颜色跟随日夜，随图标尺寸等比缩放。
 */
object Glyphs {

    /**
     * 图标颜色跟随系统主题色：
     *   `Settings.Secure.theme_customization_overlay_packages` 里的
     *   `android.theme.customization.accent_color`（ColorOS 取色板），夜间自动提亮。
     */
    @Volatile
    private var accentCache: Int = 0

    @Volatile
    private var accentAt: Long = 0L

    private fun accentColor(): Int {
        val now = android.os.SystemClock.uptimeMillis()
        val c0 = accentCache
        if (c0 != 0 && now - accentAt < 5000L) return c0
        var c = 0xFF0080FF.toInt()
        runCatching {
            val ctx = Cfg.sysContext() ?: return@runCatching
            val s = android.provider.Settings.Secure.getString(
                ctx.contentResolver, "theme_customization_overlay_packages"
            ) ?: return@runCatching
            val m = Regex("\"android\\.theme\\.customization\\.accent_color\"\\s*:\\s*\"([0-9a-fA-F]{8})\"")
                .find(s)
            if (m != null) {
                c = m.groupValues[1].toLong(16).toInt()
            }
        }
        accentCache = c
        accentAt = now
        return c
    }

    private fun color(alpha: Int = 255): Int {
        val base = accentColor()
        var r = (base shr 16) and 0xFF
        var g = (base shr 8) and 0xFF
        var b = base and 0xFF
        if (Ui.night()) {
            // 夜间向白色混 35%，避免深色底上主色发闷
            r = (r + (255 - r) * 35 / 100)
            g = (g + (255 - g) * 35 / 100)
            b = (b + (255 - b) * 35 / 100)
        }
        return Color.argb(alpha, r, g, b)
    }

    fun search(c: Int = color()): Drawable = Painter(c, stroke = true) { r, k, p ->
        p.addCircle(r.left + 10.2f * k, r.top + 10.2f * k, 6.4f * k, Path.Direction.CW)
        p.moveTo(r.left + 15.2f * k, r.top + 15.2f * k)
        p.lineTo(r.left + 20.4f * k, r.top + 20.4f * k)
    }

    /** 手电筒：圆角灯身 + 灯头 + 两道光线（统一 1.8dp 圆头描边） */
    fun flashlight(c: Int = color()): Drawable = Painter(c, stroke = true) { r, k, p ->
        // 灯身
        p.addRoundRect(
            RectF(r.left + 9.6f * k, r.top + 8.6f * k, r.left + 14.4f * k, r.top + 20.2f * k),
            2.2f * k, 2.2f * k, Path.Direction.CW
        )
        // 灯头（上窄下宽的短梯形，圆角靠描边 join）
        p.moveTo(r.left + 9.6f * k, r.top + 8.6f * k)
        p.lineTo(r.left + 8.2f * k, r.top + 5.2f * k)
        p.lineTo(r.left + 8.2f * k, r.top + 3.4f * k)
        p.lineTo(r.left + 15.8f * k, r.top + 3.4f * k)
        p.lineTo(r.left + 15.8f * k, r.top + 5.2f * k)
        p.lineTo(r.left + 14.4f * k, r.top + 8.6f * k)
        // 光线
        p.moveTo(r.left + 4.6f * k, r.top + 3.6f * k)
        p.lineTo(r.left + 2.4f * k, r.top + 2.4f * k)
        p.moveTo(r.left + 19.4f * k, r.top + 3.6f * k)
        p.lineTo(r.left + 21.6f * k, r.top + 2.4f * k)
    }

    /** 计时器：顶部按键 + 表盘 + 一根指针 */
    fun timer(c: Int = color()): Drawable = Painter(c, stroke = true) { r, k, p ->
        // 顶部按键
        p.moveTo(r.left + 10f * k, r.top + 2.6f * k)
        p.lineTo(r.left + 14f * k, r.top + 2.6f * k)
        // 表盘
        p.addCircle(r.left + 12f * k, r.top + 13.8f * k, 7.6f * k, Path.Direction.CW)
        // 指针（12 点方向 + 短斜线）
        p.moveTo(r.left + 12f * k, r.top + 13.8f * k)
        p.lineTo(r.left + 12f * k, r.top + 9.2f * k)
        p.moveTo(r.left + 12f * k, r.top + 13.8f * k)
        p.lineTo(r.left + 15.4f * k, r.top + 15.6f * k)
    }

    /** 上一首：圆角竖条 + 圆角三角形 */
    fun mediaPrev(c: Int = color()): Drawable = Painter(c, fill = true) { r, k, p ->
        p.addRoundRect(
            RectF(r.left + 5.8f * k, r.top + 6.4f * k, r.left + 8.0f * k, r.top + 17.6f * k),
            1.1f * k, 1.1f * k, Path.Direction.CW
        )
        p.moveTo(r.left + 18.2f * k, r.top + 6.6f * k)
        p.lineTo(r.left + 9.2f * k, r.top + 12f * k)
        p.lineTo(r.left + 18.2f * k, r.top + 17.4f * k)
        p.close()
    }

    /** 下一首 */
    fun mediaNext(c: Int = color()): Drawable = Painter(c, fill = true) { r, k, p ->
        p.addRoundRect(
            RectF(r.left + 16.0f * k, r.top + 6.4f * k, r.left + 18.2f * k, r.top + 17.6f * k),
            1.1f * k, 1.1f * k, Path.Direction.CW
        )
        p.moveTo(r.left + 5.8f * k, r.top + 6.6f * k)
        p.lineTo(r.left + 14.8f * k, r.top + 12f * k)
        p.lineTo(r.left + 5.8f * k, r.top + 17.4f * k)
        p.close()
    }

    /** 4.0-4726 乘车码：圆角车票 + 二维码定位块/码线 */
    fun ridecode(c: Int = color()): Drawable = Painter(c, stroke = true) { r, k, p ->
        // 车票外框
        p.addRoundRect(
            RectF(r.left + 3.4f * k, r.top + 5.4f * k, r.left + 20.6f * k, r.top + 18.6f * k),
            2.8f * k, 2.8f * k, Path.Direction.CW
        )
        // 左上定位块
        p.addRoundRect(
            RectF(r.left + 6.6f * k, r.top + 8.4f * k, r.left + 9.6f * k, r.top + 11.4f * k),
            1.0f * k, 1.0f * k, Path.Direction.CW
        )
        // 码线
        p.moveTo(r.left + 12.2f * k, r.top + 9.2f * k)
        p.lineTo(r.left + 17.4f * k, r.top + 9.2f * k)
        p.moveTo(r.left + 12.2f * k, r.top + 12.4f * k)
        p.lineTo(r.left + 15.0f * k, r.top + 12.4f * k)
        p.moveTo(r.left + 7.0f * k, r.top + 14.8f * k)
        p.lineTo(r.left + 17.0f * k, r.top + 14.8f * k)
    }

    /** 4.0-4745 Aicy 识屏：四角取景框 + 中间两条文字线 */
    fun aicyScreenIdentify(c: Int = color()): Drawable = Painter(c, stroke = true) { r, k, p ->
        p.moveTo(r.left + 3.8f * k, r.top + 8.2f * k)
        p.lineTo(r.left + 3.8f * k, r.top + 3.8f * k)
        p.lineTo(r.left + 8.2f * k, r.top + 3.8f * k)
        p.moveTo(r.left + 15.8f * k, r.top + 3.8f * k)
        p.lineTo(r.left + 20.2f * k, r.top + 3.8f * k)
        p.lineTo(r.left + 20.2f * k, r.top + 8.2f * k)
        p.moveTo(r.left + 3.8f * k, r.top + 15.8f * k)
        p.lineTo(r.left + 3.8f * k, r.top + 20.2f * k)
        p.lineTo(r.left + 8.2f * k, r.top + 20.2f * k)
        p.moveTo(r.left + 15.8f * k, r.top + 20.2f * k)
        p.lineTo(r.left + 20.2f * k, r.top + 20.2f * k)
        p.lineTo(r.left + 20.2f * k, r.top + 15.8f * k)
        p.moveTo(r.left + 8.0f * k, r.top + 9.4f * k)
        p.lineTo(r.left + 16.0f * k, r.top + 9.4f * k)
        p.moveTo(r.left + 8.0f * k, r.top + 13.8f * k)
        p.lineTo(r.left + 13.6f * k, r.top + 13.8f * k)
    }

    /** 自创识屏：四角取景框 + 中间「欧泡」圆泡（主泡 + 两个小泡，和 Aicy 识屏的字线区分） */
    fun ownScreenOcr(c: Int = color()): Drawable = Painter(c, stroke = true) { r, k, p ->
        // 四角取景框（比 Aicy 识屏再收一点，给中间留空间）
        p.moveTo(r.left + 3.6f * k, r.top + 8.0f * k)
        p.lineTo(r.left + 3.6f * k, r.top + 3.6f * k)
        p.lineTo(r.left + 8.0f * k, r.top + 3.6f * k)
        p.moveTo(r.left + 16.0f * k, r.top + 3.6f * k)
        p.lineTo(r.left + 20.4f * k, r.top + 3.6f * k)
        p.lineTo(r.left + 20.4f * k, r.top + 8.0f * k)
        p.moveTo(r.left + 3.6f * k, r.top + 16.0f * k)
        p.lineTo(r.left + 3.6f * k, r.top + 20.4f * k)
        p.lineTo(r.left + 8.0f * k, r.top + 20.4f * k)
        p.moveTo(r.left + 16.0f * k, r.top + 20.4f * k)
        p.lineTo(r.left + 20.4f * k, r.top + 20.4f * k)
        p.lineTo(r.left + 20.4f * k, r.top + 16.0f * k)
        // 中间「欧泡」：大圆泡 + 右上小泡 + 左下小泡
        p.addCircle(r.left + 12.0f * k, r.top + 13.0f * k, 3.4f * k, Path.Direction.CW)
        p.addCircle(r.left + 16.6f * k, r.top + 8.4f * k, 1.1f * k, Path.Direction.CW)
        p.addCircle(r.left + 7.4f * k, r.top + 16.4f * k, 0.9f * k, Path.Direction.CW)
    }

    /** 工具 tag → 自绘图标 */
    fun tool(tag: String, c: Int = color()): Drawable? = when (tag) {
        "flashlight" -> flashlight(c)
        "timer" -> timer(c)
        "media_prev" -> mediaPrev(c)
        "media_next" -> mediaNext(c)
        "alipay_ridecode" -> ridecode(c)
        "aicy_screen_identify" -> aicyScreenIdentify(c)
        "oupao_screen_ocr" -> ownScreenOcr(c)
        else -> null
    }

    /** 标记：Glyphs 自绘图标（24 网格整幅画，circleFitIcon 不量包围盒、不放大裁圆） */
    interface SelfDrawn

    /** 通用图标画笔：stroke = 线性描边；fill = 实心 + 圆角（FILL_AND_STROKE） */
    private class Painter(
        tint: Int,
        private val stroke: Boolean = false,
        private val fill: Boolean = false,
        private val build: (Rect, Float, Path) -> Unit
    ) : Drawable(), SelfDrawn {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = when {
                fill -> Paint.Style.FILL_AND_STROKE
                stroke -> Paint.Style.STROKE
                else -> Paint.Style.FILL
            }
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        override fun draw(canvas: Canvas) {
            try {
                val r = bounds
                if (r.width() <= 0) return
                val k = r.width() / 24f
                paint.strokeWidth = when {
                    fill -> 1.6f * k     // 让三角形/竖条的角变圆
                    stroke -> 1.8f * k
                    else -> 0f
                }
                val p = Path()
                build(r, k, p)
                canvas.drawPath(p, paint)
            } catch (_: Throwable) {
            }
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
