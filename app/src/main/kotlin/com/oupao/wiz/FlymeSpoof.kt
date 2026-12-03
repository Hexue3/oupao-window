package com.oupao.wiz

import android.os.Build

/**
 * 名称：FlymeSpoof —— 让音乐 App 以为运行在魅族 Flyme 上（音乐 App 进程）
 *
 * 为什么需要：第三方音乐 App 的「状态栏歌词」开关只在检测到魅族机型时出现；
 * 打开后 App 才会按 Flyme 协议逐句更新常驻通知的 tickerText（见 LyricSource）。
 *
 * 只改本进程（音乐 App）的检测结果，不动系统：
 *  - Build.MANUFACTURER / BRAND / MODEL / DISPLAY
 *  - SystemProperties.get(...) 里的 ro.product.*、ro.build.*.flyme、ro.flyme.*
 *  - PackageManager.hasSystemFeature("flyme"/"meizu"...) → true
 *
 * 由 Boot 在作用域内音乐 App 的进程加载时调用；Cfg.statusLyrics() 关闭时不伪装，
 * 避免无谓改变 App 行为。开启开关后需要重启音乐 App 才生效（检测发生在 App 启动时）。
 */
object FlymeSpoof {

    private const val TAG = "OupaoSpoof"

    /** Flyme 12.7 真机指纹（本地 build.prop 原值）；多数 App 的 Flyme 判定看这里 */
    private const val FLYME_FINGERPRINT =
        "meizu/Meizu_22_CN/Meizu22:16/BQ2A.251016.001-BP2A.250605.031.A3/1763452226:user/release-keys"

    /** 只覆盖与机型/系统版本相关的键，其它属性原样返回（取值对齐本地 Flyme 12.x build.prop） */
    private val PROPS = mapOf(
        "ro.product.manufacturer" to "meizu",
        "ro.product.brand" to "meizu",
        "ro.product.model" to "MEIZU 22",
        "ro.product.name" to "Meizu_22_CN",
        "ro.product.system.manufacturer" to "meizu",
        "ro.product.system.brand" to "meizu",
        "ro.product.system.model" to "MEIZU 22",
        "ro.product.system.device" to "Meizu22",
        "ro.product.device" to "Note9",
        "ro.product.system.name" to "Meizu_22_CN",
        "ro.build.version.flyme" to "12.7.0.0A",
        "ro.build.flyme.version" to "12.7.0.0A",
        "ro.flyme.version" to "12.7.0.0A",
        "ro.meizu.product.model" to "MEIZU 22",
        "ro.build.display.id" to "Flyme 12.7.0.0A",
        "ro.build.version.incremental" to "1763452226",
        "ro.build.fingerprint" to FLYME_FINGERPRINT,
        "ro.system.build.fingerprint" to FLYME_FINGERPRINT,
        "ro.build.user" to "flyme",
        "ro.build.flavor" to "meizu",
        "ro.build.characteristics" to "default,flyme",
    )

    /** 返回装上的 hook 数（Build 字段替换也算一项） */
    @JvmStatic
    fun install(cl: ClassLoader?): Int {
        if (!Cfg.statusLyrics()) {
            SLog.i("$TAG: 状态栏歌词未开启，跳过 Flyme 伪装")
            return 0
        }
        var n = 0
        n += if (setBuild("MANUFACTURER", "meizu")) 1 else 0
        n += if (setBuild("BRAND", "meizu")) 1 else 0
        n += if (setBuild("MODEL", "MEIZU 22")) 1 else 0
        // 部分 App 的魅族判定会看 DEVICE（魅族机型常见 Note9 / M1852）
        n += if (setBuild("DEVICE", "Note9")) 1 else 0
        n += if (setBuild("DISPLAY", "Flyme 12.7.0.0A")) 1 else 0
        n += if (setBuild("USER", "flyme")) 1 else 0
        n += if (setBuild("FINGERPRINT", FLYME_FINGERPRINT)) 1 else 0
        n += hookProps()
        n += hookFeatures()
        n += hookKugou(cl)
        SLog.i("$TAG: Flyme 伪装完成 hooks=$n")
        return n
    }

