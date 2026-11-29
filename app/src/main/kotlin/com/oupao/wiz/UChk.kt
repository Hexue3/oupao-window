package com.oupao.wiz

import android.content.Context

/**
 * UChk：设置页/工具类共用的静态校验与查询工具。
 *
 * 进程/调用方：模块 App（也可被 system_server 侧调用）。
 * 关键点：包名→uid、列表/字符串判空与比较等公共逻辑，避免多处重复实现。
 */
class UChk {

    companion object {

        @JvmStatic
        fun aiUid(p3: Context?, p4: String?): Int {
            var v0_0 = -1001
            try {
                if (p3 != null && p4 != null) {
                    val v1_0 = p3.packageManager
                    if (v1_0 != null) {
                        val v1_1 = v1_0.getApplicationInfo(p4, 0)
                        if (v1_1 != null) {
                            v0_0 = v1_1.uid
                        }
                    }
                }
            } catch (e: Throwable) {
                return -1002
            }
            return v0_0
        }

        @JvmStatic
        fun am(): Any? {
            try {
                return Rt.invoke(
                    Rt.methodByName(Class.forName("android.app.ActivityManager"), "getService", 0),
                    null,
                    null
                )
            } catch (e: Throwable) {
                return null
            }
        }

        @JvmStatic
        fun go() {
            try {
                val v0 = FlyH.ctx
                ls("flyCtx=", nm(v0))
                val v3 = Cfg.sysContext()
                ls("sysCtx=", nm(v3))
                ls("pmA=", nmPm(v0))
                ls("pmB=", nmPm(v3))
                li("A_pmUid=", pmUid(v0, "com.tencent.mm"))
                li("B_pmUid=", pmUid(v3, "com.tencent.mm"))
                li("A_aiUid=", aiUid(v0, "com.tencent.mm"))
                li("B_aiUid=", aiUid(v3, "com.tencent.mm"))
                ls("am=", nm(am()))
                li("C_procs=", procCount())
                li("C_uid=", procUid("com.tencent.mm"))
                li("uidOf(mtm)=", MiniUI.uidOf("com.tencent.mm"))
            } catch (e: Throwable) {
            }
        }

        /** li/ls 的公共实现（原来两份只差 p3 的类型，StringBuilder.append 两者都吃） */
        private fun l2(p2: String?, p3: Any?) {
            try {
                SLog.i("UChk: " + p2 + p3)
            } catch (e: Throwable) {
            }
        }

        @JvmStatic
        fun li(p2: String?, p3: Int) {
            l2(p2, p3)
        }

        @JvmStatic
        fun ls(p2: String?, p3: String?) {
            l2(p2, p3)
        }

        @JvmStatic
        fun nm(p2: Any?): String {
            var v0_0 = "null"
            try {
                if (p2 != null) {
                    v0_0 = p2.javaClass.name
                }
            } catch (e: Throwable) {
                return "err"
            }
            return v0_0
        }

        @JvmStatic
        fun nmPm(p2: Context?): String {
            var v0_0 = "null"
            try {
                if (p2 != null) {
                    v0_0 = nm(p2.packageManager)
                }
            } catch (e: Throwable) {
                return "err"
            }
            return v0_0
        }

        @JvmStatic
        fun pmUid(p3: Context?, p4: String?): Int {
            var v0_0 = -1000
            try {
                if (p3 != null && p4 != null) {
                    val v1 = p3.packageManager
                    if (v1 != null) {
                        v0_0 = v1.getPackageUid(p4, 0)
                    }
                }
            } catch (e: Throwable) {
                return -1000
            }
            return v0_0
        }

        @JvmStatic
        fun procCount(): Int {
            var v0_0 = 0
            val v1_0 = try {
                am()
            } catch (e: Throwable) {
                return -1
            }
            if (v1_0 != null) {
                val v1_1 = Rt.callNoArg(v1_0, "getRunningAppProcesses")
                if (v1_1 is List<*>) {
                    v0_0 = v1_1.size
                }
            }
            return v0_0
        }

        @JvmStatic
        fun procUid(p7: String?): Int {
            var v0_0 = 0
            try {
                if (p7 != null) {
                    val v1_1 = am()
                    if (v1_1 != null) {
                        val v1_2 = Rt.callNoArg(v1_1, "getRunningAppProcesses")
                        if (v1_2 is List<*>) {
                            for (v3_1 in v1_2) {
                                if (v3_1 is android.app.ActivityManager.RunningAppProcessInfo) {
                                    val v4_1 = v3_1.processName
                                    if (v4_1 != null && v4_1.startsWith(p7)) {
                                        v0_0 = v3_1.uid
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (e: Throwable) {
                return -1
            }
            return v0_0
        }

        @JvmStatic
        fun uidFromList(p6: String?): Int {
            var v3_1: List<String>? = null
            var v0_0 = 0
            if (p6 != null) {
                val v1_1: java.io.BufferedReader
                try {
                    v1_1 = java.io.BufferedReader(
                        java.io.InputStreamReader(java.io.FileInputStream("/data/system/packages.list"))
                    )
                } catch (e: Throwable) {
                    return -1
                }
                do {
                    try {
                        val v2_0 = v1_1.readLine()
                        if (v2_0 != null) {
                            v3_1 = v2_0.split(" ")
                        }
                        try {
                            v1_1.close()
                        } catch (e: Throwable) {
                        }
                    } catch (e: Throwable) {
                    }
                } while (v3_1!!.size < 2 || v3_1!![0] != p6)
                v0_0 = v3_1!![1].toInt()
            }
            return v0_0
        }
    }
}
