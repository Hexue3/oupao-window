package com.oupao.wiz

/** 原 com.oupao.wiz.PinUI：「更多应用」页的 UI 构建工具。 */
class PinUI {

    companion object {
        /** 3168：标题区顶部留白（进程内固定） */
        @JvmField
        var topPadOnce = -1

        @JvmField
        var barDone = false

        @JvmField
        var railView: android.view.View? = null

        @JvmStatic
        fun cardGrid(p12: android.content.Context, p13: android.widget.LinearLayout, p14: MutableList<Any?>, p15: Int) {
            var v0_0 = 0
            try {
                v0_0 = p14.size
                SLog.v(java.lang.String.valueOf(v0_0))
            } catch (e: Throwable) {
                SLog.e(e.toString())
                return
            }
            if (v0_0 > 0) {
                val v8 = Ui.card(p12).apply {
                    showDividers = 0
                    setPadding(Ui.dp(p12, 16), Ui.dp(p12, 14), Ui.dp(p12, 16), Ui.dp(p12, 14))
                }
                PgGrid.reset()
                PgGrid.lastLetter = null
                if (p15 == 2 || p15 == 6) {
                    java.util.Collections.sort(p14, PinCmp())
                }
                val v6 = Pins.listDesk()
                val v7 = p14.iterator()
                while (v7.hasNext()) {
                    var v3: String? = null
                    var v2_1: String? = null
                    val v9_1 = v7.next() as String
                    val v1_25 = v9_1.indexOf("\u0001")
                    if (v1_25 < 0) {
                        v3 = v9_1
                        v2_1 = labelOf(p12, v9_1)
                    } else {
                        v2_1 = v9_1.substring(0, v1_25)
                        val v1_26 = v1_25 + 1
                        val v10_0 = v9_1.indexOf("\u0001", v1_26)
                        if (v10_0 < 0) {
                            v3 = v9_1.substring(v1_26)
                        } else {
                            v3 = v9_1.substring(v1_26, v10_0)
                            PgGrid.setEmoji(v9_1.substring(v10_0 + 1))
                        }
                    }
                    if ((p15 == 2 || p15 == 6) && v6.contains(v3)) continue

                    var v5_1 = 0
                    if (p15 != 3) {
                        v5_1 = 10000
                        if (p15 != 1) {
                            if (v6.contains(v3)) v5_1 = 10001
                        } else {
                            v5_1 = 10003
                        }
                    }
                    if (p15 == 5 || p15 == 6) v5_1 = 0
                    val v10_3 = v5_1
                    if (p15 == 1 || p15 == 5 || v10_3 != 10001) {
                        if (p15 == 2 || p15 == 6) {
                            val v0_35 = firstLetter(v2_1!!)
                            if (v0_35 != PgGrid.lastLetter) {
                                PgGrid.lastLetter = v0_35
                                PgGrid.gcol = 0
                                PgGrid.grow = null
                                compactTitle(p12, v8, v0_35)
                            }
                        }
                        var v4_0: android.graphics.drawable.Drawable? = null
                        if (p15 != 3) {
                            if (!v3!!.startsWith("tool#")) {
                                val v0_6 = v3!!.indexOf("#")
                                if (v0_6 >= 0) {
                                    v4_0 = Bar.cloneDrawable(p12, v3, Ico.d(p12, v3!!.substring(0, v0_6)))
                                }
                                if (v4_0 == null) {
                                    PgGrid.setEmoji(v2_1!!.substring(0, 1).uppercase())
                                    v4_0 = null
                                }
                            } else {
                                v4_0 = Tools.drawable(p12, v3)
                                if (v4_0 != null) PgGrid.setEmoji(null)
                            }
                        }
                        PgGrid.cell(p12, v8, v2_1, v3, v4_0, v10_3)
                        val v0_14 = PgGrid.lastCell
                        val v4_2: Any? = when {
                            p15 == 3 -> `PinT`(v3!!)
                            p15 == 5 || p15 == 6 -> `PinL`(v3!!)
                            p15 == 1 -> `PinR`(v3!!)
                            v10_3 != 10001 -> `PinW`(v3!!)
                            else -> null
                        }
                        if (v4_2 != null) {
                            val v1_12 = PgGrid.lastBadge
                            if (v1_12 == null) {
                                PgGrid.lastCell?.setOnClickListener(v4_2 as android.view.View.OnClickListener)
                            } else {
                                v1_12.setOnClickListener(v4_2 as android.view.View.OnClickListener)
                            }
                        }
                        if (p15 == 1 && v0_14 != null) {
                            val vNeedMgr = p13 !== MainActivity.pgPins
                            val vTag = v3
                            val vBadge = PgGrid.lastBadge
                            val vTouch = vBadge ?: v0_14
                            val vCell = v0_14
                            val vCommit = object : PinDrag.Commit {
                                override fun onMove(from: String, to: String) {
                                    PinDrop.applyOrder(from, to, vCell)
                                }
                            }
                            PinDrag.attach(v8, vCell, vCell, vNeedMgr, vCommit)
                            if (vBadge != null && vBadge !== vCell) {
                                PinDrag.attach(v8, vBadge, vCell, vNeedMgr, vCommit)
                            }
                        }
                        continue
                    }
                }
                PgGrid.reset()
                if (p15 == 1 && p13 === MainActivity.pgPins) Pins.card = v8
                p13.addView(v8)
            }
        }

        @JvmStatic
        private fun compactTitle(p6: android.content.Context, p7: android.widget.LinearLayout, p8: String) {
            val v0_1: android.widget.TextView = try {
                Ui.t(p6, p8, 14.0f, -8750470, false).also { Ui.pad(it, 0, 4, 0, 4) }
            } catch (e: Throwable) {
                return
            }
            if (p7.childCount == 0) {
                p7.addView(v0_1)
            } else {
                val v1_3 = android.widget.LinearLayout.LayoutParams(-2, -2).apply {
                    topMargin = Ui.dp(p6, 14)
                }
                p7.addView(v0_1, v1_3)
            }
        }

        @JvmStatic
        fun firstLetter(p5: String?): String {
            if (p5.isNullOrEmpty()) return "A"
            val v0_3 = p5[0]
            if (v0_3.code < 128) {
                return if (v0_3 in 'A'..'Z' || v0_3 in 'a'..'z') v0_3.uppercaseChar().toString() else "#"
            }
            try {
                val cached = cFirst[v0_3]
                if (cached != null) return cached
            } catch (ignore: Throwable) {
            }
            var v4_0 = "#"
            try {
                val one = v0_3.toString()
                val c = col()
                if (c != null) {
                    if (c.compare(one, "\u963f") >= 0) {
                        v4_0 = "A"
                        var i = BOUND.length - 1
                        while (i >= 0) {
                            if (c.compare(one, BOUND[i].toString()) >= 0) {
                                v4_0 = BOUND_L[i].toString()
                                break
                            }
                            i--
                        }
                    } else {
                        v4_0 = "#"
                    }
                } else {
                    v4_0 = firstLetterGbk(p5)
                }
            } catch (ignore: Throwable) {
                try {
                    v4_0 = firstLetterGbk(p5)
                } catch (ignore2: Throwable) {
                    v4_0 = "#"
                }
            }
            try {
                cFirst[v0_3] = v4_0
            } catch (ignore: Throwable) {
            }
            return v4_0
        }

        /** 拼音初始字母的区间边界字（按拼音升序）与对应字母 */
        const val BOUND = "\u963f\u516b\u64e6\u642d\u86fe\u53d1\u5676\u54c8\u51fb\u5580\u5783\u5988\u62ff\u54e6\u5564\u671f\u7136\u6492\u584c\u6316\u6614\u538b\u531d"
        const val BOUND_L = "ABCDEFGHJKLMNOPQRSTWXYZ"
        private var coll: java.text.Collator? = null
        private val cFirst = java.util.HashMap<Char, String>()

        @JvmStatic
        fun col(): java.text.Collator? {
            if (coll == null) {
                try {
                    val c = java.text.Collator.getInstance(java.util.Locale.CHINA)
                    c.strength = java.text.Collator.PRIMARY
                    coll = c
                } catch (t: Throwable) {
                    return null
                }
            }
            return coll
        }

        /** 原 GBK 区间表实现（仅作兜底） */
        @JvmStatic
        fun firstLetterGbk(p5: String): String {
            val v0_3 = p5[0]
            if (v0_3.code < 19968) {
                if (v0_3.code < 65 || (v0_3.code > 90 && (v0_3.code < 97 || v0_3.code > 122))) return "#"
                return p5.substring(0, 1).uppercase()
            }
            try {
                val b = p5.substring(0, 1).toByteArray(charset("GBK"))
                val v = (b[0].toInt() and 255 shl 8) or (b[1].toInt() and 255)
                val th = arrayOf("54481:Z", "53689:Y", "52980:X", "52698:W", "52218:T", "51446:S", "51387:R", "50906:Q")
                for (s in th) {
                    val t = s.substring(0, s.indexOf(':')).toInt()
                    if (v >= t) return s.substring(s.indexOf(':') + 1)
                }
            } catch (ignore: Throwable) {
            }
            return "#"
        }

        @JvmStatic
        private fun labelOf(p6: android.content.Context, p7: String): String {
            try {
                if (p7.startsWith("tool#")) {
                    val l = Tools.label(p7)
                    if (!l.isNullOrEmpty()) return l
                    return p7
                }
            } catch (ignore: Throwable) {
            }
            val v0: Array<String> = try {
                Pins.apps(p6)
            } catch (e: Throwable) {
                return p7
            }
            var v1 = 0
            while (v1 < v0.size) {
                val v2_1 = v0[v1]
                val v3_1 = v2_1.indexOf("\u0001")
                if (v3_1 < 0 || v2_1.substring(v3_1 + 1) != p7) {
                    v1++
                } else {
                    return v2_1.substring(0, v3_1)
                }
            }
            return p7
        }

        @JvmStatic
        fun letterAt(p2: Int): String = when {
            p2 != 0 -> if (p2 == 27) "#" else (64 + p2).toChar().toString()
            else -> "\u2605"
        }

        @JvmStatic
        fun letterBar(p9: android.content.Context, p10: android.view.View): android.widget.LinearLayout {
            val v0_1 = android.widget.LinearLayout(p9).apply {
                orientation = 1
                gravity = 16
            }
            var v1_3 = 0
            while (v1_3 < 28) {
                val v3: String = if (v1_3 == 0) "\u2605" else if (v1_3 == 27) "#" else (64 + v1_3).toChar().toString()
                val v4_1 = android.widget.TextView(p9).apply {
                    text = v3
                    textSize = 11.0f
                    setTextColor(Ui.adaptText(-7303024))
                    gravity = 17
                    setPadding(Ui.dp(p9, 5), 1, Ui.dp(p9, 5), 1)
                }
                val v5_5 = sl(p10, v1_3)
                if (v5_5 != null) v4_1.setOnTouchListener(v5_5)
                v4_1.setOnClickListener(`PinIdx`(v3, p10))
                v0_1.addView(v4_1)
                v1_3++
            }
            v0_1.layoutParams = android.widget.LinearLayout.LayoutParams(-2, -2)
            return v0_1
        }

        @JvmStatic
        fun order(p10: MutableList<Any?>): java.util.ArrayList<Any?> {
            val v0_1: java.util.ArrayList<Any?> = try {
                java.util.ArrayList()
            } catch (e: Throwable) {
                return p10 as java.util.ArrayList<Any?>
            }
            if (p10 != null) {
                val v1 = Pins.listDesk()
                val v2 = v1.size
                var v3 = 0
                while (v3 < v2) {
                    val v4_0 = v1[v3]
                    if (v4_0 is String) {
                        val v4_1 = v4_0
                        var v5_1 = 0
                        while (v5_1 < p10.size) {
                            val v6_1 = p10[v5_1]
                            if (v6_1 is String) {
                                val v6_2 = v6_1
                                val v7_1 = tagOf(v6_2)
                                if (v7_1 != null && v4_1 == v7_1) {
                                    v0_1.add(v6_2)
                                    p10.removeAt(v5_1)
                                    break
                                }
                            }
                            v5_1++
                        }
                    }
                    v3++
                }
                v0_1.addAll(p10)
            }
            return v0_1
        }

        @JvmStatic
        fun pick(p8: android.content.Context): java.util.ArrayList<Any?> {
            val v1_1 = java.util.ArrayList<Any?>()
            val v0_1: Array<String>
            val v2: java.util.ArrayList<*>
            try {
                v0_1 = Pins.apps(p8)
                v2 = Pins.listDesk()
            } catch (e: Throwable) {
                return v1_1
            }
            var v3_1 = 0
            while (v3_1 < v0_1.size) {
                val v4_1 = v0_1[v3_1]
                val v5_4 = v4_1.indexOf("\u0001")
                if (v5_4 >= 0 && v2.contains(v4_1.substring(v5_4 + 1))) v1_1.add(v4_1)
                v3_1++
            }
            val v0_0 = Tools.tags()
            val v3_0 = Tools.defs()
            var v4_0 = 0
            while (v4_0 < v0_0.size) {
                if (v2.contains(v0_0[v4_0])) v1_1.add(v3_0[v4_0])
                v4_0++
            }
            return order(v1_1)
        }

        @JvmStatic
        fun rail(p6: android.content.Context, p7: android.view.View?) {
            val v0_2: android.view.View? = try {
                SLog.v("start")
                railView
            } catch (e: Throwable) {
                SLog.v("ERR $e")
                return
            }
            if (v0_2 != null) {
                val v1_2 = v0_2.parent
                if (v1_2 != null) (v1_2 as android.view.ViewGroup).removeView(v0_2)
            }
            if (p7 != null) {
                val v1_1 = letterBar(p6, p7)
                var vc: android.content.Context = p6
                var guard = 0
                while (vc !is android.app.Activity && vc is android.content.ContextWrapper && guard < 8) {
                    vc = vc.baseContext
                    guard++
                }
                if (vc !is android.app.Activity) {
                    SLog.v("rail: ctx 不是 Activity, 跳过")
                    return
                }
                val v2_0 = vc.window
                if (v2_0 != null) {
                    val v2_1 = v2_0.decorView
                    if (v2_1 != null) {
                        val v2_2 = v2_1.findViewById<android.view.View>(16908290)
                        if (v2_2 != null) {
                            SLog.v("content ok")
                            val v3_2 = android.widget.FrameLayout.LayoutParams(-2, -2).apply {
                                gravity = 21
                                rightMargin = 6
                            }
                            (v2_2 as android.view.ViewGroup).addView(v1_1, v3_2)
                            railView = v1_1
                            SLog.v("added")
                        }
                    }
                }
            }
        }

        @JvmStatic
        fun sectionTitle(p5: android.content.Context, p6: android.widget.LinearLayout, p7: String) {
            val v0_1 = Ui.t(p5, p7, 13.0f, -8750470, false)
            Ui.pad(v0_1, 16, 2, 16, 2)
            p6.addView(v0_1)
        }

        @JvmStatic
        fun sl(p4: android.view.View, p5: Int): android.view.View.OnTouchListener? {
            var v0_1: `PinSl`? = null
            try {
                v0_1 = `PinSl`(p4, p5)
            } catch (e: Throwable) {
                SLog.e(e.toString())
                v0_1 = null
            }
            return v0_1
        }

        @JvmStatic
        fun tagOf(p6: String): String? {
            val v1 = try {
                p6.indexOf('\u0001')
            } catch (e: Throwable) {
                return null
            }
            if (v1 < 0) return null
            val v2 = v1 + 1
            val v3 = p6.indexOf('\u0001', v2)
            return if (v3 < 0) p6.substring(v2) else p6.substring(v2, v3)
        }

        @JvmStatic
        fun topBarMgr(p8: android.content.Context, p9: android.widget.LinearLayout, p10: String) {
            var v1_7: String? = null
            val v0_1: android.widget.LinearLayout = try {
                android.widget.LinearLayout(p8).apply {
                    orientation = 0
                    gravity = 16
                    var vSb = MainActivity.sbH
                    if (vSb <= 0) {
                        try {
                            val id = resources.getIdentifier("status_bar_height", "dimen", "android")
                            if (id > 0) vSb = resources.getDimensionPixelSize(id)
                        } catch (ignore: Throwable) {
                        }
                    }
                    if (vSb < 0) vSb = 0
                    if (topPadOnce < 0) topPadOnce = vSb
                    setPadding(0, topPadOnce, 0, 0)
                    vSb = topPadOnce
                    addView(MainActivity.mkArrow(p8))
                }
            } catch (e: Throwable) {
                return
            }
            val fRow = v0_1
            val fSb = v0_1.paddingTop // vSb = topPadOnce，与原来的局部值一致
            val v1_2 = Ui.t(p8, p10, 22.0f, -14935012, true).apply { Ui.pad(this, 8, 4, 18, 4) }
            v0_1.post {
                try {
                    var ph = 0
                    if (fRow.parent is android.view.View) {
                        ph = (fRow.parent as android.view.View).paddingTop
                    }
                    android.util.Log.i(
                        "OupaoCfg",
                        "PinUI: topBar h=" + fRow.height + " padTop=" + fRow.paddingTop + " sb=" + fSb +
                                " parentPadTop=" + ph + " appMgr=" + Pins.appMgr + " mode=" + Cfg.moreMode()
                    )
                } catch (ignore: Throwable) {
                }
            }
            v1_2.isHapticFeedbackEnabled = false
            // 4.0-4307：小窗模式已移除，长按切换呼出方式一并删除
            v0_1.addView(v1_2)
            v0_1.addView(android.view.View(p8), android.widget.LinearLayout.LayoutParams(0, -1, 1.0f))
            v1_7 = if (Pins.appMgr) "\u5b8c\u6210" else "\u7ba1\u7406"
            val v1_9 = Ui.t(p8, v1_7, 15.0f, -13669377, false).apply { Ui.pad(this, 8, 4, 16, 4) }
            v1_9.setOnClickListener(PinMgr())
            v0_1.addView(v1_9)
            p9.addView(v0_1)
        }
    }
}
