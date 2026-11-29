package com.oupao.wiz

/**
 * 名称：CloneK —— 分身应用启动广播的接收器
 *
 * 进程/调用方：system_server（FlyH 侧发的 com.oupao.wiz.CLONE 广播由它接）
 * 关键点：pkg/cls/user 三个 extra 缺一不可（user>=0 才算有效）；
 *         真正启动在 FlyH.cloneLaunch，这里只做参数校验与日志。
 */
class CloneK : android.content.BroadcastReceiver() {
    companion object {
        @JvmStatic
        fun handle(intent: android.content.Intent) {
            val pkg: String?
            val cls: String?
            val user: Int
            try {
                pkg = intent.getStringExtra("pkg")
                cls = intent.getStringExtra("cls")
                user = intent.getIntExtra("user", 0)
                SLog.i("Fly: 分身请求 $pkg cls=$cls u=$user")
            } catch (t: Throwable) {
                SLog.e("Fly: 分身请求失败", t)
                return
            }
            if (pkg != null && cls != null && user >= 0) {
                FlyH.cloneLaunch(pkg, cls, user)
            }
        }
    }

    override fun onReceive(p1: android.content.Context, p2: android.content.Intent) {
        try {
            handle(p2)
        } catch (t: Throwable) {
        }
    }
}
