package com.oupao.wiz

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings

/** Tools（全静态方法） */
object Tools {
    @JvmField var pend: String? = null

    private val DCACHE = HashMap<String, Drawable>()

    private val VIA_SIDEBAR = arrayOf(
        "recent_files", "clean_storage", "wechat_scan", "wechat_paycode",
        "alipay_scan", "alipay_paycode", "music_mss_panel", "omoji_effect", "read_article"
    )

    private fun act(p2: Context, p3: Intent): Boolean {
        try {
            p3.addFlags(268435456)
            p2.startActivity(p3)
            return true
        } catch (__e_v0: Throwable) {
            return false
        }
    }

    /** 呼出系统「中转站」（TransferDock）。 */
    private fun dock(p4: Context): Boolean = dock(p4, null)

    /**
     * @param fromLeft 显式指定左侧/右侧；null 时依次取最近角落菜单侧、当前菜单侧
     */
    private fun dock(p4: Context, fromLeft: Boolean?): Boolean {
        try {
            val left = fromLeft ?: run {
                val side = if (com.oupao.wiz.CornerGesture.lastCornerSide == 1 ||
                    com.oupao.wiz.CornerGesture.lastCornerSide == 2
                ) com.oupao.wiz.CornerGesture.lastCornerSide else com.oupao.wiz.Pins.curSide
                side == 1
            }
            val v0 = Intent("io.github.hexue3.oupao.DOCK")
            v0.addFlags(16777216)
            v0.putExtra("fromLeft", left)
            v0.setPackage("com.coloros.smartsidebar")
            p4.sendBroadcast(v0)
            SLog.i("Tools: 已请求呼出中转站 fromLeft=" + left)
            return true
        } catch (__e_dock: Throwable) {
            SLog.e("Tools: 呼出中转站失败", __e_dock)
            return false
        }
    }

    private fun aliasOf(p4: String): String {
        try {
            return if (!p4.startsWith("tool#")) p4 else p4.substring(5)
        } catch (__e_v3: Throwable) {
            return p4
        }
    }

    private fun classLoader(): ClassLoader? = Tools::class.java.classLoader

    @JvmStatic
    fun defs(): Array<String> {
        val v0 = names()
        val v1 = tags()
        val v2 = icons()
        val v3 = v0.size
        val v4 = Array(v3) { "" }
        var v5 = 0
        while (v5 < v3) {
            val v6_1 = StringBuilder()
            v6_1.append(v0[v5])
            v6_1.append("\u0001")
            v6_1.append(v1[v5])
            v6_1.append("\u0001")
            v6_1.append(v2[v5])
            v4[v5] = v6_1.toString()
            v5++
        }
        return v4
    }

    private fun dir(p5: Context, p6: String, p7: Boolean): Boolean {
        val v0_1: Intent
        try {
            v0_1 = Intent("oplus.intent.action.DIRECT_SIDEBAR_SERVICE")
            v0_1.setPackage("com.coloros.colordirectservice")
            v0_1.putExtra("extra_entrance_function", p6)
        } catch (__e_v0: Throwable) {
            return false
        }
        if (!p7) {
            v0_1.putExtra("from_package", "com.coloros.smartsidebar")
        } else {
            v0_1.putExtra("triggered_app", "com.coloros.smartsidebar")
            v0_1.putExtra("first_point_down_x", 0f)
            v0_1.putExtra("first_point_down_y", 0f)
        }
        p5.startForegroundService(v0_1)
        return true
    }

    /** 2834：加缓存。图标是静态资源，缓存起来即可。 */
    @JvmStatic
    fun drawable(p11: Context?, p12: String?): Drawable? {
        if (p11 == null || p12 == null) return null
        synchronized(DCACHE) {
            val hit = DCACHE[p12]
            if (hit != null) return hit
        }
        val d = drawableRaw(p11, p12)
        if (d != null) {
            synchronized(DCACHE) {
                if (DCACHE.size > 64) DCACHE.clear()
                DCACHE[p12] = d
            }
        }
        return d
    }

