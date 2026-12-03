package com.oupao.wiz

import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 名称：聚合支付面板
 *
 * 进程/调用方：system_server（用系统 Context 直接加窗口）
 * 关键点：工具页「聚合支付」打开，2×2 网格，动作全部复用模块已有的侧边栏工具
 *   （wechat_paycode / wechat_scan / alipay_paycode / alipay_scan）；
 *   点击面板外或返回键关闭，模糊生效时把卡片透明度压到约 70%。
 */
object PayPanel {

    private var layer: FrameLayout? = null
    private var wm: WindowManager? = null

    @Volatile
    private var shown: Boolean = false

    @JvmStatic
    fun show() {
        hide()
        try {
            val ctx = Cfg.sysContext() ?: return
            val w = ctx.getSystemService("window") as WindowManager? ?: return
            wm = w
            val shownAt = SystemClock.uptimeMillis()
            val overlay = FrameLayout(ctx)
            overlay.setBackgroundColor(0x66000000)
            overlay.setOnTouchListener(object : View.OnTouchListener {
                override fun onTouch(v: View?, e: MotionEvent): Boolean {
                    // 打开后 300ms 内的触摸一律吞掉，避免触发面板的那一下立刻又把它关掉
                    if (SystemClock.uptimeMillis() - shownAt < 300L) {
                        return true
                    }
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                        hide()
                    }
                    return true
                }
            })

            val card = LinearLayout(ctx)
            card.orientation = LinearLayout.VERTICAL
            card.gravity = Gravity.CENTER
            card.setPadding(Ui.dp(ctx, 24), Ui.dp(ctx, 20), Ui.dp(ctx, 24), Ui.dp(ctx, 20))
            card.isClickable = true
            val bg = GradientDrawable()
            // 4.0-4319：面板改成**圆形**（之前是圆角矩形）
            bg.shape = GradientDrawable.OVAL
            bg.setColor(Ui.cardBg())
            card.background = bg

            val title = TextView(ctx)
            title.text = "聚合支付"
            title.textSize = 18f
            title.setTextColor(0xFF1A1A1A.toInt())
            title.gravity = Gravity.CENTER
            val tlp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            tlp.bottomMargin = Ui.dp(ctx, 12)
            card.addView(title, tlp)

            val aliases = Pay.tags()
            if (aliases.isEmpty()) {
                val empty = TextView(ctx)
                empty.text = "暂无启用的支付方式"
                empty.textSize = 14f
                empty.setTextColor(0xFF666666.toInt())
                empty.gravity = Gravity.CENTER
                card.addView(empty)
            } else {
                val grid = GridLayout(ctx)
                grid.columnCount = 2
                for (alias in aliases) {
                    val cell = LinearLayout(ctx)
                    cell.orientation = LinearLayout.VERTICAL
                    cell.gravity = Gravity.CENTER
                    cell.isClickable = true
                    cell.setOnClickListener(object : View.OnClickListener {
                        override fun onClick(v: View?) {
                            hide()
                            com.oupao.wiz.Tools.fire(Cfg.sysContext(), alias)
                        }
                    })
                    val icon = ImageView(ctx)
                    icon.scaleType = ImageView.ScaleType.FIT_CENTER
                    icon.setImageDrawable(Pay.icon(ctx, alias, Ui.dp(ctx, 44)))
                    cell.addView(icon, LinearLayout.LayoutParams(Ui.dp(ctx, 44), Ui.dp(ctx, 44)))
                    val label = TextView(ctx)
                    label.text = Pay.label(alias)
                    label.textSize = 13f
                    label.setTextColor(0xFF333333.toInt())
                    label.gravity = Gravity.CENTER
                    val llp = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    llp.topMargin = Ui.dp(ctx, 6)
                    cell.addView(label, llp)
                    val glp = GridLayout.LayoutParams()
                    glp.width = Ui.dp(ctx, 100)
                    glp.height = Ui.dp(ctx, 96)
                    grid.addView(cell, glp)
                }
                card.addView(
                    grid,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            // 4.0-4319：位置跟随「本次菜单呼出」的角落（与更多应用面板同一套判定）
            val fromLeft = com.oupao.wiz.CornerGesture.lastCornerSide == 1
            val dia = Ui.dp(ctx, 300)
            val clp = FrameLayout.LayoutParams(
                dia, dia,
                (if (fromLeft) Gravity.LEFT else Gravity.RIGHT) or Gravity.BOTTOM
            )
            clp.leftMargin = Ui.dp(ctx, 16)
            clp.rightMargin = Ui.dp(ctx, 16)
            clp.bottomMargin = Ui.dp(ctx, 110)
            overlay.addView(card, clp)

            val lp = WindowManager.LayoutParams()
            lp.type = 2003
            lp.format = -3
            lp.width = -1
            lp.height = -1
            lp.flags = 0x20 or 0x20000 // NOT_TOUCH_MODAL | ALT_FOCUSABLE_IM
            var blurOk = false
            try {
                lp.flags = lp.flags or 0x4 // FLAG_BLUR_BEHIND
                lp.setBlurBehindRadius(Ui.dp(ctx, 28))
                blurOk = true
            } catch (ignore: Throwable) {
                blurOk = false
            }
            lp.gravity = Gravity.CENTER
            lp.setTitle("oupao-pay")
            try {
                lp.setFitInsetsTypes(0)
            } catch (ignore: Throwable) {
            }
            overlay.isFocusableInTouchMode = true
            overlay.setOnKeyListener(object : View.OnKeyListener {
                override fun onKey(v: View?, keyCode: Int, e: KeyEvent): Boolean {
                    if (keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP) {
                        hide()
                        return true
                    }
                    return false
                }
            })
            w.addView(overlay, lp)
            // 与「更多应用」面板同一套材质：模糊生效时把卡片压到约 70% 不透明，透出磨砂
            if (blurOk) {
                try {
                    val cb0 = Ui.cardBg()
                    var a = (cb0 ushr 24) and 0xFF
                    if (a > 0xB4) {
                        a = 0xB4
                    }
                    if (a < 0x9A) {
                        a = 0x9A
                    }
                    bg.setColor((a shl 24) or (cb0 and 0x00FFFFFF))
                    card.invalidate()
                    SLog.i("OupaoPay: 已启用背景模糊（与更多应用一致）")
                } catch (ignore: Throwable) {
                }
            }
            layer = overlay
            shown = true
        } catch (t: Throwable) {
            SLog.e("OupaoPay: show 失败", t)
            hide()
        }
    }

    @JvmStatic
    fun isShown(): Boolean = shown

    @JvmStatic
    fun hide() {
        shown = false
        val v = layer
        val w = wm
        layer = null
        if (v != null && w != null) {
            try {
                w.removeView(v)
            } catch (ignore: Throwable) {
            }
        }
    }
}
