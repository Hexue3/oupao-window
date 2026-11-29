package com.oupao.wiz

/**
 * Hooks$HU：HeadsUp（横幅）before 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：缓存 HeadsUpManagerImpl；按包名/开关拦截 heads-up。
 */
class `Hooks$HU` : XMH() {
    override fun beforeHookedMethod(p7: XMP) {
        val args = try {
            // 顺手抓住 HeadsUpManagerImpl 实例：NotifFly 收横幅时要用它
            Hooks.setHuMgr(p7.thisObject)
            p7.args
        } catch (t: Throwable) {
            return
        }
        if (args.isNotEmpty()) {
            val v0 = args[0]
            if (v0 != null) {
                val pkg = Hooks.pkgOfEntry(v0)
                if (pkg != null) {
                    val key = Hooks.nohuKey(pkg)
                    val sys = Cfg.probeSys(key)
                    val mark = Hooks.markOf(v0)
                    SLog.i("HU: pkg=$pkg key=$key mark=$mark sys=$sys")
                    if (Hooks.nohuShouldBlock(v0, pkg)) {
                        p7.setResult(null)
                        SLog.i("HU: blocked heads-up")
                    }
                }
            }
        }
    }
}
