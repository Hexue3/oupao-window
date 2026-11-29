package com.oupao.wiz

/**
 * PinT：工具项点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：More.fireTool(alias)。
 */
class PinT(private val c: String) : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        try { More.fireTool(c) } catch (t: Throwable) {}
    }
}
