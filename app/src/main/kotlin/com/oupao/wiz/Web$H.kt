package com.oupao.wiz

/**
 * Web$H：WebView.loadUrl 的 after 钩子。
 *
 * 进程/调用方：宿主 App 进程。
 * 关键点：URL 变化且命中映射包时发 com.oupao.wiz.URL 广播。
 */
class `Web$H` : XMH() {
    override fun afterHookedMethod(p7: XMP) {
        val args = try {
            p7.args
        } catch (t: Throwable) {
            XBridge.log(t)
            return
        }
        if (args.isNotEmpty()) {
            val v0 = args[0]
            if (v0 is String && v0.length >= 8 && v0.startsWith("http")) {
                XBridge.log("Web: load $v0")
                val last = Web.lastUrl
                if (last == null || last != v0) {
                    Web.lastUrl = v0
                    val pkg = Sug.mapPkg(v0)
                    XBridge.log("Web: map=$pkg")
                    if (pkg != null) {
                        XBridge.log("Web: match $pkg")
                        val ctx = (p7.thisObject as? android.webkit.WebView)?.context
                        if (ctx != null) {
                            val intent = Ev.it("io.github.hexue3.oupao.URL")
                            intent.putExtra("url", v0)
                            ctx.sendBroadcast(intent)
                            XBridge.log("Web: sent")
                        }
                    }
                }
            }
        }
    }
}
