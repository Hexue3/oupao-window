package com.oupao.wiz

/** 原 com.oupao.wiz.Pins：固定应用（「更多应用」页）的数据与构建。 */
class Pins {

    companion object {
        @JvmField
        var appMgr = false

        @Volatile
        private var appsC: Array<String>? = null

        @Volatile
        private var appsE = 0L

        /** 后台预热进行中（防止多个线程同时枚举 PackageManager） */
        private val appsLoading = java.util.concurrent.atomic.AtomicBoolean(false)

        @JvmField
        var card: android.widget.LinearLayout? = null

        @JvmField
        var deskBuild = false

        /** 独立两侧：当前操作侧（1=左 2=右），由呼出/面板入口设置 */
        @JvmField
        var curSide = 2

        /** 当前操作的环：0=主 1=内 2=外（三环各自独立一套数据） */
        @JvmField
        var curRing = 0

        @JvmField
        var tab = 0

        @JvmField
        var tab0: android.widget.TextView? = null

        @JvmField
        var tab1: android.widget.TextView? = null

        @JvmField
        var tabBox: android.widget.LinearLayout? = null

        /** 4.0-4311：小窗模式已移除 —— desk 页与应用共用面板那套固定应用 */
        @JvmStatic
        fun listDesk(): java.util.ArrayList<*> = list()

        /** 4.0-4311：同上，写回面板那套 */
        @JvmStatic
        fun saveDesk(v0: String?) {
            var v = v0
            try {
                if (v.isNullOrEmpty()) v = Cfg.PINS_EMPTY
                SLog.r("r-pins", "Pins.saveDesk -> $v", 1000L)
                Cfg.writePinsKey("oupao_fly_pins", v!!)
            } catch (t: Throwable) {
                SLog.e("Pins: saveDesk 异常", t)
            }
        }

        /**
         * 4739：扇形菜单一呼出就在后台预热「全部应用」列表。
         *
         * 冷启动（很久没开过面板）时 `AppList.all()` 的 30s 缓存已过期，
         * 第一次要同步枚举 PackageManager + 过滤隐藏应用，几百毫秒 ——
         * 正好卡在「更多应用」面板出场那一下（用户："时间久了呼出一次会卡一下、动效丢失"）。
         * 在用户还在划扇形的时候就先查好，面板打开只剩一次内存命中。
         */
        @JvmStatic
        fun prewarmApps(c: android.content.Context?) {
            val ctx = c ?: return
            val now = android.os.SystemClock.uptimeMillis()
            if (appsC != null && appsE - now >= 0) return
            if (!appsLoading.compareAndSet(false, true)) return
            try {
                Thread({
                    try {
                        loadApps(ctx)
                    } catch (_: Throwable) {
                    } finally {
                        appsLoading.set(false)
                    }
                }, "Oupao-PanelApps").apply { isDaemon = true }.start()
            } catch (_: Throwable) {
                appsLoading.set(false)
            }
        }

        private fun loadApps(p10: android.content.Context): Array<String> {
            // 4382：统一走 AppList（同一条枚举 + 隐藏应用过滤 + 分身），不再自己查 PackageManager
            val es = com.oupao.wiz.AppList.all(p10)
            val a = arrayOfNulls<String>(es.size)
            for (i in es.indices) {
                val e = es[i]
                a[i] = e.label + "\u0001" + e.tag()
            }
            @Suppress("UNCHECKED_CAST")
            val out = a as Array<String>
            appsC = out
            appsE = android.os.SystemClock.uptimeMillis() + 30000L
            return out
        }

        @JvmStatic
        fun apps(p10: android.content.Context): Array<String> {
            val cached = appsC
            val now = android.os.SystemClock.uptimeMillis()
            if (cached != null) {
                if (appsE - now >= 0) return cached
                // 4739：过期先用旧列表（面板立刻能开、不卡主线程），后台异步刷新
                prewarmApps(p10)
                return cached
            }
            var out = arrayOf<String>()
            try {
                out = loadApps(p10)
            } catch (t: Throwable) {
                SLog.e("Pins: apps 失败", t)
            }
            return out
        }

        @JvmStatic
        fun build() {
            try {
                // 小窗版「更多应用」固定是主环：避免沿用上次内/外环面板留下的 curRing
                curRing = 0
                buildDesk()
            } catch (e: Throwable) {
                SLog.e(e.toString())
            }
        }

        @JvmStatic
        fun buildDesk() {
            var v0: android.widget.LinearLayout? = null
            try {
                deskBuild = true
                Tm.reset()
                Tm.mark()
                v0 = MainActivity.pgPins
            } catch (e: Throwable) {
                deskBuild = false
                return
            }
            if (v0 != null) {
                v0!!.removeAllViews()
                val v1 = v0!!.context
                if (v1 != null) {
                    PinUI.topBarMgr(v1, v0!!, "\u66f4\u591a\u5e94\u7528")
                    val v2_1 = PinUI.pick(v1)
                    val v3_0 = v2_1.size
                    val v4_1 = list().size
                    val v5_1 = apps(v1).size
                    val v6_1 = StringBuilder().apply {
                        append("desk pick=").append(v3_0).append(" list=").append(v4_1)
                        append(" apps=").append(v5_1).append(" cfg=")
                        append(Cfg.getStr("oupao_fly_pins", "").length)
                    }
                    MainActivity.dlog(v6_1.toString())
                    Tm.log("p1.data")
                    if (v3_0 > 0) {
                        var v3_3: Int
                        PinUI.sectionTitle(v1, v0!!, "\u5df2\u6dfb\u52a0")
                        v3_3 = if (!appMgr) 5 else 1
                        PinUI.cardGrid(v1, v0!!, v2_1, v3_3)
                        Tm.log("p2.pins")
                    } else {
                        PinUI.sectionTitle(v1, v0!!, "\u8fd8\u6ca1\u6709\u56fa\u5b9a\u5e94\u7528\uff08\u70b9\u4e0b\u9762\u7684 + \u6dfb\u52a0\uff09")
                    }
                    tabBar(v1, v0!!)
                    val v3_5 = android.widget.LinearLayout(v1).apply { orientation = 1 }
                    tabBox = v3_5
                    v0!!.addView(v3_5)
                    buildTab()
                    Tm.log("p3.tools")
                }
            }
            deskBuild = false
        }

        @JvmStatic
        fun buildTab() {
            val v0_0: android.widget.LinearLayout? = try {
                tabBox
            } catch (e: Throwable) {
                return
            }
            if (v0_0 != null) {
                v0_0.removeAllViews()
                val v1 = v0_0.context
                if (v1 != null) {
                    val v2 = 1   // 4.0-4324：desk 模式已移除，固定页统一用管理模式徽标
                    var v5: Int
                    if (tab != 0) {
                        val v4_1 = java.util.ArrayList<Any?>(java.util.Arrays.asList<Any?>(*Tools.defs()))
                        v5 = if (v2 != 0) 4 else 5
                        PinUI.cardGrid(v1, v0_0, v4_1, v5)
                    } else {
                        try {
                            val v4_r = recents(v1)
                            if (v4_r.size > 0) {
                                PinUI.sectionTitle(v1, v0_0, "\u6700\u8fd1\u5e94\u7528")
                                PinUI.cardGrid(v1, v0_0, java.util.ArrayList<Any?>(v4_r), if (appMgr) 1 else 5)
                                SLog.i("Pins: \u6700\u8fd1\u5e94\u7528 n=" + v4_r.size)
                            }
                        } catch (ignore: Throwable) {
                        }
                        val v4_3 = java.util.ArrayList<Any?>(java.util.Arrays.asList<Any?>(*apps(v1)))
                        v5 = if (v2 != 0) 2 else 6
                        PinUI.cardGrid(v1, v0_0, v4_3, v5)
                    }
                    MainActivity.dlog("tabGrid tab=$tab mode=$v5 mgr=$v2")
                }
            }
        }

        /** 最近应用（tag 列表），数据来自侧边栏 */
        @JvmStatic
        fun recents(p5: android.content.Context): java.util.ArrayList<String> {
            val out = java.util.ArrayList<String>()
            try {
                var s: String? = Cfg.getStrFresh("recents", "")
                if (s.isNullOrEmpty()) s = Cfg.ggetC(p5, "recents")
                SLog.i("Pins: recents raw len=" + if (s == null) -1 else s.length)
                if (s.isNullOrEmpty()) return out
                val pm = p5.packageManager
                val seen = java.util.HashSet<String>()
                val pins = list()
                val lines = s.split("\n").toTypedArray()
                var i = 0
                while (i < lines.size && out.size < 8) {
                    val line = lines[i]
                    val c = line.indexOf('\u0001')
                    if (c <= 0) {
                        i++
                        continue
                    }
                    val pkg = line.substring(c + 1).trim()
                    if (pkg.isEmpty()) {
                        i++
                        continue
                    }
                    var cls: String? = null
                    try {
                        val it = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
                            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                            setPackage(pkg)
                        }
                        val list = pm.queryIntentActivities(it, 0)
                        if (list != null && list.size > 0) {
                            val ri = list[0]
                            if (ri.activityInfo != null) cls = ri.activityInfo.name
                        }
                    } catch (ignore: Throwable) {
                    }
                    if (cls == null) {
                        i++
                        continue
                    }
                    val tag = "$pkg#$cls"
                    if (pins.contains(tag)) {
                        i++
                        continue
                    }
                    if (!seen.add(tag)) {
                        i++
                        continue
                    }
                    out.add(tag)
                    i++
                }
            } catch (t: Throwable) {
                SLog.e("Pins: recents 失败", t)
            }
            return out
        }

