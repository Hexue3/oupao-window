package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

/**
 * 名称：运行环境诊断
 *
 * 进程/调用方：system_server 侧收集，模块 App 通过广播 com.oupao.wiz.DIAG_REQ 请求
 * 关键点：把 ROM 版本、模块构建、关键类是否可达等写进 map，随 DIAG 广播回包，
 *   同时双份落盘（/data/system/oupao_ocr_diag 与 App 私有 files/diag），
 *   回包 extra 丢失时 App 仍能从文件读回上次结果。
 */
class Diag {
    companion object {
        /** 实际构建版本（原来是写死的 "3.28.7-1820"，日志里会误导排查） */
        @JvmField
        val BUILD: String = BuildConfig.VERSION_NAME

        @JvmField
        var appData: String? = null

        private var cardTxt: android.widget.TextView? = null

        private var map: java.util.concurrent.ConcurrentHashMap<Any?, Any?> =
            java.util.concurrent.ConcurrentHashMap()

        private var over: Boolean = false

        @JvmField
        var pending: android.view.View? = null

        private var tries: Int = 0

        /**
         * 诊断卡片正文：有数据直接展示；主开关关闭时追加提示；
         * 还没收到回包时按 [over] 区分「读取中」与「重试耗尽」两种文案。
         */
        @JvmStatic
        fun bodyText(): String? {
            var v0_0: String?
            try {
                v0_0 = appData
            } catch (__ex: Throwable) {
                return "诊断读取失败"
            }
            if (v0_0 != null) {
                if (v0_0.contains("Master=0")) {
                    v0_0 = StringBuilder().append(v0_0).append(
                        "\n\n⚠ 「小窗功能」页顶部的「启用功能」主开关现在是关的：\n" +
                            "系统侧只装了通道，功能没有安装。\n" +
                            "打开它（App 里点一下）然后重启即可。"
                    ).toString()
                }
            } else {
                v0_0 = if (!over) {
                    "正在读取模块状态…（最多等约 3 秒，期间自动重试）"
                } else {
                    "超时未收到回包（已自动重试 3 次）\n" +
                        "① LSPosed 里模块要「启用」（只勾作用域不算）\n" +
                        "② 装完或更新 APK 后必须重启\n" +
                        "③ 仍失败请把本卡片截图发我\n" +
                        "（本机 dex 与 system_server dex 不同 = 需重启）"
                }
            }
            return v0_0
        }

        @JvmStatic
        fun cliInfo(p6: android.content.Context): String {
            try {
                val v0_2 = StringBuilder().append("本机 App 构建 ").append(BUILD).append(" · ver ")
                val v1_1 = p6.packageManager.getPackageInfo(p6.packageName, 0)
                return v0_2.append(v1_1.versionName).append("(").append(v1_1.versionCode)
                    .append(") apk ").append(java.io.File(p6.packageCodePath).length()).append("B")
                    .toString()
            } catch (__ex: Throwable) {
                return "本机信息读取失败"
            }
        }

        // 双写两份：/data/system 供其它进程与 root 排查，App 私有目录供本机直接读；
        // chmod 的 420 是十进制写法，等于八进制 0644。
        @JvmStatic
        fun flush() {
            if (UninstallClean.dead) return
            val v2_1: StringBuilder
            val v3: Iterator<*>
            try {
                put("ROM", FrameworkExt.sysProp("ro.build.version.oplusrom", ""))
                v2_1 = StringBuilder()
                v3 = map.entries.iterator()
            } catch (__ex: Throwable) {
                return
            }
            while (v3.hasNext()) {
                val v0_10 = v3.next() as Map.Entry<*, *>
                v2_1.append(v0_10.key as String)
                v2_1.append("=")
                v2_1.append(v0_10.value as String)
                v2_1.append("\n")
            }
            val v4 = v2_1.toString().toByteArray()
            try {
                val v0_5 = java.io.FileOutputStream("/data/system/oupao_ocr_diag")
                v0_5.write(v4)
                v0_5.close()
                android.system.Os.chmod("/data/system/oupao_ocr_diag", 420)
                val v0_8 = java.io.FileOutputStream("/data/data/" + BuildConfig.APPLICATION_ID + "/files/diag")
                v0_8.write(v4)
                v0_8.close()
            } catch (__io: Throwable) {
            }
            return
        }

        /** 处理 App 的 DIAG_REQ：汇总状态 → 落盘 → 用系统 Context 回 DIAG 广播 */
        @JvmStatic
        fun onReq(p9: android.content.Intent) {
            var v1_6: String?
            try {
                put("Rt", Rt.stat())
                put("Ev", Ev.stat())
                put("SvrBuild", BUILD)
                v1_6 = p9.getStringExtra("build")
            } catch (__e_v0_2: Throwable) {
                SLog.i(__e_v0_2.toString())
                return
            }
            if (v1_6 == null) {
                v1_6 = "(未知)"
            }
            var v2_8: String?
            put("CliBuild", v1_6)
            SLog.i(StringBuilder().append("Diag: onReq cli=").append(v1_6).toString())
            put("Uptime", java.lang.String.valueOf(android.os.SystemClock.elapsedRealtime() / 1000))
            putMod()
            put("android", "1")
            put("SDK", java.lang.String.valueOf(Sys.sdk()))
            put("ROM", FrameworkExt.sysProp("ro.build.version.oplusrom", ""))
            val v0_9 = Hooks.CL
            v2_8 = if (Rt.cls(v0_9, "com.android.server.wm.FlexibleCaptionView") == null) "0" else "1"
            var v2_10: String?
            put("Bar", v2_8)
            v2_10 = if (Rt.cls(v0_9, "com.android.server.wm.OplusZoomWindowManagerService") == null) "0" else "1"
            put("ZoomSvc", v2_10)
            val v0_11 = StringBuilder()
            val v2_11 = map.entries.iterator()
            while (v2_11.hasNext()) {
                val v1_4 = v2_11.next() as Map.Entry<*, *>
                v0_11.append(v1_4.key as String)
                v0_11.append("=")
                v0_11.append(v1_4.value as String)
                v0_11.append("\n")
            }
            val v0_16 = android.content.Intent("io.github.hexue3.oupao.ocr.DIAG")
                .setPackage(BuildConfig.APPLICATION_ID).putExtra("data", v0_11.toString())
            // 先把诊断数据落盘：回包的 extra 一旦丢失，App 侧还能从 /data/system/oupao_ocr_diag 读到
            try {
                flush()
            } catch (ignore: Throwable) {
            }
            // 服务进程没有 Activity，只能反射 ActivityThread 取系统 Context 来发广播
            try {
                val v6 = Class.forName("android.app.ActivityThread")
                    .getMethod("currentActivityThread", *arrayOf<Class<*>>())
                    .invoke(null, *arrayOf<Any?>())
                val v6_1 = v6.javaClass.getMethod("getSystemContext", *arrayOf<Class<*>>())
                    .invoke(v6, *arrayOf<Any?>())
                if (v6_1 != null) {
                    (v6_1 as android.content.Context).sendBroadcast(v0_16)
                    SLog.i("Diag: resp sent")
                } else {
                    SLog.i("Diag: 无系统 Context，回包未发")
                }
            } catch (__io: Throwable) {
            }
            return
        }

        @JvmStatic
        fun put(p2: String, p3: String) {
            try {
                map.put(p2, p3)
            } catch (__ex: Throwable) {
            }
            return
        }

        @JvmStatic
        fun putMod() {
            val v0: io.github.libxposed.api.XposedInterface?
            try {
                v0 = XBridge.xp
            } catch (__ex: Throwable) {
                return
            }
            if (v0 != null) {
                put(
                    "Fw", StringBuilder().append(v0.frameworkName).append(" ")
                        .append(v0.frameworkVersion).append(" api ").append(v0.apiVersion)
                        .toString()
                )
                val v1_7 = v0.moduleApplicationInfo.sourceDir
                put("ModApk", StringBuilder().append(v1_7).append(" ")
                    .append(java.io.File(v1_7).length()).append("B").toString())
            }
            return
        }

        @JvmStatic
        fun readAll(p5: StringBuilder) {
            try {
                readOne(p5, "/data/data/" + BuildConfig.APPLICATION_ID + "/files/diag")
            } catch (__e_v0: Throwable) {
                return
            }
            if (p5.length <= 0) {
                readOne(p5, "/data/system/oupao_ocr_diag")
                return
            } else {
                return
            }
        }

        private fun readOne(p5: StringBuilder, p6: String) {
            val v0_1: java.io.File
            try {
                v0_1 = java.io.File(p6)
            } catch (__e_v0: Throwable) {
                return
            }
            if (!v0_1.exists()) {
                return
            } else {
                val v1_2 = v0_1.length().toInt()
                if (v1_2 <= 0) {
                    return
                } else {
                    val v1_3 = ByteArray(v1_2)
                    try {
                        val v2_1 = java.io.FileInputStream(v0_1)
                        v2_1.read(v1_3)
                        v2_1.close()
                        p5.append(String(v1_3))
                    } catch (__io: Throwable) {
                    }
                    return
                }
            }
        }

        @JvmStatic
        fun refresh() {
            val v0: android.widget.TextView?
            try {
                v0 = cardTxt
            } catch (__ex: Throwable) {
                return
            }
            if (v0 != null) {
                v0.text = bodyText()
            }
            return
        }

        @JvmStatic
        fun sendReq(p3: android.content.Context) {
            try {
                p3.sendBroadcast(Ev.it("io.github.hexue3.oupao.ocr.DIAG_REQ").putExtra("build", BUILD))
                SLog.i("Diag: req sent")
                return
            } catch (__ex: Throwable) {
                return
            }
        }

        @JvmStatic
        fun showDiag(p8: android.app.Activity) {
            var v2: String?
            val v0_1: StringBuilder
            try {
                v0_1 = StringBuilder()
                readAll(v0_1)
                v2 = "未收集到诊断数据：多半是装完没重启，或没勾选“系统框架”作用域"
            } catch (__ex: Throwable) {
                return
            }
            if (v0_1.length > 0) {
                v2 = v0_1.toString()
            }
            val v1_0 = StringBuilder()
            v1_0.append("诊断数据（来自上次开机）：\n")
            v1_0.append(v2)
            android.app.AlertDialog.Builder(p8).setTitle("运行环境诊断").setMessage(v1_0.toString())
                .setPositiveButton("知道了", `Diag$DL`()).show()
            return
        }

        /** 点诊断入口：清空旧状态 → 发请求 → 启动 250ms 间隔的轮询链（Diag$Wait） */
        @JvmStatic
        fun showOverlay(p5: android.view.View) {
            try {
                SLog.i("Diag: click")
                pending = p5
                appData = null
                tries = 0
                over = false
                cardTxt = null
                sendReq(p5.context)
                android.os.Handler(android.os.Looper.getMainLooper())
                    .postDelayed(`Diag$Wait`(), 250)
            } catch (__e_v0_1: Throwable) {
                SLog.i(__e_v0_1.toString())
            }
            return
        }

        /** 第一次轮询仍无数据时，把卡片挂到点击入口所在根布局上（不另开窗口） */
        @JvmStatic
        fun showPending() {
            try {
                if (cardTxt == null) {
                    SLog.i("Diag: pending shot")
                    val v0_2 = pending
                    if (v0_2 == null) {
                        return
                    } else {
                        val v0_4 = v0_2.rootView as android.view.ViewGroup
                        val v1 = v0_4.context
                        val v2_1 = android.widget.FrameLayout(v1)
                        v2_1.setBackgroundColor(-1342177280)
                        val v3_2 = android.widget.LinearLayout(v1)
                        v3_2.orientation = 1
                        val v4_3 = android.graphics.drawable.GradientDrawable()
                        v4_3.shape = 0
                        v4_3.cornerRadius = Ui.dp(v1, 12).toFloat()
                        v4_3.setColor(-1)
                        v3_2.background = v4_3
                        val v4_5 = android.widget.FrameLayout.LayoutParams(-1, -2)
                        v4_5.gravity = 17
                        v4_5.leftMargin = Ui.dp(v1, 24)
                        v4_5.rightMargin = Ui.dp(v1, 24)
                        v3_2.layoutParams = v4_5
                        Ui.pad(v3_2, 18, 18, 18, 18)
                        val v4_8 = android.widget.TextView(v1)
                        v4_8.text = "运行环境诊断"
                        v4_8.textSize = 17.0f
                        v4_8.typeface = android.graphics.Typeface.DEFAULT_BOLD
                        v4_8.setTextColor(Ui.adaptText(-15658735))
                        v3_2.addView(v4_8)
                        val v4_10 = android.widget.TextView(v1)
                        v4_10.text = bodyText()
                        v4_10.textSize = 13.0f
                        v4_10.setTextColor(Ui.adaptText(-13421773))
                        cardTxt = v4_10
                        v3_2.addView(v4_10)
                        val v4_12 = android.widget.TextView(v1)
                        v4_12.text = cliInfo(v1)
                        v4_12.textSize = 11.0f
                        v4_12.setTextColor(Ui.adaptText(-10066330))
                        v3_2.addView(v4_12)
                        val v4_14 = android.widget.TextView(v1)
                        v4_14.text = "知道了"
                        v4_14.textSize = 14.0f
                        v4_14.setTextColor(Ui.adaptText(-15658735))
                        v4_14.gravity = 17
                        v4_14.setOnClickListener(`Diag$Close`(v2_1))
                        v3_2.addView(v4_14)
                        v2_1.addView(v3_2)
                        v2_1.setOnClickListener(`Diag$Close`(v2_1))
                        v0_4.addView(v2_1, android.view.ViewGroup.LayoutParams(-1, -1))
                    }
                } else {
                    refresh()
                    return
                }
            } catch (__e_v0_0: Throwable) {
                SLog.i(__e_v0_0.toString())
            }
            return
        }
    }
}
