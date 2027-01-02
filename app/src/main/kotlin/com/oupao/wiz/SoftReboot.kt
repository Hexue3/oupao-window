package com.oupao.wiz

import android.content.Context
import android.content.Intent
import java.io.ByteArrayOutputStream

/**
 * 名称：SoftReboot —— 电源菜单里的「软重启」按钮
 *
 * 进程/调用方：SystemUI（发起）→ 模块 App（root 执行）
 * 关键点：
 *  - 官方 KernelSU（tiann/KernelSU）与 SukiSU 的软重启都是 `/data/adb/ksud soft-reboot`
 *    （官方管理器 KsuCli.reboot("soft_reboot") 也是 execKsud("soft-reboot", true, true)）。
 *  - 官方 ksud soft-reboot 在 UAPI 版本不一致时会打 `skip soft_reboot` 到 logcat(tag=KernelSU) 并以 0 退出
 *    （假成功）；本实现回查 logcat 识别并通知真实原因。
 *  - 仅当 /data/adb/ksud 不存在（Magisk）时才退回 `setprop ctl.restart zygote`。
 */
object SoftReboot {

    const val ACTION = "io.github.hexue3.oupao.SOFT_REBOOT"

    /** SystemUI 侧调用：广播给模块 App，同时用透明 Activity 唤醒被应用速冻的 App 进程 */
    @JvmStatic
    fun request(ctx: Context?) {
        runCatching {
            val i = Intent(ACTION)
                .setPackage(BuildConfig.APPLICATION_ID)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES or Intent.FLAG_RECEIVER_FOREGROUND)
            ctx?.sendBroadcast(i)
            android.util.Log.i("oupao", "SoftReboot: 已请求软重启")
        }.onFailure { android.util.Log.e("oupao", "SoftReboot: request 失败", it) }

