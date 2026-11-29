package com.oupao.wiz

class Bar {
    companion object {
        private var ai: android.view.animation.AccelerateInterpolator? = null
        private var di: android.view.animation.DecelerateInterpolator? = null

        /**
         * 插值器单例工厂（原来 acc/dec 各一份，仅类型与缓存字段不同）。
         * @param which 1=Accelerate 2=Decelerate
         */
        private fun itp(which: Int): android.view.animation.Interpolator? = try {
            if (which == 1) {
                if (ai == null) ai = android.view.animation.AccelerateInterpolator()
                ai
            } else {
                if (di == null) di = android.view.animation.DecelerateInterpolator()
                di
            }
        } catch (_: Throwable) {
            null
        }

        private fun acc(): android.view.animation.AccelerateInterpolator? =
            itp(1) as? android.view.animation.AccelerateInterpolator

        private fun dec(): android.view.animation.DecelerateInterpolator? =
            itp(2) as? android.view.animation.DecelerateInterpolator

        @JvmStatic
        fun fadeOut(p5: android.view.View?) {
            try {
                if (p5 != null) {
                    val v0 = p5.animate()
                    v0.alpha(0f)
                    v0.scaleX(0.85f)
                    v0.scaleY(0.85f)
                    v0.duration = 150
                    v0.interpolator = acc()
                    v0.start()
                }
            } catch (_: Throwable) {
                return
            }
        }

        @JvmStatic
        fun fan() {
            FlyH.FAN = FloatArray(2)
            FlyH.POS = FloatArray(2)
        }

        @JvmStatic
        fun grow(p1: android.view.View, p2: Int) {
            p1.scaleX = 1.0f
            p1.scaleY = 1.0f
        }

        @JvmStatic
        fun hit(p10: Float, p11: Float): Int {
            var v0 = 0
            var v1 = Float.MAX_VALUE
            var v3_0 = 0
            while (v3_0 < FlyH.cnt) {
                pos(v3_0)
                val v4 = FlyH.POS
                val v5_3 = FlyH.arcH.toFloat()
                val hcx = if (FlyH.side == 1) 0.0f else FlyH.sw.toFloat()
                val hcy = FlyH.sh.toFloat()
                val hrv = FlyH.rv
                val vcx = hcx + ((v4[0] + v5_3) - hcx) * hrv + FlyH.dv(v3_0, true)
                val vcy = hcy + ((v4[1] + v5_3) - hcy) * hrv + FlyH.dv(v3_0, false)
                val v6_4 = (vcx - p10) * (vcx - p10) + (vcy - p11) * (vcy - p11)
                if (v6_4 < v1) {
                    v1 = v6_4
                    v0 = v3_0
                }
                v3_0++
            }
            val v8_2 = StringBuilder()
            v8_2.append("Fly: hit p=")
            v8_2.append(p10.toInt())
            v8_2.append(",")
            v8_2.append(p11.toInt())
            v8_2.append(" minD2=")
            v8_2.append(v1.toInt())
            v8_2.append(" cnt=")
            v8_2.append(FlyH.cnt)
            v8_2.append(" arcH=")
            v8_2.append(FlyH.arcH)
            v8_2.append(" P0=")
            v8_2.append(FlyH.POS[0].toInt())
            v8_2.append(",")
            v8_2.append(FlyH.POS[1].toInt())
            SLog.r("r-fly-hit", v8_2.toString(), 2000L)
            if (v1 > (FlyH.arcH.toFloat() * 1.2f) * (FlyH.arcH.toFloat() * 1.2f)) {
                v0 = -1
            }
            return v0
        }

        @JvmStatic
        fun jelly(p8: android.view.View) {
            try {
                var v0_1 = FloatArray(5)
                v0_1 = floatArrayOf(0.20000000298023224f, 1.149999976158142f, 0.9200000166893005f, 1.0399999618530273f, 1.0f)
                val v1_8 = android.animation.PropertyValuesHolder.ofFloat("scaleX", *v0_1)
                val v2_6 = android.animation.PropertyValuesHolder.ofFloat("scaleY", *v0_1)
                val v3_0 = arrayOfNulls<android.animation.PropertyValuesHolder>(2)
                v3_0[0] = v1_8
                v3_0[1] = v2_6
                val v1_0 = android.animation.ObjectAnimator.ofPropertyValuesHolder(p8, *v3_0)
                v1_0.duration = 480
                v1_0.start()
                p8.alpha = 0f
                var v1_4 = FloatArray(2)
                v1_4 = floatArrayOf(0.0f, 1.0f)
                val v2_3 = arrayOfNulls<android.animation.PropertyValuesHolder>(1)
                v2_3[0] = android.animation.PropertyValuesHolder.ofFloat("alpha", *v1_4)
                val v1_7 = android.animation.ObjectAnimator.ofPropertyValuesHolder(p8, *v2_3)
                v1_7.duration = 140
                v1_7.start()
            } catch (_: Throwable) {
                return
            }
        }

        @JvmStatic
        fun more(p4: android.content.Context): android.view.View {
            // 1820fix: 3 个等距圆点。gap 用公式 (iconPx-3*dot)/4 计算，
            // 使"点间距"与"两侧留白"完全相等（容器居中后自动成立）。
            val iconPx = FlyH.spxIcon(p4, 36)
            var dot = (iconPx.toFloat() * 0.125f).toInt()
            if (dot < 6) dot = 6
            var gap = (iconPx - 3 * dot) / 4
            if (gap < 4) gap = 4
            val row = android.widget.LinearLayout(p4)
            row.orientation = 0
            row.gravity = 17
            val bg = android.graphics.drawable.GradientDrawable()
            bg.shape = 1
            bg.setColor(-13335809)          // 恢复原底色
            row.background = bg
            for (i in 0 until 3) {
                val v = android.view.View(p4)
                val gd = android.graphics.drawable.GradientDrawable()
                gd.shape = 1
                gd.setColor(-1)
                v.background = gd
                val lp = android.widget.LinearLayout.LayoutParams(dot, dot)
                lp.setMargins(if (i == 0) 0 else gap, 0, 0, 0)
                row.addView(v, lp)
            }
            SLog.i(
                "Fly: more 三点 dot=$dot gap=$gap iconPx=$iconPx total=${3 * dot + 2 * gap} bg=#" +
                    Integer.toHexString(-13335809)
            )
            return row
        }

        @JvmStatic
        fun place() {
            val v0 = FlyH.items
            if (v0 != null) {
                val v1 = v0.size
                var v2 = 0
                while (v2 < v1) {
                    val v3 = v0[v2]
                    if (v3 != null) put(v3, v2)
                    v2++
                }
            }
        }

        @JvmStatic
        fun pop(p8: android.view.View, p9: Int) {
            var v0_2: android.view.ViewPropertyAnimator? = null
            var v4_1 = 0
            try {
                p8.scaleX = 0.6f
                p8.scaleY = 0.6f
                p8.alpha = 0f
                v0_2 = p8.animate()
                v0_2!!.alpha(1.0f)   // 只动 alpha，scale 交给 wobble()
                v0_2!!.duration = 200
                v4_1 = (p9.toLong() * 25).toInt()
            } catch (_: Throwable) {
                p8.alpha = 1.0f      // 动画没建起来也必须恢复不透明，否则永远透明
                p8.scaleX = 1.0f
                p8.scaleY = 1.0f
                return
            }
            if (v4_1 > 75) v4_1 = 75
            v0_2!!.startDelay = v4_1.toLong()
            v0_2!!.interpolator = dec()
            v0_2!!.start()               // start() 必须无条件执行
        }

        @JvmStatic
        fun pos(p8: Int) {
            var v7 = 0f
            val v1 = FlyH.cnt
            val v5_0 = FlyH.rad
            v7 = if (v1 > 1) {
                (p8.toFloat() * 72.0f / (v1 - 1).toFloat()) + 9.0f
            } else {
                45.0f
            }
            var v2_3 = 0f
            val v2_2 = Arc.cosDeg(v7) * v5_0
            val v3_2 = Arc.sinDeg(v7) * v5_0
            val v6 = FlyH.arcH.toFloat()
            v2_3 = if (1 != FlyH.side) {
                (FlyH.sw.toFloat() - v2_2) - v6
            } else {
                v2_2 - v6
            }
            val v3_3 = (FlyH.sh.toFloat() - v3_2) - v6
            val v4_7 = FlyH.POS
            v4_7[0] = v2_3
            v4_7[1] = v3_3
        }

        @JvmStatic
        fun press(p4: android.view.View?, p5: Boolean) {
            try {
                if (p4 != null) {
                    if (!p5) {
                        val v1 = p4.animate()
                        v1.scaleX(1.0f)
                        v1.scaleY(1.0f)
                        v1.alpha(1.0f)
                        v1.duration = 180
                        v1.interpolator = android.view.animation.OvershootInterpolator(2f)
                        v1.start()
                    } else {
                        p4.scaleX = 0.85999995f
                        p4.scaleY = 0.85999995f
                    }
                }
            } catch (_: Throwable) {
                return
            }
        }

        @JvmStatic
        fun put(p7: android.view.View, p8: Int) {
            pos(p8)
            val v0 = FlyH.POS
            val v3_0 = v0[1] - FlyH.roy.toFloat()
            p7.translationX = v0[0] - FlyH.rox.toFloat()
            p7.translationY = v3_0
            p7.visibility = 0
            pop(p7, p8)
            try {
                val v1_2 = IntArray(2)
                p7.getLocationOnScreen(v1_2)
                val v2_1 = StringBuilder()
                v2_1.append("Fly: item ")
                v2_1.append(p8)
                v2_1.append(" on=")
                v2_1.append(v1_2[0])
                v2_1.append(",")
                v2_1.append(v1_2[1])
                v2_1.append(" pos=")
                v2_1.append(FlyH.POS[0].toInt())
                v2_1.append(",")
                v2_1.append(FlyH.POS[1].toInt())
                SLog.i(v2_1.toString())
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun wobble() {
            val v0: Array<android.view.View?>? = try {
                FlyH.items
            } catch (_: Throwable) {
                return
            }
            if (v0 != null) {
                val v1 = v0.size
                var v2 = 0
                while (v2 < v1) {
                    val v3 = v0[v2]
                    if (v3 != null) {
                        if (FlyH.sel != v2) {
                            var v4_1 = FloatArray(5)
                            v4_1 = floatArrayOf(0.0f, -13.0f, 9.0f, -4.0f, 0.0f)
                            val v5_1 = android.animation.PropertyValuesHolder.ofFloat("rotation", *v4_1)
                            var v6_1 = FloatArray(5)
                            v6_1 = floatArrayOf(0.6000000238418579f, 1.100000023841858f, 0.9599999785423279f, 1.0299999713897705f, 1.0f)
                            val v7_1 = android.animation.PropertyValuesHolder.ofFloat("scaleX", *v6_1)
                            val v8_1 = android.animation.PropertyValuesHolder.ofFloat("scaleY", *v6_1)
                            val v9_1 = arrayOfNulls<android.animation.PropertyValuesHolder>(3)
                            v9_1[0] = v5_1
                            v9_1[1] = v7_1
                            v9_1[2] = v8_1
                            val v5_2 = android.animation.ObjectAnimator.ofPropertyValuesHolder(v3, *v9_1)
                            v5_2.duration = 520
                            v5_2.startDelay = v2.toLong() * 22
                            v5_2.start()
                        }
                    }
                    v2++
                }
            }
        }

        @JvmStatic
        fun arc(p8: android.content.Context, p9: android.view.ViewGroup, p10: java.util.ArrayList<*>, p11: Int): Array<android.view.View?> {
            val v0_0 = p10.size
            val v1_1 = FlyH.spxIcon(p8, 36)
            val v2_1 = arrayOfNulls<android.view.View>(v0_0 + 1)
            FlyH.items = v2_1
            val v3_1 = more(p8)
            p9.addView(v3_1, android.widget.FrameLayout.LayoutParams(v1_1, v1_1))
            FlyH.items!![0] = v3_1
            for (v3_0 in 0 until v0_0) {
                val v4_4 = bubble(p8, p10[v3_0] as String)
                p9.addView(v4_4, android.widget.FrameLayout.LayoutParams(v1_1, v1_1))
                FlyH.items!![v3_0 + 1] = v4_4
            }
            return FlyH.items!!
        }

        private fun badgeClone(p17: android.graphics.Bitmap, p18: Int, p19: String, p20: String): android.graphics.Bitmap? {
            val v1 = p17
            val v2 = p20
            try {
                val v4 = p19.split("#").toTypedArray()
                if (v4.size < 3) return v1
                val v5 = v4[2].toInt()
                if (v5 <= 0) return v1
                var n = Sug.cloneIndexOf(v2, v5)
                if (n <= 0) n = 1
                // 3416：直接取系统原生分身角标 drawable（getUserBadgeForDensity →
                //   oplus-framework-res 的 oplus_ic_corp_badge_case_multiapp_N），
                //   不再从合成图标里裁 40px / 逐像素差分抠角标。
                val ctx0 = Cfg.sysContext()
                if (ctx0 != null) {
                    try {
                        val left = FlyH.side == 1
                        val icon0 = ctx0.packageManager.getApplicationIcon(v2)
                        val bmSys = Sug.cloneBitmap(icon0, p18, v5, true, left)
                        if (bmSys != null) {
                            SLog.i("Fly: 分身原生角标 $v2 #$n left=$left")
                            return bmSys
                        }
                    } catch (tb: Throwable) {
                        SLog.e("Fly: 分身原生角标异常", tb)
                    }
                }
                val left2 = FlyH.side == 1
                return Sug.numBadge(v1, p18, n, left2)
            } catch (t: Throwable) {
                return v1
            }
        }

        @JvmStatic
        fun boost(p2: android.view.View, p3: Int) {
            try {
                p2.animate().cancel()
            } catch (_: Throwable) {
            }
            p2.alpha = 1.0f
            p2.scaleX = 1.35f
            p2.scaleY = 1.35f
        }

        @JvmStatic
        fun bubble(p6: android.content.Context, p7: String): android.view.View {
            if (!p7.startsWith("tool#")) {
                val v0_4 = android.widget.ImageView(p6)
                val v1_1 = p7.split("#")[0]
                var v2_1: android.graphics.drawable.Drawable? = null
                var v3_1 = 0
                var v4: android.graphics.Bitmap? = null
                try {
                    v2_1 = p6.packageManager.getApplicationIcon(v1_1)
                    v3_1 = FlyH.spxIcon(p6, 36)
                    v4 = Sug.iconOf(v2_1, v3_1)
                } catch (_: Throwable) {
                    return v0_4
                }
                if (v4 != null) {
                    v4 = Sug.iconRound(v4, v3_1)
                }
                // v4 为空或透明度过低 → 用 circleFitIcon 自算包围盒重裁
                if (v4 == null || Sug.opaque(v4) < 4) {
                    val v9 = Sug.circleFitIcon(v2_1, v3_1)
                    if (v9 != null) {
                        val bmC9 = badgeClone(v9, v3_1, p7, v1_1)
                        v0_4.setImageBitmap(bmC9 ?: v9)
                        return v0_4
                    }
                }
                if (v4 != null) {
                    val bmC4 = badgeClone(v4, v3_1, p7, v1_1)
                    v0_4.setImageBitmap(bmC4 ?: v4)
                    return v0_4
                }
                SLog.i("app-round-NULL:$v1_1 size=$v3_1")
                if (v2_1 != null) {
                    v0_4.setImageDrawable(v2_1)
                }
                return v0_4
            }
            // tool# 前缀：走 Tools.drawable
            val v2_2 = Tools.drawable(p6, p7)
            if (v2_2 == null) {
                val v0_1 = android.widget.TextView(p6)
                v0_1.gravity = 17
                v0_1.text = Tools.icon(p7)
                v0_1.textSize = 22.0f
                v0_1.setTextColor(Ui.adaptText(-1))
                v0_1.background = Ui.oval(-0x2b2b2c)
                return v0_1
            }
            val v0_5 = android.widget.ImageView(p6)
            val v1_10 = FlyH.spxIcon(p6, 36)
            var v3_2 = Sug.iconOf(v2_2, v1_10)
            if (v3_2 != null) {
                v3_2 = Sug.iconRound(v3_2, v1_10)
            }
            if (v3_2 == null) {
                v0_5.setImageDrawable(v2_2)
                return v0_5
            }
            v0_5.setImageBitmap(v3_2)
            return v0_5
        }

        @JvmStatic
        fun cloneDrawable(p11: android.content.Context?, p12: String?, p13: android.graphics.drawable.Drawable?): android.graphics.drawable.Drawable? {
            if (p11 == null || p12 == null) return p13
            if (p13 == null) return p13
            return try {
                val v0_1 = p12.split("#").toTypedArray()
                if (v0_1.size < 3) return p13
                val v1_2 = v0_1[2].toInt()
                if (v1_2 <= 0) return p13
                val v5 = Ui.dp(p11, 40)
                // 3416：直接贴系统原生角标，不再裁切合成图标。
                val bm = Sug.cloneBitmap(p13, v5, v1_2, false, false)
                if (bm != null) {
                    SLog.i("Fly: 卡片分身原生角标 ${v0_1[0]} uid=$v1_2 size=$v5")
                    return android.graphics.drawable.BitmapDrawable(p11.resources, bm)
                }
                p13
            } catch (_: Throwable) {
                p13
            }
        }
    }
}
