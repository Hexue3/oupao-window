package com.oupao.wiz

/**
 * Hooks$HUC：HeadsUpManagerImpl 构造后的 after 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：构造完成即缓存实例，覆盖不走 showNotification 的简洁模式。
 */
class `Hooks$HUC` : XMH() {
    override fun afterHookedMethod(p2: XMP) {
        try {
            // 构造完成时把 HeadsUpManagerImpl 实例存起来，供 NotifFly 收气泡用。
            // 用构造函数钩子而不是 showNotification，是为了「简洁模式」那种
            // 不走 showNotification 的路径也能拿到实例。
            Hooks.setHuMgr(p2.thisObject)
            SLog.i("HU: HeadsUpManager 实例已捕获")
        } catch (t: Throwable) {
        }
    }
}
