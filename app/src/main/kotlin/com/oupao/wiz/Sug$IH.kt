package com.oupao.wiz

/**
 * 名称：从 hook 参数里补记当前包名
 *
 * 进程/调用方：system_server（通知 / 建议气泡链路）
 * 关键点：方法执行后把参数交给 Sug.onHookPkg，由它自己找出包名并更新 Sug.pkg。
 */
class `Sug$IH` : XMH() {
    override fun afterHookedMethod(p2: XMP) {
        try {
            Sug.onHookPkg(p2.args)
        } catch (t: Throwable) {
        }
    }
}
