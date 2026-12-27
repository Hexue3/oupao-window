package com.oupao.wiz

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/**
 * TransferDockWindow —— 自建窗口承载「中转站」原生面板（4760 起）。
 *
 * 思路照 Hoerire/Free 的「全部应用」：不碰侧边栏自己的窗口/状态机，
 * 直接 new 一个 ROM 的 `TransferDockPanel(Context)`，放进我们自己建的 overlay 窗口。
 *
 * 容器用 ROM 的 `SidebarPanelMaterialLayout`（系统原生毛玻璃材质）。
 * 4776 的「白底四角方形灰」= 容器默认 elevation 的阴影层；4784 布局后把 elevation 三连设 0 后消失。
 */
object TransferDockWindow {

    private const val CLS = "com.oplus.smartsidebar.panelview.transferdock.view.TransferDockPanel"

    @Volatile private var root: FrameLayout? = null
    @Volatile private var wm: WindowManager? = null
    @Volatile private var panelView: View? = null
    /** 承载卡片的部分（SidebarPanelMaterialLayout 或回退时的 panelView）—— 动画对它做 */
    @Volatile private var card: View? = null

    /** 当前是否已经显示 */
    fun isShowing(): Boolean = root != null

    /**
     * 显示中转站。
     * @param ctx 侧边栏的 Context（来自 UserPanelView.context，带主题）
     * @param host 侧边栏的 UserPanelView（用于取 ClassLoader 与面板宽度）
     */
    @JvmStatic
    fun show(ctx: Context, host: View): Boolean {
        SLog.i("TransferDockWindow: show 进入 root=" + (root != null))
        if (root != null) return true
        return runCatching {
            val cl = host.javaClass.classLoader ?: ClassLoader.getSystemClassLoader()
            val cls = Class.forName(CLS, false, cl)
            val v = cls.getConstructor(Context::class.java).newInstance(ctx) as View

            val w = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val dm = ctx.resources.displayMetrics
            val sw = dm.widthPixels
            val sh = dm.heightPixels

            // 几何：照 ROM 原生（右侧玻璃卡片）。
            fun hostInt(name: String): Int = runCatching {
                val f = host.javaClass.getDeclaredField(name); f.isAccessible = true; f.getInt(host)
            }.getOrDefault(0)
            val pw = hostInt("dualColumnUserPanelWidth").let { if (it > 0) it else hostInt("singleColumnUserPanelWidth") }
                .let { if (it > 0) it else sw * 42 / 100 }
            val ph = hostInt("mPanelHeightInEdit").let { if (it > 0) it else hostInt("mPanelHeight") }
                .let { if (it > 0) it else sh * 64 / 100 }
            val top = hostInt("mPanelLayoutTop").let { if (it > 0) it else 267 }
            val right = sw - 66
            val left = right - pw
            SLog.i("TransferDockWindow: 几何 pw=$pw ph=$ph left=$left top=$top")

            val r = object : FrameLayout(ctx) {
                override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                    if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                        if (event.action == KeyEvent.ACTION_UP) dismiss()
                        return true
                    }
                    return super.dispatchKeyEvent(event)
                }

                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    // 点窗口外（FLAG_WATCH_OUTSIDE_TOUCH）→ 关闭（窗口是卡片大小，外面不归我们）
                    if (event.action == MotionEvent.ACTION_OUTSIDE) {
                        dismiss()
                        return true
                    }
                    return super.dispatchTouchEvent(event)
                }
            }
            r.setBackgroundColor(0)
            r.clipChildren = false

            // 卡片容器：ROM 的 SidebarPanelMaterialLayout（原生毛玻璃材质）
            var container: FrameLayout? = null
            runCatching {
                val mc = Class.forName(
                    "com.oplus.smartsidebar.panelview.edgepanel.custom.SidebarPanelMaterialLayout",
                    false, cl
                )
                val c = mc.getConstructor(Context::class.java).newInstance(ctx) as FrameLayout
                runCatching {
                    val fr = mc.getDeclaredField("materialRadius"); fr.isAccessible = true; fr.setFloat(c, 64f)
                }.onFailure { SLog.i("TransferDockWindow: materialRadius 设置失败 " + it) }
                runCatching {
                    mc.getMethod("setRadius", Float::class.javaPrimitiveType).invoke(c, 64f)
                    mc.getMethod("setCardRoundCornerRadius", Float::class.javaPrimitiveType).invoke(c, 64f)
                }.onFailure { SLog.i("TransferDockWindow: setRadius 失败 " + it) }
                mc.getMethod("setMaterialBlurEnabled", Boolean::class.javaPrimitiveType).invoke(c, true)
                c.addView(v, FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
                container = c
            }.onFailure { SLog.e("TransferDockWindow: MaterialLayout 容器失败", it) }

            val lpView = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
            if (container != null) {
                r.addView(container, lpView)
                card = container
            } else {
                r.addView(v, lpView)
                card = v
                runCatching {
                    val g = GradientDrawable()
                    g.setColor(Color.argb(0xF2, 0xFF, 0xFF, 0xFF))
                    g.cornerRadius = 64f
                    v.background = g
                    v.clipToOutline = true
                }
            }

            // 入场动画作用于整个 card 容器（含毛玻璃），并在 blur 设好之后才开始
            val animTarget: View = card ?: v
            animTarget.alpha = 0f
            animTarget.scaleX = 0.9f
            animTarget.scaleY = 0.9f
            animTarget.pivotX = pw / 2f
            animTarget.pivotY = ph / 2f

            // 窗口就是卡片大小（不是全屏）—— 拖拽的 drop 落点按「该点所在窗口」算。
            val lp = WindowManager.LayoutParams(
                pw, ph,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.LEFT
                x = left
                y = top
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            }
            w.addView(r, lp)
            root = r
            wm = w
            panelView = v

            // 隐藏 ROM 的 transfer_back 返回箭头（INVISIBLE，保留占位让标题对齐）
            runCatching {
                val id = ctx.resources.getIdentifier("transfer_back", "id", "com.coloros.smartsidebar")
                if (id != 0) {
                    v.findViewById<View>(id)?.visibility = View.INVISIBLE
                }
            }.onFailure { SLog.e("TransferDockWindow: 隐藏返回箭头失败", it) }

            fun startEnterAnim() {
                runCatching {
                    animTarget.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(700)
                        .setInterpolator(android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f))
                        .start()
                }.onFailure { animTarget.alpha = 1f }
            }

            val ct = container
            if (ct != null) {
                ct.post {
                    runCatching {
                        ct.javaClass.getMethod(
                            "setMaterialBlurEnabled", Boolean::class.javaPrimitiveType
                        ).invoke(ct, true)
                        ct.javaClass.getMethod(
                            "setMaterialBlurProgress", Float::class.javaPrimitiveType
                        ).invoke(ct, 1f)
                    }.onFailure { SLog.e("TransferDockWindow: attach 后 setMaterialBlur 失败", it) }
                    // 4784：白底四角方形灰 = 容器默认 elevation 的阴影层。
                    //   必须在布局后（ct.post）设，创建时设会被 CardView 的 layout 覆盖。
                    runCatching {
                        ct.elevation = 0f
                        ct.javaClass.getMethod("setCardElevation", Float::class.javaPrimitiveType).invoke(ct, 0f)
                        ct.javaClass.getMethod("setMaxCardElevation", Float::class.javaPrimitiveType).invoke(ct, 0f)
                    }.onFailure { SLog.i("TransferDockWindow: post elevation 清零失败 " + it) }
                    startEnterAnim()
                }
            } else {
                startEnterAnim()
            }

            // 反射调 loadData()（ROM enter() 里才会调）
            runCatching {
                val ld = cls.getDeclaredMethod("loadData")
                ld.isAccessible = true
                ld.invoke(v)
            }.onFailure { SLog.e("TransferDockWindow: loadData 失败", it) }
            SLog.i("TransferDockWindow: 已加到窗口 " + sw + "x" + sh)
            true
        }.onFailure { SLog.e("TransferDockWindow: show 失败", it) }.getOrDefault(false)
    }

    @JvmStatic
    fun dismiss() {
        val r = root ?: return
        val w = wm
        val c = card
        root = null
        wm = null
        panelView = null
        card = null
        if (w == null) return
        runCatching {
            if (c != null) {
                c.animate()
                    .alpha(0f).scaleX(0.9f).scaleY(0.9f)
                    .setDuration(200)
                    .setInterpolator(android.view.animation.PathInterpolator(0.4f, 0f, 0.6f, 1f))
                    .withEndAction { runCatching { w.removeView(r) } }
                    .start()
            } else {
                w.removeView(r)
            }
        }.onFailure { runCatching { w.removeView(r) } }
        SLog.i("TransferDockWindow: 已关闭")
    }
}