    @JvmStatic
    fun drawableRaw(p11: Context?, p12: String?): Drawable? {
        var v0_0: Drawable? = null
        try {
            if (p11 != null) {
                // 4.0-4317：分身支付别名是 `wechat_paycode@998` —— 图标按基础动作取，
                //   不去掉 @uid 的话 resNames 查不到 → 二级菜单里分身项没有图标。
                val v1 = aliasOf(p12!!).substringBefore('@')
                if ("aggregate_payment" == v1) return payAgg(p11)
                // 4.0-4302：新工具用自绘图标（系统那套风格不统一）
                val g = com.oupao.wiz.Glyphs.tool(v1)
                if (g != null) return g
                val v2_5 = resNames(v1)
                if (v2_5 != null) {
                    val v3_4 = p11.packageManager
                    if (v3_4 != null) {
                        val v3_0 = v3_4.getResourcesForApplication("com.coloros.smartsidebar")
                        if (v3_0 != null) {
                            val v4_1 = v2_5.size
                            var v5 = 0
                            while (v5 < v4_1) {
                                val v7_1 = v3_0.getIdentifier(v2_5[v5], "drawable", "com.coloros.smartsidebar")
                                if (v7_1 > 0) {
                                    v0_0 = v3_0.getDrawable(v7_1)
                                    if (v0_0 != null) break
                                }
                                v5++
                            }
                        }
                    }
                }
            }
        } catch (__e_v9: Throwable) {
            val v2_1 = StringBuilder()
            v2_1.append("icon ERR ")
            v2_1.append(__e_v9)
            SLog.i(v2_1.toString())
            return null
        }
        val v2_4 = StringBuilder()
        v2_4.append("icon ")
        v2_4.append(p12)
        v2_4.append(" -> ")
        v2_4.append(v0_0)
        SLog.i(v2_4.toString())
        return v0_0
    }

    /** 截图 / 录屏 / 识屏 / 全屏翻译这类「要抓屏」的工具。 */
    private fun captureTool(p1: String): Boolean =
        "screen_shot" == p1 || "screen_shot_area" == p1 ||
                "screen_record" == p1 || "screen_record_area" == p1 ||
                "breeno_screen_identify" == p1 || "global_translation" == p1 ||
                "translation" == p1 || "aicy_screen_identify" == p1

    @JvmStatic
    fun fire(p4: Context?, p5: String?): Boolean = fire(p4, p5, null)

    /** @param fromLeft 显式指定是否从左侧菜单呼出；未知传 null 自动取最近菜单侧 */
    @JvmStatic
    fun fireFromSide(p4: Context?, p5: String?, fromLeft: Boolean?): Boolean = fire(p4, p5, fromLeft)

    /** @param fromLeft 菜单呼出侧（true=左、false=右；null 自动取最近侧） */
    private fun fire(p4: Context?, p5: String?, fromLeft: Boolean?): Boolean {
        if (p4 == null || p5 == null) return false
        val v2_2 = StringBuilder()
        v2_2.append("fire ")
        v2_2.append(p5)
        SLog.i(v2_2.toString())
        if (captureTool(p5)) {
            val v0_1 = p4
            val v1_1 = p5
            val v2_3 = Runnable {
                SLog.i("fire 延后触发（等菜单窗口消失）" + v1_1)
                fireNow(v0_1, v1_1, fromLeft)
            }
            Handler(Looper.getMainLooper()).postDelayed(v2_3, 220L)
            return true
        }
        return fireNow(p4, p5, fromLeft)
    }

    /** 3221：这些工具交回侧边栏自己启动。 */
    private fun runViaSidebar(c: Context, id: String): Boolean {
        for (a in VIA_SIDEBAR) {
            if (a != id) continue
            try {
                c.sendBroadcast(
                    Intent("io.github.hexue3.oupao.TOOLRUN")
                        .putExtra("alias", a).setPackage("com.coloros.smartsidebar")
                )
                SLog.i("Tools: 转交侧边栏启动 " + a)
                return true
            } catch (t: Throwable) {
                SLog.e("Tools: 转交侧边栏失败 " + a, t)
                return false
            }
        }
        return false
    }

    /** 4.0-4298：手电筒开关状态（CameraManager 查不到当前状态，自己记） */
    @Volatile
    private var torchOn = false

    /** 4.0-4310：在指定分身里打开支付动作 */
    private fun payClone(c: Context, alias: String): Boolean {
        return try {
            val it = Pay.intentFor(alias) ?: return false
            val pkg = Pay.pkgFor(alias) ?: return false
            val uid = Pay.uidOf(alias)
            if (uid <= 0) return false
            var cn = it.component
            if (cn == null) {
                val cls = launchCls(c, pkg) ?: return false
                cn = android.content.ComponentName(pkg, cls)
            }
            FlyH.cloneLaunchNow(it, cn, pkg, uid)
            SLog.i("Tools: 分身支付 " + alias)
            true
        } catch (t: Throwable) {
            SLog.e("Tools: 分身支付失败", t)
            false
        }
    }

