package com.oupao.wiz

/** 原 com.oupao.wiz.MiniView：迷你窗的自绘遮罩 + 放大/静音按钮。 */
class MiniView(p7: android.content.Context) : android.view.View(p7) {

    private var bg = false
    private var bigger = false
    private var cx = 0f
    private var cx2 = 0f
    private var cy1 = 0f
    private var cy2 = 0f
    private var d = 0f
    private val fm = android.graphics.Paint.FontMetrics()
    private val g = FloatArray(6)
    private var ico1 = "\u00d7"
    private var ico2 = "+"
    private val mini = android.graphics.Rect()
    private var mu = false
    private var muted = false
    private var mv = 0
    private var pDim: android.graphics.Paint
    private var pFill: android.graphics.Paint
    private var pIco: android.graphics.Paint
    private var pIco2: android.graphics.Paint
    private var press = 0
    private var rad = 0f
    private var sx = 0f
    private var sy = 0f

    init {
        setWillNotDraw(false)
        press = 0
        mv = 0
        isFocusable = true
        isFocusableInTouchMode = true
        val v0_7 = android.graphics.Paint().apply {
            isAntiAlias = true
            color = 1711276032
        }
        pDim = v0_7
        val v0_9 = android.graphics.Paint().apply {
            isAntiAlias = true
            color = -335544321
        }
        pFill = v0_9
        val v0_11 = android.graphics.Paint().apply {
            isAntiAlias = true
            isFakeBoldText = true
            color = -13421773
            textAlign = android.graphics.Paint.Align.CENTER
        }
        pIco = v0_11
        val v0_14 = android.graphics.Paint().apply {
            isAntiAlias = true
            style = android.graphics.Paint.Style.STROKE
            color = -13421773
            strokeWidth = 0.16f
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        pIco2 = v0_14
        press = 0
    }

    private fun btn(p12: android.graphics.Canvas, p13: Int) {
        val v1_0 = try {
            if (press == p13) 153 else 235
        } catch (e: Throwable) {
            MiniUI.ex(e)
            return
        }
        var v5 = 0f
        var v4 = 0f
        val v2 = pFill
        v2.alpha = v1_0
        if (p13 != 1) {
            v4 = cx2
            v5 = cy2
        } else {
            v4 = cx
            v5 = cy1
        }
        val v8_1 = d * 0.5f
        p12.drawCircle(v4, v5, v8_1, v2)
        val v3_0 = v8_1 * 0.85f
        val v10_1 = android.graphics.Path()
        if (p13 != 1) {
            if (bigger) {
                v10_1.moveTo(-0.5f, -0.5f)
                v10_1.lineTo(-0.15f, -0.15f)
                v10_1.lineTo(-0.15f, -0.45f)
                v10_1.moveTo(-0.15f, -0.15f)
                v10_1.lineTo(-0.45f, -0.15f)
                v10_1.moveTo(0.5f, 0.5f)
                v10_1.lineTo(0.15f, 0.15f)
                v10_1.lineTo(0.15f, 0.45f)
                v10_1.moveTo(0.15f, 0.15f)
                v10_1.lineTo(0.45f, 0.15f)
            } else {
                v10_1.moveTo(-0.15f, -0.15f)
                v10_1.lineTo(-0.5f, -0.5f)
                v10_1.lineTo(-0.5f, -0.15f)
                v10_1.moveTo(-0.5f, -0.5f)
                v10_1.lineTo(-0.15f, -0.5f)
                v10_1.moveTo(0.15f, 0.15f)
                v10_1.lineTo(0.5f, 0.5f)
                v10_1.lineTo(0.5f, 0.15f)
                v10_1.moveTo(0.5f, 0.5f)
                v10_1.lineTo(0.15f, 0.5f)
            }
        } else {
            if (!muted) {
                spkPath(v10_1)
                v10_1.moveTo(0.28f, -0.25f)
                v10_1.lineTo(0.58f, 0.28f)
                v10_1.moveTo(0.58f, -0.25f)
                v10_1.lineTo(0.28f, 0.28f)
            } else {
                spkPath(v10_1)
                v10_1.moveTo(0.2f, -0.2f)
                v10_1.lineTo(0.2f, 0.2f)
                v10_1.moveTo(0.4f, -0.4f)
                v10_1.lineTo(0.4f, 0.4f)
            }
        }
        p12.save()
        p12.translate(v4, v5)
        p12.scale(v3_0, v3_0)
        p12.drawPath(v10_1, pIco2)
        p12.restore()
    }

    companion object {
        @JvmStatic
        fun geo(p8: android.graphics.Rect?, p9: FloatArray?) {
            if (p8 != null && p9 != null) {
                var v1_3 = p8.width()
                val v2_5 = p8.height()
                if (v1_3 > v2_5) v1_3 = v2_5
                val v1_2 = Math.min(Math.max(v1_3 * 0.38f, 80.0f), 180.0f)
                p9[0] = v1_2
                val v2_4 = p8.centerX().toFloat()
                p9[1] = v2_4
                p9[5] = v2_4
                val v3_3 = p8.centerY().toFloat()
                var v4_1 = v1_2 * 0.85f
                p9[2] = v3_3 - v4_1
                p9[3] = v3_3 + v4_1
                p9[4] = p8.width() * 0.06f
                if (p8.width() > p8.height()) {
                    // 3415：横屏 / 宽迷你窗（视频类，w>h）走「两个按钮左右并排」。
                    //   1.0625f 原来被反编译成整数字面量 1062836634，算出按钮在屏幕外。
                    var off = p9[0] * 1.0625f
                    val maxOff = Math.max(0f, p8.width() * 0.5f - p9[0] * 0.5f - 6f)
                    if (off > maxOff) off = maxOff
                    val v0 = p9[1]
                    p9[1] = v0 - off
                    p9[5] = v0 + off
                    val v5_8 = p8.centerY().toFloat()
                    p9[2] = v5_8
                    p9[3] = v5_8
                } else {
                    val maxV = Math.max(0f, p8.height() * 0.5f - p9[0] * 0.5f - 6f)
                    if (v4_1 > maxV) {
                        v4_1 = maxV
                        p9[2] = v3_3 - v4_1
                        p9[3] = v3_3 + v4_1
                    }
                }
            }
        }

        @JvmStatic
        fun hitIn(p9: FloatArray?, p10: Float, p11: Float): Int {
            var v0 = 0
            if (p9 != null) {
                val v1_3 = p9[0]
                if (v1_3 > 0) {
                    val v8 = (v1_3 * 0.5f + 10.0f) * (v1_3 * 0.5f + 10.0f)
                    if ((p10 - p9[1]) * (p10 - p9[1]) + (p11 - p9[2]) * (p11 - p9[2]) >= v8) {
                        if ((p10 - p9[5]) * (p10 - p9[5]) + (p11 - p9[3]) * (p11 - p9[3]) < v8) {
                            v0 = 2
                        }
                    } else {
                        v0 = 1
                    }
                }
            }
            return v0
        }

        @JvmStatic
        private fun pick(p2: android.graphics.Paint, p3: String, p4: String): String =
            try {
                if (!p2.hasGlyph(p3)) p4 else p3
            } catch (e: Throwable) {
                MiniUI.ex(e)
                p3
            }

        @JvmStatic
        private fun spkPath(p8: android.graphics.Path) {
            p8.moveTo(-0.5f, -0.2f)
            p8.lineTo(-0.25f, -0.2f)
            p8.lineTo(0f, -0.5f)
            p8.lineTo(0f, 0.5f)
            p8.lineTo(-0.25f, 0.2f)
            p8.lineTo(-0.5f, 0.2f)
            try {
                p8.close()
            } catch (e: Throwable) {
            }
        }
    }

    fun hit(p4: Float, p5: Float): Int {
        var v0_1: Int
        try {
            v0_1 = hitIn(g, p4, p5)
        } catch (e: Throwable) {
            MiniUI.ex(e)
            return 0
        }
        if (v0_1 != 1) {
            if (v0_1 == 2 && !bg) v0_1 = 0
        } else {
            // 照 MiniView 的 hit(FF)I 还原：!mu 时恒返回 0。
            if (!mu) v0_1 = 0
        }
        return v0_1
    }

    override fun onDraw(p13: android.graphics.Canvas) {
        val v8: android.graphics.Rect = try {
            mini
        } catch (e: Throwable) {
            MiniUI.ex(e)
            return
        }
        if (!v8.isEmpty) {
            val v5 = rad
            p13.drawRoundRect(v8.left.toFloat(), v8.top.toFloat(), v8.right.toFloat(), v8.bottom.toFloat(), v5, v5, pDim)
            if (mu) btn(p13, 1)
            if (bg) btn(p13, 2)
        }
    }

    override fun onKeyDown(p2: Int, p3: android.view.KeyEvent): Boolean = try {
        if (p2 != 4) {
            super.onKeyDown(p2, p3)
        } else {
            MiniUI.hide()
            true
        }
    } catch (e: Throwable) {
        MiniUI.ex(e)
        true
    }

    override fun onTouchEvent(p7: android.view.MotionEvent): Boolean {
        var v0_0 = 0
        var v1_0 = 0f
        var v2_1 = 0f
        try {
            v0_0 = p7.actionMasked
            v1_0 = p7.rawX
            v2_1 = p7.rawY
        } catch (e: Throwable) {
            MiniUI.ex(e)
            return true
        }
        if (v0_0 != 0) {
            if (v0_0 != 1) {
                if (v0_0 == 2 && Math.abs(v1_0 - sx) > 60.0f) {
                    val v3_4 = width
                    if (v3_4 > 0) {
                        val v4_1 = sx
                        if (v4_1 >= 30.0f) {
                            if (v4_1 >= v3_4 - 30.0f) mv = 1
                        } else {
                            mv = 1
                        }
                        if (mv != 0) {
                            MiniUI.lg2("MiniView: edge-back", 0, 0)
                            MiniUI.hide()
                            return true
                        }
                    }
                }
                if (v0_0 == 3) {
                    press = 0
                    invalidate()
                }
            } else {
                val v1_1 = hit(v1_0, v2_1)
                val v2_0 = press
                press = 0
                invalidate()
                MiniUI.lg2("MiniView: up hit=", v1_1, v2_0)
                if (v1_1 != v2_0 || v1_1 == 0) {
                    MiniUI.hide()
                } else {
                    MiniUI.act(v1_1)
                }
            }
        } else {
            sx = v1_0
            sy = v2_1
            mv = 0
            val v3_17 = hit(v1_0, v2_1)
            press = v3_17
            MiniUI.lg2("MiniView: dn hit=", v3_17, v3_17)
            invalidate()
            if (v3_17 == 0) MiniUI.hide()
        }
        return true
    }

    fun setMini(p7: android.graphics.Rect) {
        try {
            val v0_0 = mini
            v0_0.set(p7)
            val v1 = g
            geo(v0_0, v1)
            val v2_1 = v1[0]
            d = v2_1
            cx = v1[1]
            cx2 = v1[5]
            cy1 = v1[2]
            cy2 = v1[3]
            rad = v1[4]
            pIco.textSize = v2_1 * 0.5f
            invalidate()
        } catch (e: Throwable) {
            MiniUI.ex(e)
        }
    }

    fun setState(p6: Boolean, p7: Boolean) {
        muted = p6
        bigger = p7
        mu = Cfg.muteDirect()
        bg = Cfg.miniBig()
        val v0_2 = pIco
        val v3_0 = pick(v0_2, "\ud83d\udd07", "\u00d7")
        val vtmp4 = pick(v0_2, "\ud83d\udd0a", "\u266a")
        ico1 = if (!p6) v3_0 else vtmp4
        val v3_1 = pick(v0_2, "\u2922", "+")
        val vtmp6 = pick(v0_2, "\u2921", "-")
        ico2 = if (!p7) v3_1 else vtmp6
        invalidate()
    }
}
