package com.oupao.wiz

import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * 让「不可调整大小(nonResizable)」的应用也能进 ColorOS 小窗。
 * 原 com.oupao.wiz.FlexFix（纯静态工具类）。
 */
object FlexFix {

    /** 目前只给翻译应用放开；以后要加就放这里 */
    private val ALLOW = arrayOf(
        "com.coloros.translate",
        "com.oplus.translate",
        "com.coloros.ocrscanner"
    )

    /** 2982：不得强制放行小窗判定的包（选择器 / 安装器类）。 */
    private val DENY = arrayOf(
        "com.oplus.multiapp",
        "com.coloros.multiapp",
        "com.android.intentresolver",
        "com.android.packageinstaller",
        "com.oplus.packageinstaller",
        "com.google.android.packageinstaller",
        "com.rosan.installer.x.revived"
    )

    /** 3243：包名/组件里带 installer 的一律按安装器处理 */
    private fun looksInstaller(name: String?): Boolean {
        if (name == null) return false
        val n = name.lowercase()
        return n.contains("packageinstaller") || n.contains("packagesinstaller") ||
                n.contains(".installer") || n.startsWith("installer")
    }

    private fun anyDenied(args: Array<Any?>?): Boolean {
        if (args == null) return false
        for (a in args) {
            if (a == null) continue
            val name: String? = when (a) {
                is String -> a
                is android.content.ComponentName -> a.packageName
                else -> pkgOf(a)
            }
            if (name == null) continue
            if (looksInstaller(name)) return true
            for (d in DENY) {
                if (d == name || name.startsWith("$d.") || name.startsWith("$d/")) return true
            }
        }
        return false
    }

    private fun allowed(s: String?): Boolean {
        if (s.isNullOrEmpty()) return false
        for (p in ALLOW) {
            if (p == s || s.startsWith("$p.") || s.startsWith("$p/") || s.startsWith("$p#")) return true
        }
        return false
    }

    private fun anyAllowed(args: Array<Any?>?): Boolean {
        if (args == null) return false
        for (a in args) {
            if (a == null) continue
            if (a is String) {
                if (allowed(a)) return true
                continue
            }
            if (a is android.content.ComponentName) {
                if (allowed(a.packageName)) return true
                continue
            }
            if (allowed(pkgOf(a))) return true
        }
        return false
    }

    @JvmStatic
    fun install(cl: ClassLoader?) {
        var n = 0
        n += hook(cl, "com.android.server.wm.FlexibleWindowUtils", "isSupportFlexibleWindow", java.lang.Boolean.TRUE)
        n += hook(cl, "com.android.server.wm.OplusZoomWindowUtil", "isSupportZoomMode", java.lang.Boolean.TRUE)
        n += hook(cl, "com.android.server.wm.OplusZoomWindowUtil", "isUnSupportFloatZoom", java.lang.Boolean.FALSE)
        n += hook(cl, "com.android.server.wm.OplusZoomWindowUtil", "isUnSupportCallerZoomMode", java.lang.Boolean.FALSE)
        n += hook(cl, "com.android.server.wm.FlexibleTaskController", "isSupportFlexibleWindow", java.lang.Boolean.TRUE)
        n += hook(cl, "com.android.server.wm.FlexibleWindowManagerService", "isSupportFlexibleWindow", java.lang.Boolean.TRUE)
        n += hookMaxWinNum(cl)
        n += hookMaxFlexibleTaskNum(cl)
        n += hookTasksNumber(cl)
        n += hookPanoramicFull(cl)
        try {
            NoDock.install(cl)
        } catch (t: Throwable) {
            SLog.e("FlexFix: NoDock 安装失败", t)
        }
        try {
            if (FloatCascade.install(cl)) n++
        } catch (ignore: Throwable) {
        }
        SLog.i("FlexFix: \u5f3a\u5236\u5c0f\u7a97\u5224\u5b9a\u6302\u4e0a $n \u4e2a\u65b9\u6cd5")
    }

    /** 2983：「我们自己正在开小窗」的 4 秒宽限窗 */
    private fun ourZoomNow(): Boolean = try {
        limitRemoved() && CrossZoom.zoomSupportArmed()
    } catch (t: Throwable) {
        false
    }

    /**
     * `Cfg.crossZoom()` 的 1 秒缓存。
     *
     * 下面这些 `isSupportFlexibleWindow` / `isSupportZoomMode` 钩子在窗口创建、转场里
     * 会被反复调用；每次现读配置都是 prefs + 文件 stat。开关关着时这些钩子本就不该
     * 改变系统行为，缓存后还能顺带做“快速放行”（见 [hook] 的 guard）。
     * `zoomSupportArmed()` 是纯时间戳比较，不进缓存，避免拖慢自己的开窗宽限窗。
     */
    @Volatile
    private var limAt = 0L
    @Volatile
    private var limVal = false