    /**
     * 酷狗（完整版 / 概念版）：设置页判定 + 发歌词都依赖反射取 Flyme 标志，ColorOS 没有这两个字段。
     *  - 反射工具：完整版 ah3.g.f、概念版 com.kugou.common.d.f.a，命中两个标志名直接返回 Flyme 值；
     *  - 入口判定：完整版 LyricSettingFragment.yQ、概念版 SettingFragment.n，强制 true。
     * 类名按当前版本混淆名匹配；版本改名则自动跳过，其它伪装仍生效。
     */
    private fun hookKugou(cl: ClassLoader?): Int {
        var n = 0
        // 完整版反射工具 ah3.g.f，概念版 com.kugou.common.d.f.a：参数都是 (Class,String,Object)
        for (helper in arrayOf("ah3.g", "com.kugou.common.d.f")) {
            runCatching {
                val g = Class.forName(helper, false, cl)
                for (m in g.declaredMethods) {
                    if (m.name != "f" && m.name != "a") continue
                    val ps = m.parameterTypes
                    if (ps.size != 3) continue
                    if (ps[0] != Class::class.java || ps[1] != String::class.java) continue
                    runCatching { m.isAccessible = true }
                    val cb = object : XMH() {
                        override fun afterHookedMethod(param: XMP) {
                            when (param.args.getOrNull(1) as? String) {
                                "FLAG_ALWAYS_SHOW_TICKER" -> param.result = 0x1000000
                                "FLAG_ONLY_UPDATE_TICKER" -> param.result = 0x2000000
                            }
                        }
                    }
                    if (XBridge.hookMethod(m, cb) != null) n++
                }
            }
        }
        // 设置页入口判定：完整版 LyricSettingFragment.yQ，概念版 SettingFragment.n
        for (spec in arrayOf(
            "com.kugou.android.setting.lyric.activity.LyricSettingFragment" to "yQ",
            "com.kugou.android.setting.activity.SettingFragment" to "n",
        )) {
            runCatching {
                val frag = Class.forName(spec.first, false, cl)
                for (m in frag.declaredMethods) {
                    if (m.name != spec.second || m.parameterTypes.isNotEmpty()) continue
                    if (m.returnType != java.lang.Boolean.TYPE) continue
                    runCatching { m.isAccessible = true }
                    val cb = object : XMH() {
                        override fun afterHookedMethod(param: XMP) {
                            param.result = true
                        }
                    }
                    if (XBridge.hookMethod(m, cb) != null) n++
                }
            }
        }
        return n
    }

    /** Build 的静态字段不是编译期常量（运行时从属性读入），直接改值即可 */
    private fun setBuild(field: String, value: String): Boolean = runCatching {
        val f = Build::class.java.getDeclaredField(field)
        f.isAccessible = true
        f.set(null, value)
        true
    }.getOrDefault(false)

    /**
     * SystemProperties.get(String) / get(String,String)。
     * 这两个是 greylist 隐藏 API，能解析到就挂；解析不到只影响用属性做检测的 App。
     */
    private fun hookProps(): Int {
        val cls = runCatching { Class.forName("android.os.SystemProperties") }.getOrNull()
            ?: return 0
        var n = 0
        for (m in cls.declaredMethods) {
            if (m.name != "get" || m.parameterTypes.isEmpty()) continue
            if (m.parameterTypes[0] != String::class.java) continue
            if (m.returnType != String::class.java) continue
            runCatching { m.isAccessible = true }
            val cb = object : XMH() {
                override fun afterHookedMethod(param: XMP) {
                    val key = param.args.getOrNull(0) as? String ?: return
                    val fake = PROPS[key] ?: return
                    param.result = fake
                }
            }
            if (XBridge.hookMethod(m, cb) != null) n++
        }
        return n
    }

    /** ApplicationPackageManager.hasSystemFeature(String[, int])：Flyme/魅族特性返回 true */
    private fun hookFeatures(): Int {
        val cls = runCatching { Class.forName("android.app.ApplicationPackageManager") }.getOrNull()
            ?: return 0
        var n = 0
        for (m in cls.declaredMethods) {
            if (m.name != "hasSystemFeature" || m.parameterTypes.isEmpty()) continue
            if (m.parameterTypes[0] != String::class.java) continue
            runCatching { m.isAccessible = true }
            val cb = object : XMH() {
                override fun afterHookedMethod(param: XMP) {
                    val f = param.args.getOrNull(0) as? String ?: return
                    if (isFlymeFeature(f)) param.result = true
                }
            }
            if (XBridge.hookMethod(m, cb) != null) n++
        }
        return n
    }

    private fun isFlymeFeature(f: String): Boolean {
        val s = f.lowercase()
        return s == "flyme" || s.startsWith("flyme.") ||
            s == "meizu" || s.startsWith("meizu.") || s == "com.meizu"
    }
}
