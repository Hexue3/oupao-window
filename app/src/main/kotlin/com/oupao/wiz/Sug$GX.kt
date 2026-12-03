package com.oupao.wiz

/**
 * Sug$GX：前台包变化 before 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：读 mTopPkg 记 pendPkg，post Sug$Fg2。
 */
class `Sug$GX` : XMH() {
    override fun beforeHookedMethod(p4: XMP) {
        val args = try {
            Sug.pendGame = false
            p4.args
        } catch (t: Throwable) {
            return
        }
        if (args.size >= 1) {
            val v0 = Rt.get(args[0], "mTopPkg")
            if (v0 is String) {
                Sug.pendPkg = v0
            }
        }
        Sug.main?.post(`Sug$Fg2`())
    }
}
