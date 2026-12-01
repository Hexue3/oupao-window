package com.oupao.wiz

/**
 * Web：WebView.loadUrl 钩子安装器。
 *
 * 进程/调用方：宿主 App 进程。
 * 关键点：每个进程只装一次，挂钩所有 loadUrl 重载。
 */
class Web {
    companion object {
        @JvmField
        var lastUrl: String? = null

        @JvmStatic
        fun tryHook(p7: String, p8: ClassLoader?) {
            if (hooked) return
            hooked = true
            try {
                XBridge.log("Web: tryHook $p7")
            } catch (t: Throwable) {
                XBridge.log("Web: tryHook fail")
                return
            }
            if (BuildConfig.APPLICATION_ID == p7) return
            try {
                val cls = Class.forName("android.webkit.WebView", false, p8)
                XBridge.log("Web: forName ok")
                val methods = cls.declaredMethods
                var n = 0
                for (m in methods) {
                    if (m.name == "loadUrl") {
                        XBridge.hookMethod(m, `Web$H`())
                        n++
                    }
                }
                XBridge.log("Web: hooked n=$n")
            } catch (t: Throwable) {
            }
        }

        private var hooked: Boolean = false
    }
}
