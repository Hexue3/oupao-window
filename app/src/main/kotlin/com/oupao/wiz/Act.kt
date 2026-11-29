package com.oupao.wiz

/** Act（扫描 Activity 启动链路并挂钩） */
class Act : Runnable {
    private var arg: Int = 0
    private var op: Int = 0

    constructor()

    constructor(p1: Int, p2: Int) {
        this.op = p1
        this.arg = p2
    }

    override fun run() {
        val v0_0 = this.op
        if (v0_0 == 1) {
            Hooks.doClose()
            return
        } else {
            if (v0_0 == 2) {
                Hooks.checkClosed(this.arg)
                return
            } else {
                Hooks.checkFull(this.arg)
                return
            }
        }
    }

    companion object {
        @JvmField
        var found: Int = 0

        @JvmField
        var lastAt: Long = 0L

        @JvmField
        var lastComp: String? = null

        @JvmField
        var lastUrl: String? = null

        @JvmField
        var pend: StringBuilder? = null

        @JvmStatic
        fun flushIfLong() {
            val v0: StringBuilder?
            try {
                v0 = pend
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null && v0.length >= 1) {
                SLog.i(StringBuilder().append("Act: 扫描到 ").append(v0).toString())
                pend = null
            }
            return
        }

        @JvmStatic
        fun fromBundle(p6: android.os.Bundle?): String? {
            var v0: String? = null
            try {
                if (p6 != null) {
                    val v1_0 = p6.keySet()
                    if (v1_0 != null) {
                        val v1_1 = v1_0.iterator()
                        while (v1_1.hasNext()) {
                            val v2_0 = v1_1.next()
                            if (v2_0 is String) {
                                val v3_0 = p6.get(v2_0)
                                if (v3_0 !is String) {
                                    if (v3_0 is android.os.Bundle) {
                                        v0 = fromBundle(v3_0)
                                        if (v0 != null) {
                                            break
                                        }
                                    }
                                } else {
                                    v0 = http(v3_0)
                                    if (v0 != null) {
                                        break
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (__e_v1: Throwable) {
                return v0
            }
            return v0
        }

        @JvmStatic
        fun hit(p3: String) {
            var v0_0: StringBuilder?
            try {
                v0_0 = pend
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 == null) {
                v0_0 = StringBuilder()
                pend = v0_0
            }
            v0_0.append(" ")
            v0_0.append(p3)
            flushIfLong()
            return
        }

        @JvmStatic
        fun http(p3: String?): String? {
            try {
                if (p3 != null) {
                    val v1 = p3.trim()
                    if (v1.startsWith("http")) {
                        return v1
                    }
                }
            } catch (__e_v1: Throwable) {
                return null
            }
            return null
        }

        @JvmStatic
        fun info(p4: android.content.Intent?): String? {
            var v0: String? = null
            try {
                if (p4 != null) {
                    v0 = StringBuilder().append("act=").append(p4.action).append(" comp=")
                        .append(p4.component).append(" data=").append(p4.dataString)
                        .append(" extras=").append(p4.extras).toString()
                }
            } catch (__e_v1: Throwable) {
                return v0
            }
            return v0
        }

        @JvmStatic
        fun install(p14: ClassLoader?) {
            var v6: Array<String> = emptyArray()
            var v4 = 0
            var v5 = 0
            try {
                found = 0
                v6 = arrayOf(
                    "com.android.server.wm.ActivityTaskManagerService",
                    "com.android.server.wm.ActivityStartController",
                    "com.android.server.wm.ActivityStarter",
                    "com.android.server.wm.ActivityTaskSupervisor"
                )
                v4 = 0
            } catch (__e_v0_18: Throwable) {
                SLog.e("Act: install 异常", __e_v0_18)
                return
            }
            while (v4 < v6.size) {
                val v0_10 = Rt.cls(p14, v6[v4])
                if (v0_10 != null) {
                    found = found + 1
                    hit(v6[v4])
                    val v1_7 = v0_10.declaredMethods
                    val v2 = v1_7.size
                    var v3 = 0
                    while (v3 < v2) {
                        val v7 = v1_7[v3]
                        val v8_0 = v7.name
                        if (v8_0.startsWith("startActivity") || v8_0 == "execute") {
                            val v9 = v7.parameterTypes
                            var v11 = 0
                            while (v11 < v9.size) {
                                if (v9[v11] != android.content.Intent::class.java) {
                                    if (XBridge.hookRaw(v7, HookW()) != null) {
                                        break
                                    }
                                    v5++
                                    hit(v6[v4])
                                    hit(v7.name)
                                    break
                                } else {
                                    v11++
                                }
                            }
                        }
                        v3++
                    }
                }
                v4++
            }
            SLog.i(StringBuilder().append("Act: 挂钩完成 n=").append(v5).toString())
            return
        }

        @JvmStatic
        fun on(p7: String?): Boolean {
            var v6_0 = 0
            try {
                if (p7 != null) {
                    val v0 = System.currentTimeMillis()
                    val v2_6 = lastUrl
                    if (v2_6 == null || (p7 != v2_6 || (v0 - lastAt) >= 15000)) {
                        lastUrl = p7
                        lastAt = v0
                        SLog.i(StringBuilder().append("Act: 链接 ").append(p7).toString())
                        Sug.onWebUrl(p7)
                        v6_0 = 1
                    } else {
                        return false
                    }
                }
            } catch (__e_v0: Throwable) {
                return false
            }
            return v6_0 != 0
        }

        @JvmStatic
        fun probe(p5: android.content.Intent?) {
            try {
                if (p5 != null) {
                    val v0_0 = p5.component
                    if (v0_0 != null) {
                        val v0_1 = v0_0.className
                        if (v0_1 != null && (!v0_1.contains("Web") || v0_1.contains("rowser"))) {
                            val v1_2 = lastComp
                            if (v1_2 == null || v0_1 != v1_2) {
                                lastComp = v0_1
                                FlyS.sync()
                                SLog.i(
                                    StringBuilder().append("Act: probe ").append(v0_1)
                                        .append(" ").append(info(p5)).toString()
                                )
                            } else {
                                return
                            }
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun url(p3: android.content.Intent?): String? {
            var v0: String? = null
            try {
                if (p3 != null) {
                    v0 = http(p3.dataString)
                    if (v0 == null) {
                        v0 = fromBundle(p3.extras)
                    }
                }
            } catch (__e_v1: Throwable) {
                return v0
            }
            return v0
        }
    }
}
