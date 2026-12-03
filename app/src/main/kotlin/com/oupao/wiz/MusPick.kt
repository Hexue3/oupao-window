package com.oupao.wiz

/**
 * 音乐应用「自定义包名」的应用选择器。
 *
 * 原来只能手输包名（com.xxx.yyy），很难记。这里直接列出可启动应用，点一下即选中。
 * 保留「手动输入」作为兜底（老流程，弹 EditText）。
 *
 * 注意：弹窗必须使用**带窗口 token 的 Context**（Activity），
 *      不能用 Cfg.ctx（应用级），否则 Dialog.show() 抛 BadTokenException。
 */
class MusPick {
    companion object {
        @JvmStatic
        fun show(ctx: android.content.Context?) {
            if (ctx == null) {
                return
            }
            try {
                val pm = ctx.packageManager

                // 解析 Pins.apps() 的 "label\u0001pkg#activity"，按包名去重
                val items = java.util.ArrayList<Array<Any?>>()
                val seen = java.util.HashSet<String>()
                val arr = Pins.apps(ctx)
                if (arr != null) {
                    for (s in arr) {
                        if (s == null) continue
                        val c = s.indexOf('\u0001')
                        if (c <= 0) continue
                        val label = s.substring(0, c)
                        val rest = s.substring(c + 1)
                        val h = rest.indexOf('#')
                        val pkg = if (h > 0) rest.substring(0, h) else rest
                        if (pkg.isEmpty() || !seen.add(pkg)) continue
                        items.add(arrayOf(label, pkg))
                    }
                }
                // 按显示名排序（中文按拼音）
                try {
                    val col = java.text.Collator.getInstance(java.util.Locale.CHINA)
                    items.sortWith { a, b -> col.compare(java.lang.String.valueOf(a[0]), java.lang.String.valueOf(b[0])) }
                } catch (_: Throwable) {
                }

                val ad = object : android.widget.BaseAdapter() {
                    override fun getCount(): Int = items.size

                    override fun getItem(i: Int): Any? = items[i]

                    override fun getItemId(i: Int): Long = i.toLong()

                    override fun getView(pos: Int, cv: android.view.View?, parent: android.view.ViewGroup?): android.view.View {
                        val row: android.widget.LinearLayout
                        if (cv is android.widget.LinearLayout) {
                            row = cv
                        } else {
                            row = android.widget.LinearLayout(ctx)
                            row.orientation = android.widget.LinearLayout.HORIZONTAL
                            row.gravity = android.view.Gravity.CENTER_VERTICAL
                            val pad = Ui.dp(ctx, 10)
                            row.setPadding(pad, pad, pad, pad)

                            val iv = android.widget.ImageView(ctx)
                            iv.id = 1001
                            row.addView(
                                iv,
                                android.widget.LinearLayout.LayoutParams(Ui.dp(ctx, 34), Ui.dp(ctx, 34))
                            )

                            val tv = android.widget.TextView(ctx)
                            tv.id = 1002
                            tv.textSize = 14.0f
                            tv.isSingleLine = true
                            val lp = android.widget.LinearLayout.LayoutParams(0, -2, 1.0f)
                            lp.leftMargin = Ui.dp(ctx, 12)
                            row.addView(tv, lp)

                            val tk = android.widget.TextView(ctx)
                            tk.id = 1003
                            tk.textSize = 10.0f
                            tk.setTextColor(0xFF8A8A8A.toInt())
                            tk.isSingleLine = true
                            row.addView(tk, android.widget.LinearLayout.LayoutParams(-2, -2))
                        }
                        val it = items[pos]
                        val label = java.lang.String.valueOf(it[0])
                        val pkg = java.lang.String.valueOf(it[1])
                        try {
                            (row.findViewById<android.view.View>(1002) as android.widget.TextView).text = label
                            (row.findViewById<android.view.View>(1003) as android.widget.TextView).text = pkg
                            (row.findViewById<android.view.View>(1001) as android.widget.ImageView)
                                .setImageDrawable(pm.getApplicationIcon(pkg))
                        } catch (_: Throwable) {
                        }
                        return row
                    }
                }

                android.app.AlertDialog.Builder(ctx)
                    .setTitle("选择音乐应用")
                    .setAdapter(ad) { d, which ->
                        try {
                            val it = items[which]
                            apply(java.lang.String.valueOf(it[1]))
                        } catch (t: Throwable) {
                            SLog.e("MusPick: 保存失败", t)
                        }
                        try {
                            d.dismiss()
                        } catch (_: Throwable) {
                        }
                        // 对话框关了再刷新音乐页（与原版 MA$ME 一致）
                        try {
                            MainActivity.reMusic()
                        } catch (_: Throwable) {
                        }
                    }
                    .setNeutralButton("手动输入") { d, _ ->
                        try {
                            d.dismiss()
                        } catch (_: Throwable) {
                        }
                        manual(ctx)
                    }
                    .setNegativeButton("取消", null)
                    .show()
            } catch (t: Throwable) {
                SLog.e("MusPick: show 异常", t)
            }
        }

        /** 老流程：手输包名 */
        private fun manual(ctx: android.content.Context) {
            try {
                val et = android.widget.EditText(ctx)
                et.hint = "com.example.music"
                et.isSingleLine = true
                android.app.AlertDialog.Builder(ctx)
                    .setTitle("自定义音乐包名")
                    .setView(et)
                    .setPositiveButton("添加", `MA$ME`(et, null))
                    .setNegativeButton("取消", null)
                    .show()
            } catch (t: Throwable) {
                SLog.e("MusPick: manual 异常", t)
            }
        }

        /** 把 pkg 从 oupao_music_hidden 里剔除（重新添加时用） */
        private fun unHide(pkg: String) {
            try {
                // 两个键都要清：内置隐藏 + 手动添加后被移除的
                val keys = arrayOf("oupao_music_hidden", "oupao_music_custom_hid")
                for (key in keys) {
                    val hid = Cfg.getStr(key, "")
                    if (hid == null || hid.isEmpty() || !MusTxt.has(hid, pkg)) {
                        continue
                    }
                    val sb = MusTxt.remove(hid, pkg)
                    if (sb.isEmpty()) {
                        // 删干净：必须走 clearKey（同时清两侧文件和 cS 缓存）
                        Cfg.clearKey(key)
                    } else {
                        Cfg.saveStr(key, sb)
                    }
                }
            } catch (t: Throwable) {
                SLog.e("MusPick: unHide 异常", t)
            }
        }

        /** 写入配置并刷新音乐页 */
        private fun apply(pkg: String?) {
            if (pkg == null || pkg.isEmpty()) {
                return
            }
            var cur = Cfg.getStr("oupao_music_custom", "")
            if (cur == null) {
                cur = ""
            }
            // 行级精确匹配：contains 是子串匹配，会误判「已存在」导致添加无效
            if (!MusTxt.has(cur, pkg)) {
                Cfg.saveStr("oupao_music_custom", MusTxt.add(cur, pkg))
            }
            // 从 hidden 里去掉：否则刚添加的应用会因为之前被隐藏而看不见
            unHide(pkg)
            Cfg.saveStr("oupao_music_pkg", pkg)
            Cfg.push()
            // 不在这里调 reMusic：对话框还开着时重建页面会让当前页看起来像退回上一页。
            // 改成 dismiss 之后再调（与原版 MA$ME 的顺序一致）。
            SLog.i("MusPick: 已选择 $pkg")
        }
    }
}