    private fun limitRemoved(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if ((now - limAt) < 1000L) {
            return limVal
        }
        val v = try {
            Cfg.crossZoom()
        } catch (t: Throwable) {
            false
        }
        limVal = v
        limAt = now
        return v
    }

    private fun hookMaxWinNum(cl: ClassLoader?): Int = try {
        val c = Rt.cls(cl, "com.android.server.wm.FlexibleWindowManagerService")
        if (c == null) {
            SLog.i("FlexFix: 类未找到 FlexibleWindowManagerService(getMaxWinNum)")
            0
        } else {
            var n = 0
            val ms = c.declaredMethods
            for (m in ms) {
                if (m.name != "getMaxWinNum" || m.returnType != java.lang.Integer.TYPE) continue
                try {
                    m.isAccessible = true
                } catch (ignore: Throwable) {
                }
                val tag = "getMaxWinNum/${m.parameterTypes.size}"
                if (XBridge.hookMethod(m, object : XMH() {
                    override fun beforeHookedMethod(p: XMP) {
                        try {
                            val scenario = p.argInt(0, -1)
                            if (scenario != 1) {
                                SLog.r("XZmax", "getMaxWinNum scenario=$scenario (未接管)", 5000L)
                                return
                            }
                            val v: Int
                            if (Cfg.zoomMaxOn()) {
                                v = Cfg.zoomMax()
                            } else {
                                if (!ourZoomNow()) return
                                v = 12
                            }
                            p.result = v
                            p.returnEarly = true
                            SLog.r("XZmax", "FlexibleWindowManagerService.$tag -> $v", 3000L)
                        } catch (ignore: Throwable) {
                        }
                    }
                }) != null) n++
            }
            SLog.i("FlexFix: getMaxWinNum 挂上 $n 个")
            n
        }
    } catch (t: Throwable) {
        SLog.e("FlexFix: hookMaxWinNum 失败", t)
        0
    }

    private fun hookTasksNumber(cl: ClassLoader?): Int = try {
        val c = Rt.cls(cl, "com.android.server.wm.FlexibleWindowManagerService")
        if (c == null) {
            0
        } else {
            val ms = c.declaredMethods
            var n = 0
            for (m in ms) {
                if (m.name != "getTasksNumber" || m.returnType != java.lang.Integer.TYPE || m.parameterTypes.isNotEmpty()) continue
                try {
                    m.isAccessible = true
                } catch (ignore: Throwable) {
                }
                if (XBridge.hookMethod(m, object : XMH() {
                    override fun afterHookedMethod(p: XMP) {
                        try {
                            if (!Cfg.zoomMaxOn()) return
                            val want = Cfg.zoomMax() + 1
                            val r = p.result
                            val cur = if (r is Int) r else 0
                            if (cur < want) {
                                p.result = want
                                SLog.r("XZmax", "getTasksNumber $cur -> $want", 3000L)
                            }
                        } catch (ignore: Throwable) {
                        }
                    }
                }) != null) n++
            }
            SLog.i("FlexFix: getTasksNumber 挂上 $n 个")
            n
        }
    } catch (t: Throwable) {
        SLog.e("FlexFix: hookTasksNumber 失败", t)
        0
    }

    /**
     * 4797：修「点击底层全屏 app → 小窗的独立小白条消失」。真因是「全屏 app 被算进了小窗数量」。
     *
     * 「限制小窗数量」开着时 [hookMaxWinNum] 让 getMaxWinNum()=1；系统
     * `updateTaskMaxNumWhenFocusChangedInPanoramic` 算 `allVisibleWindowSize` 时：
     *   `lambda$…$26` 的 isFull = isFullWindowInPanoramic(task) && adjustFullWindowInPanoramic(task,currentTask)
     *   → 全屏 app（QQ）进了 fullScreenList → `fullScreenSize = min(1, fullScreenList.size())` = 1
     *   → allVisibleWindowSize = 小窗1 + 全屏1 = 2 → shouldChangeToFloatSize = 2−1 = 1
     *   → handleExceedLimitFlexibleTask → ExitFlexibleTaskToFloatStrategy（"to float task … state = 1"）
     *   → exitFlexibleTaskWindowInnerLocked exitTo:5 → caption 被释放 → HandBar.detach → 白条释放。
     *
     * 用户设的「小窗数量上限」只该数小窗，不该把全屏 app 也算进去。
     * adjustFullWindowInPanoramic 只有那个计数 lambda 一个调用点 → zoomMaxOn 时让它返回 false，
     * 全屏 app 就不再计入 allVisibleWindowSize（小窗数量=1 时 1−1=0，不触发超限）。
     */
    private fun hookPanoramicFull(cl: ClassLoader?): Int = try {
        val c = Rt.cls(cl, "com.android.server.wm.FlexibleTaskController")
        if (c == null) {
            0
        } else {
            var n = 0
            for (m in c.declaredMethods) {
                if (m.name != "adjustFullWindowInPanoramic" || m.parameterTypes.size != 2) continue
                try {
                    m.isAccessible = true
                } catch (ignore: Throwable) {
                }
                if (XBridge.hookMethod(m, object : XMH() {
                    override fun beforeHookedMethod(p: XMP) {
                        try {
                            if (!Cfg.zoomMaxOn()) return
                            p.result = false
                            p.returnEarly = true
                            SLog.r("XZmax", "adjustFullWindowInPanoramic -> false（全屏app不计入小窗数量）", 2000L)
                        } catch (ignore: Throwable) {
                        }
                    }
                }) != null) n++
            }
            SLog.i("FlexFix: adjustFullWindowInPanoramic 挂上 $n 个")
            n
        }
    } catch (t: Throwable) {
        SLog.e("FlexFix: hookPanoramicFull 失败", t)
        0
    }

