package com.oupao.wiz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 单指长按后弹出的识别胶囊（跑在 system_server，由 OcrGestureTrigger 调）。
 *
 * 本体直接移植自 aicy 项目自绘的 SystemActionBubble（同一套玻璃胶囊 GlassBackground +
 * 44dp 圆形按钮 + 字形兜底），按本次需求固定四个动作：
 * 识屏 / 识别音乐 / 识图 / 识别视频，不依赖任何 aicy APK / picker 资源。
 */
object OcrCapsule {
    enum class Action(
        val label: String,
        val iconName: String,
    ) {
        SCREEN("识屏", "ic_ocr_screen"),
        MUSIC("识别音乐", "ic_ocr_music"),
        IMAGE("识图", "ic_ocr_pic"),
        VIDEO("识别视频", "ic_ocr_movie"),
    }

    private const val WINDOW_TIMEOUT_MS = 12_000L
    private const val APP_PACKAGE = "io.github.hexue3.oupao.ocr"
    private const val BUTTON_DP = 44
    private const val GAP_DP = 8
    private const val CAPSULE_TOP_DP = 82
    private val main = Handler(Looper.getMainLooper())

    private var windowManager: WindowManager? = null
    private var content: LinearLayout? = null
    private var attached = false
    private var onAction: ((Action) -> Unit)? = null
    private var onDismiss: (() -> Unit)? = null
    private var timeout: Runnable? = null