        runCatching {
            val a = Intent()
                .setClassName(BuildConfig.APPLICATION_ID, "com.oupao.wiz.SoftRebootActivity")
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK
                        or Intent.FLAG_ACTIVITY_NO_ANIMATION
                        or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            ctx?.startActivity(a)
            android.util.Log.i("oupao", "SoftReboot: 已 startActivity 唤醒 App")
        }.onFailure { android.util.Log.e("oupao", "SoftReboot: 唤醒 Activity 失败", it) }
    }

    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * App 侧执行（WarmK 收到广播 / SoftRebootActivity 唤醒后调用）。
     *
     * 官方 KernelSU 与 SukiSU 完全一致：软重启就是 `/data/adb/ksud soft-reboot`
     * （官方管理器 KsuCli.reboot("soft_reboot") 内部也是 execKsud("soft-reboot", true, true)）。
     *
     * 唯一注意点（读官方 userspace/ksud/src/soft_reboot.rs 源码确认）：
     *  1) ksud 内部 daemonize 并 waitpid 等软重启完整跑完（emulated-soft-reboot → stop → post-fs-data
     *     → start → 等 sys.boot_completed 恢复）后才退出，因此父进程会同步阻塞约 10~30s，返回时已完成；
     *  2) 当内核驱动 UAPI 版本与 ksud 版本不一致时，ksud 只往 logcat(tag=KernelSU) 打一条
     *     `UAPI version mismatch: ... skip soft_reboot` 然后 `return Ok(())` —— **退出码是 0 但根本没重启**！
     *     所以必须回查 logcat 里的 `KernelSU` tag 才能识别这种「假成功」。
     */
    @JvmStatic
    fun runFromApp() {
        if (!busy.compareAndSet(false, true)) return
        Thread {
            try {
                val ctx = Cfg.ctx ?: Rx.ctxB()
                val hasKsud = execSu("test -x /data/adb/ksud && echo yes").second.contains("yes")

                if (hasKsud) {
                    // 记录执行前日志位置（用 logcat -T 时间戳不方便跨进程序，改为读最近 400 行 KernelSU tag 对比新增内容）
                    val beforeLog = readKsudLogcat()
                    logBoth("SoftReboot: 执行 /data/adb/ksud soft-reboot")
                    val r = execSu("/data/adb/ksud soft-reboot 2>&1", timeoutSec = 90)
                    val code = r.first
                    logBoth("SoftReboot: ksud soft-reboot 返回 code=$code out=${r.second.take(300)}")
                    Thread.sleep(600L)
                    val allLog = readKsudLogcat()
                    val newLog = if (allLog.startsWith(beforeLog.take(200))) allLog.substring(beforeLog.length.coerceAtMost(allLog.length))
                        else allLog.takeLast(3000)
                    val combined = (newLog + "\n" + allLog.takeLast(1500) + "\n" + r.second)
                    when {
                        combined.contains("skip soft_reboot") || combined.contains("UAPI version mismatch") -> {
                            val detail = allLog.lines().lastOrNull { it.contains("UAPI") || it.contains("mismatch") }
                                ?: "UAPI version mismatch"
                            logBoth("SoftReboot: ksud 因 UAPI 不匹配跳过软重启: $detail")
                            notifyUser(
                                ctx,
                                "软重启未执行：内核与 ksud 版本不一致",
                                "KernelSU 检测到内核驱动与 ksud 版本不匹配（UAPI mismatch），ksud 已自动跳过软重启。\n$detail\n\n请在 KernelSU 管理器里更新内核补丁/模块到与内核匹配的版本。"
                            )
                        }
                        code != 0 -> {
                            val tail = allLog.lines().filter { it.contains("soft") || it.contains("error") || it.contains("ERROR") }
                                .takeLast(3).joinToString(" | ")
                            logBoth("SoftReboot: ksud soft-reboot 失败 code=$code $tail")
                            notifyUser(
                                ctx,
                                "软重启失败（退出码 $code）",
                                (r.second.trim().ifEmpty { tail.ifEmpty { "请确认模块 App 已在 KernelSU 超级用户列表中授权，且内核与 ksud 版本匹配。" } }).take(400)
                            )
                        }
                        else -> {
                            logBoth("SoftReboot: ksud soft-reboot 已完成 (exit=0)")
                        }
                    }
                    busy.set(false)
                    return@Thread
                }

                // 无 ksud（如 Magisk 环境）才退回重启 zygote
                logBoth("SoftReboot: 未找到 /data/adb/ksud，退回重启 zygote")
                notifyUser(
                    ctx,
                    "未检测到 KernelSU（ksud 不存在）",
                    "当前环境没有 /data/adb/ksud，已执行重启 zygote（仅重载 zygote/SystemUI，不重放模块挂载）。"
                )
                execSu("setprop ctl.restart zygote 2>&1", timeoutSec = 10)
                busy.set(false)
            } catch (t: Throwable) {
                logBoth("SoftReboot: 执行异常 " + t)
                busy.set(false)
            }
        }.start()
    }

    /** ksud 用 Rust log 宏把日志打到 logcat 的 tag=KernelSU（而非 stderr） */
    private fun readKsudLogcat(): String {
        return runCatching {
            val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-t", "400", "-s", "KernelSU"))
            val out = readAvail(p.inputStream)
            runCatching { p.waitFor() }
            out
        }.getOrDefault("")
    }

    private fun readAvail(ins: java.io.InputStream): String = runCatching {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = runCatching { ins.read(buf) }.getOrDefault(-1)
            if (n <= 0) break
            baos.write(buf, 0, n)
            if (baos.size() > 16384) break
        }
        baos.toString("UTF-8")
    }.getOrDefault("")

    private fun execSu(cmd: String, timeoutSec: Int = 15): Pair<Int, String> {
        return runCatching {
            val pb = ProcessBuilder("su", "-c", cmd)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.PIPE)
            val p = pb.start()
            // 在守护线程里异步收 stdout，避免管道缓冲区满导致子进程卡住，同时不阻塞 exitValue 轮询
            val outRef = arrayOf("")
            val reader = Thread {
                outRef[0] = readAvail(p.inputStream)
            }.apply { isDaemon = true; start() }
            val deadline = System.currentTimeMillis() + timeoutSec * 1000L
            while (System.currentTimeMillis() < deadline) {
                try {
                    val c = p.exitValue()
                    reader.join(1500L)
                    return Pair(c, outRef[0])
                } catch (_: IllegalThreadStateException) {
                    Thread.sleep(200L)
                }
            }
            runCatching { p.destroy() }
            Pair(-9, outRef[0] + "(timeout ${timeoutSec}s)")
        }.getOrElse { Pair(-1, it.toString()) }
    }

    private fun logBoth(msg: String) {
        android.util.Log.i("oupao", msg)
        runCatching { SLog.i(msg) }
    }

    private fun notifyUser(ctx: Context?, title: String, text: String) {
        if (ctx == null) return
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
            val chId = "oupao_soft_reboot"
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(chId, "软重启结果", android.app.NotificationManager.IMPORTANCE_HIGH)
                )
            }
            val b = if (android.os.Build.VERSION.SDK_INT >= 26) {
                android.app.Notification.Builder(ctx, chId)
            } else {
                @Suppress("DEPRECATION")
                android.app.Notification.Builder(ctx)
            }
            b.setSmallIcon(android.R.drawable.ic_popup_sync)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(android.app.Notification.BigTextStyle().bigText(text))
                .setAutoCancel(true)
            nm.notify(0x5A01, b.build())
        }
    }
}