        @Suppress("UNCHECKED_CAST")
        @JvmStatic
        fun cap5(p7: java.util.ArrayList<*>, p8: Int): java.util.ArrayList<*> = try {
            if (p8 > 0 && p8 > 5) {
                val v1_1 = java.util.ArrayList<Any?>()
                var v2 = 0
                while (v2 < 5) {
                    v1_1.add(p7[v2])
                    v2++
                }
                v1_1
            } else {
                p7
            }
        } catch (e: Throwable) {
            p7
        }

        @JvmStatic
        fun clones(p5: android.content.Context): Array<String> {
            try {
                p5.filesDir
            } catch (e: Throwable) {
            }
            var v0_0 = arrayOf<String>()
            val v1_1: String?
            try {
                var s = Cfg.getStrFresh("clones", "")
                if (s.isNullOrEmpty()) s = Cfg.ggetC(p5, "clones")
                v1_1 = s
            } catch (e: Throwable) {
                return v0_0
            }
            if (v1_1 != null && v1_1.isNotEmpty()) v0_0 = v1_1.split("\n").toTypedArray()
            return v0_0
        }

        @JvmStatic
        fun del(p2: String, p3: String): String {
            val v0 = parse(p2)
            v0.remove(p3)
            return join(v0)
        }

        @JvmStatic
        fun hit(p13: android.view.MotionEvent): android.view.View? {
            val v0_0 = card
            if (v0_0 != null) {
                val v1_1 = IntArray(2)
                val v2_1 = p13.rawX.toInt()
                val v3_1 = p13.rawY.toInt()
                var v4 = 0
                val v5 = v0_0!!.childCount
                while (v4 < v5) {
                    val v6_0 = v0_0!!.getChildAt(v4)
                    if (v6_0 is android.view.ViewGroup) {
                        val v6_1 = v6_0 as android.view.ViewGroup
                        var v7_1 = 0
                        val v8 = v6_1.childCount
                        while (v7_1 < v8) {
                            val v9 = v6_1.getChildAt(v7_1)
                            if (v9.tag != null) {
                                v9.getLocationOnScreen(v1_1)
                                val v11_1 = v1_1[0]
                                if (v2_1 >= v11_1 && v2_1 <= v9.width + v11_1) {
                                    val v11_2 = v1_1[1]
                                    if (v3_1 >= v11_2 && v3_1 <= v9.height + v11_2) return v9
                                }
                            }
                            v7_1++
                        }
                    }
                    v4++
                }
            }
            return null
        }

