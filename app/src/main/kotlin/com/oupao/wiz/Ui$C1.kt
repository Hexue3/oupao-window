package com.oupao.wiz

/**
 * 名称：开关行的点击委托
 *
 * 进程/调用方：模块 App（设置页）
 * 关键点：点整行等于点开关本身——直接 toggle 目标 Switch。
 */
class `Ui$C1`(private val sw: android.widget.Switch) : android.view.View.OnClickListener {
    override fun onClick(p2: android.view.View) {
        sw.toggle()
    }
}
