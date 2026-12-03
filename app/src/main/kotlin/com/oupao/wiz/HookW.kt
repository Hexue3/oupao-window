package com.oupao.wiz

/**
 * HookW：拦截 startActivity 后解析 Intent 的 URL。
 *
 * 进程/调用方：system_server。
 * 关键点：从 args/mIntent 取 Intent；有 URL 走 Act.on，否则 Act.probe。
 */
class HookW : XMH() {
    override fun afterHookedMethod(p7: XMP) {
        try {
            var intent: android.content.Intent? = null
            val args = p7.args
            var i = 0
            while (args != null && i < args.size) {
                val v = args[i]
                if (v is android.content.Intent) {
                    intent = v
                    break
                }
                i++
            }
            if (intent == null) {
                val self = p7.thisObject
                if (self != null) {
                    val v = Rt.get(self, "mIntent")
                    if (v is android.content.Intent) {
                        intent = v
                    }
                }
            }
            if (intent != null) {
                val url = Act.url(intent)
                if (url == null) {
                    Act.probe(intent)
                } else {
                    Act.on(url)
                    return
                }
            }
        } catch (t: Throwable) {
        }
    }
}