        @Suppress("UNCHECKED_CAST")
        @JvmStatic
        fun join(p4: java.util.ArrayList<*>?): String {
            val v0_1 = StringBuilder()
            var v1 = 0
            while (p4 != null && v1 < p4.size) {
                if (v1 != 0) v0_1.append(";")
                v0_1.append(p4[v1] as String)
                v1++
            }
            return v0_1.toString()
        }

        @JvmStatic
        fun label(p3: android.content.Context, p4: String): String = try {
            val v0_0 = p3.packageManager
            v0_0.getApplicationLabel(v0_0.getApplicationInfo(p4, 0)).toString()
        } catch (e: Throwable) {
            p4
        }

        @JvmStatic
        fun list(): java.util.ArrayList<String> = try {
            parse(
                if (curRing != 0 || Cfg.flySideSplit()) Cfg.ringPins(curRing, curSide)
                else Cfg.flyPins()
            )
        } catch (ignore: Throwable) {
            java.util.ArrayList<String>()
        }

        @JvmStatic
        fun navRow(p8: android.content.Context, p9: String, p10: String?): android.widget.LinearLayout {
            val v0_1 = android.widget.LinearLayout(p8).apply {
                orientation = 0
                gravity = 16
                setPadding(Ui.dp(p8, 20), Ui.dp(p8, 14), Ui.dp(p8, 20), Ui.dp(p8, 14))
            }
            Ui.ripple(v0_1)
            val v3_1 = android.widget.LinearLayout(p8).apply {
                orientation = 1
                layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                addView(Ui.t(p8, p9, 16.0f, -14935012, false))
            }
            if (p10 != null) v3_1.addView(Ui.t(p8, p10, 13.0f, -7434605, false))
            v0_1.addView(v3_1)
            v0_1.addView(Ui.t(p8, "\u203a", 28.0f, -7434605, true))
            return v0_1
        }

