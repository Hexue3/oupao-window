package com.oupao.wiz

/**
 * 名称：MA$BN —— 导航动画结束后的收尾 Runnable
 *
 * 进程/调用方：模块App（MainActivity 主线程）
 * 关键点：只在自己仍是「当前待处理的那一个」时才执行收尾（this === aPend），
 *         避免连续切页时旧任务把新页面的导航状态提前结束。
 */
class `MA$BN` : Runnable {
    override fun run() {
        if (this === MainActivity.aPend) {
            MainActivity.navEnd()
        }
    }
}
