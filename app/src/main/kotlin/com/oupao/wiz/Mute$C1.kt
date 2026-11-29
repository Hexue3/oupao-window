package com.oupao.wiz

/**
 * Mute$C1：捕获静音通道实例的 after 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：把 ExtImpl 存到 Mute.sPam。
 */
class `Mute$C1` : XMH() {
    override fun afterHookedMethod(p3: XMP) {
        Mute.sPam = p3.thisObject
        SLog.i("Mute: 静音通道已捕获 ${p3.thisObject}")
    }
}
