package com.oupao.wiz

/**
 * 名称：拦截「同包已展示」的挂起请求
 *
 * 进程/调用方：system_server（通知 / 建议气泡链路）
 * 关键点：取第 5 个参数里的 Intent 包名，与 Sug.pkg 相同则把结果置 false，
 *   避免同一应用重复走一次气泡展示。
 */
class `Sug$BK` : XMH() {
    override fun beforeHookedMethod(p4: XMP) {
        val v0 = try {
            p4.args[4]
        } catch (t: Throwable) {
            return
        }
        if (v0 is android.content.Intent) {
            val pkg = v0.getPackage()
            if (pkg != null) {
                val s = Sug.pkg
                if (s != null && s == pkg) {
                    p4.setResult(false)
                }
            }
        }
    }
}