        @Suppress("UNCHECKED_CAST")
        @JvmStatic
        fun parse(p5: String?): java.util.ArrayList<String> {
            val v0_1 = java.util.ArrayList<String>()
            if (p5 != null && p5.isNotEmpty()) {
                val v1_2 = p5.split(";").toTypedArray()
                var v2 = 0
                while (v2 < v1_2.size) {
                    val v3_1 = v1_2[v2]
                    if (v3_1.isNotEmpty()) v0_1.add(v3_1)
                    v2++
                }
            }
            return v0_1
        }

        @JvmStatic
        fun pkg(p3: String): String = p3.split("#")[0]

        @JvmStatic
        fun swapOrder(from: String?, to: String?): java.util.ArrayList<String> {
            val out = java.util.ArrayList<String>()
            try {
                out.addAll(list())
                if (from == null || to == null || from == to) return out
                val i = out.indexOf(from)
                val j = out.indexOf(to)
                if (i < 0 || j < 0) return out
                out[i] = to
                out[j] = from
            } catch (t: Throwable) {
                SLog.e("Pins: swapOrder \u5f02\u5e38", t)
            }
            return out
        }

        @JvmStatic
        fun computeOrder(from: String?, to: String?): java.util.ArrayList<String> {
            val out = java.util.ArrayList<String>()
            try {
                out.addAll(list())
                if (from == null || to == null || from == to) return out
                var v1_1 = out.indexOf(from)
                val v2 = out.indexOf(to)
                if (v1_1 < 0 || v2 < 0) return out
                out.removeAt(v1_1)
                var v3 = v2
                if (v3 < 0) v3 = 0
                val size = out.size
                if (v3 > size) v3 = size
                out.add(v3, from)
            } catch (t: Throwable) {
                SLog.e("Pins: computeOrder \u5f02\u5e38", t)
            }
            return out
        }

        @JvmStatic
        fun saveOrderNoBuild(from: String?, to: String?) {
            try {
                if (from == null || to == null || from == to) return
                val v0_2 = list()
                val v1_1 = v0_2.indexOf(from)
                val v2 = v0_2.indexOf(to)
                if (v1_1 < 0 || v2 < 0) return
                v0_2.removeAt(v1_1)
                var v3 = v2
                if (v3 < 0) v3 = 0
                val v1_0 = v0_2.size
                if (v3 > v1_0) v3 = v1_0
                v0_2.add(v3, from)
                save(join(v0_2))
            } catch (t: Throwable) {
                SLog.e("Pins: saveOrderNoBuild \u5f02\u5e38", t)
            }
        }

