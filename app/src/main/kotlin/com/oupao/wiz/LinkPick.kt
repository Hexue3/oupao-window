package com.oupao.wiz

/**
 * 多链接选择框：同一条文本里识别到多条链接时，点建议气泡后弹出。
 * 深色圆角卡片 + 链接列表；点条目打开，点空白处或返回键取消。
 */
object LinkPick {
    private var wm: android.view.WindowManager? = null
    private var root: android.view.View? = null

    @JvmStatic
    fun show(hintPkg: String?, links: List<String>) {
        val h = Sug.main
        if (h == null) {
            showOnMain(hintPkg, links)
            return
        }
        h.post { showOnMain(hintPkg, links) }
    }

    private fun close() {
        val w = wm ?: return
        val r = root
        wm = null
        root = null
        if (r != null) runCatching { w.removeViewImmediate(r) }
    }

    private fun showOnMain(hintPkg: String?, links: List<String>) {
        val c = Sug.ctx ?: Cfg.sysContext() ?: return
        if (links.isEmpty()) return
        close()
        val w = c.getSystemService(android.content.Context.WINDOW_SERVICE) as android.view.WindowManager
        val dm = c.resources.displayMetrics
        val d = dm.density
        fun dp(v: Int) = (v * d).toInt()

        val rootV = android.widget.FrameLayout(c)
        rootV.setBackgroundColor(0x77000000)
        rootV.isClickable = true
        rootV.setOnClickListener { close() }

        val card = android.widget.LinearLayout(c)
        card.orientation = android.widget.LinearLayout.VERTICAL
        card.background = android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(0xF21B1C22.toInt())
        }
        card.elevation = dp(12).toFloat()
        card.setPadding(dp(18), dp(16), dp(18), dp(12))

        val title = android.widget.TextView(c)
        title.text = "\u9009\u62e9\u8981\u6253\u5f00\u7684\u94fe\u63a5"
        title.setTextColor(0xFFF2F4F8.toInt())
        title.textSize = 16f
        title.setTypeface(null, android.graphics.Typeface.BOLD)
        card.addView(title)

        val subtitle = android.widget.TextView(c)
        subtitle.text = "\u5171 " + links.size + " \u6761 \u00b7 \u70b9\u7a7a\u767d\u5904\u53d6\u6d88"
        subtitle.setTextColor(0xFF9AA0AA.toInt())
        subtitle.textSize = 12f
        subtitle.setPadding(0, dp(4), 0, dp(6))
        card.addView(subtitle)

        val scroll = android.widget.ScrollView(c)
        scroll.isVerticalScrollBarEnabled = true
        val list = android.widget.LinearLayout(c)
        list.orientation = android.widget.LinearLayout.VERTICAL
        for ((idx, url) in links.withIndex()) {
            if (idx > 0) {
                val sep = android.view.View(c)
                sep.setBackgroundColor(0x1FFFFFFF)
                list.addView(sep, android.widget.LinearLayout.LayoutParams(-1, Math.max(1, dp(1))))
            }
            val row = android.widget.TextView(c)
            row.text = (idx + 1).toString() + ". " + Sug.prettyLink(url)
            row.setTextColor(0xFFE6E9EF.toInt())
            row.textSize = 14f
            row.maxLines = 2
            row.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            row.setLineSpacing(0f, 1.08f)
            row.setPadding(0, dp(12), 0, dp(12))
            row.isClickable = true
            row.setOnClickListener { choose(url, hintPkg) }
            list.addView(row, android.widget.LinearLayout.LayoutParams(-1, -2))
        }
        scroll.addView(list)
        val maxH = (dm.heightPixels * 0.62f).toInt()
        val wanted = dp(58) * links.size + dp(8)
        card.addView(scroll, android.widget.LinearLayout.LayoutParams(-1, Math.min(maxH, wanted)))

        rootV.addView(card, android.widget.FrameLayout.LayoutParams(
            Math.min(dm.widthPixels - dp(48), dp(360)),
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.CENTER
        ))

        val lp = android.view.WindowManager.LayoutParams(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.TYPE_SYSTEM_ALERT,
            android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                android.view.WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            android.graphics.PixelFormat.TRANSLUCENT
        )
        lp.dimAmount = 0.42f
        lp.gravity = android.view.Gravity.TOP or android.view.Gravity.START
        runCatching { w.addView(rootV, lp) }.onFailure {
            SLog.e("LinkPick: 显示失败", it)
            return
        }
        wm = w
        root = rootV
        rootV.isFocusableInTouchMode = true
        rootV.requestFocus()
        rootV.setOnKeyListener { _, keyCode, event ->
            if (event.action == android.view.KeyEvent.ACTION_DOWN &&
                keyCode == android.view.KeyEvent.KEYCODE_BACK
            ) {
                close()
                true
            } else false
        }
    }

    private fun choose(url: String, hintPkg: String?) {
        close()
        Sug.openPicked(url, hintPkg)
    }
}
