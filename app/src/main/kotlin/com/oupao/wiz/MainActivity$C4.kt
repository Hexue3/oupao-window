package com.oupao.wiz

/**
 * 名称：MainActivity$C4 —— 跳转到第 2 个设置子页的点击回调
 *
 * 进程/调用方：模块App（MainActivity 侧栏/导航项）
 * 关键点：页号与 CouiShell 的子页表对应，改页序时要一起改。
 */
class `MainActivity$C4` : android.view.View.OnClickListener {
    override fun onClick(p1: android.view.View) {
        MainActivity.navTo(2)
    }
}
