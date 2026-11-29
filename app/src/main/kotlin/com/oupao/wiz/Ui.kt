package com.oupao.wiz

/**
 * 名称：Ui —— 设置页 UI 构造工具（纯静态的 View/背景/颜色工厂）
 *
 * 进程/调用方：模块App（MainActivity / Pages 等构建界面时）
 * 关键点：底色/文字色都跟随系统暗色（night()），暗色下文字按亮度自动反色（adaptText）；
 *         row() 会根据 Caps 的能力位把不支持的开关置灰并显示「当前系统不支持此功能」；
 *         尺寸统一用 dp() 换算，避免不同密度下比例失真。
 */
object Ui {

    @JvmStatic
    fun bg(p2: Int, p3: Float): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setShape(0)
            setColor(p2)
            cornerRadius = p3
        }

    @JvmStatic
    fun box(p3: android.content.Context): android.widget.LinearLayout =
        android.widget.LinearLayout(p3).apply {
            orientation = 1
            layoutParams = android.widget.LinearLayout.LayoutParams(-1, -2)
        }

    @JvmStatic
    fun btn(p4: android.content.Context, p5: String, p6: android.view.View.OnClickListener): android.widget.Button =
        android.widget.Button(p4).apply {
            text = p5
            typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
            isAllCaps = false
            textSize = 16.0f
            background = bg(-13335809, dp(p4, 28).toFloat())
            setTextColor(adaptText(-1))
            setPadding(0, dp(p4, 18), 0, dp(p4, 18))
            setOnClickListener(p6)
        }

    @JvmStatic
    fun card(p6: android.content.Context): android.widget.LinearLayout {
        val v0_1 = android.widget.LinearLayout(p6).apply {
            orientation = 1
            background = bg(cardBg(), dp(p6, 24).toFloat())
            setPadding(0, 0, 0, 0)
            showDividers = 2
        }
        val v3_2 = android.graphics.drawable.GradientDrawable().apply {
            // 1820fix: 暗色下分隔线用浅色（原来的淡黑在黑底上看不见）
            setColor(if (night()) 0x33FFFFFF.toInt() else 520093696)
            setSize(1, 1)
        }
        v0_1.dividerDrawable = v3_2
        v0_1.dividerPadding = dp(p6, 20)
        val v2_2 = android.widget.LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(dp(p6, 18), dp(p6, 8), dp(p6, 18), 0)
        }
        v0_1.layoutParams = v2_2
        return v0_1
    }

    @JvmStatic
    fun csl(p6: Int, p7: Int): android.content.res.ColorStateList {
        var v0 = 0
        try {
            v0 = Class.forName("android.R\$attr").getField("state_checked").getInt(0)
        } catch (e: Throwable) {
        }
        val v1_2 = arrayOf(intArrayOf(v0), IntArray(0))
        val v2_5 = intArrayOf(p6, p7)
        return android.content.res.ColorStateList(v1_2, v2_5)
    }

    @JvmStatic
    fun dp(p4: android.content.Context, p5: Int): Int =
        (p5.toFloat() * p4.resources.displayMetrics.density + 0.5f).toInt()

    @JvmStatic
    fun navRow(p9: android.widget.LinearLayout, p10: String, p11: Int) {
        val v0 = p9.context
        val v1_1 = android.widget.LinearLayout(v0).apply {
            orientation = 0
            gravity = 16
            setPadding(dp(v0, 20), dp(v0, 14), dp(v0, 20), dp(v0, 14))
        }
        ripple(v1_1)
        t(v0, p10, 16.0f, -14935012, true).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
            v1_1.addView(this)
        }
        v1_1.addView(t(v0, "\u203a", 26.0f, -7434605, true))
        v1_1.setOnClickListener(`MA$PG`(p11))
        p9.addView(v1_1)
    }

    @JvmStatic
    fun navRow2(p2: android.widget.LinearLayout, p3: Int) {
        p2.setOnClickListener(`MA$PG`(p3))
    }

    @JvmStatic
    fun oval(p2: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setShape(1)
            setColor(p2)
        }

    @JvmStatic
    fun pad(p5: android.view.View, p6: Int, p7: Int, p8: Int, p9: Int) {
        val v0 = p5.context
        p5.setPadding(dp(v0, p6), dp(v0, p7), dp(v0, p8), dp(v0, p9))
    }

    @JvmStatic
    fun ripple(p4: android.view.View) {
        try {
            if (p4 != null) {
                p4.background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(436207616), null,
                    android.graphics.drawable.ColorDrawable(-1)
                )
            }
        } catch (e: Throwable) {
        }
    }

    @JvmStatic
    fun row(p9: android.widget.LinearLayout, p10: String, p11: String) {
        val v9_1 = p9.context
        val v0_1 = android.widget.LinearLayout(v9_1).apply {
            orientation = 0
            gravity = 16
            setPadding(dp(v9_1, 20), dp(v9_1, 14), dp(v9_1, 20), dp(v9_1, 14))
        }
        val v2_7 = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(436207616), null,
            android.graphics.drawable.ColorDrawable(-1)
        )
        v0_1.background = v2_7
        try {
            Rt.callLoose(v2_7, "setMaxRadius", arrayOf<Any?>(dp(v9_1, 30)))
        } catch (e: Throwable) {
        }
        val v2_8 = p11.indexOf('|')
        var v7_0 = p11
        var v8: String? = null
        if (v2_8 >= 0) {
            v7_0 = p11.substring(0, v2_8)
            v8 = p11.substring(v2_8 + 1)
        }
        val v1_6: android.view.View = if (v8 != null) {
            two(v9_1, v7_0, v8)
        } else {
            t(v9_1, v7_0, 16.0f, -14935012, false)
        }
        v1_6.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v0_1.addView(v1_6)
        val v1_9 = android.widget.Switch(v9_1)
        var v3_9 = 0
        if (p10 == "oupao_app_keep" && p10 == "oupao_fly_stay_off") v3_9 = 0
        if (p10 == "oupao_nohu_all") v3_9 = 0
        if (p10 == "oupao_sug_msg") v3_9 = 0
        if (p10 == "oupao_no_splash") v3_9 = 0
        if (p10 == "oupao_hide_icon") v3_9 = 0
        if (p10 == "oupao_bub_persist") v3_9 = 0

        var v2_14 = 0
        if (Cfg.getInt(p10, v3_9) != 1) v2_14 = 0 else v2_14 = 1
        val capName = Caps.capOf(p10)
        val capped = capName != null && java.lang.Boolean.TRUE != Caps.supported(capName)
        if (capped) {
            v2_14 = 0
            try {
                v0_1.removeViewAt(0)
                val nv = two(v9_1, v7_0, Caps.NO_SUPPORT)
                nv.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                v0_1.addView(nv, 0)
            } catch (ignore: Throwable) {
            }
            v1_9.isEnabled = false
            v1_9.alpha = 0.4f
            v0_1.setOnClickListener(object : android.view.View.OnClickListener {
                override fun onClick(x: android.view.View) {
                    try {
                        android.widget.Toast.makeText(x.context, Caps.NO_SUPPORT, android.widget.Toast.LENGTH_SHORT).show()
                    } catch (ignore: Throwable) {
                    }
                }
            })
        } else {
            v0_1.setOnClickListener(`Ui$C1`(v1_9))
        }
        v1_9.isChecked = v2_14 != 0
        v1_9.setOnCheckedChangeListener(`MainActivity$C1`(v9_1 as MainActivity, p10))
        v1_9.thumbTintList = csl(-13335809, -1)
        v1_9.trackTintList = csl(1026851583, -1447445)
        val v2_1 = android.widget.LinearLayout.LayoutParams(-2, -2).apply {
            setMargins(dp(v9_1, 12), 0, 0, 0)
        }
        v1_9.layoutParams = v2_1
        v0_1.addView(v1_9)
        v0_1.setOnClickListener(`Ui$C1`(v1_9))
        p9.addView(v0_1)
    }

    @JvmStatic
    fun rowNav(p9: android.widget.LinearLayout, p10: String, p11: String) {
        val v9_1 = p9.context
        val v0_1 = android.widget.LinearLayout(v9_1).apply {
            orientation = 0
            gravity = 16
            setPadding(dp(v9_1, 20), dp(v9_1, 14), dp(v9_1, 20), dp(v9_1, 14))
        }
        val v2_8 = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(436207616), null,
            android.graphics.drawable.ColorDrawable(-1)
        )
        v0_1.background = v2_8
        try {
            Rt.callLoose(v2_8, "setMaxRadius", arrayOf<Any?>(dp(v9_1, 30)))
        } catch (e: Throwable) {
        }
        val v2_9 = p11.indexOf('|')
        var v7 = p11
        var v8: String? = null
        if (v2_9 >= 0) {
            v7 = p11.substring(0, v2_9)
            v8 = p11.substring(v2_9 + 1)
        }
        val v1_6: android.view.View = if (v8 != null) {
            two(v9_1, v7, v8)
        } else {
            t(v9_1, v7, 17.0f, -14935012, true)
        }
        var v2_18 = 0
        v1_6.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
        v0_1.addView(v1_6)
        val v1_10 = t(v9_1, "\u203a", 26.0f, -7434605, true).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(-2, -2)
        }
        v0_1.addView(v1_10)
        val v1_12 = android.widget.Switch(v9_1)
        v2_18 = if (Cfg.getInt(p10, 0) != 1) 0 else 1
        v1_12.isChecked = v2_18 != 0
        v1_12.setOnCheckedChangeListener(`MainActivity$C1`(v9_1 as MainActivity, p10))
        v1_12.thumbTintList = csl(-13335809, -1)
        v1_12.trackTintList = csl(1026851583, -1447445)
        val v2_2 = android.widget.LinearLayout.LayoutParams(-2, -2).apply {
            setMargins(dp(v9_1, 12), 0, 0, 0)
        }
        v1_12.layoutParams = v2_2
        v0_1.addView(v1_12)
        v0_1.setOnClickListener(`Ui$C2`())
        p9.addView(v0_1)
    }

    @JvmStatic
    fun sl(p5: android.widget.SeekBar?, p6: android.content.Context) {
        try {
            if (p5 != null) {
                val v0_9 = oval(-13335809)
                val v2_1 = dp(p6, 22)
                v0_9.setSize(v2_1, v2_1)
                v0_9.setBounds(0, 0, v2_1, v2_1)
                p5.thumb = v0_9
                p5.progressTintList = android.content.res.ColorStateList.valueOf(1026851583)
                p5.progressBackgroundTintList = android.content.res.ColorStateList.valueOf(-1447445)
                p5.minimumHeight = dp(p6, 30)
                val v0_8 = dp(p6, 11)
                p5.thumbOffset = v0_8
                p5.setPadding(v0_8, p5.paddingTop, v0_8, p5.paddingBottom)
            }
        } catch (e: Throwable) {
        }
    }

    @JvmStatic
    fun t(p3: android.content.Context, p4: String?, p5: Float, p6: Int, p7: Boolean): android.widget.TextView {
        val v0_1 = android.widget.TextView(p3).apply {
            text = p4
            textSize = p5
            setTextColor(adaptText(p6))
        }
        if (p7) v0_1.typeface = android.graphics.Typeface.create("sans-serif-medium", 0)
        if (p4 != null && p4.length == 1 && p4[0].code == 8250) {
            v0_1.translationY = (-dp(p3, 3)).toFloat()
        }
        return v0_1
    }

    @JvmStatic
    fun two(p5: android.content.Context, p6: String, p7: String): android.widget.LinearLayout {
        val v0_1 = android.widget.LinearLayout(p5).apply {
            orientation = 1
            addView(t(p5, p6, 16.0f, -14935012, false))
        }
        val v1_1 = t(p5, p7, 13.0f, -7434605, false).apply {
            layoutParams = android.widget.LinearLayout.LayoutParams(-2, -2).apply {
                setMargins(0, dp(p5, 3), 0, 0)
            }
        }
        v0_1.addView(v1_1)
        return v0_1
    }

    /** 系统是否处于暗色模式（无需 Context） */
    @JvmField
    var nightFlag = -1

    @JvmField
    var appCtx: android.content.Context? = null

    @JvmStatic
    fun night(): Boolean = try {
        if (nightFlag >= 0) {
            nightFlag == 1
        } else {
            val mode = android.content.res.Resources.getSystem().configuration.uiMode and 48
            mode == 32
        }
    } catch (t: Throwable) {
        false
    }

    /** 页面底色 */
    @JvmStatic
    fun pageBg(): Int = if (night()) lGray(sysL("DarkMode_BackgroundMaxL", 0)) else -657929

    /** 卡片/分组底色 */
    @JvmStatic
    fun cardBg(): Int {
        val bgL = sysL("DarkMode_BackgroundMaxL", 0)
        var cardL = sysL("DarkMode_DialogBgMaxL", 14)
        val rel = bgL + 14
        if (cardL > rel) cardL = rel
        if (cardL < 8) cardL = 8
        return if (night()) lGray(cardL) else -1
    }

    /** 主文字色 */
    @JvmStatic
    fun textMain(): Int = if (night()) -1 else -14935012

    /** 次文字色 */
    @JvmStatic
    fun textSub(): Int = if (night()) -8355712 else -7434605

    /** 暗色下深色文字 → 浅色；白色/浅色文字保持不变 */
    @JvmStatic
    fun adaptText(c: Int): Int = try {
        if (!night()) {
            c
        } else {
            val a = (c ushr 24) and 0xFF
            if (a < 40) {
                c
            } else {
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val lum = (r * 299 + g * 587 + b * 114) / 1000
                if (lum < 90) (a shl 24) or 0xEDEDED
                else if (lum < 150) (a shl 24) or 0xB0B0B0
                else c
            }
        }
    } catch (t: Throwable) {
        c
    }

    /** 读系统暗色亮度阈值（ColorOS: DarkMode_BackgroundMaxL / DialogBgMaxL / ForegroundMinL） */
    @JvmStatic
    fun sysL(key: String, def: Int): Int = try {
        val ctx = appCtx ?: Cfg.sysContext()
        if (ctx == null) {
            def
        } else {
            android.provider.Settings.Global.getFloat(ctx.contentResolver, key, def.toFloat()).toInt()
        }
    } catch (t: Throwable) {
        def
    }

    /** 亮度 L(0~100) → 灰色 ARGB */
    @JvmStatic
    fun lGray(l0: Int): Int {
        var l = l0
        if (l < 0) l = 0
        if (l > 100) l = 100
        val g = l * 255 / 100
        return (0xFF shl 24) or (g shl 16) or (g shl 8) or g
    }
}
