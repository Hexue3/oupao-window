package com.oupao.wiz

/**
 * FlyW：捕获 WMS 实例的 after 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：仅首次拿到时 post 到主线程执行 onWms()（注册指针监听），避免钩子内死锁。
 */
class FlyW : XMH() {
    override fun afterHookedMethod(p3: XMP) {
        val v0 = try {
            p3.thisObject
        } catch (t: Throwable) {
            return
        } ?: return
        // 3440：只有"第一次拿到"才跑 onWms()（它会注册指针监听等）。
        // onWms 必须 post 到主线程去做，不能在钩子里同步跑（死锁风险）。
        val first = synchronized(FlyW::class.java) {
            val f = FlyH.wms == null
            FlyH.wms = v0
            f
        }
        if (first) {
            try {
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    try {
                        FlyH.onWms()
                    } catch (ignore: Throwable) {
                    }
                }
            } catch (ignore: Throwable) {
            }
        }
    }
}
