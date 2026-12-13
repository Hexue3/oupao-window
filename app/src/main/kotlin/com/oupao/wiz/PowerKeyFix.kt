package com.oupao.wiz

import android.os.SystemClock

/**
 * 4727：长按电源键出关机面板要等好几秒。
 *
 * 逆向结论（oplus-services：`PhoneWindowManagerExtImpl` / `SinglePowerKeyMonitor$OplusPowerKeyRule`）：
 *  - 长按（≈400ms）→ `OplusPowerKeyRule.onLongPress` → `sendSpeechMessage` → 小布助手；
 *  - 超长按（≈2.5s）→ `StrategyShutdown` 这个 PowerKeyMonitor 的 `onVeryLongPress`
 *    → `showGlobalActions()` 才弹关机面板。
 *  即 ColorOS 把面板绑在“超长按”上，和「长按唤醒小布」开关无关，所以关掉小布也要等 2.5s。
 *  - 另外 `isSpeechDisabled()` 只在 `speech_assist_power_wakeup == 1` 时判真；
 *    用户关掉小布时该键是 0 → 系统仍把 speech 消息发给小布（服务照样启动、界面不显示），
 *    这就是“关了也还是会触发该服务”。
 *
 * 修法（只在“长按唤醒小布”已关闭、且屏幕亮着时生效）：
 *  - 用 replace 吞掉 `sendSpeechMessage`，改为立即 `showGlobalActions()` → 长按马上出面板；
 *  - 3.5s 内把 ROM 那次超长按的 `showGlobalActions` 一起吞掉，避免重复弹一次。
 */
object PowerKeyFix {

    private const val CLS_EXT = "com.android.server.policy.PhoneWindowManagerExtImpl"
    private const val CLS_PWM = "com.android.server.policy.PhoneWindowManager"

    /** 自己调 showGlobalActions 时置真，避免被去重钩子误吞 */
    private var selfCall = false

    /** 上一次由本类拉起面板的时刻；用于吞掉紧随其后的超长按重复调用 */
    private var injectedAt = 0L

    fun install(cl: ClassLoader?): Boolean {
        var ok = false

        val ext = runCatching { Rt.cls(cl, CLS_EXT) }.getOrNull()
        val send = ext?.let {
            runCatching { it.getDeclaredMethod("sendSpeechMessage", java.lang.Long::class.java) }
                .getOrNull()
        }
        if (send != null) {
            runCatching { send.isAccessible = true }
            ok = XBridge.hookMethod(send, object : XMH() {
                override fun beforeHookedMethod(param: XMP) {
                    if (!takeOver()) return
                    // 小布已关：不发 speech，直接出关机面板
                    param.setResult(null)
                    SLog.i("PowerKeyFix: 长按 → 直接出关机面板")
                    showNow(Rt.get(param.thisObject, "mBase"))
                }
            }) != null
            SLog.i("PowerKeyFix: sendSpeechMessage hook=" + ok)
        }

        val pwm = runCatching { Rt.cls(cl, CLS_PWM) }.getOrNull()
        val show = pwm?.let { runCatching { it.getDeclaredMethod("showGlobalActions") }.getOrNull() }
        if (show != null) {
            runCatching { show.isAccessible = true }
            XBridge.hookMethod(show, object : XMH() {
                override fun beforeHookedMethod(param: XMP) {
                    if (selfCall) return
                    val at = injectedAt
                    if (at != 0L && SystemClock.uptimeMillis() - at < 3500L) {
                        injectedAt = 0L
                        param.setResult(null)
                        SLog.i("PowerKeyFix: 吞掉超长按的重复 showGlobalActions")
                    }
                }
            })
        }
        return ok
    }

    private fun showNow(base: Any?) {
        if (base == null) return
        // 4741：把长按电源键原本那一下**触感反馈**补回来。
        //   关掉小布后，原来的振动是 com.heytap.speechassist 自己发的
        //   （VibrationThread: OplusPrebakedSegment{mEffectId=1, mWaveformId=2, mDuration=45,
        //    mEffectStrength=2400, mDefaultUsage=TOUCH}）；我们吞掉 speech 后这声振动就没了。
        //   实测 `VibratorManagerService.performHapticFeedback(constant=LONG_PRESS=0)` 产生的是
        //   完全相同的那一段（和 `cmd vibrator_manager feedback 0` 一致），所以直接调它。
        hapticLongPress()
        selfCall = true
        try {
            Rt.callNoArg(base, "showGlobalActions")
        } finally {
            selfCall = false
        }
        injectedAt = SystemClock.uptimeMillis()
    }

    /** 长按电源键的触感反馈（等价于原小布那一下 LONG_PRESS 振动） */
    private fun hapticLongPress() {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java)
                .invoke(null, "vibrator_manager") as? android.os.IBinder ?: return@runCatching
            val svc = Class.forName("android.os.IVibratorManagerService\$Stub")
                .getMethod("asInterface", android.os.IBinder::class.java)
                .invoke(null, binder) ?: return@runCatching
            // performHapticFeedback(uid, deviceId, opPkg, constant, usage, reason, flags, privFlags)
            val m = svc.javaClass.getMethod(
                "performHapticFeedback",
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, String::class.java,
                Int::class.javaPrimitiveType, Int::class.javaPrimitiveType
            )
            val usageTouch = runCatching {
                Class.forName("android.os.VibrationAttributes").getField("USAGE_TOUCH").getInt(null)
            }.getOrDefault(0)
            m.invoke(
                svc,
                android.os.Process.myUid(),
                0,
                "android",
                android.view.HapticFeedbackConstants.LONG_PRESS,
                usageTouch,
                "oupao_power_longpress",
                0, 0
            )
            SLog.i("PowerKeyFix: haptic LONG_PRESS")
        }.onFailure { SLog.i("PowerKeyFix: haptic 失败 " + it.javaClass.simpleName) }
    }

    /** 屏幕亮着 + 开关打开 + 系统已关闭「长按电源键唤醒小布」才接管 */
    private fun takeOver(): Boolean {
        if (!interactive()) return false
        if (!Cfg.powerNoXiaobu()) return false
        // 系统侧开关，0=关闭。系统还开着长按时本功能不生效，保持小布原行为。
        return runCatching {
            val c = Cfg.sysContext() ?: return@runCatching false
            android.provider.Settings.Secure.getInt(
                c.contentResolver,
                "speech_assist_power_wakeup",
                1
            ) == 0
        }.getOrDefault(false)
    }

    private fun interactive(): Boolean = runCatching {
        val c = Cfg.sysContext() ?: return@runCatching false
        val pm = c.getSystemService("power") as? android.os.PowerManager
            ?: return@runCatching false
        pm.isInteractive
    }.getOrDefault(false)
}
