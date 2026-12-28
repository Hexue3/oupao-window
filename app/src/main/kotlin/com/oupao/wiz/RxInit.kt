package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

import android.content.Context
import android.content.IntentFilter
import java.io.FileInputStream
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

/**
 * 名称：配置广播接收器注册器（带退避重试）
 *
 * 进程/调用方：system_server、SystemUI、模块 App 自身进程；其它进程会主动跳过
 * 关键点：开机早期 IActivityManager 尚未就绪，registerReceiver 会抛 NPE，
 *   因此按 1s→60s 的固定退避表重试；本类同时实现 Runnable 与 ThreadFactory，
 *   供单线程调度器复用同一个实例。
 */
class RxInit private constructor() : Runnable, ThreadFactory {

    companion object {

        // 退避重试间隔：开机早期 AMS 未就绪，逐级拉长到 1 分钟
        private val DELAYS = longArrayOf(1000L, 2000L, 4000L, 8000L, 15000L, 30000L, 60000L)

        private val TASK = RxInit()

        private var began = false
        private var fails = 0
        private var pending: ScheduledFuture<*>? = null
        private var retries = 0
        private var worker: ScheduledExecutorService? = null

        /**
         * 仅在 system_server / SystemUI / 本模块自身进程注册配置广播；
         * 第三方 App 进程里没有可用 AMS 代理，注册会抛 registerReceiverWithFeature NPE。
         */
        private fun allowedProc(): Boolean {
            try {
                val b = ByteArray(128)
                val fis = FileInputStream("/proc/self/cmdline")
                val n = fis.read(b)
                fis.close()
                if (n <= 0) {
                    return false
                }
                var cmd = String(b, 0, n).trim()
                val z = cmd.indexOf('\u0000')
                if (z > 0) {
                    cmd = cmd.substring(0, z)
                }
                return cmd.startsWith(BuildConfig.APPLICATION_ID) ||
                    cmd.contains("system_server") ||
                    cmd.contains("com.android.systemui")
            } catch (t: Throwable) {
                return false
            }
        }

        /** 先试 3 参 registerReceiver，失败再试 5 参；成功后启动通知通道并停掉重试。 */
        private fun attempt(p9: Context?): Boolean {
            var v9_1: String? = null
            if (!allowedProc()) {
                SLog.r("rx-skip", "Rx: 非目标进程，跳过配置广播注册", 10000L)
                stop()
                return true
            }
            if (p9 != null) {
                try {
                    p9.registerReceiver(Rx(), filter(), 2)
                    v9_1 = "3"
                } catch (e1: Throwable) {
                    failure("3参", e1)
                    try {
                        p9.registerReceiver(Rx(), filter(), null, null, 2)
                        v9_1 = "5"
                    } catch (e2: Throwable) {
                        failure("5参", e2)
                        return false
                    }
                }
                Rx.ok = true
                stop()
                // 卸载清理：包卸载广播必须带 data scheme=package，不能和上面 Ev 的 filter 混用，单独注册
                runCatching {
                    val f2 = IntentFilter(android.content.Intent.ACTION_PACKAGE_REMOVED)
                    f2.addDataScheme("package")
                    p9.registerReceiver(Rx(), f2, 2)
                }
                Diag.put("RxError", "")
                status("registered-" + v9_1)
                SLog.i("Rx: 接收器已注册(" + v9_1 + "参)，重试次数=" + retries)
                try {
                    Sug.boot()
                } catch (t: Throwable) {
                    SLog.e("Rx: 通道已注册，Sug.boot 失败", t)
                }
                return true
            } else {
                return false
            }
        }

        private fun context(p3: Int): Context? {
            try {
                if (p3 != 0) {
                    if (p3 != 1) {
                        return Rx.ctxC()
                    }
                    return Rx.ctxB()
                }
                return Rx.ctxA()
            } catch (e: Throwable) {
                failure("Context " + p3, e)
                return null
            }
        }

        /** 依次尝试三种 Context 来源（系统/SystemUI/模块自身），同一实例不重复尝试 */
        private fun contexts(): Boolean {
            val v1_0 = context(0)
            if (!attempt(v1_0)) {
                val v2_2 = context(1)
                if (v2_2 == v1_0 || !attempt(v2_2)) {
                    val v4_2 = context(2)
                    if (v4_2 == v1_0 || v4_2 == v2_2 || !attempt(v4_2)) {
                        if (v1_0 == null && v2_2 == null && v4_2 == null) {
                            Diag.put("RxError", "Context unavailable")
                            SLog.i("Rx: Context 尚未就绪")
                        }
                        return false
                    } else {
                        return true
                    }
                } else {
                    return true
                }
            } else {
                return true
            }
        }

        private fun failure(p2: String, p3: Throwable?) {
            Diag.put("RxError", p2 + ": " + p3.toString())
            // 2906fix：开机时 IActivityManager 还是 null，这两条注册必定 NPE（后面会退避重试）。
            //   原来用 SLog.e 打完整堆栈，每次开机 4 条噪声；现在降级为限流提示。
            val msg = p3?.toString() ?: ""
            if (msg.contains("IActivityManager") || msg.contains("registerReceiverWithFeature")) {
                SLog.r("RxInit", "Rx: 广播注册尚未就绪(" + p2 + ")，会退避重试", 10000L)
            } else {
                SLog.e("Rx: " + p2 + " 失败", p3)
            }
        }

        private fun filter(): IntentFilter {
            val v0_1 = IntentFilter()
            val v1 = Ev.actions()
            val v2 = v1.size
            var v3 = 0
            while (v3 < v2) {
                v0_1.addAction(v1[v3])
                v3++
            }
            return v0_1
        }

        @Synchronized
        @JvmStatic
        fun install() {
            if (!Rx.ok) {
                if (!began) {
                    began = true
                    status("registering")
                    if (!contexts()) {
                        schedule()
                    }
                }
            }
        }

        @Synchronized
        @JvmStatic
        fun lazy(p2: Any?) {
            if (!Rx.ok && p2 != null) {
                try {
                    var v2_3: Context? = null
                    if (p2 !is Context) {
                        v2_3 = Rx.ctxFrom(p2)
                        if (v2_3 != null) {
                            register(v2_3)
                        }
                    } else {
                        v2_3 = p2
                    }
                } catch (e: Throwable) {
                    failure("lazy", e)
                }
            }
        }

        @Synchronized
        @JvmStatic
        fun register(p4: Context?) {
            if (Rx.ok) {
                if (fails < 5) {
                    began = true
                    if (attempt(p4)) {
                        fails = fails + 1
                        schedule()
                    }
                }
            }
        }

        private fun schedule() {
            if (Rx.ok) {
                return
            }
            if (pending != null) {
                return
            }
            if (retries >= DELAYS.size) {
                stop()
                status("exhausted")
                SLog.i("Rx: 自动重试已达上限，通道未注册；保留后续 lazy 注册入口")
                return
            }
            try {
                if (worker == null) {
                    worker = Executors.newSingleThreadScheduledExecutor(TASK)
                }
                val v0 = DELAYS[retries]
                pending = worker!!.schedule(TASK, v0, TimeUnit.MILLISECONDS)
                status("pending")
                SLog.i("Rx: 注册未成功，已安排 " + v0 + "ms 后重试")
            } catch (e: Throwable) {
                stop()
                failure("schedule", e)
                status("schedule-failed")
            }
        }

        private fun status(p2: String) {
            val v0_3 = if (!Rx.ok) "0" else "1"
            Diag.put("Rx", v0_3)
            Diag.put("RxState", p2)
            Diag.put("RxRetries", retries.toString())
            Diag.put("RxBuild", "1216")
            try {
                Diag.flush()
            } catch (e: Throwable) {
            }
        }

        private fun stop() {
            val p = pending
            if (p != null) {
                p.cancel(false)
                pending = null
            }
            val w = worker
            if (w != null) {
                w.shutdown()
                worker = null
            }
        }
    }

    override fun newThread(p3: Runnable): Thread {
        val v0_1 = Thread(p3, "Oupao-RxInit")
        v0_1.isDaemon = true
        return v0_1
    }

    override fun run() {
        pending = null
        if (!Rx.ok) {
            retries = retries + 1
            status("retrying")
            if (!contexts()) {
                schedule()
            }
            return
        } else {
            stop()
            return
        }
    }
}
