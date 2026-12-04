package com.oupao.wiz

/**
 * Sug$C3：dismiss 的 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：Sug.dismiss()。
 */
class `Sug$C3` : Runnable {
    override fun run() {
        try {
            // 合并气泡的生命周期由 Bub 自己管（常驻/超时都在 Bub 里）。
            // 这个旧的 5 秒兜底定时器不能再把合并气泡收掉，否则常驻气泡也会到点消失。
            if (Bub.mergedShown()) return
            Sug.dismiss()
        } catch (t: Throwable) {
        }
    }
}
