package com.oupao.wiz

/**
 * Hooks$SB：简洁横幅（simple banner）before 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：转交 Hooks.onSimpleBanner()。
 */
class `Hooks$SB` : XMH() {
    override fun beforeHookedMethod(p1: XMP) {
        try {
            Hooks.onSimpleBanner(p1)
        } catch (t: Throwable) {
        }
    }
}
