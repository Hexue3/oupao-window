package com.oupao.wiz

/**
 * 名称：Lp —— 迷你窗「钉住/点击」的延迟动作
 *
 * 进程/调用方：system_server（MiniUI 侧投递到主线程）
 * 关键点：先让 MiniUI 尝试钉住；钉不住且不是大窗态时才补一次点击事件，
 *         避免同一次手势既钉住又触发点击。
 */
class Lp : Runnable {
    override fun run() {
        if (!MiniUI.lp()) {
            if (!Hooks.miniBig()) Tap.fire()
        }
    }
}
