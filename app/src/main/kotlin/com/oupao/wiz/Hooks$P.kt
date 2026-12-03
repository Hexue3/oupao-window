package com.oupao.wiz

/**
 * Hooks$P：通知 peek 相关 before 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：转交 Hooks.onPeek()。
 */
class `Hooks$P` : XMH() {
    override fun beforeHookedMethod(p1: XMP) {
        try {
            Hooks.onPeek(p1)
        } catch (t: Throwable) {
        }
    }
}
