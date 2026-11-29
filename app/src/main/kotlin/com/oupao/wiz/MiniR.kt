package com.oupao.wiz

/**
 * 名称：MiniR —— 迷你窗操作的延迟分发（按 op 号走 MiniUI 对应动作）
 *
 * 进程/调用方：system_server（MiniUI 内部投递到主线程）
 * 关键点：op 与 MiniUI 的阶段一一对应（1 显示 / 2 步进 / 3 隐藏 / 4 提交 / 5 移除 / 7 立即同步），
 *         其它值走轮询复位；这些动作都要求主线程，故统一包成 Runnable。
 */
class MiniR(private val op: Int) : Runnable {
    override fun run() {
        when (op) {
            1 -> { MiniUI.lg("MiniR: run show"); MiniUI.show() }
            2 -> { MiniUI.lg("MiniR: run step"); MiniUI.step() }
            3 -> { MiniUI.lg("MiniR: run hide"); MiniUI.hide() }
            4 -> { MiniUI.lg("MiniR: run commit"); MiniUI.commit() }
            5 -> { MiniUI.lg("MiniR: run rm"); MiniUI.rm() }
            7 -> { MiniUI.lg("MiniR: run sync"); MiniUI.syncNow() }
            else -> MiniUI.rstPoll()
        }
    }
}
