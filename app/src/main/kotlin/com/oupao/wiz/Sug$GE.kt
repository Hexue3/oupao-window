package com.oupao.wiz

/**
 * Sug$GE：游戏态相关 before 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：记 pendPkg 并 post Sug$Fg2。
 */
class `Sug$GE` : XMH() {
    override fun beforeHookedMethod(p5: XMP) {
        val args = try {
            Sug.pendGame = false
            Sug.pendGame = true
            p5.args
        } catch (t: Throwable) {
            return
        }
        if (args.isNotEmpty()) {
            val v = Rt.get(args[0], "mTopPkg")
            if (v is String) {
                Sug.pendPkg = v
            }
        }
        Sug.main?.post(`Sug$Fg2`())
    }
}
