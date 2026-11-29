package com.oupao.wiz

/**
 * 名称：MA$PB —— 气泡位置编辑器按钮的点击分发
 *
 * 进程/调用方：模块App（MainActivity 的编辑面板按钮）
 * 关键点：按构造时传入的 what 号分发（0 打开 / 1 保存 / 2 重置 / 4 切方向 / 其它关闭），
 *         号是编译期写死的常量，与按钮创建处一一对应，改动要两边同步。
 */
class `MA$PB`(private val what: Int) : android.view.View.OnClickListener {
    override fun onClick(p3: android.view.View) {
        val v0 = try {
            what
        } catch (t: Throwable) {
            return
        }
        if (v0 == 4) {
            MainActivity.switchPosDir()
            return
        }
        when (v0) {
            0 -> MainActivity.openPosEditor()
            1 -> MainActivity.savePos()
            2 -> MainActivity.resetPos()
            else -> MainActivity.closePosEditor()
        }
    }
}