    @JvmStatic
    fun show(
        context: Context,
        onAction: (Action) -> Unit,
        onDismiss: (() -> Unit)? = null,
    ): Boolean {
        dismiss(notify = false)
        return try {
            val displayManager = context.getSystemService(DisplayManager::class.java)
                ?: throw IllegalStateException("DisplayManager unavailable")
            val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
                ?: throw IllegalStateException("Default display unavailable")
            val windowContext = context.createWindowContext(
                display, WindowManager.LayoutParams.TYPE_SYSTEM_DIALOG, null
            )
            val themed = ContextThemeWrapper(
                windowContext, android.R.style.Theme_Material_Light_NoActionBar
            )
            val manager = themed.getSystemService(WindowManager::class.java)
                ?: throw IllegalStateException("WindowManager unavailable")
            val density = themed.resources.displayMetrics.density
            val root = LinearLayout(themed).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(density, 3), dp(density, 3), dp(density, 3), dp(density, 3))
                background = GlassBackground(dp(density, 24).toFloat(), density)
                elevation = dp(density, 10).toFloat()
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                        dismiss()
                        true
                    } else false
                }
            }
            var first = true
            for (action in Action.values()) {
                val button = makeButton(themed, action, density)
                button.setOnClickListener { click(action) }
                val params = LinearLayout.LayoutParams(dp(density, BUTTON_DP), dp(density, BUTTON_DP))
                if (!first) params.topMargin = dp(density, GAP_DP)
                root.addView(button, params)
                first = false
            }
            this.windowManager = manager
            this.content = root
            this.onAction = onAction
            this.onDismiss = onDismiss
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_SYSTEM_DIALOG,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.END or Gravity.TOP
                x = dp(density, 10)
                y = themed.resources.displayMetrics.heightPixels / 2 +
                    dp(density, CAPSULE_TOP_DP)
                setTitle("Oupao OCR capsule")
                setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                setFitInsetsSides(
                    WindowInsets.Side.RIGHT or WindowInsets.Side.TOP or WindowInsets.Side.BOTTOM
                )
            }
            manager.addView(root, params)
            attached = true
            scheduleTimeout()
            true
        } catch (t: Throwable) {
            SLog.e("OcrCapsule: 创建失败", t)
            dismiss(notify = false)
            false
        }
    }

    @JvmStatic
    fun dismiss(notify: Boolean = true) {
        timeout?.let(main::removeCallbacks)
        timeout = null
        val manager = windowManager
        val root = content
        val dismissCb = onDismiss
        windowManager = null
        content = null
        attached = false
        onAction = null
        onDismiss = null
        if (manager != null && root != null) {
            runCatching { manager.removeView(root) }
        }
        if (notify) {
            runCatching { dismissCb?.invoke() }
        }
    }

    private fun click(action: Action) {
        val cb = onAction
        dismiss(notify = false)
        // 和 aicy 一样：先移除胶囊，再在下一个 loop 回调，避免坐标落到已销毁窗口
        main.post {
            if (cb != null) {
                runCatching { cb(action) }
                    .onFailure { SLog.e("OcrCapsule: 回调失败", it) }
            }
        }
    }

    private fun scheduleTimeout() {
        val task = Runnable { dismiss() }
        timeout = task
        main.postDelayed(task, WINDOW_TIMEOUT_MS)
    }

    /** 同 aicy SystemActionBubble.makeButton：只用自绘图标（从本模块 APK 资源按名加载，防资源收缩要在 res/raw/keep.xml 里保留 ic_ocr_*），没有字形兜底。 */
    private fun makeButton(context: Context, action: Action, density: Float): FrameLayout {
        val size = dp(density, BUTTON_DP)
        return FrameLayout(context).apply {
            isClickable = true
            isFocusable = false
            contentDescription = action.label
            val icon = loadIcon(action.iconName)
            if (icon != null) {
                // 识屏是整圆图标；其他方形图标同样大小会显得更大，略缩到 0.85 倍（同 aicy）
                val iconSize = if (action == Action.SCREEN) size else (size * 0.85f).toInt()
                addView(ImageView(context).apply {
                    setImageDrawable(icon)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                }, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
            } else {
                SLog.i("OcrCapsule: 图标资源缺失 " + action.iconName)
            }
        }
    }

    private var iconResources: android.content.res.Resources? = null

    private fun loadIcon(name: String): Drawable? = runCatching {
        val res = iconResources ?: Cfg.sysContext()?.packageManager
            ?.getResourcesForApplication(APP_PACKAGE)
            ?.also { iconResources = it }
            ?: return null
        val id = res.getIdentifier(name, "drawable", APP_PACKAGE)
        if (id == 0) null else res.getDrawable(id, null)
    }.getOrNull()

    private fun dp(density: Float, value: Int): Int = (value * density + 0.5f).toInt()

    /** 和 aicy 相同的自绘玻璃配方（来自欧泡 Bub.kt）：渐变 + 噪点 + 高光描边 + 内阴影。 */
    private class GlassBackground(private val radius: Float, density: Float) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val grain = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = Math.max(1f, density)
        }
        private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = Math.max(1f, 2f * density)
        }
        private val path = Path()
        private val boundsF = RectF()

        init {
            val size = 48
            val pixels = IntArray(size * size)
            val random = java.util.Random(7L)
            for (index in pixels.indices) {
                val value = 0x58 + random.nextInt(0x58)
                pixels[index] = (0x0C shl 24) or (value shl 16) or (value shl 8) or value
            }
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            bitmap.setPixels(pixels, 0, size, 0, 0, size, size)
            grain.shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }

        override fun onBoundsChange(bounds: Rect) {
            boundsF.set(bounds)
            val height = bounds.height().toFloat().coerceAtLeast(1f)
            fill.shader = LinearGradient(
                0f, 0f, 0f, height,
                intArrayOf(0x9CFFFFFF.toInt(), 0x5CFFFFFF), null, Shader.TileMode.CLAMP
            )
            rim.shader = LinearGradient(
                0f, 0f, 0f, height,
                intArrayOf(0xE6FFFFFF.toInt(), 0x2EFFFFFF), null, Shader.TileMode.CLAMP
            )
            inner.shader = LinearGradient(
                0f, 0f, 0f, height,
                intArrayOf(0x00000000, 0x1F000000), floatArrayOf(0.45f, 1f),
                Shader.TileMode.CLAMP
            )
            path.reset()
            path.addRoundRect(boundsF, radius, radius, Path.Direction.CW)
        }

        override fun draw(canvas: Canvas) {
            canvas.drawPath(path, fill)
            canvas.drawPath(path, grain)
            canvas.drawPath(path, rim)
            val save = canvas.save()
            canvas.clipPath(path)
            canvas.drawPath(path, inner)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) {
            fill.alpha = alpha
            grain.alpha = (alpha * 0.08f).toInt().coerceIn(0, 255)
            rim.alpha = alpha
            inner.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            fill.colorFilter = colorFilter
            rim.colorFilter = colorFilter
            inner.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