    private fun hookMaxFlexibleTaskNum(cl: ClassLoader?): Int {
        var n = 0
        val classes = arrayOf(
            "com.android.server.wm.FlexibleWindowUtils",
            "com.android.server.wm.FlexibleWindowManagerService"
        )
        for (cls in classes) {
            try {
                val c = Rt.cls(cl, cls) ?: continue
                val ms = c.declaredMethods
                for (m in ms) {
                    if (m.name != "getMaxFlexibleTaskNum" || m.returnType != java.lang.Integer.TYPE) continue
                    try {
                        m.isAccessible = true
                    } catch (ignore: Throwable) {
                    }
                    if (XBridge.hookMethod(m, object : XMH() {
                        override fun beforeHookedMethod(p: XMP) {
                            try {
                                if (!Cfg.zoomMaxOn()) return
                                val v = Cfg.zoomMax()
                                SLog.r("XZmax", "getMaxFlexibleTaskNum -> $v", 3000L)
                                p.result = v
                                p.returnEarly = true
                            } catch (ignore: Throwable) {
                            }
                        }
                    }) != null) n++
                }
            } catch (ignore: Throwable) {
            }
        }
        SLog.i("FlexFix: getMaxFlexibleTaskNum 挂上 $n 个")
        return n
    }

    /** 把 cls 里所有名为 name、返回 boolean 的方法挂上 */
    private fun hook(cl: ClassLoader?, cls: String, name: String, result: Boolean?): Int = try {
        val c = Rt.cls(cl, cls)
        if (c == null) {
            SLog.i("FlexFix: \u7c7b\u672a\u627e\u5230 $cls")
            0
        } else {
            var n = 0
            val ms = c.declaredMethods
            for (m in ms) {
                if (m.name != name) continue
                if (m.returnType != java.lang.Boolean.TYPE) continue
                try {
                    m.isAccessible = true
                } catch (ignore: Throwable) {
                }
                val tag = cls.substring(cls.lastIndexOf('.') + 1) + "." + name + "/" + m.parameterTypes.size
                if (XBridge.hookMethod(m, object : XMH() {
                    override fun beforeHookedMethod(p: XMP) {
                        try {
                            if (anyDenied(p.args)) return
                            if (!anyAllowed(p.args) && !ourZoomNow()) return
                            p.result = result
                            p.returnEarly = true
                            SLog.r("FlexFix", "FlexFix: $tag -> $result", 3000L)
                        } catch (ignore: Throwable) {
                        }
                    }
                }, { limitRemoved() }) != null) n++
            }
            SLog.i("FlexFix: $cls.$name \u6302\u4e0a $n \u4e2a")
            n
        }
    } catch (t: Throwable) {
        SLog.e("FlexFix: hook $cls.$name \u5931\u8d25", t)
        0
    }

    /** 从各种可能的目标对象里抠出包名 */
    private fun pkgOf(o: Any?): String? {
        if (o == null) return null
        try {
            val m = o.javaClass.getMethod("getPackageName")
            val v = m.invoke(o)
            if (v is String) return v
        } catch (ignore: Throwable) {
        }
        val fields = arrayOf("packageName", "mActivityComponent", "intent", "topActivity")
        for (field in fields) {
            try {
                val f: Field = o.javaClass.getField(field)
                val v = f.get(o)
                if (v is String) return v
                if (v is android.content.ComponentName) return v.packageName
                if (v is android.content.Intent) return v.`package`
                if (v != null) {
                    val r = pkgOf(v)
                    if (r != null) return r
                }
            } catch (ignore: Throwable) {
            }
        }
        return null
    }
}