        @JvmStatic
        fun reorder(p4: String?, p5: String?) {
            try {
                if (p4 != null && p5 != null && p4 != p5) {
                    val v0_2 = list()
                    val v1_1 = v0_2.indexOf(p4)
                    val v2 = v0_2.indexOf(p5)
                    if (v1_1 >= 0 && v2 >= 0) {
                        v0_2.removeAt(v1_1)
                        var v3 = v2
                        if (v3 < 0) v3 = 0
                        val v1_0 = v0_2.size
                        if (v3 > v1_0) v3 = v1_0
                        v0_2.add(v3, p4)
                        save(join(v0_2))
                        build()
                    }
                }
            } catch (e: Throwable) {
            }
        }

        @JvmStatic
        fun save(p3_: String?) {
            var p3 = p3_
            try {
                if (p3.isNullOrEmpty()) p3 = Cfg.PINS_EMPTY
                SLog.r("r-pins", "Pins.save(" + (if (curRing != 0) "ring$curRing" else if (Cfg.flySideSplit()) "side$curSide" else "panel") + ") -> $p3", 1000L)
                if (curRing != 0 || Cfg.flySideSplit()) {
                    Cfg.writeRingPins(curRing, curSide, p3!!)
                    return
                }
                Cfg.writePinsKey("oupao_fly_pins", p3!!)
            } catch (e: Throwable) {
            }
        }

        @JvmStatic
        fun styleOne(p3: android.widget.TextView?, p4: Boolean) {
            try {
                if (p3 != null) {
                    val v0 = p3.context
                    if (!p4) {
                        p3.setTextColor(Ui.adaptText(-6710887))
                        p3.background = Ui.bg(-855310, Ui.dp(v0, 19).toFloat())
                    } else {
                        p3.setTextColor(Ui.adaptText(-1))
                        p3.background = Ui.bg(-13669377, Ui.dp(v0, 19).toFloat())
                    }
                }
            } catch (e: Throwable) {
            }
        }

        @JvmStatic
        fun styleTabs() {
            val v1_2 = if (tab == 0) 1 else 0
            styleOne(tab0, v1_2 != 0)
            val v1_1 = if (tab == 1) 1 else 0
            styleOne(tab1, v1_1 != 0)
        }

        @JvmStatic
        fun tabBar(p8: android.content.Context, p9: android.widget.LinearLayout) {
            try {
                val v0_1 = android.widget.LinearLayout(p8).apply {
                    orientation = 0
                    gravity = 17
                }
                val v1_3 = tabBtn(p8, "\u5e94\u7528", 0).also { tab0 = it }
                val v2_1 = tabBtn(p8, "\u529f\u80fd", 1).also { tab1 = it }
                val v3_2 = android.widget.LinearLayout.LayoutParams(0, Ui.dp(p8, 38), 1.0f).apply {
                    rightMargin = Ui.dp(p8, 6)
                }
                v0_1.addView(v1_3, v3_2)
                val v3_4 = android.widget.LinearLayout.LayoutParams(0, Ui.dp(p8, 38), 1.0f).apply {
                    leftMargin = Ui.dp(p8, 6)
                }
                v0_1.addView(v2_1, v3_4)
                v0_1.setPadding(Ui.dp(p8, 20), Ui.dp(p8, 8), Ui.dp(p8, 20), Ui.dp(p8, 8))
                p9.addView(v0_1)
                styleTabs()
            } catch (e: Throwable) {
            }
        }

        @JvmStatic
        fun tabBtn(p3: android.content.Context, p4: String, p5: Int): android.widget.TextView? = try {
            android.widget.TextView(p3).apply {
                text = p4
                gravity = 17
                textSize = 15.0f
                tag = p5
                setOnClickListener(PinTab())
            }
        } catch (e: Throwable) {
            null
        }

        @JvmStatic
        fun withAdd(p3: String, p4: String): String {
            val v0 = parse(p3)
            if (v0.contains(p4)) return p3
            v0.add(p4)
            return join(v0)
        }
    }
}
