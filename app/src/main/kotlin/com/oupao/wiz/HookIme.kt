package com.oupao.wiz

/**
 * HookIme：输入法可见性捕获钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：缓存 IMMS 实例；按 args[0] 更新 Sug.imeVis 并通知 HandBar。
 */
class HookIme : XMH() {
    override fun beforeHookedMethod(p4: XMP) {
        val args = try {
            p4.args
        } catch (t: Throwable) {
            return
        }
        try {
            // 2812：把 IMMS 实例存下来（system_server 里唯一能直接收键盘的抓手）
            p4.thisObject?.let { Hooks.sIme = it }
        } catch (ignore: Throwable) {
        }
        if (args.isNotEmpty()) {
            val v0 = args[0]
            if (v0 is Int) {
                val v1 = if (v0 >= 2) 1 else 0
                Sug.imeVis = v1
                if (v1 != 0) Sug.imeCame() else Sug.imeGone()
                try {
                    HandBar.onImeChanged(v1 != 0)
                } catch (ignore: Throwable) {
                }
                try {
                    Bub.onImeChanged()
                } catch (ignore: Throwable) {
                }
            }
        }
    }
}
