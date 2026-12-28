package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

import android.content.Context
import android.content.Intent

/**
 * 名称：SoftReboot —— 电源菜单里的「软重启」按钮
 *
 * 进程/调用方：SystemUI（发起）→ 模块 App（root 执行）→ 根管理器 ksud
 * 关键点：与根管理器（SukiSU）的「软重启」同一套 `ksud soft-reboot`
 *         （模拟重启：sys.boot_completed=0 → 停服务 → 重放 post-fs-data → start → 等 boot_completed），
 *         所以它也会重放 LSPosed/zygisk 的 emulated-soft-reboot 阶段脚本。
 *         ksud 不可用（非 KernelSU 系 root / 未授权）才退回 init 的 `setprop ctl.restart zygote`。
 *
 * 为什么不在 SystemUI 里直接 su：电源菜单按钮挂在 SystemUI（uid 1000），
 * KernelSU 的 su 授权是按 App 包名给的，SystemUI 拿不到 root。
 * 所以按钮只发一个广播给模块 App，由 App 用 su 执行。
 */
object SoftReboot {

    const val ACTION = "io.github.hexue3.oupao.ocr.SOFT_REBOOT"

    /** SystemUI 侧调用：广播给模块 App，由 App 用 root 跑 ksud soft-reboot */
    @JvmStatic
    fun request(ctx: Context?) {
        runCatching {
            val i = Intent(ACTION)
                .setPackage(BuildConfig.APPLICATION_ID)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
            ctx?.sendBroadcast(i)
            SLog.i("SoftReboot: 已请求软重启(ksud soft-reboot)")
        }.onFailure { SLog.e("SoftReboot: request 失败", it) }
    }

    /** App 侧执行（WarmK 收到广播后调用；不能在主线程跑） */
    @JvmStatic
    fun runFromApp() {
        Thread {
            val code = runCatching {
                SLog.i("SoftReboot: 执行 ksud soft-reboot")
                val p = Runtime.getRuntime().exec(
                    arrayOf("su", "-c", "/data/adb/ksud soft-reboot >/dev/null 2>&1")
                )
                p.waitFor()
            }.getOrDefault(-1)
            SLog.i("SoftReboot: ksud soft-reboot 退出码=$code")
            if (code != 0) {
                runCatching {
                    SLog.i("SoftReboot: 退回 setprop ctl.restart zygote")
                    val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "setprop ctl.restart zygote"))
                    SLog.i("SoftReboot: setprop 退出码=" + p.waitFor())
                }.onFailure { SLog.e("SoftReboot: 执行失败", it) }
            }
        }.start()
    }
}
