package com.oupao.wiz

/**
 * 名称：把小窗页应用加入固定列表
 *
 * 进程/调用方：模块 App（应用列表）
 * 关键点：已达上限或已存在时只提示不写入；成功保存并重建列表，
 *   若当前不在桌面页则跳到固定页展示结果。
 */
class PinW(private val c: String) : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        val old = try {
            Cfg.flyPins()
        } catch (t: Throwable) {
            return
        }
        val next = try {
            Pins.withAdd(old, c)
        } catch (t: Throwable) {
            return
        }
        val msg = if (next == old) {
            "扇形菜单最多显示 5 个（或已存在）"
        } else {
            Pins.saveDesk(next)
            "已加入固定列表"
        }
        android.widget.Toast.makeText(v.context, msg, 0).show()
        Pins.build()
        MainActivity.navTo(9)
    }
}
