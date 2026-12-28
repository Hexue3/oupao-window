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
                val now = android.os.SystemClock.uptimeMillis()
                val last = Web.lastUrl
                // 同一个 URL 只在 1.5s 内视为重复（一次点击会连发几次 loadUrl）；
                // 之后再次点同一个链接仍然要弹气泡，不能被永久去重吃掉。
                if (last != v0 || now - Web.lastAt > 1500L) {
                    Web.lastUrl = v0
                    Web.lastAt = now
                    val pkg = Sug.mapPkg(v0)
                    XBridge.log("Web: map=$pkg")
                    if (pkg != null) {
                        XBridge.log("Web: match $pkg")
                        val ctx = (p7.thisObject as? android.webkit.WebView)?.context
                        if (ctx != null) {
                            val intent = Ev.it("io.github.hexue3.oupao.ocr.URL")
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
