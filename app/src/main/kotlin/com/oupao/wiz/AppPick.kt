package com.oupao.wiz

/**
 * 「生效应用」名单页的内容构建器（**模块内普通子页**，不是弹窗）。
 *
 * 页面外壳（← 返回 + 标题 + 卡片）由 MainActivity 的 page 6 提供，
 * 这里只负责往卡片里铺「应用行」，样式与模块其它页的行保持一致：
 * 左右 20dp、上下 10dp、图标 24dp、名称 16sp、右侧开关。
 *
 * 语义：**名单为空 = 全部应用生效**。在「全部」状态下关掉某个应用时，
 * 会把它展开成「全部 - 该应用」再落盘，行为等价于官方那种「每个应用一个开关」。
 */
class AppPick {
    companion object {
        /** 入口行/标题用：把当前状态写出来 */
        @JvmStatic
        fun label(title: String, key: String): String {
            val l = Cfg.pkgList(key)
            return title + if (l.isEmpty()) "（全部应用）" else "（" + l.size + " 个）"
        }

        /** 当前状态文案 */
        @JvmStatic
        fun summary(key: String): String {
            val l = Cfg.pkgList(key)
            return if (l.isEmpty()) "当前：未选择（= 全部应用生效）" else "当前：已选 " + l.size + " 个应用"
        }

        /**
         * 把名单铺进卡片。每次进入该页都会重建一次（应用列表不常变，够用）。
         *
         * @param search    搜索框（可空）。非空时会把过滤逻辑挂上去，输入即筛选。
         * @param onChanged 任何改动后的回调（可空），用来刷新标题/摘要
         */
        @JvmStatic
        fun buildList(
            c: android.content.Context?,
            card: android.widget.LinearLayout?,
            key: String,
            search: android.widget.EditText?,
            onChanged: Runnable?
        ) {
            if (c == null || card == null) {
                return
            }
            try {
                card.removeAllViews()
                val dp = Ui.dp(c, 1)
                val sel = Cfg.pkgList(key)
                val apps = appNames(c)

                val allPkgs = java.util.ArrayList<String>()
                for (i in apps.indices) {
                    allPkgs.add(java.lang.String.valueOf(apps[i][1]))
                }

                // ---------- 顶部：当前状态 + 恢复全部 ----------
                val head = android.widget.LinearLayout(c)
                head.orientation = android.widget.LinearLayout.HORIZONTAL
                head.gravity = 16
                head.setPadding(dp * 20, dp * 12, dp * 20, dp * 12)

                val sum = Ui.t(c, summary(key), 13.0f, Ui.textSub(), false)
                sum.layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                head.addView(sum)

                val reset = Ui.t(c, "恢复全部", 14.0f, Ui.textMain(), false)
                Ui.ripple(reset)
                reset.setOnClickListener { _ ->
                    try {
                        Cfg.saveList(key, java.util.ArrayList<String>())
                        sel.clear()
                        sum.text = summary(key)
                        // 开关全部回到「开」
                        for (k in 0 until card.childCount) {
                            val r = card.getChildAt(k)
                            val sw = findSwitch(r)
                            if (sw != null) {
                                val tag = sw.tag
                                if (tag == null) {
                                    continue
                                }
                                sw.setOnCheckedChangeListener(null)
                                sw.isChecked = false
                                sw.setOnCheckedChangeListener(
                                    listenerFor(key, allPkgs, sel, tag.toString(), sum, onChanged)
                                )
                            }
                        }
                        onChanged?.run()
                    } catch (ignored: Throwable) {
                    }
                }
                head.addView(reset)
                card.addView(head)

                // ---------- 应用行 ----------
                val rows = java.util.ArrayList<Array<Any?>>()
                for (i in apps.indices) {
                    val it = apps[i]
                    val pkg = java.lang.String.valueOf(it[1])
                    val label = java.lang.String.valueOf(it[0])

                    val row = android.widget.LinearLayout(c)
                    row.orientation = android.widget.LinearLayout.HORIZONTAL
                    row.gravity = 16
                    row.setPadding(dp * 20, dp * 10, dp * 20, dp * 10)
                    Ui.ripple(row)

                    val ic = android.widget.ImageView(c)
                    ic.layoutParams = android.widget.LinearLayout.LayoutParams(dp * 24, dp * 24)
                    try {
                        ic.setImageDrawable(c.packageManager.getApplicationIcon(pkg))
                    } catch (ignored: Throwable) {
                    }
                    row.addView(ic)

                    val tv = Ui.t(c, label, 16.0f, Ui.textMain(), false)
                    val tp = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                    tp.leftMargin = dp * 14
                    tv.layoutParams = tp
                    row.addView(tv)

                    val sw = android.widget.Switch(c)
                    sw.isChecked = sel.contains(pkg)
                    // 与其它页保持一致的主题色（Ui.row / mkMaster 用的就是这两个值）
                    sw.thumbTintList = Ui.csl(-13335809, -1)
                    sw.trackTintList = Ui.csl(1026851583, -1447445)
                    sw.tag = pkg
                    sw.setOnCheckedChangeListener(listenerFor(key, allPkgs, sel, pkg, sum, onChanged))
                    row.addView(sw)

                    // 整行可点（与官方一致）
                    row.setOnClickListener { v ->
                        val s = findSwitch(v)
                        if (s != null) {
                            s.isChecked = !s.isChecked
                        }
                    }

                    card.addView(row)
                    rows.add(arrayOf(label, pkg, row))
                }

                // ---------- 搜索过滤 ----------
                if (search != null) {
                    val watcher = object : android.text.TextWatcher {
                        override fun afterTextChanged(e: android.text.Editable) {}
                        override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {}
                        override fun onTextChanged(s: CharSequence?, a: Int, b: Int, cc: Int) {
                            val q = if (s == null) "" else s.toString().trim().lowercase()
                            for (k in rows.indices) {
                                val r = rows[k]
                                val hit = q.isEmpty()
                                        || java.lang.String.valueOf(r[0]).lowercase().contains(q)
                                        || java.lang.String.valueOf(r[1]).lowercase().contains(q)
                                (r[2] as android.view.View).visibility = if (hit) 0 else 8
                            }
                        }
                    }
                    // 先摘掉上一次挂的（重复进页会重建，避免叠加）
                    var old: android.text.TextWatcher? = null
                    val tag = search.tag
                    if (tag is android.text.TextWatcher) {
                        old = tag
                    }
                    if (old != null) {
                        search.removeTextChangedListener(old)
                    }
                    search.tag = watcher
                    search.addTextChangedListener(watcher)
                    // 立即按当前输入过滤一次
                    val q = if (search.text == null) "" else search.text.toString().trim().lowercase()
                    for (k in rows.indices) {
                        val r = rows[k]
                        val hit = q.isEmpty()
                                || java.lang.String.valueOf(r[0]).lowercase().contains(q)
                                || java.lang.String.valueOf(r[1]).lowercase().contains(q)
                        (r[2] as android.view.View).visibility = if (hit) 0 else 8
                    }
                }
            } catch (t: Throwable) {
                SLog.e("AppPick: 构建失败", t)
            }
        }

        private fun listenerFor(
            key: String,
            allPkgs: MutableList<String>,
            sel: MutableList<String>,
            pkg: String,
            sum: android.widget.TextView?,
            onChanged: Runnable?
        ): android.widget.CompoundButton.OnCheckedChangeListener =
            android.widget.CompoundButton.OnCheckedChangeListener { _, on ->
                setOne(key, allPkgs, sel, pkg, on)
                if (sum != null) {
                    sum.text = summary(key)
                }
                onChanged?.run()
            }

        /**
         * 写单个应用的状态。
         *
         * 白名单语义：开关 = 是否选中。空名单仍表示「不限制 = 全部生效」，
         * 但界面上默认全是关的（用户要求「默认全部关闭，要哪个开哪个」），
         * 所以这里只做最朴素的增删。
         */
        private fun setOne(
            key: String,
            allPkgs: MutableList<String>,
            sel: MutableList<String>,
            pkg: String,
            on: Boolean
        ) {
            try {
                if (on) {
                    if (!sel.contains(pkg)) {
                        sel.add(pkg)
                    }
                } else {
                    sel.remove(pkg)
                }
                Cfg.saveList(key, sel)
            } catch (t: Throwable) {
                SLog.e("AppPick: 保存失败", t)
            }
        }

        private fun findSwitch(row: android.view.View): android.widget.Switch? {
            if (row !is android.view.ViewGroup) {
                return null
            }
            val g = row
            for (i in 0 until g.childCount) {
                val ch = g.getChildAt(i)
                if (ch is android.widget.Switch) {
                    return ch
                }
            }
            return null
        }

        /** 返回 {label, pkg} 列表，只取有启动入口的应用，按名称排序（统一走 AppList） */
        private fun appNames(c: android.content.Context): List<Array<Any?>> {
            val out = java.util.ArrayList<Array<Any?>>()
            try {
                val seen = java.util.HashSet<String>()
                for (e in com.oupao.wiz.AppList.current(c)) {
                    if (!seen.add(e.pkg)) {
                        continue
                    }
                    // 模块自己也列出来：它的「测试通知」可以用来做功能自测（TestNotif）
                    out.add(arrayOf<Any?>(e.label, e.pkg))
                }
            } catch (ignored: Throwable) {
            }
            return out
        }
    }
}
