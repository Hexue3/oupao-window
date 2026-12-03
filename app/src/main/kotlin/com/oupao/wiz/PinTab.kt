package com.oupao.wiz

/**
 * 名称：PinTab —— 固定应用页的 Tab（分组）切换
 *
 * 进程/调用方：system_server（Pins 页的 Tab 栏）
 * 关键点：tab 号从 View.tag 里取（Int）；切换后重画 Tab 与内容区，
 *         并按新旧 tab 的相对位置决定滑入方向（-24/24dp），保证动画方向符合直觉。
 */
class PinTab : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        val tag = try {
            v.tag
        } catch (t: Throwable) {
            return
        }
        if (tag is Int) {
            val oldTab = Pins.tab
            Pins.tab = tag
            val ctx = v.context
            if (ctx != null) {
                Pins.styleTabs()
                Pins.buildTab()
                val box = Pins.tabBox
                if (box != null) {
                    box.alpha = 0f
                    box.translationX = Ui.dp(ctx, if (tag <= oldTab) -24 else 24).toFloat()
                    box.animate().alpha(1f).translationX(0f).setDuration(200).start()
                }
            }
        }
    }
}
