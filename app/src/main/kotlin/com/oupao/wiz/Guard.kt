package com.oupao.wiz

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock

/**
 * 名称：系统状态守卫（锁屏是否仍在前台）
 *
 * 进程/调用方：system_server（WMS 的 KeyguardController）与调用方进程
 * 关键点：hook isKeyguardShowing 记录每次调用的结果（2 秒内有效），
 *   读取时优先用这份新鲜状态，避免「已解锁但界面仍在锁屏」时误判为可操作。
 *
 * `KeyguardManager.isKeyguardLocked()` 只看「设备是否需要解锁」——人脸/指纹解锁成功后它立刻变 false，
 * 但界面可能还停在锁屏（用户不开锁进入桌面）。用户实测这种状态下扇形菜单照样能划出来（只是没画面）。
 *
 * 所以这里改成以 **锁屏界面是否还在显示** 为准：hook `WindowManagerService` 侧的
 * `KeyguardController.isKeyguardShowing()`，每次它被调用（窗口一变就会调）就记下结果；
 * 读取时优先用这份新鲜状态（2 秒内有效），否则回退到 isKeyguardLocked。
 */
object Guard {

    @Volatile private var kgShowing = false
    @Volatile private var kgAt = 0L
    @Volatile private var hooked = false

    @JvmStatic
    fun install(cl: ClassLoader?) {
        runCatching {
            val cls = Rt.cls(cl, "com.android.server.wm.KeyguardController")
            if (cls == null) {
                SLog.i("Guard: 未找到 KeyguardController")
                return
            }
            val m = Ref.methodByName(cls, "isKeyguardShowing", 0)
            if (m == null) {
                SLog.i("Guard: 未找到 isKeyguardShowing")
                return
            }
            XBridge.hookMethod(m, XMH.after { p ->
                val r = p.result as? Boolean
                if (r != null) {
                    kgShowing = r
                    kgAt = SystemClock.uptimeMillis()
                }
            })
            hooked = true
            SLog.i("Guard: KeyguardController.isKeyguardShowing 已挂钩")
        }.onFailure { SLog.e("Guard: 挂钩失败", it) }
    }

    /** 锁屏界面是否仍在前台（或设备仍锁定） */
    @JvmStatic
    fun keyguardLocked(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (hooked && now - kgAt < 2000L && kgShowing) {
            return true
        }
        return runCatching {
            val c = Cfg.sysContext() ?: return false
            val km = c.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.isKeyguardLocked == true
        }.getOrDefault(false)
    }
}