    private fun fireNow(p4: Context, p5: String, fromLeft: Boolean? = null): Boolean {
        // 4.0-4300：系统「动态按键」功能
        if ("flashlight" == p5) return toolTorch(p4)
        if ("timer" == p5) return toolTimer(p4)
        if ("media_next" == p5) return toolMedia(p4, android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
        if ("media_prev" == p5) return toolMedia(p4, android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
        if ("aggregate_payment" == p5) {
            Handler(Looper.getMainLooper()).postDelayed({ PayPanel.show() }, 180L)
            return true
        }
        // 4.0-4310：分身支付动作（wechat_xxx@999 / alipay_xxx@999）
        if (Pay.isAlias(p5) && Pay.isClone(p5)) {
            Pay.activate(p5)
            return payClone(p4, p5)
        }
        if (Pay.isAlias(p5)) Pay.activate(p5)
        if ("wechat_paycode" == p5) {
            FlyH.launch("com.tencent.mm#com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI")
            return true
        }
        if ("wechat_scan" == p5) {
            FlyH.launch("com.tencent.mm#com.tencent.mm.plugin.scanner.ui.BaseScanUI")
            return true
        }
        if ("alipay_paycode" == p5) {
            FlyH.go(Pay.intentFor(p5)!!, "com.eg.android.AlipayGphone")
            return true
        }
        if ("alipay_scan" == p5) {
            FlyH.go(Pay.intentFor(p5)!!, "com.eg.android.AlipayGphone")
            return true
        }
        // 4.0-4726：支付宝乘车码（scheme 直达，跟付款码/扫一扫同一条启动路径）
        if ("alipay_ridecode" == p5) {
            FlyH.go(Pay.intentFor(p5)!!, "com.eg.android.AlipayGphone")
            return true
        }
        // 4.0-4745：Aicy 识屏（Aicy Bridge 的 RelayActivity → CaptureService → 原版识屏面板）
        if ("aicy_screen_identify" == p5) return aicyScreen(p4)
        if (runViaSidebar(p4, p5)) return true
        if ("transfer_dock" == p5) return dock(p4, fromLeft)
        if ("screen_shot" != p5) {
            if ("screen_shot_area" != p5) {
                if ("screen_record" != p5) {
                    if ("screen_record_area" != p5) {
                        if ("sound_record" != p5) {
                            if ("voice_to_text" != p5) {
                                if ("global_translation" != p5) {
                                    if ("translation" != p5) {
                                        if ("breeno_screen_identify" != p5) {
                                            if ("recognize_bg_music" != p5) {
                                                if ("quick_notes" == p5) return memo(p4)
                                            } else {
                                                return dir(p4, "recognize_bgm", false)
                                            }
                                        } else {
                                            return dir(p4, "full_screen_ocr", true)
                                        }
                                    } else {
                                        return tra(p4)
                                    }
                                } else {
                                    return trans(p4)
                                }
                            } else {
                                return svc(p4, "com.coloros.accessibilityassistant", "action.oplus.accessibilityassistant.subtitle.video")
                            }
                        } else {
                            return snd(p4)
                        }
                    } else {
                        return rec(p4, true)
                    }
                } else {
                    return rec(p4, false)
                }
            } else {
                return shot(p4, "AreaScreenshot_smartsidebar")
            }
        } else {
            return shot(p4, "EdgePanel")
        }
        return false
    }

    // ===== 4.0-4300：系统「动态按键」里保留的工具（公开 API 实现） =====

    /** 4.0-4745：请 Aicy Bridge 对当前屏幕做一次识屏。菜单先收，CaptureService 等 500ms 再抓。 */
    private fun aicyScreen(c: Context): Boolean {
        return try {
            val it = Intent()
                .setClassName("com.oupao.aicycompat", "com.oupao.aicycompat.RelayActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("relay_target", "com.oupao.aicycompat.CAPTURE")
            c.startActivity(it)
            SLog.i("Tools: 已请求 Aicy 识屏")
            true
        } catch (t: Throwable) {
            SLog.e("Tools: Aicy 识屏请求失败", t)
            false
        }
    }

    /** 手电筒：开 ↔ 关 */
    private fun toolTorch(c: Context): Boolean {
        return try {
            val cm = Sug.cam ?: run {
                val x = c.getSystemService("camera") as android.hardware.camera2.CameraManager
                Sug.cam = x
                x
            }
            val id = Sug.torchId ?: runCatching {
                cm.cameraIdList.firstOrNull { cid ->
                    cm.getCameraCharacteristics(cid)
                        .get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }
            }.getOrNull()
            if (id == null) {
                SLog.i("Tools: 手电筒 没有可用闪光灯")
                return false
            }
            torchOn = !torchOn
            cm.setTorchMode(id, torchOn)
            SLog.i("Tools: 手电筒 " + torchOn)
            true
        } catch (t: Throwable) {
            SLog.e("Tools: 手电筒失败", t)
            false
        }
    }

    /** 计时器：打开系统计时器（默认 5 分钟） */
    private fun toolTimer(c: Context): Boolean {
        return try {
            val i = Intent(android.provider.AlarmClock.ACTION_SET_TIMER)
                .putExtra(android.provider.AlarmClock.EXTRA_LENGTH, 300)
                .putExtra(android.provider.AlarmClock.EXTRA_MESSAGE, "5 分钟")
            act(c, i)
        } catch (t: Throwable) {
            SLog.e("Tools: 计时器失败", t)
            false
        }
    }

    /** 上一首 / 下一首 */
    private fun toolMedia(c: Context, keyCode: Int): Boolean {
        return try {
            val am = c.getSystemService("audio") as android.media.AudioManager
            val now = android.os.SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(
                android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0)
            )
            am.dispatchMediaKeyEvent(
                android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, keyCode, 0)
            )
            SLog.i("Tools: media key " + keyCode)
            true
        } catch (t: Throwable) {
            SLog.e("Tools: media key 失败", t)
            false
        }
    }

    @JvmStatic
    fun fireFrom(p3: Intent) {
        var v0_2: String? = null
        try {
            v0_2 = p3.getStringExtra("id")
        } catch (__e_v0_1: Throwable) {
            SLog.e("Fly: 工具请求异常", __e_v0_1)
            return
        }
        if (v0_2 != null) {
            pendFromLeft = if (p3.hasExtra("fromLeft")) p3.getBooleanExtra("fromLeft", false) else null
            pend = v0_2
            Thread(ToolR()).start()
        }
    }

    private var pendFromLeft: Boolean? = null

    @JvmStatic
    fun firePend() {
        var v0_0: String? = null
        try {
            v0_0 = pend
        } catch (__e_v0_1: Throwable) {
            SLog.e("Fly: 工具执行失败", __e_v0_1)
            return
        }
        if (v0_0 != null) {
            val fromLeft = pendFromLeft
            pendFromLeft = null
            val v1_1 = Cfg.sysContext()
            if (v1_1 != null) {
                val v2 = fire(v1_1, v0_0, fromLeft)
                val v3_2 = StringBuilder()
                v3_2.append("Fly: 工具 ")
                v3_2.append(v0_0)
                v3_2.append(" ret=")
                v3_2.append(v2)
                SLog.i(v3_2.toString())
            }
        }
    }

    private fun have(p3: Context, p4: String): Boolean {
        var v0_0 = 0
        try {
            if (p3.packageManager.getApplicationInfo(p4, 0) != null) v0_0 = 1
        } catch (__e_v1: Throwable) {
            return false
        }
        return v0_0 != 0
    }

    @JvmStatic
    fun icons(): Array<String> = arrayOf(
        "\u2702", "\u25a3", "\u23fa", "\u25a3", "\u00a5",
        "\ud83c\udf99", "\ud83c\udf99", "\u6587A", "\u6587A",
        "\ud83d\udc41", "\ud83d\udc41", "\ud83d\udcdd", "\ud83d\uddc2",
        "\ud83d\udcc1", "\ud83e\uddf9", "\ud83d\udcac", "\ud83d\udcb0", "\ud83d\udd0d",
        "\ud83d\udcb3", "\ud83c\udfb5", "\ud83d\ude00", "\ud83c\udfa7",
        // 4.0-4300：手电筒 / 计时器 / 上一首 / 下一首
        "\ud83d\udd26", "\u23f1", "\u23ee", "\u23ed",
        // 4.0-4726：支付宝乘车码
        "\ud83c\udfab",
        // 4.0-4745：Aicy 识屏
        "\ud83d\udd0e"
    )

    /** 工具 tag 在 tags() 里的下标，找不到返回 -1 */
    private fun idxOf(tag: String): Int {
        try {
            val v0 = tags()
            for (i in v0.indices) {
                if (v0[i] == tag) return i
            }
        } catch (__e_v4: Throwable) {
            return -1
        }
        return -1
    }

    @JvmStatic
    fun icon(p5: String): String {
        val i = idxOf(p5)
        if (i < 0) return "\u2022"
        return icons()[i]
    }

    @JvmStatic
    fun label(p5: String): String {
        val i = idxOf(p5)
        if (i < 0) return p5
        return names()[i]
    }

    private fun loader(p2: Context?): ClassLoader? {
        var v0_0: ClassLoader? = null
        try {
            v0_0 = Hooks.CL
        } catch (__e_v1: Throwable) {
            v0_0 = null
        }
        if (v0_0 == null) {
            try {
                if (p2 != null) v0_0 = p2.classLoader
            } catch (__e_v1_: Throwable) {
                v0_0 = null
            }
            return v0_0 ?: classLoader()
        }
        return v0_0
    }

    private fun memo(p5: Context): Boolean {
        try {
            val v0_1 = pick(p5, "com.coloros.note", "com.oneplus.note")
            val v1_2 = Intent("action.nearme.note.quicknote")
            v1_2.setPackage(v0_1)
            v1_2.putExtra("path", "com.coloros.smartsidebar")
            v1_2.putExtra("caller", "com.coloros.smartsidebar")
            v1_2.putExtra("touchToolType", false)
            return act(p5, v1_2)
        } catch (__e_v0: Throwable) {
            return false
        }
    }

    @JvmStatic
    fun names(): Array<String> = arrayOf(
        "\u622a\u5c4f", "\u533a\u57df\u622a\u5c4f", "\u5c4f\u5e55\u5f55\u5236", "\u533a\u57df\u5f55\u5236",
        "\u805a\u5408\u652f\u4ed8", "\u5f55\u97f3", "\u8bed\u97f3\u8f6c\u6587", "\u5168\u5c40\u7ffb\u8bd1",
        "\u7ffb\u8bd1", "\u8bc6\u5c4f", "\u542c\u66f2\u8bc6\u522b", "\u5feb\u901f\u5907\u5fd8", "\u4e2d\u8f6c\u7ad9",
        "\u6700\u8fd1\u6587\u4ef6", "\u6e05\u7406\u5b58\u50a8", "\u5fae\u4fe1\u626b\u4e00\u626b",
        "\u5fae\u4fe1\u652f\u4ed8", "\u652f\u4ed8\u5b9d\u626b\u4e00\u626b", "\u652f\u4ed8\u5b9d\u4ed8\u6b3e",
        "\u58f0\u97f3\u5206\u8f68", "Omoji \u7279\u6548", "AI \u5999\u542c",
        // 4.0-4300：手电筒 / 计时器 / 上一首 / 下一首
        "\u624b\u7535\u7b52", "\u8ba1\u65f6\u5668", "\u4e0a\u4e00\u9996", "\u4e0b\u4e00\u9996",
        // 4.0-4726：支付宝乘车码
        "\u652f\u4ed8\u5b9d\u4e58\u8f66\u7801",
        // 4.0-4745：Aicy 识屏（Aicy Bridge 模块，抓屏后交给原版识屏面板）
        "Aicy \u8bc6\u5c4f"
    )

    /** 聚合支付工具图标 */
    private fun payAgg(c: Context): Drawable? {
        try {
            val r = c.packageManager.getResourcesForApplication(BuildConfig.APPLICATION_ID)
            val id = r.getIdentifier("ic_pay_aggregate", "drawable", BuildConfig.APPLICATION_ID)
            return if (id > 0) r.getDrawable(id, null) else null
        } catch (ignore: Throwable) {
            return null
        }
    }

    private fun pick(p2: Context, p3: String, p4: String): String =
        if (!have(p2, p3)) p4 else p3

    private fun rec(p6: Context, p7: Boolean): Boolean {
        val v1_2: Intent
        try {
            val v0_1 = pick(p6, "com.oplus.screenrecorder", "com.coloros.screenrecorder")
            v1_2 = Intent()
            val v3_4 = StringBuilder()
            v3_4.append(v0_1)
            v3_4.append(".MainActivity")
            v1_2.component = ComponentName(v0_1, v3_4.toString())
            v1_2.putExtra("recorder_entrance", "SystemUIScreenAssistant")
        } catch (__e_v0: Throwable) {
            return false
        }
        if (p7) v1_2.putExtra("use_area_record", true)
        return act(p6, v1_2)
    }

    private fun resNames(p5: String): Array<String>? {
        try {
            if ("transfer_dock" == p5) return arrayOf("ic_transfer_dock_icon", "ic_file_dock")
            if ("recent_files" == p5) return arrayOf("ic_recent_file")
            if ("clean_storage" == p5) return arrayOf("coloros_ep_tool_clean_storage")
            if ("wechat_scan" == p5) return arrayOf("coloros_ep_tool_wechat_scan")
            if ("wechat_paycode" == p5) return arrayOf("coloros_ep_tool_wechat_paycode")
            if ("alipay_scan" == p5) return arrayOf("coloros_ep_tool_alipay_scan")
            if ("alipay_paycode" == p5) return arrayOf("coloros_ep_tool_alipay_paycode")
            if ("music_mss_panel" == p5) return arrayOf("coloros_ep_tool_music_msspanel")
            if ("omoji_effect" == p5) return arrayOf("coloros_ep_tool_omoji")
            if ("read_article" == p5) return arrayOf("coloros_ep_tool_read_article_new")
            if ("screen_shot" != p5) {
                if ("screen_shot_area" != p5) {
                    if ("screen_record" != p5) {
                        if ("screen_record_area" != p5) {
                            if ("sound_record" != p5) {
                                if ("voice_to_text" != p5) {
                                    if ("global_translation" != p5) {
                                        if ("translation" != p5) {
                                            if ("breeno_screen_identify" != p5) {
                                                if ("recognize_bg_music" != p5) {
                                                    if ("quick_notes" != p5) return null
                                                    return arrayOf("coloros_ep_tool_quick_notes_os13", "coloros_ep_tool_quick_notes")
                                                }
                                                return arrayOf("coloros_ep_tool_recognize_bgm")
                                            }
                                            return arrayOf("coloros_ep_tool_breeno_screen_identify_new")
                                        }
                                        return arrayOf("coloros_ep_tool_translate")
                                    }
                                    return arrayOf("coloros_ep_tool_global_translation", "coloros_ep_tool_box_selected_translation", "coloros_ep_tool_screen_translation")
                                }
                                return arrayOf("coloros_ep_tool_smart_voice", "coloros_ep_tool_voice_to_text", "coloros_ep_tool_subtitle_transfer")
                            }
                            return arrayOf("coloros_ep_tool_sound_record")
                        }
                        return arrayOf("coloros_ep_tool_screen_record_area")
                    }
                    return arrayOf("coloros_ep_tool_screen_record")
                }
                return arrayOf("coloros_ep_tool_screen_shot_area")
            }
            return arrayOf("coloros_ep_tool_screen_shot")
        } catch (__e_v3: Throwable) {
            return null
        }
    }

    @JvmStatic
    fun round(p8: Drawable?, p9: Int): Bitmap? {
        var v0_0: Bitmap? = null
        try {
            if (p8 != null && p9 > 0) {
                val v1 = Sug.drawableToBitmap(p8, p9)
                if (v1 != null) {
                    v0_0 = Bitmap.createBitmap(p9, p9, Bitmap.Config.ARGB_8888)
                    if (v0_0 != null) {
                        val v2_1 = Canvas(v0_0)
                        val v3_1 = Paint(1)
                        v3_1.shader = BitmapShader(v1, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                        v2_1.drawCircle(p9 * 0.5f, p9 * 0.5f, p9 * 0.5f, v3_1)
                    }
                }
            }
        } catch (__e_v7: Throwable) {
            return null
        }
        return v0_0
    }

    private fun shot(p10: Context, p11: String): Boolean {
        var v3_0: Class<*>? = null
        try {
            v3_0 = Rt.cls(loader(p10), "com.oplus.screenshot.OplusLongshotUtils")
        } catch (__e_v1: Throwable) {
            return false
        }
        if (v3_0 == null) v3_0 = Rt.cls(ui(), "com.oplus.screenshot.OplusLongshotUtils")
        if (v3_0 != null) {
            val v6_0 = v3_0
            val v3_2 = arrayOf<Class<*>>(Context::class.java)
            val v3_3 = Rt.method(v6_0, "getScreenshotManager", v3_2)
            if (v3_3 != null) {
                val v4_3 = arrayOf<Any?>(p10)
                try {
                    val v3_4 = Rt.invoke(v3_3, null, v4_3)
                    if (v3_4 != null) {
                        val v4_4 = v3_4.javaClass
                        val v5_4 = arrayOf<Class<*>>(Bundle::class.java)
                        val v4_5 = Rt.method(v4_4, "takeScreenshot", v5_4)
                        if (v4_5 != null) {
                            val v5_6 = Bundle()
                            v5_6.putString("screenshot_relation_id", java.util.UUID.randomUUID().toString())
                            v5_6.putLong("screenshot_start_time", SystemClock.uptimeMillis())
                            v5_6.putString("screenshot_source", p11)
                            v5_6.putBoolean("statusbar_visible", false)
                            v5_6.putBoolean("navigationbar_visible", false)
                            v5_6.putBoolean("global_action_visible", false)
                            v5_6.putBoolean("screenshot_orientation", false)
                            val v6_8 = arrayOf<Any?>(v5_6)
                            try {
                                Rt.invoke(v4_5, v3_4, v6_8)
                            } catch (__e_io: Throwable) {
                            }
                            return true
                        }
                    }
                } catch (__e_io: Throwable) {
                }
            }
        }
        return dir(p10, p11, true)
    }

    private fun snd(p5: Context): Boolean {
        val v0_1: String
        val v1_2: Intent
        try {
            v0_1 = pick(p5, "com.coloros.soundrecorder", "com.oneplus.soundrecorder")
            v1_2 = Intent("com.oplus.soundrecorder.open_quick_recording")
            v1_2.setPackage(v0_1)
        } catch (__e_v0: Throwable) {
            return false
        }
        if (p5.packageManager.resolveActivity(v1_2, 0) == null) {
            v1_2.component = ComponentName(v0_1, "com.coloros.soundrecorder.TransparentActivity")
        }
        return act(p5, v1_2)
    }

    /** 翻译应用包名，顺序沿用系统侧边栏 */
    private fun transPkg(p3: Context): String? {
        val v0 = arrayOf("com.oplus.translate", "com.coloros.translate", "com.coloros.ocrscanner")
        for (i in v0.indices) {
            if (have(p3, v0[i])) return v0[i]
        }
        return null
    }

    /** 全局翻译 */
    private fun trans(p3: Context): Boolean {
        val v0 = transPkg(p3)
        if (v0 == null) {
            SLog.i("Tools: 没有可用的翻译应用")
            return false
        }
        val fc = p3
        val fp = v0
        val h = Handler(Looper.getMainLooper())
        h.postDelayed({
            SLog.i("Tools: 直接发翻译 service (1) pkg=" + fp)
            fireService(fc, fp, true)
        }, 250L)
        h.postDelayed({
            SLog.i("Tools: 再发翻译 service (2) pkg=" + fp)
            fireService(fc, fp, true)
        }, 1100L)
        return true
    }

    /** 发「全局翻译」的意图给翻译应用 */
    private fun fireService(p3: Context, p4: String, fg: Boolean) {
        try {
            val v0 = Intent("oplus.intent.action.GLOBAL_TRANSLATION")
            v0.setPackage(p4)
            v0.putExtra("extra_from_package", "com.coloros.smartsidebar")
            if (fg) p3.startForegroundService(v0) else p3.startService(v0)
            SLog.i("Tools: 已发翻译 service fgs=" + fg + " pkg=" + p4)
        } catch (t: Throwable) {
            SLog.e("Tools: 翻译 service 发送失败 fgs=" + fg, t)
        }
    }

    private fun svc(p3: Context, p4: String, p5: String): Boolean {
        val v0_1: Intent
        try {
            v0_1 = Intent(p5)
            v0_1.setPackage(p4)
            p3.startForegroundService(v0_1)
            return true
        } catch (__e_v0: Throwable) {
            return false
        }
    }

    @JvmStatic
    fun tags(): Array<String> = arrayOf(
        "tool#screen_shot", "tool#screen_shot_area", "tool#screen_record", "tool#screen_record_area",
        "tool#aggregate_payment", "tool#sound_record", "tool#voice_to_text", "tool#global_translation",
        "tool#translation", "tool#breeno_screen_identify", "tool#recognize_bg_music",
        "tool#quick_notes", "tool#transfer_dock",
        "tool#recent_files", "tool#clean_storage", "tool#wechat_scan", "tool#wechat_paycode",
        "tool#alipay_scan", "tool#alipay_paycode", "tool#music_mss_panel",
        "tool#omoji_effect", "tool#read_article",
        // 4.0-4300：只保留 手电筒 / 计时器 / 上一首 / 下一首
        "tool#flashlight", "tool#timer", "tool#media_prev", "tool#media_next",
        // 4.0-4726：支付宝乘车码
        "tool#alipay_ridecode",
        // 4.0-4745：Aicy 识屏
        "tool#aicy_screen_identify"
    )

    /** 「翻译」 */
    private fun tra(p5: Context): Boolean {
        val v0_1 = transPkg(p5)
        if (v0_1 == null) {
            SLog.i("Tools: 没有可用的翻译应用")
            return false
        }
        forceResizable(p5)
        if (fireActZoom(p5, v0_1)) {
            SLog.i("Tools: 翻译已用小窗打开(COMPASS) pkg=" + v0_1)
            return true
        }
        val cls = launchCls(p5, v0_1)
        if (cls != null) {
            val tag = v0_1 + "#" + cls
            SLog.i("Tools: 翻译按普通 app 启动 tag=" + tag)
            FlyH.launch(tag)
            return true
        }
        SLog.i("Tools: 翻译没有桌面入口，直接开 Activity")
        fireAct(p5, v0_1)
        return true
    }

    /** 上一次 fallback 写出的任务签名（包名序列）；任务没变就不再查标签、不再写三份。 */
    @Volatile
    private var recSig: String = ""

    /** 最近应用兜底：用系统最近任务凑一份 */
    @JvmStatic
    fun fallbackRecents(p3: Context) {
        try {
            val am = p3.getSystemService("activity") as ActivityManager? ?: return
            val tasks = am.getRecentTasks(40, ActivityManager.RECENT_IGNORE_UNAVAILABLE) ?: return
            // 第一遍只取包名做签名：没变化就整段跳过（原来每 30s 都要逐个查标签 + 写 prefs/文件/Settings）
            val seen = HashSet<String>()
            val pkgs = ArrayList<String>(12)
            var i = 0
            while (i < tasks.size && pkgs.size < 12) {
                val ti = tasks[i]
                if (ti == null || ti.baseIntent == null) { i++; continue }
                val cn = ti.baseIntent.component ?: run { i++; continue }
                val pkg = cn.packageName ?: run { i++; continue }
                if (pkg == "android" || pkg == "com.android.systemui" ||
                    pkg == BuildConfig.APPLICATION_ID || pkg.contains("launcher")
                ) { i++; continue }
                if (seen.add(pkg)) {
                    pkgs.add(pkg)
                }
                i++
            }
            if (pkgs.isEmpty()) {
                SLog.i("Tools: 系统最近任务也是空的")
                return
            }
            val sig = pkgs.joinToString("\u0001")
            if (sig == recSig) {
                return
            }
            val pm = p3.packageManager
            val sb = StringBuilder()
            for (pkg in pkgs) {
                var label: String? = null
                try {
                    label = java.lang.String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)))
                } catch (ignore: Throwable) {
                }
                if (label == null || label.isEmpty()) continue
                sb.append(label).append('\u0001').append(pkg).append('\n')
            }
            if (sb.isNotEmpty()) {
                val s = sb.toString()
                Cfg.saveStr("recents", s)
                try {
                    Cfg.writeStr("/data/system/oupao_cfg/recents", s)
                } catch (t2: Throwable) {
                    SLog.e("Tools: 写 /data/system/oupao_cfg/recents 失败(引索条/面板会拿到旧数据)", t2)
                }
                try {
                    Cfg.gset("recents", s)
                } catch (t3: Throwable) {
                    SLog.e("Tools: 写 Settings.Global recents 失败(App 进程会拿到旧数据)", t3)
                }
                recSig = sig
                SLog.i("Tools: 最近应用回退系统最近任务 n=" + pkgs.size)
            } else {
                SLog.i("Tools: 系统最近任务也是空的")
            }
        } catch (t: Throwable) {
            SLog.e("Tools: 系统最近任务回退失败", t)
        }
    }

    @JvmField var recAt: Long = 0
    /** 事件驱动的「有人要看最近应用」标记 */
    @JvmField var recWanted: Boolean = false

    /** 界面上马上要显示「最近应用」了 */
    @JvmStatic
    fun wantRecents() {
        recWanted = true
    }

    @JvmStatic
    fun refreshRecents(p3: Context) = refreshRecents(p3, false)

    @JvmStatic
    fun refreshRecents(p3: Context, force: Boolean) {
        if (Cfg.sleepingNow()) return
        try {
            val now = SystemClock.elapsedRealtime()
            val gap = if (recWanted) 0L else 30000L
            if (!force && recAt != 0L && now - recAt < gap) return
            recWanted = false
            recAt = now
            fallbackRecents(p3)
            SLog.i("Tools: 已刷新最近应用 force=" + force + " gap=" + gap)
        } catch (t: Throwable) {
            SLog.e("Tools: 刷新最近应用失败", t)
        }
    }

    /** 取某个包的桌面启动 Activity */
    private fun launchCls(p3: Context, p4: String): String? {
        try {
            val pm = p3.packageManager
            val it = Intent(Intent.ACTION_MAIN)
            it.addCategory(Intent.CATEGORY_LAUNCHER)
            it.setPackage(p4)
            val list = pm.queryIntentActivities(it, 0)
            if (list != null && list.size > 0) {
                val ri = list[0]
                if (ri?.activityInfo != null) return ri.activityInfo.name
            }
        } catch (ignore: Throwable) {
        }
        return null
    }

    /** 打开「强制可调整大小」 */
    private fun forceResizable(p3: Context) {
        try {
            Settings.Global.putInt(p3.contentResolver, "force_resizable_activities", 1)
            SLog.i("Tools: 已开 force_resizable_activities")
        } catch (t: Throwable) {
            SLog.e("Tools: 开 force_resizable_activities 失败", t)
        }
    }

    /** 以 ColorOS 小窗打开翻译 */
    private fun fireActZoom(p5: Context, p4: String): Boolean {
        try {
            forceResizable(p5)
            val v0 = Intent("coloros.intent.action.TRANSLATION.COMPASS")
            v0.setPackage(p4)
            v0.putExtra("extra_from_package", "com.coloros.smartsidebar")
            v0.addFlags(0x10000000)
            if (p5.packageManager.resolveActivity(v0, 0) == null) {
                SLog.i("Tools: 翻译 Activity 不存在 pkg=" + p4)
                return false
            }
            return FlyH.zoomOpen(v0, 0)
        } catch (t: Throwable) {
            SLog.e("Tools: 翻译小窗异常", t)
            return false
        }
    }

    private fun fireAct(p5: Context, p4: String) {
        try {
            val v0 = Intent("coloros.intent.action.TRANSLATION.COMPASS")
            v0.setPackage(p4)
            v0.putExtra("extra_from_package", "com.coloros.smartsidebar")
            v0.addFlags(335544320)
            p5.startActivity(v0)
        } catch (t: Throwable) {
            SLog.e("Tools: 翻译 Activity 失败", t)
        }
    }

    private fun ui(): ClassLoader? {
        try {
            return dalvik.system.PathClassLoader(
                "/system_ext/priv-app/SystemUI/SystemUI.apk", ClassLoader.getSystemClassLoader()
            )
        } catch (__e_v1: Throwable) {
            return null
        }
    }
}
