package com.oupao.wiz

/**
 * 名称：面板内滚动定位（jumpTo 的执行体）
 *
 * 进程/调用方：模块 App（更多应用面板）
 * 关键点：从目标 View 沿父链累加 top 到内容层，得到相对内容层的顶部偏移，
 *   再让 ScrollView 平滑滚到该位置（用于跳转到面板里的指定分组）。
 */
class `MorePanel$C18`(
    private val target: android.view.View,
    private val content: android.view.View,
    private val sv: android.widget.ScrollView
) : Runnable {
    override fun run() {
        try {
            var v0 = 0
            var v1: android.view.View? = target
            while (v1 != null && v1 !== content) {
                v0 += v1.top
                val vp = v1.parent
                v1 = if (vp is android.view.View) vp else null
            }
            sv.smoothScrollTo(0, v0)
        } catch (t: Throwable) {
        }
    }
}
