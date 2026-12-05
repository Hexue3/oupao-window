package com.oupao.wiz

/**
 * 名称：MiniR —— 迷你窗操作的延迟分发（按 op 号走 MiniUI 对应动作）
 *
 * 进程/调用方：system_server（MiniUI 内部投递到主线程）
 * 关键点：仅分发菜单显示、跟随、隐藏、移除与立即同步；缩放完成由原生 set 观察器处理。
 */
class MiniR(private val op: Int) : Runnable {
    override fun run() {
        when (op) {
            1 -> { MiniUI.lg("MiniR: run show"); MiniUI.show() }
            2 -> MiniUI.step()
            3 -> { MiniUI.lg("MiniR: run hide"); MiniUI.hide() }
            5 -> { MiniUI.lg("MiniR: run rm"); MiniUI.rm() }
            7 -> { MiniUI.lg("MiniR: run sync"); MiniUI.syncNow() }
        }
    }
}
