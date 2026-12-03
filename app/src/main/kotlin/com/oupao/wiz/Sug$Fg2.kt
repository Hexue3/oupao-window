package com.oupao.wiz

/**
 * Sug$Fg2：前台包变化后启动/停止游戏态。
 *
 * 进程/调用方：system_server。
 * 关键点：pendGame 决定 gameStop/gameStart。
 */
class `Sug$Fg2` : Runnable {
    override fun run() {
        try {
            if (!Sug.pendGame) {
                Sug.gameStop()
            } else {
                var pkg = Sug.pendPkg
                if (pkg == null) {
                    pkg = Sug.fgPkg()
                }
                Sug.gameStart(pkg)
            }
        } catch (t: Throwable) {
        }
    }
}
