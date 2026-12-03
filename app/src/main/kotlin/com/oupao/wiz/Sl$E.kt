package com.oupao.wiz

/**
 * 名称：「窗外点击关闭」三选一选项的点击处理
 *
 * 进程/调用方：模块 App（选项框）
 * 关键点：把选项索引写入 oupao_fly_close，刷新行内文本为对应文案后关闭对话框。
 */
class `Sl$E`(
    private val idx: Int,
    private val tv: android.widget.TextView,
    private val dlg: android.app.Dialog
) : android.view.View.OnClickListener {
    override fun onClick(p5: android.view.View) {
        val v2: String
        val v0 = try {
            idx
        } catch (t: Throwable) {
            return
        }
        try {
            Cfg.saveStr("oupao_fly_close", v0.toString())
        } catch (t: Throwable) {
            return
        }
        v2 = when (v0) {
            0 -> "关闭此功能"
            1 -> "单击关闭"
            else -> "双击关闭"
        }
        tv.text = v2
        Cfg.push()
        dlg.dismiss()
    }
}
