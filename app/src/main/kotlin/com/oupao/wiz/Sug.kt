package com.oupao.wiz

data class NotificationSnapshot(
    val pkg: String?,
    val txt: String?,
    val bmp: android.graphics.Bitmap?,
    val notifUid: Int,
    val bubbleUser: Int,
    val kPkg: String?,
    val kChat: String?,
    val kUin: String?,
    val kType: String?,
    val kNi: android.content.Intent?,
    val kPi: android.app.PendingIntent?
)

/**
 * Sug：通知气泡 / 横幅总控（旧建议气泡）。
 *
 * 进程/调用方：system_server（收听通知并绘制气泡/横幅；[show] 是所有显示的收敛点）。
 * 关键点：按消息类型分 show(mode) 分支；所有窗口登记在 winViews，dismiss 时逐个强删。
 */
class Sug {
    companion object {
        private data class NotificationClick(
            val ni: android.content.Intent?,
            val pi: android.app.PendingIntent?,
            val chatUser: String?,
            val qqUin: String?,
            val qqType: String?
        )

        @JvmField var activeSnapshot: NotificationSnapshot? = null
        @JvmField var pendingSnapshot: NotificationSnapshot? = null
        @JvmField var badgeIcons: java.util.HashMap<Any?, Any?>? = null
        /** 通知所属 uid 的快照（show2 时记录；绘制是延迟到主线程的，直接读 Sug.uid 会被别的通知覆盖） */
        @JvmField var kUid: Int = 0
        @JvmField var banner: android.view.View? = null
        /**
         * 4.0-fix：**所有气泡/横幅窗口都登记在这里**，dismiss 时逐个强删。
         */
        @JvmField val winViews: java.util.ArrayList<android.view.View> = java.util.ArrayList<android.view.View>()
        @JvmField var bbX1: Int = 0
        @JvmField var bbX2: Int = 0
        @JvmField var bbY1: Int = 0
        @JvmField var bbY2: Int = 0
        @JvmField var bmp: android.graphics.Bitmap? = null
        @JvmField var btGuard: Long = 0L
        @JvmField var bubUid: Int = 0
        @JvmField var cam: android.hardware.camera2.CameraManager? = null
        @JvmField var chatUser: String? = null
        @JvmField var ctx: android.content.Context? = null
        @JvmField var curChat: String? = null
        @JvmField var curPkg: String? = null
        @JvmField var dbg: Boolean = false
        @JvmField var dim: Boolean = false
        @JvmField var dimLocked: Boolean = false
        @JvmField var errd: Boolean = false
        @JvmField var gameFgPkg: String? = null
        @JvmField var gameOn: Boolean = false
        @JvmField var hintV: android.view.View? = null
        @JvmField var hit: Boolean = false
        @JvmField var hit2: Boolean = false
        @JvmField var imeVis: Int = 0
        @JvmField var kChat: String? = null
        @JvmField var kNi: android.content.Intent? = null
        @JvmField var kPi: android.app.PendingIntent? = null
        @JvmField var kPkg: String? = null
        @JvmField var kType: String? = null
        @JvmField var kUin: String? = null
        @JvmField var keepActive: Boolean = false
        @JvmField var keepPkg: String? = null
        @JvmField var keepSrc: Int = 0
        @JvmField var keepTick: Int = 0
        @JvmField var keepWL: android.os.PowerManager.WakeLock? = null
        @JvmField var kind: Int = 0
        @JvmField var lastAt: Long = 0L
        @JvmField var link: String? = null
        /** 同一条文本里识别到的全部链接；点气泡时多于一条就弹选择框。 */
        @JvmField var linkList: java.util.ArrayList<String>? = null
        /** 多应用链接气泡因为输入法弹着而挂起，收起输入法后补显示。 */
        @JvmField var pendingGroups: java.util.ArrayList<Bub.AppLinks>? = null
        /** 多链接气泡列刚展开时，dismiss 不能把它一起收掉。 */
        private var keepLinkStack = false
        @JvmField var linkGuardAt: Long = 0L
        @JvmField var linkGuardPkg: String? = null
        /** 最近一次发起打开的**具体 URL**：同 App 的不同链接不该被 8s 去重吃掉 */
        @JvmField var linkGuardUrl: String? = null
        @JvmField var lurl: String? = null
        @JvmField var main: android.os.Handler? = null
        @JvmField var ni: android.content.Intent? = null
        @JvmField var pendGame: Boolean = false
        @JvmField var pendKind: Int = 0
        @JvmField var pendOn: Boolean = false
        @JvmField var pendPkg: String? = null
        @JvmField var pg: Any? = null
        @JvmField var pi: android.app.PendingIntent? = null
        @JvmField var pkg: String? = null
        /** 3192：当前气泡属于哪个用户（0=主应用 / 999=分身），收气泡/屏蔽判定要按用户比，不能只看包名 */
        @JvmField var bubbleUser: Int = 0
        @JvmField var pm: java.lang.reflect.Method? = null
        @JvmField var pol: Int = 0
        @JvmField var prs: Boolean = false
        @JvmField var qqType: String? = null
        @JvmField var qqUin: String? = null
        @JvmField var shown: Boolean = false
        @JvmField var tickOn: Boolean = false
        @JvmField var ticon: android.graphics.Bitmap? = null
        @JvmField var timer: Runnable? = null
        // 3320：还没弹出的「手电筒 5 秒延时任务」
        @JvmField var torchPend: Runnable? = null
        @JvmField var torchId: String? = null
        @JvmField var torchOn: Boolean = false
        @JvmField var tried: Boolean = false
        @JvmField var txt: String? = null
        @JvmField var uid: Int = 0
        @JvmField var view: android.widget.TextView? = null
        @JvmField var wm: android.view.WindowManager? = null
        @JvmField var wordBubble: Boolean = false
        @JvmField var showKind: Int = 0
        @JvmField var testBypass: Boolean = false
        @JvmField var lastHomeObs: Long = 0L
        @JvmField var lastAppObs: Long = 0L
        @JvmField var showStamp: Long = 0L
        @JvmField var fgWatch: Runnable? = null

        @JvmStatic
        fun appIcon(p5: String): android.graphics.Bitmap? {
            var v4: android.graphics.Bitmap? = null
            var v0_0: java.util.HashMap<Any?, Any?>? = null
            try {
                v0_0 = badgeIcons
            } catch (__e_v1: Throwable) {
                return v4
            }
            if (v0_0 == null) {
                v0_0 = java.util.HashMap<Any?, Any?>()
                badgeIcons = v0_0
            }
            val v1_3 = v0_0.get(p5)
            if (!(v1_3 is android.graphics.Bitmap)) {
                var v1_0 = ctx
                if (v1_0 == null) {
                    v1_0 = Ctx.get()
                }
                if (v1_0 != null) {
                    val v2_0 = v1_0.getPackageManager()
                    if (v2_0 != null) {
                        try {
                            val v2_1 = v2_0.getApplicationIcon(p5)
                            if (v2_1 != null) {
                                val v2_2 = iconOf(v2_1, Ui.dp(v1_0, 96))
                                if (v2_2 != null) {
                                    v0_0.put(p5, v2_2)
                                    v4 = v2_2
                                    if (v0_0.size > 48) {
                                        v0_0.clear()
                                    }
                                }
                            }
                        } catch (__e_io: Throwable) {
                        }
                    }
                }
                return v4
            } else {
                return (v1_3 as android.graphics.Bitmap)
            }
        }

        @JvmStatic
        fun appKeepTick() {
            try {
                if ((keepSrc == 2) && (keepActive)) {
                    val v0_6 = (keepTick + 1)
                    keepTick = v0_6
                    if ((v0_6 % 10) == 0) {
                        fgLog("SugK tick")
                    }
                    var release = false
                    if (!Cfg.appKeep()) {
                        SLog.i("SugK 释放: 总开关已关")
                        release = true
                    } else {
                        val v2 = keepPkg
                        if (v2 == null) {
                            if (!fgApp()) {
                                SLog.i("SugK 释放: 已离开应用(桌面/系统界面)")
                                release = true
                            }
                        } else {
                            val v3 = fgPkg()
                            if (v3 == null) {
                                SLog.i("SugK tick: 前台包名取不到, 继续常亮")
                            } else if (v3 != v2) {
                                val v1_6 = StringBuilder()
                                v1_6.append("SugK 释放: 已切换到其他应用 fg=")
                                v1_6.append(v3)
                                v1_6.append(" keep=")
                                v1_6.append(v2)
                                SLog.i(v1_6.toString())
                                release = true
                            }
                        }
                    }
                    if (release) {
                        keepOff()
                    }
                }
            } catch (__e_v0: Throwable) {
                SLog.e("Sug: 常亮 tick 异常", __e_v0)
                return
            }
            return
        }

        @JvmStatic
        fun applyPos(p5: android.view.WindowManager.LayoutParams) {
            p5.gravity = 8388691
            p5.x = Ctx.dp(12)
            p5.y = Ctx.dp(96)
            var v0_2 = ""
            try {
                val c = ctx
                val bub2 = Bub.posForSug()
                if (bub2 != null) {
                    p5.gravity = 8388659
                    p5.flags = (p5.flags or 0x100)
                    p5.x = bub2[0]
                    p5.y = bub2[1]
                    SLog.i("Sug: 用合并气泡位置 x=" + bub2[0] + " y=" + bub2[1])
                    return
                }
                v0_2 = BubPos.raw(c)
                var xy = BubPos.parse(v0_2)
                if (xy != null) {
                    xy = BubPos.clamp(c, xy, Ctx.dp(46))
                    p5.gravity = 8388659
                    p5.x = xy!![0]
                    p5.y = xy!![1]
                    p5.flags = (p5.flags or 0x100)
                }
            } catch (__e_v0: Throwable) {
                return
            }
            try {
                SLog.i("Sug: bub_pos[" + BubPos.key(ctx)
                        + "] raw=" + v0_2 + " -> gravity=" + p5.gravity + " x=" + p5.x + " y=" + p5.y)
            } catch (ignore: Throwable) {
            }
            return
        }

        @JvmStatic
        fun appIconUser(pkg: String?, userId: Int): android.graphics.Bitmap? {
            try {
                var c = ctx
                if (c == null) {
                    c = Ctx.get()
                }
                if ((c == null) || (pkg == null)) {
                    return null
                }
                val la = c.getSystemService("launcherapps") as? android.content.pm.LauncherApps
                if (la == null) {
                    return null
                }
                val uh = android.os.UserHandle.getUserHandleForUid(userId * 100000)
                val acts = la.getActivityList(pkg, uh)
                if ((acts == null) || (acts.isEmpty())) {
                    return null
                }
                val dens = c.getResources().getDisplayMetrics().densityDpi
                val d = acts.get(0).getBadgedIcon(dens)
                if (d == null) {
                    return null
                }
                val bm = iconOf(d, Ui.dp(c, 96))
                SLog.i("appIconUser: pkg=" + pkg + " user=" + userId
                        + " bmp=" + (if (bm == null) -1 else bm.getWidth()))
                return bm
            } catch (t: Throwable) {
                SLog.e("appIconUser 异常", t)
                return null
            }
        }

        @JvmStatic
        fun badgeApp(p2: android.graphics.Bitmap?, p3: Int): android.graphics.Bitmap? {
            var v0: String? = null
            try {
                v0 = pkg
            } catch (__e_v0: Throwable) {
                return p2
            }
            var result = p2
            if (v0 != null) {
                val vUser = kUid
                var v1 = if (vUser != 0) appIconUser(v0, vUser) else appIcon(v0)
                if ((v1 == null) && (vUser != 0)) {
                    v1 = appIcon(v0)
                }
                if ((v1 == null) || (opaque(v1) < 4)) {
                    try {
                        val c0 = ctx
                        if (c0 != null) {
                            val d0 = c0.getPackageManager().getApplicationIcon(v0)
                            v1 = circleFitIcon(d0, Ui.dp(c0, 96))
                        }
                    } catch (tb: Throwable) {
                        SLog.e("badgeApp: 取图标异常", tb)
                    }
                    SLog.i("badgeApp: 兜底 pkg=" + v0 + " bmp=" + (v1 != null))
                }
                if (v1 != null) {
                    result = badgeInto(result, p3, v1)
                } else {
                    SLog.i("badgeApp: 角标图仍为空 pkg=" + v0)
                }
            }
            return result
        }

        /**
         * 通知气泡头像：微信/QQ 在右下角叠一个小应用图标；
         * 分身会话再在这个小图标里贴系统原生分身角标。
         */
        @JvmStatic
        fun notifAvatar(base: android.graphics.Bitmap?, pkg: String?, user: Int): android.graphics.Bitmap? {
            if (base == null || pkg == null) return base
            if (pkg != "com.tencent.mm" && pkg != "com.tencent.mobileqq") return base
            return runCatching {
                val size = base.width
                if (size <= 0) return base
                val out = base.copy(android.graphics.Bitmap.Config.ARGB_8888, true) ?: return base
                val canvas = android.graphics.Canvas(out)
                val badge = Math.max(8, size * 36 / 100)
                val c0 = ctx ?: Cfg.sysContext()
                // 与菜单一致：用 circleFitIcon / circle 裁成圆形，不加白边。
                val icon =
                    runCatching {
                        circleFitIcon(c0?.packageManager?.getApplicationIcon(pkg), badge)
                    }.getOrNull()
                        ?: appIcon(pkg)?.let { circle(it, badge) }
                        ?: (if (user > 0) appIconUser(pkg, user) else null)?.let { circle(it, badge) }
                        ?: return base
                // 小图标贴住头像右下沿：圆心沿 45° 放到与小圆外切的位置。
                val r = badge / 2f
                val off = (size / 2f - r) / 1.41421356f
                val cx = size / 2f + off
                val cy = size / 2f + off
                val bx = cx - r
                val by = cy - r
                val fp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG or
                    android.graphics.Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(icon, null,
                    android.graphics.RectF(bx, by, bx + badge, by + badge), fp)
                if (user > 0) {
                    val cb = Math.max(6, badge * 40 / 100)
                    val clone = nativeCloneBadge(user)?.let { drawableToBitmap(it, cb) }
                    if (clone != null) {
                        // 角标收在小图标内部右下角（不越出小圆）。
                        val ccx = cx + badge * 0.20f
                        val ccy = cy + badge * 0.20f
                        canvas.drawBitmap(clone, null,
                            android.graphics.RectF(ccx - cb / 2f, ccy - cb / 2f,
                                ccx + cb / 2f, ccy + cb / 2f), fp)
                    }
                }
                out
            }.getOrDefault(base)
        }

        @JvmStatic
        fun nativeCloneBadge(user: Int): android.graphics.drawable.Drawable? {
            try {
                if (user <= 0) {
                    return null
                }
                val uid = if (user >= 100000) (user / 100000) else user
                val ctx = Cfg.sysContext()
                if (ctx == null) {
                    return null
                }
                val pm = ctx.getPackageManager()
                val uh = FrameworkExt.userHandleOf(uid)
                if ((pm == null) || (uh == null)) {
                    return null
                }
                try {
                    val m = pm.javaClass.getMethod("getUserBadgeForDensity",
                            android.os.UserHandle::class.java, Integer.TYPE)
                    val d = m.invoke(pm, uh, java.lang.Integer.valueOf(0))
                    if (d is android.graphics.drawable.Drawable) {
                        SLog.r("clone", "clone: 系统角标 getUserBadgeForDensity u=" + uid, 5000L)
                        return d as android.graphics.drawable.Drawable
                    }
                } catch (t1: Throwable) {
                    SLog.v("clone: getUserBadgeForDensity 不可用 " + t1)
                }
                try {
                    val mc = Class.forName("com.oplus.multiapp.OplusMultiAppManager")
                    val inst = Rt.invoke(Rt.methodByName(mc, "getInstance", 0), null, null)
                    val mm = Rt.methodByName(mc, "getMultiAppBadgeResourceId", 2)
                    val idObj = Rt.invoke(mm, inst, arrayOf<Any?>(java.lang.Integer.valueOf(uid), java.lang.Integer.valueOf(2)))
                    val id = if (idObj is Number) (idObj as Number).toInt() else -1
                    if (id > 0) {
                        val d = ctx.getResources().getDrawable(id, ctx.getTheme())
                        if (d != null) {
                            SLog.r("clone", "clone: 系统角标 资源id=0x"
                                    + Integer.toHexString(id) + " u=" + uid, 5000L)
                            return d
                        }
                    }
                } catch (t2: Throwable) {
                    SLog.v("clone: OplusMultiAppManager 不可用 " + t2)
                }
                val idx = 999 - uid
                if ((idx >= 0) && (idx <= 4)) {
                    try {
                        val d = ctx.getResources().getDrawable(0x0c080120 + idx, ctx.getTheme())
                        if (d != null) {
                            SLog.r("clone", "clone: 系统角标 硬编码 idx=" + idx
                                    + " u=" + uid, 5000L)
                            return d
                        }
                    } catch (t3: Throwable) {
                        SLog.v("clone: 硬编码角标不可用 " + t3)
                    }
                }
            } catch (t: Throwable) {
                SLog.v("clone: 取系统角标异常 " + t)
            }
            return null
        }

        @JvmStatic
        fun badgeWithNative(base: android.graphics.Bitmap?, size: Int, user: Int, left: Boolean): android.graphics.Bitmap? {
            try {
                if ((base == null) || (size <= 0)) {
                    return null
                }
                val d = nativeCloneBadge(user)
                if (d == null) {
                    return null
                }
                var bs = ((size * 42) / 100)
                if (bs < 8) {
                    bs = 8
                }
                val bmp = drawableToBitmap(d, bs)
                if (bmp == null) {
                    return null
                }
                val out = base.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
                val c = android.graphics.Canvas(out)
                val m = ((size * 2) / 100)
                val dx = if (left) m.toFloat() else (size - bs - m).toFloat()
                c.drawBitmap(bmp, dx, (size - bs - m).toFloat(), null)
                SLog.i("clone: 系统原生角标贴好了 u=" + user + " bs=" + bs
                        + " left=" + left + " size=" + size)
                if ("1" == Cfg.getProp("persist.oupao.badge_dbg", "0")) {
                    try {
                        val uu = if (user >= 100000) (user / 100000) else user
                        val fo = java.io.FileOutputStream(
                                "/data/system/oupao_badge_dbg_" + uu + ".png")
                        out.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fo)
                        fo.close()
                    } catch (ignore: Throwable) {
                    }
                }
                return out
            } catch (t: Throwable) {
                SLog.e("clone: 贴系统角标失败", t)
                return null
            }
        }

        @JvmStatic
        fun cloneBitmap(icon: android.graphics.drawable.Drawable?, size: Int, user: Int, circle: Boolean, left: Boolean, dark: Boolean = false): android.graphics.Bitmap? {
            try {
                if ((icon == null) || (size <= 0)) {
                    return null
                }
                // 4246：暗色下分身图标也要跟其它图标一样（暗底 + 前景层），
                // 否则位图分支会绕过 FlyFan 的 darkIcon，永远是亮色底。
                val src = if (dark) com.oupao.wiz.Dark.icon(icon) else icon
                val base = if (circle) circleFitIcon(src, size) else drawableToBitmap(src, size)
                if (base == null) {
                    return null
                }
                val withNative = badgeWithNative(base, size, user, left)
                if (withNative != null) {
                    return withNative
                }
                var n = cloneIndexOf(null, user)
                if (n <= 0) {
                    n = 1
                }
                val num = numBadge(base, size, n, left)
                SLog.i("clone: 系统角标取不到 → 自绘数字 #" + n + " u=" + user)
                return num ?: base
            } catch (t: Throwable) {
                SLog.e("clone: cloneBitmap 异常", t)
                return null
            }
        }

        @JvmStatic
        fun cloneIndexOf(pkg: String?, uid: Int): Int {
            try {
                if (uid <= 0) {
                    return 0
                }
                val user = if (uid >= 100000) (uid / 100000) else uid
                val idx = 999 - user
                if ((idx >= 0) && (idx <= 4)) {
                    return idx + 1
                }
                return 0
            } catch (t: Throwable) {
                return 0
            }
        }

        @JvmStatic
        fun cloneIconCircle(pkg: String, user: Int, size: Int, left: Boolean, dark: Boolean = false): android.graphics.Bitmap? {
            try {
                val ctx = Cfg.sysContext()
                if (ctx == null) return null
                var art: android.graphics.drawable.Drawable? = null
                val la = ctx.getSystemService("launcherapps") as? android.content.pm.LauncherApps
                val uh = FrameworkExt.userHandleOf(user)
                if (la != null && uh != null) {
                    val acts = la.getActivityList(pkg, uh)
                    if (acts != null && !acts.isEmpty())
                        art = (acts.get(0) as android.content.pm.LauncherActivityInfo)
                                .getIcon(ctx.getResources().getDisplayMetrics().densityDpi)
                }
                if (art == null) art = ctx.getPackageManager().getApplicationIcon(pkg)
                return cloneBitmap(art, size, user, true, left, dark)
            } catch (t: Throwable) {
                SLog.e("clone: cloneIconCircle 异常", t)
                return null
            }
        }

        @JvmStatic
        fun numBadge(src: android.graphics.Bitmap?, size: Int, n: Int, left: Boolean): android.graphics.Bitmap? {
            if ((src == null) || (size <= 0) || (n <= 0)) {
                return src
            }
            try {
                val out = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(out)
                c.drawBitmap(src, 0.0f, 0.0f, null)
                var w = ((size * 46) / 100)
                if (w < 8) {
                    w = 8
                }
                val bg = android.graphics.Bitmap.createBitmap(w, w, android.graphics.Bitmap.Config.ARGB_8888)
                val cb = android.graphics.Canvas(bg)
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                p.setColor(-1722953)
                cb.drawCircle((w.toFloat() / 2.0f), (w.toFloat() / 2.0f), (w.toFloat() / 2.0f), p)
                val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                tp.setColor(-1)
                tp.setTextSize(w.toFloat() * 0.60f)
                tp.setTextAlign(android.graphics.Paint.Align.CENTER)
                tp.setFakeBoldText(true)
                val fm = tp.getFontMetrics()
                val ty = ((w.toFloat() / 2.0f) - ((fm.ascent + fm.descent) / 2.0f))
                cb.drawText(java.lang.String.valueOf(n), (w.toFloat() / 2.0f), ty, tp)
                val m = ((size * 2) / 100)
                val bx = if (left) m.toFloat() else (size - w - m).toFloat()
                c.drawBitmap(bg, bx, (size - w - m).toFloat(), null)
                return out
            } catch (t: Throwable) {
                return src
            }
        }

        @JvmStatic
        fun badgeInto(p10: android.graphics.Bitmap?, p11: Int, p12: android.graphics.Bitmap?): android.graphics.Bitmap? {
            try {
                if ((p10 != null) && (p12 != null)) {
                    val v0_1 = ((p11 * 48) / 100)
                    val v1_1 = ((p11 * 2) / 100)
                    val v2_2 = (((p11 * 6) / 100) + 1)
                    val v3_0 = (v0_1 - (v2_2 * 2))
                    if (v3_0 >= 1) {
                        val v4_2 = android.graphics.Bitmap.createBitmap(v0_1, v0_1, android.graphics.Bitmap.Config.ARGB_8888)
                        val v5_1 = android.graphics.Canvas(v4_2)
                        android.graphics.Paint(3)
                        val v6_1 = circle(p12, v3_0)
                        if (v6_1 != null) {
                            v5_1.drawBitmap(v6_1, v2_2.toFloat(), v2_2.toFloat(), null)
                        }
                        android.graphics.Canvas(p10).drawBitmap(v4_2, ((p11 - v0_1) - v1_1).toFloat(), ((p11 - v0_1) - v1_1).toFloat(), null)
                    }
                }
            } catch (__e_v0: Throwable) {
                return p10
            }
            return p10
        }

        @JvmStatic
        fun boot() {
            try {
                Thread(`Sug$Boot`()).start()
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun browserPkg(p6: android.content.pm.PackageManager): String? {
            var v1_1: android.content.pm.ResolveInfo? = null
            try {
                val v1_6 = android.content.Intent("android.intent.action.VIEW")
                v1_6.setData(android.net.Uri.parse("https://example.com/"))
                v1_1 = p6.resolveActivity(v1_6, 65536)
            } catch (__e_v0: Throwable) {
                return null
            }
            if (v1_1 != null) {
                val v2_0 = v1_1.activityInfo
                if (v2_0 != null) {
                    val v2_1 = v2_0.packageName
                    if ((v2_1 != null) && (p6.getLaunchIntentForPackage(v2_1) != null)) {
                        return v2_1
                    }
                }
            }
            val v0_0 = arrayOf("mark.via", "com.heytap.browser", "com.android.chrome",
                    "com.android.browser", "org.mozilla.firefox", "com.quark.browser",
                    "com.UCMobile", "com.tencent.mtt")
            var v1_12 = 0
            while (v1_12 < 8) {
                val v2_13 = v0_0[v1_12]
                if (p6.getLaunchIntentForPackage(v2_13) == null) {
                    v1_12++
                } else {
                    return v2_13
                }
            }
            return null
        }

        @JvmStatic
        fun bubY(): Int {
            val c = ctx
            try {
                val xy = BubPos.parse(BubPos.raw(c))
                if (xy != null) {
                    return xy[1]
                }
            } catch (__e_v0: Throwable) {
            }
            if (c == null) {
                return 96
            }
            return Ui.dp(c, 96)
        }

        @JvmStatic
        private fun bubbleFor(p4: android.content.Context, p5: String, p6: String) {
            try {
                if (main != null) {
                    val v0_6 = p4.getPackageManager()
                    val v1_2 = Ui.dp(p4, 96)
                    val v2 = v0_6.getApplicationIcon(p5)
                    var v3_1: android.graphics.Bitmap? = null
                    if (v2 != null) {
                        v3_1 = iconRound(iconOf(v2, v1_2), v1_2)
                    }
                    if (v3_1 != null) {
                        wordBubble = true
                        link = scheme(p5)
                        linkGuardPkg = p5
                        linkGuardUrl = link
                        linkGuardAt = System.currentTimeMillis()
                        SLog.i("Clip: 口令气泡已请求")
                        showLink(p5, p6, v3_1)
                        return
                    }
                }
            } catch (__e_v0_7: Throwable) {
                SLog.e("Clip: bubbleFor 异常", __e_v0_7)
                return
            }
            SLog.i("Clip: 口令气泡未显示(main/图标不可用), 不兜底")
            return
        }

        @JvmStatic
        fun cancelTimer() {
            var v0_0: Runnable? = null
            try {
                v0_0 = timer
            } catch (__e_v0: Throwable) {
                timer = null
                return
            }
            if (v0_0 != null) {
                val v1 = main
                if (v1 != null) {
                    v1.removeCallbacks(v0_0)
                }
                timer = null
                SLog.k("Sug: timer cancelled")
            }
            return
        }

        @JvmStatic
        fun capLog() {
            var v0_1: java.io.File? = null
            try {
                v0_1 = java.io.File("/data/system/oupao.log")
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_1.length() >= 2097152) {
                try {
                    java.io.FileOutputStream(v0_1, false).close()
                    SLog.i("SLog: 日志超过 2MB，已清空")
                } catch (__e_io: Throwable) {
                }
            }
            return
        }

        @JvmStatic
        fun chatIntent(p3: String?): android.content.Intent {
            val v0_1 = android.content.Intent()
            v0_1.setClassName("com.tencent.mm", "com.tencent.mm.ui.chatting.variants.ChattingMainUI")
            v0_1.putExtra("Chat_User", p3)
            v0_1.putExtra("Main_UI_From_Deeplink", true)
            v0_1.addFlags(872415232)
            return v0_1
        }

        @JvmStatic
        fun circle(p9: android.graphics.Bitmap?, p10: Int): android.graphics.Bitmap? {
            var v1: android.graphics.Bitmap? = null
            var v0 = 0
            var v2_1 = 0
            try {
                v0 = p9!!.getWidth()
                v2_1 = p9.getHeight()
            } catch (__e_v3: Throwable) {
                return v1
            }
            if ((v0 > 0) && (v2_1 > 0)) {
                v1 = android.graphics.Bitmap.createBitmap(p10, p10, android.graphics.Bitmap.Config.ARGB_8888)
                val v3_1 = android.graphics.Canvas(v1)
                val v4_1 = android.graphics.Paint(1)
                val v5_2 = android.graphics.BitmapShader(p9, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                val v6_2 = android.graphics.Matrix()
                v6_2.setScale((p10.toFloat() / v0.toFloat()), (p10.toFloat() / v2_1.toFloat()))
                v5_2.setLocalMatrix(v6_2)
                v4_1.setShader(v5_2)
                v3_1.drawCircle((p10.toFloat() / 2.0f), (p10.toFloat() / 2.0f), (p10.toFloat() / 2.0f), v4_1)
            }
            return v1
        }

        @JvmStatic
        fun clean(p5: String?): String? {
            var v4: String? = null
            try {
                if (p5 != null) {
                    var v0_1 = p5.trim()
                    if ((v0_1.length >= 1) && (v0_1[0] == 91.toChar())) {
                        val v1_2 = v0_1.indexOf(93.toChar())
                        if ((v1_2 >= 1) && (20 >= v1_2)) {
                            v0_1 = v0_1.substring((v1_2 + 1)).trim()
                        }
                    }
                    var v3_0 = cut2(v0_1, v0_1.indexOf(": "), 2)
                    if (v3_0 == null) {
                        val v3_1 = cut2(v0_1, v0_1.indexOf("："), 1)
                        if (v3_1 != null) {
                            v0_1 = v3_1
                        }
                    } else {
                        v0_1 = v3_0
                    }
                    if (v0_1.length >= 1) {
                        v4 = v0_1
                    }
                }
            } catch (__e_v0: Throwable) {
                return p5
            }
            if (v4 == null) {
                return p5
            } else {
                return v4
            }
        }

        @JvmStatic
        fun cleanWithTitle(p5: String?, title: String?): String? {
            try {
                if (p5 == null) return null
                var t = p5.trim()
                if (t.length >= 1 && t[0] == 91.toChar()) {
                    val e = t.indexOf(93.toChar())
                    if ((e >= 1) && (e <= 20)) t = t.substring(e + 1).trim()
                }
                var ci = t.indexOf(": ")
                var cut = 2
                if (ci < 0) {
                    ci = t.indexOf("：")
                    cut = 1
                }
                if ((ci >= 1) && (ci <= 12)) {
                    val cand = t.substring(0, ci).trim()
                    val nameLike = (cand.length >= 1) && (cand.length <= 12)
                            && (!cand.matches("[0-9]+".toRegex())) && (!cand.contains("/")) && (!cand.contains(" "))
                    val keep = nameLike && (title != null) && (title.length > 0)
                            && (!title.contains(cand))
                    if (keep) {
                        SLog.i("Sug: 保留发信人 " + cand + " title=" + title)
                        return t
                    }
                    val rest = t.substring(Math.min(t.length, ci + cut)).trim()
                    if (rest.length >= 1) t = rest
                }
                return if (t.length >= 1) t else p5
            } catch (__e: Throwable) {
                return p5
            }
        }

        @JvmStatic
        fun cut2(p4: String?, p5: Int, p6: Int): String? {
            var v3_0: String? = null
            try {
                if ((p4 != null) && ((p5 >= 1) && (13 >= p5))) {
                    val v0_4 = (p5 + p6)
                    if (p4.length >= v0_4) {
                        val v0_1 = p4.substring(v0_4).trim()
                        if (v0_1.length >= 1) {
                            v3_0 = v0_1
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return null
            }
            return v3_0
        }

        @JvmStatic
        fun delayInit() {
            try {
                capLog()
                Thread(`Sug$T`()).start()
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun bubView(): android.widget.TextView? = view

        @JvmStatic
        fun bubWm(): android.view.WindowManager? = wm

        @JvmStatic
        fun bubShown(b: Boolean) {
            shown = b
        }

        @JvmStatic
        fun dismiss() {
            try {
                val k = kind
                if ((k == 2) || (k == 0)) {
                    Bub.hide()
                }
            } catch (ignore: Throwable) {
            }
            if (SLog.dbgOn()) {
                SLog.v("Sug: dismiss 调用栈", Throwable("dismiss"))
            }
            try {
                removeAllWinViews()
            } catch (ignore: Throwable) {
            }
            // 建议气泡可能已经托管给 Bub；通知气泡不受影响。
            Bub.hideSuggestions(keepLinkStack)
            keepLinkStack = false
            cancelTimer()
            view = null
            shown = false
            kind = 0
            linkList = null
            pendingGroups = null
            return
        }

        @JvmStatic
        private fun drawTorchIcon(p9: Int): android.graphics.Bitmap? {
            val cached = ticon
            if (cached != null) {
                return cached
            }
            var s = p9
            if (s < 24) {
                s = 24
            }
            val bmp = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            val cx = s * 0.5f
            val cy = s * 0.5f

            val bg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            bg.setShader(android.graphics.LinearGradient(
                    0f, 0f, 0f, s.toFloat(),
                    0xFFFFCA28.toInt(), 0xFFFB8C00.toInt(), android.graphics.Shader.TileMode.CLAMP))
            c.drawCircle(cx, cy, s * 0.5f, bg)

            val headW = s * 0.34f
            val bodyW = s * 0.20f
            val top = cy - s * 0.25f
            val neck = top + s * 0.10f
            val bottom = cy + s * 0.25f

            val white = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            white.setColor(-0x1)

            val head = android.graphics.Path()
            head.moveTo(cx - headW * 0.5f, top)
            head.lineTo(cx + headW * 0.5f, top)
            head.lineTo(cx + bodyW * 0.5f, neck)
            head.lineTo(cx - bodyW * 0.5f, neck)
            head.close()
            c.drawPath(head, white)

            val body = android.graphics.RectF(
                    cx - bodyW * 0.5f, neck, cx + bodyW * 0.5f, bottom)
            c.drawRoundRect(body, bodyW * 0.22f, bodyW * 0.22f, white)

            val lens = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            lens.setColor(0xFFFFB300.toInt())
            c.drawRect(cx - headW * 0.32f, top + s * 0.030f,
                    cx + headW * 0.32f, top + s * 0.065f, lens)

            val grip = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            grip.setColor(0xFFFFB300.toInt())
            grip.setStrokeWidth(Math.max(1f, s * 0.022f))
            c.drawLine(cx - bodyW * 0.30f, neck + s * 0.09f,
                    cx + bodyW * 0.30f, neck + s * 0.09f, grip)
            c.drawLine(cx - bodyW * 0.30f, neck + s * 0.14f,
                    cx + bodyW * 0.30f, neck + s * 0.14f, grip)

            ticon = bmp
            return bmp
        }

        @JvmStatic
        fun circleFitIcon(d: android.graphics.drawable.Drawable?, size: Int): android.graphics.Bitmap? {
            try {
                if ((d == null) || (size <= 0)) {
                    return null
                }
                val raw = android.graphics.Bitmap.createBitmap(size, size,
                        android.graphics.Bitmap.Config.ARGB_8888)
                val c0 = android.graphics.Canvas(raw)
                d.setBounds(0, 0, size, size)
                d.draw(c0)

                var x1 = size
                var y1 = size
                var x2 = -1
                var y2 = -1
                val px = IntArray(size * size)
                raw.getPixels(px, 0, size, 0, 0, size, size)
                val step = if (size > 128) 2 else 1
                var y = 0
                while (y < size) {
                    val row = y * size
                    var x = 0
                    while (x < size) {
                        if ((px[row + x] ushr 24) > 32) {
                            if (x < x1) {
                                x1 = x
                            }
                            if (x > x2) {
                                x2 = x
                            }
                            if (y < y1) {
                                y1 = y
                            }
                            if (y > y2) {
                                y2 = y
                            }
                        }
                        x += step
                    }
                    y += step
                }
                if ((x2 < 0) || (y2 < 0)) {
                    SLog.v("circleFitIcon: 全透明 size=" + size)
                    return null
                }
                val bw = x2 - x1 + 1
                val bh = y2 - y1 + 1
                val scale = ((size.toFloat() * 1.08f) / Math.max(bw, bh).toFloat())
                val dx = ((size.toFloat() / 2.0f) - (((x1 + x2).toFloat() / 2.0f) * scale))
                val dy = ((size.toFloat() / 2.0f) - (((y1 + y2).toFloat() / 2.0f) * scale))

                val out = android.graphics.Bitmap.createBitmap(size, size,
                        android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(out)
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                val sh = android.graphics.BitmapShader(raw,
                        android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                val m = android.graphics.Matrix()
                m.setScale(scale, scale)
                m.postTranslate(dx, dy)
                sh.setLocalMatrix(m)
                p.setShader(sh)
                val r = (size.toFloat() / 2.0f)
                c.drawCircle(r, r, r, p)
                if (opaque(out) < 4) {
                    return null
                }
                SLog.v("circleFitIcon: ok size=" + size + " bb=" + bw + "x" + bh
                        + " scale=" + scale)
                return out
            } catch (t: Throwable) {
                SLog.e("circleFitIcon 异常", t)
                return null
            }
        }

        @JvmStatic
        fun drawableToBitmap(p4: android.graphics.drawable.Drawable?, p5: Int): android.graphics.Bitmap? {
            try {
                val v0_1 = android.graphics.Bitmap.createBitmap(p5, p5, android.graphics.Bitmap.Config.ARGB_8888)
                val v1_1 = android.graphics.Canvas(v0_1)
                p4!!.setBounds(0, 0, p5, p5)
                p4.draw(v1_1)
                return v0_1
            } catch (t: Throwable) {
                return null
            }
        }

        private fun dumpNotif(p6: android.app.Notification?): NotificationClick {
            var contentPi: android.app.PendingIntent? = null
            try {
                contentPi = p6?.contentIntent
            } catch (ignore: Throwable) {
                return NotificationClick(null, null, null, null, null)
            }
            if (contentPi == null) {
                return NotificationClick(null, null, null, null, null)
            }

            val token = android.os.Binder.clearCallingIdentity()
            val intent = try {
                FrameworkExt.pendingIntentGetIntent(contentPi)
            } finally {
                android.os.Binder.restoreCallingIdentity(token)
            }?.let { android.content.Intent(it) }
            val extras = intent?.extras
            return NotificationClick(
                intent,
                contentPi,
                intent?.getStringExtra("Chat_User"),
                extras?.get("key_peerUin")?.toString(),
                extras?.get("key_chat_type")?.toString()
            )
        }

        @JvmStatic
        fun extUrl(p5: String): String? {
            var v0_3 = 0
            try {
                v0_3 = p5.indexOf("http")
            } catch (__e_v4: Throwable) {
                return null
            }
            if (v0_3 >= 0) {
                val v1 = p5.length
                var v2 = v0_3
                while ((v2 < v1) && (!java.lang.Character.isWhitespace(p5[v2]))) {
                    v2++
                }
                return p5.substring(v0_3, v2)
            } else {
                return null
            }
        }

        /** 一条长文里的全部 http(s) 链接（去重、去掉尾部标点；上限 20 条）。 */
        @JvmStatic
        fun extUrls(p5: String?): java.util.ArrayList<String> {
            val out = java.util.ArrayList<String>()
            if (p5 == null) return out
            // 只认 URL 安全字符：中文、空白、引号和各种标点都会在这里截断。
            // 分享文案常见 "...https://a.cn/xx复制打开" / "链接：https://b.cn/y。" 紧贴中文，
            // 以前按空格/标点切会把中文算进 URL（或被吞掉），多链接就识别不全。
            val safe = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._~:/?#[]@!$&'()*+,;=%"
            var i = 0
            while (i < p5.length && out.size < 20) {
                val s = p5.indexOf("http", i, ignoreCase = true)
                if (s < 0) break
                var e = s
                while (e < p5.length && safe.indexOf(p5[e]) >= 0) e++
                while (e > s && (p5[e - 1] == '.' || p5[e - 1] == ',' || p5[e - 1] == ';' ||
                        p5[e - 1] == ':' || p5[e - 1] == '!' || p5[e - 1] == '?')
                ) e--
                val u = p5.substring(s, e)
                val low = u.lowercase(java.util.Locale.ROOT)
                if ((low.startsWith("http://") || low.startsWith("https://")) && !out.contains(u)) {
                    out.add(u)
                }
                i = if (e > s) e else s + 4
            }
            return out
        }

        @JvmStatic
        fun fgApp(): Boolean {
            var v0_2: String? = null
            try {
                v0_2 = fgPkg()
            } catch (__e_v1: Throwable) {
                return false
            }
            if ((v0_2 == null) || ((v0_2 == BuildConfig.APPLICATION_ID) || ((v0_2 == "com.android.systemui") || (fgHome())))) {
                return false
            } else {
                return true
            }
        }

        @JvmStatic
        fun fgFull(): Boolean {
            var v0_0 = 0
            var v1_1: Any? = null
            try {
                v1_1 = Rt.invoke(Rt.methodByName(Class.forName("android.app.ActivityTaskManager"), "getService", 0), null, null)
            } catch (__e_v1: Throwable) {
                return false
            }
            if (v1_1 != null) {
                val v1_2 = Rt.callNoArgQ(v1_1, "getFocusedRootTaskInfo")
                if (v1_2 != null) {
                    val v1_3 = Rt.get(v1_2, "configuration")
                    if (v1_3 != null) {
                        val v1_4 = Rt.get(v1_3, "windowConfiguration")
                        if (v1_4 != null) {
                            val v1_5 = Rt.callNoArg(v1_4, "getWindowingMode")
                            if ((v1_5 is Int) && ((v1_5 as Int) == 1)) {
                                v0_0 = 1
                            }
                        }
                    }
                }
            }
            return v0_0 != 0
        }

        @JvmStatic
        fun fgHome(): Boolean {
            var v0_0 = 0
            var v1_0: String? = null
            try {
                v1_0 = fgPkg()
            } catch (__e_v1: Throwable) {
                return false
            }
            if (v1_0 != null) {
                val v2_5 = Cfg.sysContext()
                if (v2_5 != null) {
                    val v3_2 = android.content.Intent("android.intent.action.MAIN")
                    v3_2.addCategory("android.intent.category.HOME")
                    val v2_1 = v2_5.getPackageManager().resolveActivity(v3_2, 65536)
                    if (v2_1 != null) {
                        val v2_2 = v2_1.activityInfo
                        if (v2_2 != null) {
                            val v2_3 = v2_2.packageName
                            if ((v2_3 != null) && (v1_0 == v2_3)) {
                                v0_0 = 1
                                return v0_0 != 0
                            }
                        }
                    }
                }
                if (v1_0.contains("launcher")) {
                    v0_0 = 1
                }
            }
            return v0_0 != 0
        }

        @JvmStatic
        fun recentsOpen(): Boolean {
            try {
                val v0 = Cfg.sysContext()
                val v1 = Cfg.ggetC(v0, "oupao_recents_visible")
                return "1" == v1
            } catch (__e: Throwable) {
                return false
            }
        }

        @JvmStatic
        fun fgPkgWin(): String? {
            try {
                val v0 = Rt.get(Hooks.wms(), "mFocusedWindow")
                if (v0 == null) {
                    return null
                }
                val v1 = Rt.get(v0, "mAttrs")
                val v2 = Rt.get(v1, "packageName")
                if ((v2 is String) && (v2.length > 0)) {
                    return v2 as String
                }
            } catch (__e: Throwable) {
            }
            return null
        }

        @JvmStatic
        fun fgWinTitle(): String? {
            try {
                val w = focusedWin()
                if (w == null) {
                    return null
                }
                val attrs = Rt.get(w, "mAttrs")
                if (attrs == null) {
                    return null
                }
                var t = Rt.get(attrs, "title")
                if (!(t is CharSequence)) {
                    t = Rt.callNoArgQ(attrs, "getTitle")
                }
                if (t is CharSequence) {
                    return t.toString()
                }
            } catch (__e: Throwable) {
            }
            return null
        }

        @JvmStatic
        fun focusedWin(): Any? {
            var wms: Any? = FlyH.wms
            if (wms == null) {
                wms = Hooks.wms()
            }
            if (wms == null) {
                return null
            }
            var w = Rt.get(wms, "mCurrentFocus")
            if (w == null) {
                w = Rt.get(wms, "mFocusedWindow")
            }
            if (w != null) {
                return w
            }
            val root = Rt.get(wms, "mRoot")
            var dc = Rt.callNoArgQ(root, "getTopFocusedDisplayContent")
            if (dc == null) {
                dc = Rt.get(root, "mTopFocusedDisplayContent")
            }
            if (dc == null) {
                dc = Rt.get(root, "mFocusedDisplayContent")
            }
            w = Rt.get(dc, "mCurrentFocus")
            if (w == null) {
                w = Rt.get(dc, "mFocusedWindow")
            }
            return w
        }

        @JvmStatic
        fun fgUserWin(): Int {
            try {
                val v0 = Rt.get(Hooks.wms(), "mFocusedWindow")
                if (v0 == null) {
                    return -1
                }
                val v1 = Rt.get(v0, "mSession")
                val v2 = Rt.get(v1, "mUid")
                if (v2 is Number) {
                    return (v2 as Number).toInt() / 100000
                }
            } catch (__e: Throwable) {
            }
            return -1
        }

        /** 桌面包名缓存：resolveActivity 是一次 PM IPC，而 isHomePkg 被「仅在桌面」的
         *  感应条 tick（0.7~1.5s）高频调用。桌面包名几乎不会变，缓存 60s。 */
        @Volatile
        private var homePkgAt = 0L
        @Volatile
        private var homePkgVal: String? = null

        @JvmStatic
        fun homePkg(): String? {
            val now = android.os.SystemClock.elapsedRealtime()
            val cached = homePkgVal
            if ((cached != null) && ((now - homePkgAt) < 60000L)) {
                return cached
            }
            try {
                val c = Cfg.sysContext()
                if (c == null) {
                    return null
                }
                val i = android.content.Intent("android.intent.action.MAIN")
                i.addCategory("android.intent.category.HOME")
                val ri = c.getPackageManager().resolveActivity(i, 65536)
                if ((ri != null) && (ri.activityInfo != null)) {
                    val pkg = ri.activityInfo.packageName
                    homePkgVal = pkg
                    homePkgAt = now
                    return pkg
                }
            } catch (__e: Throwable) {
            }
            return null
        }

        @JvmStatic
        fun onDesktop(): Boolean {
            try {
                var p = fgPkgWin()
                if ((p != null) && (p == "android" || p == BuildConfig.APPLICATION_ID
                                || p == "com.android.systemui")) {
                    p = null
                }
                if (p == null) {
                    p = fgPkg()
                }
                if (p == null) {
                    return false
                }
                val hp = homePkg()
                if (hp != null) {
                    return p == hp
                }
                return p.contains("launcher")
            } catch (__e: Throwable) {
                return false
            }
        }

        @JvmStatic
        fun sampleFg() {
            try {
                val now = android.os.SystemClock.uptimeMillis()
                if (onDesktop()) {
                    lastHomeObs = now
                } else {
                    lastAppObs = now
                }
            } catch (__e: Throwable) {
            }
        }

        @JvmStatic
        fun desktopSettled(): Boolean {
            try {
                if (!onDesktop()) {
                    return false
                }
                val now = android.os.SystemClock.uptimeMillis()
                val la = lastAppObs
                return (la == 0L) || ((now - la) >= 1200L)
            } catch (__e: Throwable) {
                return false
            }
        }

        @JvmStatic
        fun fgFullAppPkg(): String? {
            try {
                val list = taskInfos()
                if (list == null) {
                    return null
                }
                for (t in list) {
                    if (!taskVisible(t)) {
                        continue
                    }
                    if (taskWindowingMode(t) != 1) {
                        continue
                    }
                    val pkg = taskPkg(t)
                    if (pkg == null) {
                        continue
                    }
                    if (pkg == BuildConfig.APPLICATION_ID || pkg == "com.android.systemui") {
                        continue
                    }
                    if (isHomePkg(pkg)) {
                        continue
                    }
                    return pkg
                }
            } catch (__e: Throwable) {
            }
            return null
        }

        @JvmStatic
        fun taskInfos(): List<*>? {
            try {
                val svc = Rt.invoke(
                        Rt.methodByName(Class.forName("android.app.ActivityTaskManager"), "getService", 0),
                        null, null)
                if (svc == null) {
                    return null
                }
                val list = Rt.callLoose(svc, "getTasks", arrayOf<Any?>(java.lang.Integer.valueOf(30)))
                if (list is List<*>) {
                    return list as List<*>
                }
            } catch (__e: Throwable) {
            }
            return null
        }

        @JvmStatic
        fun taskVisible(t: Any?): Boolean {
            try {
                val v = Rt.get(t, "isVisible")
                return (v is Boolean) && (v as Boolean)
            } catch (__e: Throwable) {
                return false
            }
        }

        @JvmStatic
        fun taskWindowingMode(t: Any?): Int {
            try {
                val mode = Rt.get(t, "windowingMode")
                if (mode is Number) {
                    return (mode as Number).toInt()
                }
                val cfg = Rt.get(t, "configuration")
                val wc = Rt.get(cfg, "windowConfiguration")
                val m2 = Rt.callNoArg(wc, "getWindowingMode")
                if (m2 is Number) {
                    return (m2 as Number).toInt()
                }
            } catch (__e: Throwable) {
            }
            return -1
        }

        @JvmStatic
        fun taskPkg(t: Any?): String? {
            try {
                val top = Rt.get(t, "topActivity")
                if (top is android.content.ComponentName) {
                    return (top as android.content.ComponentName).getPackageName()
                }
                if (top != null) {
                    val p = Rt.callNoArg(top, "getPackageName")
                    if (p is String) {
                        return p as String
                    }
                }
            } catch (__e: Throwable) {
            }
            return null
        }

        @JvmStatic
        fun fgTaskUser(pkg: String?): Int {
            try {
                val list = taskInfos()
                if ((list == null) || (pkg == null)) {
                    return -1
                }
                for (t in list) {
                    if (!taskVisible(t)) {
                        continue
                    }
                    if (pkg != taskPkg(t)) {
                        continue
                    }
                    val u = Rt.get(t, "userId")
                    if (u is Number) {
                        return (u as Number).toInt()
                    }
                }
            } catch (__e: Throwable) {
            }
            return -1
        }

        @JvmStatic
        fun isHomePkg(p: String?): Boolean {
            if (p == null) {
                return false
            }
            val hp = homePkg()
            if ((hp != null) && p == hp) {
                return true
            }
            return p.contains("launcher")
        }

        @JvmStatic
        fun fgLog(p3: String?) {
            try {
                val v0_1 = StringBuilder()
                v0_1.append(p3)
                v0_1.append(" fg=")
                v0_1.append(fgPkg())
                v0_1.append(" bgFull=")
                v0_1.append(fgFullAppPkg())
                v0_1.append(" home=")
                v0_1.append(fgHome())
                v0_1.append(" full=")
                v0_1.append(fgFull())
                v0_1.append(" win=")
                v0_1.append(Hooks.winOpen())
                v0_1.append(" fu=")
                v0_1.append(Hooks.focusedUserId())
                v0_1.append(" nu=")
                v0_1.append(notifUserId())
                v0_1.append(" bp=")
                v0_1.append(pkg)
                SLog.i(v0_1.toString())
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun fgPkg(): String? {
            try {
                val win = fgPkgWin()
                if ((win != null) && (win != "android") && (win != BuildConfig.APPLICATION_ID)
                        && (win != "com.android.systemui")) {
                    return win
                }
            } catch (ignore: Throwable) {
            }
            val root = fgPkgRoot()
            if ((root != null) && (!isHomePkg(root))) {
                return root
            }
            val full = fgFullAppPkg()
            return full ?: root
        }

        @JvmStatic
        fun fgPkgRoot(): String? {
            var v0_0: String? = null
            try {
                val svc = atmsService()
                if (svc != null) {
                    val v1_2 = Rt.callNoArgQ(svc, "getFocusedRootTaskInfo")
                    if (v1_2 != null) {
                        val v1_3 = Rt.get(v1_2, "topActivity")
                        if (v1_3 is android.content.ComponentName) {
                            v0_0 = v1_3.getPackageName()
                        }
                    }
                }
            } catch (__e___ex: Throwable) {
                return null
            }
            return v0_0
        }

        /** ATMS binder 实例（进程内长期有效，避免每次反射 getService） */
        @Volatile
        private var atmsSvc: Any? = null

        private fun atmsService(): Any? {
            val cached = atmsSvc
            if (cached != null) {
                return cached
            }
            val svc = runCatching {
                Rt.invoke(Rt.methodByName(Class.forName("android.app.ActivityTaskManager"), "getService", 0), null, null)
            }.getOrNull() ?: return null
            atmsSvc = svc
            return svc
        }

        @JvmStatic
        fun startFgWatch() {
            try {
                if (fgWatch != null) {
                    return
                }
                val r = object : Runnable {
                    override fun run() {
                        try {
                            sampleFg()
                            if ((!shown) && (!Bub.mergedShown())) {
                                fgWatch = null
                                return
                            }
                            val fg = fgPkg()
                            val pkg = pkg
                            var fu = fgTaskUser(fg)
                            if (fu < 0) {
                                fu = Hooks.focusedUserId()
                            }
                            if ((fg != null) && (pkg != null) && fg == pkg
                                    && (fu == bubbleUser)) {
                                val cls = fgActivityClass()
                                SLog.i("Sug: 前台 " + fg + " cls=" + cls
                                        + " chatPage=" + isChatPage(cls)
                                        + " sameChat=" + sameChatId(fg)
                                        + " curChat=" + curChat
                                        + " bubbleChat=" + chatUser)
                                SLog.i("Sug: 已进入 " + fg + "(" + cls + ") -> 收气泡")
                                fgWatch = null
                                dismiss()
                                return
                            }
                            if ((fg != null) && (pkg != null) && fg == pkg) {
                                SLog.i("Sug: 前台同包但用户不符 fg=" + fg + " fu=" + fu
                                        + " bu=" + bubbleUser + " -> 气泡保留")
                            }
                        } catch (ignore: Throwable) {
                        }
                        try {
                            main!!.postDelayed(this, 700)
                        } catch (ignore: Throwable) {
                        }
                    }
                }
                fgWatch = r
                main!!.postDelayed(r, 700)
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic
        fun fgActivityClass(): String? {
            try {
                val fg = fgPkg()
                val list = taskInfos()
                if ((fg != null) && (list != null)) {
                    for (t in list) {
                        if (!taskVisible(t)) {
                            continue
                        }
                        if (fg != taskPkg(t)) {
                            continue
                        }
                        val top = Rt.get(t, "topActivity")
                        if (top is android.content.ComponentName) {
                            return (top as android.content.ComponentName).getClassName()
                        }
                    }
                }
            } catch (ignore: Throwable) {
            }
            try {
                val atms = Rt.invoke(
                        Rt.methodByName(Class.forName("android.app.ActivityTaskManager"), "getService", 0),
                        null, null)
                if (atms != null) {
                    val info = Rt.callNoArgQ(atms, "getFocusedRootTaskInfo")
                    if (info != null) {
                        val top = Rt.get(info, "topActivity")
                        if (top is android.content.ComponentName) {
                            return (top as android.content.ComponentName).getClassName()
                        }
                    }
                }
            } catch (ignore: Throwable) {
            }
            return null
        }

        @JvmStatic
        private fun ensureMmsOpened(pkg: String?) {
            try {
                val h = Hooks.main()
                if (h == null) return
                h.postDelayed(object : Runnable {
                    override fun run() {
                        try {
                            val fg = fgPkg()
                            if ((fg != null) && fg!!.startsWith(pkg!!)) {
                                SLog.i("Fire: 短信小窗已拉起 " + pkg + " fg=" + fg)
                                return
                            }
                            SLog.i("Fire: 短信小窗未拉起，全屏兜底 pkg=" + pkg + " fg=" + fg)
                            if (!launchFull(pkg)) {
                                launch(pkg)
                            }
                        } catch (t: Throwable) {
                            SLog.e("Fire: 短信兜底异常", t)
                        }
                    }
                }, 1000L)
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic
        private fun isSystemMms(p: String?): Boolean {
            if (p == null) {
                return false
            }
            return "com.android.mms" == p
                    || "com.oplus.mms" == p
                    || "com.android.messaging" == p
                    || "com.google.android.apps.messaging" == p
        }

        @JvmStatic
        private fun ensureOpenedByPackage(pkg: String?) {
            try {
                val h = Hooks.main()
                if (h == null) {
                    return
                }
                h.postDelayed(object : Runnable {
                    var tries = 0
                    override fun run() {
                        try {
                            val fg = fgPkg()
                            if ((fg != null) && fg!!.startsWith(pkg!!)) {
                                SLog.i("Fire: contentIntent 已拉起 " + pkg + " fg=" + fg)
                                return
                            }
                            tries++
                            if (tries < 3) {
                                val hh = Hooks.main()
                                if (hh != null) {
                                    hh.postDelayed(this, 200L)
                                    return
                                }
                            }
                            SLog.i("Fire: contentIntent 未拉起 pkg=" + pkg
                                    + " fg=" + fg + " -> 普通 launch 兜底")
                            launch(pkg)
                        } catch (t: Throwable) {
                            SLog.e("Fire: 校验 contentIntent 异常", t)
                        }
                    }
                }, 200L)
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic
        fun fire() {
            try {
                SLog.i("Sug: fire kind=" + kind
                        + " pkg=" + pkg
                        + " ctx=" + (if (ctx != null) "ok" else "null")
                        + " cam=" + (if (cam != null) "ok" else "null"))
            } catch (ignore: Throwable) {
            }
            val v0_0 = kPkg
            if (v0_0 != null) {
                pkg = v0_0
            }
            chatUser = kChat
            qqUin = kUin
            qqType = kType
            ni = kNi
            pi = kPi
            lurl = null
            useBubUid()
            try {
                if ((Cfg.vibMaster()) && (Cfg.vibOn())) {
                    vib(Cfg.vibLevel())
                }
                SLog.i("Fire: kind=" + kind + " pkg=" + pkg)
                val k = kind
                if (k == 1) {
                    val cam = cam
                    val torch = torchId
                    if ((cam != null) && (torch != null)) {
                        try {
                            cam.setTorchMode(torch!!, false)
                        } catch (__e_torch: Throwable) {
                        }
                    }
                } else if ((k == 2) || (k == 6) || (k == 5)) {
                    firePkg()
                } else if (k == 7) {
                    val p7 = pkg
                    if (p7 != null) {
                        openSmall(p7)
                    }
                } else if (k == 4) {
                    val p4 = pkg
                    if (p4 != null) {
                        val choices = linkList
                        linkList = null
                        if (choices != null && choices.size > 1) {
                            SLog.i("Fire: 多链接 -> 展开链接列 n=" + choices.size)
                            val anchor = Bub.suggestionAnchor()
                            keepLinkStack = anchor != null &&
                                Bub.showLinkStack(anchor, choices, p4)
                            if (!keepLinkStack) LinkPick.show(p4, choices)
                        } else {
                            linkGuardPkg = p4
                            linkGuardUrl = link
                            linkGuardAt = System.currentTimeMillis()
                            lurl = link
                            launch(p4)
                        }
                    }
                } else if (k == 3) {
                    keepOnBy()
                }
            } catch (__e_fire: Throwable) {
                SLog.e("Fire: 异常", __e_fire)
            }
            dismiss()
        }

        @JvmStatic
        private fun firePkg() {
            val p = pkg
            if (p == null) {
                return
            }
            if ((!p.startsWith("com.tencent.mm")) && (!p.startsWith("com.tencent.mobileqq"))) {
                if ((kind == 2) && isSystemMms(p)) {
                    val mmsIntent = ni
                    if ((mmsIntent != null) && zoomOpen(mmsIntent)) {
                        SLog.k("Fire: 短信 contentIntent -> startZoomWindow 小窗")
                        ensureMmsOpened(p)
                        return
                    }
                    SLog.k("Fire: 短信没有 contentIntent -> 按包名小窗 launch")
                    launch(p)
                    return
                }
                if ((kind == 2) && (ni != null)
                        && zoomOpen(ni!!)) {
                    SLog.k("Fire: 通用通知 contentIntent -> startZoomWindow 小窗")
                    ensureOpenedByPackage(p)
                    return
                }
                if ((kind == 2) && (pi != null)
                        && (piSendZoom())) {
                    SLog.k("Fire: 通用通知 PendingIntent -> 小窗")
                    ensureOpenedByPackage(p)
                    return
                }
                SLog.k("Fire: 非微信/QQ 包 -> 小窗 launch")
                launch(p)
                return
            }
            fgLog("FireT")
            sampleFg()
            // 4.0-4296：**桌面判定不能只靠 1.2s 静置**。
            //   实测（15:27 日志）：在桌面点通知气泡时 fg=com.android.launcher、无小窗、
            //   不在多任务，但 desktopSettled() 因为采样窗口刚被刷新而返回 false
            //   → 走了"非桌面"分支，应用被开成小窗（用户报"桌面点气泡不是全屏"）。
            //   只要**当前前台就是桌面**（onDesktop 认包名）且没有小窗/多任务，就按桌面处理。
            val haveWin = Hooks.winOpen()
            val recents = recentsOpen()
            val onHome = desktopSettled() || (onDesktop() && !haveWin && !recents)
            val bgFull = fgFullAppPkg()
            var sameApp = false
            if (onHome && (!haveWin) && (!recents) && (bgFull == null)) {
                SLog.k("Fire: 前台是桌面且无小窗、不在多任务 → 全屏打开")
            } else {
                var fg = fgPkgWin()
                if (fg == null) {
                    fg = fgPkg()
                }
                val nu = notifUserId()
                var fu = fgUserWin()
                if (fu < 0) {
                    fu = Hooks.focusedUserId()
                }
                sameApp = (fg != null) && (pkg != null)
                        && fg == pkg && (nu == fu)
                        && fgFull()
                if (!sameApp) {
                    SLog.k("Fire: 非桌面且非同一应用 → 小窗"
                            + " home=" + onHome + " win=" + haveWin + " recents=" + recents
                            + " bgFull=" + bgFull
                            + " full=" + fgFull()
                            + " fg=" + fg + " nu=" + nu + " fu=" + fu)
                    launch(p)
                    return
                }
                SLog.k("Fire: 前台是同一应用(同用户) → 应用内全屏跳转 fg=" + fg + " u=" + fu)
            }
            CrossZoom.noteIntentionalFullscreen(pkg)
            if (openAsUser()) {
                return
            }
            if (piNativeSend()) {
                return
            }
            launchFull(pkg)
        }

        @JvmStatic
        fun gameDbg(p4: Boolean, p5: Boolean) {
            try {
                val v0_1 = StringBuilder()
                v0_1.append("Sug: 判定 gbs=")
                v0_1.append(p4)
                v0_1.append(" gameOn=")
                v0_1.append(p5)
                v0_1.append(" gm=")
                v0_1.append(Cfg.gameMaster())
                SLog.k(v0_1.toString())
                return
            } catch (__e_v3: Throwable) {
                return
            }
        }

        @JvmStatic
        fun gameStart(p3: String?) {
            try {
                gameOn = true
                gameFgPkg = p3
                FlyS.setGameBlocked(Cfg.gameBlock())
                SLog.i("Sug: 游戏模式开始(" + p3 + ")")
                return
            } catch (__e___ex: Throwable) {
                return
            }
        }

        @JvmStatic
        fun gameStop() {
            try {
                gameOn = false
                gameFgPkg = null
                FlyS.setGameBlocked(false)
                SLog.i("Sug: 游戏模式结束, 恢复建议")
                return
            } catch (__e___ex: Throwable) {
                return
            }
        }

        @JvmStatic
        fun guardBt() {
            btGuard = (System.currentTimeMillis() + 3000)
            return
        }

        @JvmStatic
        fun dropView(v: android.view.View?) {
            if (v == null) {
                return
            }
            try {
                val w = wm
                if (w != null) {
                    w.removeViewImmediate(v)
                }
            } catch (ignore: Throwable) {
            }
            try {
                winViews.remove(v)
            } catch (ignore: Throwable) {
            }
            if (v === banner) {
                banner = null
            }
            if (v === hintV) {
                hintV = null
            }
            if (v === view) {
                view = null
                shown = false
                kind = 0
            }
        }

        @JvmStatic
        fun removeAllWinViews() {
            val w = wm
            val copy = java.util.ArrayList<android.view.View>(winViews)
            winViews.clear()
            for (v in copy) {
                if (v == null) {
                    continue
                }
                if (w != null) {
                    try {
                        w.removeViewImmediate(v)
                    } catch (ignore: Throwable) {
                    }
                }
                try {
                    v.setVisibility(android.view.View.GONE)
                } catch (ignore: Throwable) {
                }
            }
            banner = null
            hintV = null
        }

        @JvmStatic
        fun hideBanner() {
            var v0_0: android.view.View? = null
            try {
                v0_0 = banner
            } catch (__e_v0: Throwable) {
                banner = null
                return
            }
            if (v0_0 != null) {
                val v1 = wm
                if (v1 != null) {
                    try {
                        v1.removeViewImmediate(v0_0)
                    } catch (ignore: Throwable) {
                    }
                }
                winViews.remove(v0_0)
                banner = null
            }
            return
        }

        @JvmStatic
        fun hideHint() {
            var v0_0: android.view.View? = null
            try {
                v0_0 = hintV
            } catch (__e_v0: Throwable) {
                hintV = null
                return
            }
            if (v0_0 != null) {
                val v1 = wm
                if (v1 != null) {
                    try {
                        v1.removeViewImmediate(v0_0)
                    } catch (ignore: Throwable) {
                    }
                }
                winViews.remove(v0_0)
                hintV = null
            }
            return
        }

        @JvmStatic
        fun hookInstall() {
            var v0_1: Class<*>? = null
            try {
                SLog.i("Inst: hookInstall")
                SLog.i("Sug: build=" + Diag.BUILD)
                v0_1 = Class.forName("com.android.server.app.GameManagerServiceExtImpl", false, Hooks.CL)
            } catch (__e_v0_10: Throwable) {
                SLog.e("Inst: hook失败", __e_v0_10)
                return
            }
            if (v0_1 != null) {
                XBridge.hookMethod(Rt.methodByName(v0_1, "publishGameEnter", 3), `Sug$GE`())
                SLog.i("Sug: 已挂钩 publishGameEnter(游戏模式开始)")
                XBridge.hookMethod(Rt.methodByName(v0_1, "publishGameExit", 2), `Sug$GX`())
                SLog.i("Sug: 已挂钩 publishGameExit(游戏模式结束)")
            } else {
            }
            try {
                val v0_4 = Class.forName("com.android.server.pm.PackageManagerService", false, Hooks.CL)
                SLog.i("Inst: forName ok")
                if (v0_4 != null) {
                    val v0_5 = v0_4.getDeclaredMethods()
                    if (v0_5 != null) {
                        SLog.i("Inst: methods ok")
                        val v1_2 = v0_5.size
                        var v2_2 = 0
                        var v3 = 0
                        while (v2_2 < v1_2) {
                            val v4_3 = v0_5[v2_2]
                            if ((v4_3 != null) && ("sendPackageBroadcast" == v4_3.getName())) {
                                XBridge.hookMethod(v4_3, `Sug$IH`())
                                v3++
                            }
                            v2_2++
                        }
                        try {
                            XBridge.hookMethod(Rt.methodByName(Class.forName("com.android.server.wm.ActivityStarterExtImpl", false, Hooks.CL), "isInterceptBgActivityStart", 7), `Sug$BK`())
                            SLog.i("Inst: hookStart ok")
                            val v4_1 = StringBuilder()
                            v4_1.append("Inst: hook数量=")
                            v4_1.append(v3)
                            SLog.i(v4_1.toString())
                        } catch (tStart: Throwable) {
                            SLog.e("Inst: hook isInterceptBgActivityStart 失败(跳转确认会弹)", tStart)
                        }
                    }
                }
                return
            } catch (tPkg: Throwable) {
                SLog.e("Inst: hook sendPackageBroadcast 失败(包变化事件/安装提示会失效)", tPkg)
            }
        }

        @JvmStatic
        fun iconAda(p14: android.graphics.drawable.Drawable?, p15: Int): android.graphics.Bitmap? {
            var v0: android.graphics.Bitmap? = null
            try {
                if (FrameworkExt.drawableLayerCount((p14 as android.graphics.drawable.AdaptiveIconDrawable)) != 2) {
                    v0 = android.graphics.Bitmap.createBitmap(p15, p15, android.graphics.Bitmap.Config.ARGB_8888)
                    val v2_1 = android.graphics.Canvas(v0)
                    val v3_1 = android.graphics.Path()
                    v3_1.addCircle((p15.toFloat() / 2.0f), (p15.toFloat() / 2.0f), (p15.toFloat() / 2.0f), android.graphics.Path.Direction.CW)
                    v2_1.clipPath(v3_1)
                    val v5_2 = FrameworkExt.drawableLayer((p14 as android.graphics.drawable.AdaptiveIconDrawable), 0)
                    val v6 = FrameworkExt.drawableLayer((p14 as android.graphics.drawable.AdaptiveIconDrawable), 1)
                    if ((v5_2 != null) && (v6 != null)) {
                        val v7 = (p15 / 4)
                        v5_2.setBounds((-v7), (-v7), (p15 + v7), (p15 + v7))
                        v6.setBounds(0, 0, p15, p15)
                        v5_2.draw(v2_1)
                        v2_1.save()
                        v2_1.scale(1.375f, 1.375f, (p15.toFloat() / 2.0f), (p15.toFloat() / 2.0f))
                        v6.draw(v2_1)
                        v2_1.restore()
                    }
                }
            } catch (__e_v1: Throwable) {
                return v0
            }
            return v0
        }

        @JvmStatic
        fun iconBmp(p9: android.graphics.drawable.Drawable?, p10: Int): android.graphics.Bitmap? {
            var v0: android.graphics.Bitmap? = null
            try {
                v0 = android.graphics.Bitmap.createBitmap(p10, p10, android.graphics.Bitmap.Config.ARGB_8888)
            } catch (__e_v1: Throwable) {
                return v0
            }
            if (p9 != null) {
                val v1_2 = android.graphics.Canvas(v0)
                p9.setBounds(0, 0, p10, p10)
                p9.draw(v1_2)
                if ((p9 is android.graphics.drawable.AdaptiveIconDrawable) && (FrameworkExt.drawableLayerCount((p9 as android.graphics.drawable.AdaptiveIconDrawable)) == 2)) {
                    val v5 = FrameworkExt.drawableLayer((p9 as android.graphics.drawable.AdaptiveIconDrawable), 0)
                    val v6 = FrameworkExt.drawableLayer((p9 as android.graphics.drawable.AdaptiveIconDrawable), 1)
                    if ((v5 != null) && (v6 != null)) {
                        val v7 = (p10 / 4)
                        val v8 = (-v7)
                        val v3_3 = (p10 + v7)
                        v5.setBounds(v8, v8, v3_3, v3_3)
                        v6.setBounds(v8, v8, v3_3, v3_3)
                        v5.draw(v1_2)
                        v6.draw(v1_2)
                    }
                }
            }
            return v0
        }

        @JvmStatic
        fun iconOf(p5: android.graphics.drawable.Drawable?, p6: Int): android.graphics.Bitmap? {
            var v0: android.graphics.Bitmap? = null
            try {
                if (p5 is android.graphics.drawable.AdaptiveIconDrawable) {
                    val v2_4 = iconAda(p5, p6)
                    if (v2_4 != null) {
                        return v2_4
                    }
                }
            } catch (__e_v1: Throwable) {
                return v0
            }
            v0 = drawableToBitmap(p5, p6)
            val v1_1 = opaque(v0)
            if (v1_1 < 8) {
                val v3_0 = iconBmp(p5, p6)
                if (v3_0 != null) {
                    v0 = v3_0
                }
            }
            val v2_2 = StringBuilder()
            v2_2.append("Sug: icon o=")
            v2_2.append(v1_1)
            v2_2.append(" size=")
            v2_2.append(p6)
            SLog.i(v2_2.toString())
            return v0
        }

        @JvmStatic
        fun cloneBadge(p2: android.graphics.Bitmap?, p3: Int): android.graphics.Bitmap? {
            try {
                if ((p2 == null) || (p3 <= 0)) {
                    return p2
                }
                val out = android.graphics.Bitmap.createBitmap(p3, p3,
                        android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(out)
                c.drawBitmap(p2, 0.0f, 0.0f, null)

                var w = ((p3 * 46) / 100)
                if (w < 8) {
                    w = 8
                }
                val bg = android.graphics.Bitmap.createBitmap(w, w,
                        android.graphics.Bitmap.Config.ARGB_8888)
                val cb = android.graphics.Canvas(bg)
                val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                p.setColor(-1722953)
                cb.drawCircle((w.toFloat() / 2.0f), (w.toFloat() / 2.0f), (w.toFloat() / 2.0f), p)
                val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                tp.setColor(-1)
                tp.setTextSize(w.toFloat() * 0.60f)
                tp.setTextAlign(android.graphics.Paint.Align.CENTER)
                tp.setFakeBoldText(true)
                val fm = tp.getFontMetrics()
                val ty = ((w.toFloat() / 2.0f) - ((fm.ascent + fm.descent) / 2.0f))
                cb.drawText("分", (w.toFloat() / 2.0f), ty, tp)
                val m = ((p3 * 2) / 100)
                c.drawBitmap(bg, (p3 - w - m).toFloat(), (p3 - w - m).toFloat(), null)
                return out
            } catch (t: Throwable) {
                return p2
            }
        }

        @JvmStatic
        fun iconRound(p14: android.graphics.Bitmap?, p15: Int): android.graphics.Bitmap? {
            var v0: android.graphics.Bitmap? = null
            var v1 = 0
            var v2_1 = 0
            val src = p14
            try {
                v1 = src!!.getWidth()
                v2_1 = src.getHeight()
            } catch (__e_v3: Throwable) {
                return v0
            }
            if ((v1 > 0) && (v2_1 > 0)) {
                var v11_0 = 0
                var v9_0 = 0
                var v10_0 = 0
                var v8 = 0
                if (!scan(src)) {
                    v8 = 0
                    v9_0 = 0
                    v10_0 = v1
                    v11_0 = v2_1
                } else {
                    v8 = bbX1
                    v9_0 = bbY1
                    v10_0 = ((bbX2 - v8) + 1)
                    v11_0 = ((bbY2 - v9_0) + 1)
                }
                val v12_2 = ((p15.toFloat() * 1.08f) / Math.max(v10_0, v11_0).toFloat())
                val v7_5 = ((p15.toFloat() / 2.0f) - ((v8.toFloat() + (v10_0.toFloat() / 2.0f)) * v12_2))
                val v13_9 = ((p15.toFloat() / 2.0f) - ((v9_0.toFloat() + (v11_0.toFloat() / 2.0f)) * v12_2))
                v0 = android.graphics.Bitmap.createBitmap(p15, p15, android.graphics.Bitmap.Config.ARGB_8888)
                val v3_1 = android.graphics.Canvas(v0)
                val v4_3 = android.graphics.Paint(1)
                val v5_1 = android.graphics.BitmapShader(src, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                val v6_1 = android.graphics.Matrix()
                v6_1.setScale(v12_2, v12_2)
                v6_1.postTranslate(v7_5, v13_9)
                v5_1.setLocalMatrix(v6_1)
                v4_3.setShader(v5_1)
                v3_1.drawCircle((p15.toFloat() / 2.0f), (p15.toFloat() / 2.0f), (p15.toFloat() / 2.0f), v4_3)
            }
            return v0
        }

        @JvmStatic
        fun imeCame() {
            try {
                if (FlyFanH.alive() || FlyState.open()) {
                    SLog.i("Sug: 输入法弹出 → 收扇形菜单")
                    postMain(object : Runnable {
                        override fun run() {
                            try {
                                FlyFanH.hide()
                                FlyState.setOpen(false)
                            } catch (ignore: Throwable) {
                            }
                        }
                    })
                }
                if (Bub.ignoreImeFor(kind)) {
                    SLog.i("Sug: 键盘弹出（合并通知气泡 → 不动气泡）")
                    return
                }
                if (shown) {
                    pendKind = kind
                    pendingSnapshot = if (kind == 2) activeSnapshot else null
                    pendOn = true
                    shown = false
                    postMain(`Sug$C3`())
                    SLog.i("Sug: 输入法弹出 → 气泡先收起(收起后重显示)")
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun imeGone() {
            try {
                // 多应用链接气泡：输入法收起后补显示（和原来的单气泡挂起逻辑互不影响）
                pendingGroups?.let { g ->
                    pendingGroups = null
                    if (g.isNotEmpty()) {
                        postMain(Runnable {
                            val anchor = suggestionBaseAnchor()
                            if (!Bub.showAppStack(anchor, g)) showOneClipGroup(g[0])
                        })
                    }
                }
                if (!pendOn) {
                    if (shown) {
                        val v0_6 = main
                        if (v0_6 != null) {
                            cancelTimer()
                            if (kind != 1) {
                                val v1_3 = `Sug$C3`()
                                timer = v1_3
                                v0_6.postDelayed(v1_3, 5000)
                            }
                            SLog.k("Sug: 输入法收起 -> 气泡重新计时显示")
                        }
                    }
                    return
                } else {
                    val pendingKind = pendKind
                    val pending = pendingSnapshot
                    pendOn = false
                    pendingSnapshot = null
                    postMain(`Sug$C4`(pendingKind, pending))
                    SLog.k("Sug: 输入法收起 -> 主线程补显示挂起的气泡")
                    return
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun imeUp(): Boolean {
            var v0_0 = 0
            try {
                if (imeVis > 0) {
                    v0_0 = 1
                }
            } catch (__e_v1: Throwable) {
                return false
            }
            return v0_0 != 0
        }

        @JvmStatic
        private fun infoLog(p1: String?, p2: String?) {
            try {
                SLog.i(p1 + p2)
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun infoOn(): Boolean {
            try {
                if (Cfg.sugInfoAppOn(java.lang.String.valueOf(pkg))) {
                    return true
                }
                infoLog("Sug: 信息气泡已关 pkg=", java.lang.String.valueOf(pkg))
                return false
            } catch (t: Throwable) {
                return true
            }
        }

        @JvmStatic
        fun init() {
            if ((!tried) || (ctx == null)) {
                SLog.i("Sug: init 进入")
                tried = true
                if (ctx == null) {
                    var v0_1: android.content.Context? = null
                    try {
                        v0_1 = Rt.ctx()
                    } catch (__e_v0_5: Throwable) {
                        SLog.e("Sug: init异常", __e_v0_5)
                        return
                    }
                    if (v0_1 == null) {
                        v0_1 = Cfg.sysContext()
                    }
                    if (v0_1 == null) {
                        SLog.i("Sug: 无上下文(跳过)")
                        return
                    } else {
                        ctx = v0_1
                        FlyS.syncWith(v0_1)
                        hookInstall()
                        val v1_0 = Hooks.main()
                        main = v1_0
                        wm = (v0_1.getSystemService("window") as android.view.WindowManager?)
                        var v2_5 = (v0_1.getSystemService("camera") as android.hardware.camera2.CameraManager?)
                        cam = v2_5
                        if (v2_5 != null) {
                            txt = "😛"
                            startTick()
                            v0_1.registerReceiver(`Sug$R`(), android.content.IntentFilter("android.intent.action.SCREEN_OFF"))
                            val v2_10 = `Sug$PK`()
                            val v3_4 = android.content.IntentFilter("android.intent.action.PACKAGE_ADDED")
                            v3_4.addDataScheme("package")
                            v0_1.registerReceiver(v2_10, v3_4)
                            guardBt()
                            regAudio()
                            v2_5 = cam
                        }
                        if (v2_5 == null) {
                            SLog.i("Sug: camera 服务为空")
                            return
                        } else {
                            v2_5.registerTorchCallback(`Sug$TB`(), v1_0)
                            SLog.i("Sug: 初始化完成(手电筒监听已注册)")
                            return
                        }
                    }
                } else {
                    return
                }
            } else {
                return
            }
        }

        @JvmStatic
        fun install(p7: String?) {
            var v0_1: android.content.Context? = null
            try {
                SLog.i("Inst: install ".plus(p7))
                v0_1 = ctx
            } catch (__e_v0_0: Throwable) {
                SLog.e("Inst: install 异常", __e_v0_0)
                return
            }
            if (v0_1 != null) {
                val v1_1 = v0_1.getPackageManager()
                if (v1_1.getLaunchIntentForPackage(p7!!) != null) {
                    var v3_0: android.graphics.Bitmap? = null
                    try {
                        val v4_0 = v1_1.getApplicationIcon(p7!!)
                        if (v4_0 != null) {
                            val v5_1 = Ui.dp(v0_1, 96)
                            v3_0 = iconRound(iconOf(v4_0, v5_1), v5_1)
                        }
                        val v4_2 = StringBuilder()
                        v4_2.append("Inst: 新应用气泡 ")
                        v4_2.append(p7)
                        SLog.i(v4_2.toString())
                        showInstall(p7, v3_0)
                    } catch (__e_io: Throwable) {
                    }
                }
            }
            return
        }

        @JvmStatic
        fun installSoon(p4: String?) {
            var v0_0: android.os.Handler? = null
            try {
                SLog.i("Inst: installSoon")
                v0_0 = main
            } catch (__e_v0_1: Throwable) {
                SLog.e("Inst: installSoon 异常", __e_v0_1)
                return
            }
            if (v0_0 != null) {
                v0_0.postDelayed(`Sug$IP`(p4!!), 0)
            }
            return
        }

        @JvmStatic
        fun isCall(p2: android.app.Notification?): Boolean {
            try {
                if (p2 != null) {
                    val v0_0 = p2.category
                    if ((v0_0 != null) && ("call" == v0_0)) {
                        return true
                    }
                }
            } catch (__e_v0: Throwable) {
                return false
            }
            return false
        }

        @JvmStatic
        fun isGameFg(): Boolean {
            try {
                return gameOn
            } catch (__e___ex: Throwable) {
                return false
            }
        }

        @JvmStatic
        fun keepOff() {
            var v0_0: android.os.PowerManager.WakeLock? = null
            try {
                v0_0 = keepWL
            } catch (__e_v0: Throwable) {
                return
            }
            if ((v0_0 != null) && (v0_0.isHeld())) {
                v0_0.release()
            }
            keepActive = false
            keepSrc = 0
            keepPkg = null
            SLog.i("Sug: 应用内常亮已结束")
            return
        }

        /** 分组窗口点开链接列后，Sug.dismiss 不能把链接列一起收掉。 */
        @JvmStatic
        fun markKeepLinkStack() {
            keepLinkStack = true
        }

        /** 分组窗口点开链接列后，Sug.dismiss 不能把链接列一起收掉。 */
        @JvmStatic
        fun keepOld(p2: Int, p3: Int): Boolean {
            // 通知(2) 总是替换；链接(4) 也总是替换 —— 新复制/点击的链接应覆盖旧链接气泡，
            // 否则旧链接气泡还没消失时，第二个链接不会弹（用户反馈"有时候复制链接没气泡"）。
            if (p2 == 2 || p2 == 4 || p3 == 4) return false
            return p2 == p3
        }

        @JvmStatic
        fun keepOn() {
            try {
                if (!keepActive) {
                    val v0_1 = ctx
                    if (v0_1 != null) {
                        val v1_3 = (v0_1.getSystemService("power") as android.os.PowerManager?)
                        if (v1_3 != null) {
                            if (keepWL == null) {
                                val v2_1 = v1_3.newWakeLock(10, "oupao:sug")
                                keepWL = v2_1
                                v2_1.setReferenceCounted(false)
                            }
                            keepWL!!.acquire()
                            keepActive = true
                            SLog.i("Sug: 屏幕常亮已开启")
                        }
                    }
                }
            } catch (__e_v0_2: Throwable) {
                SLog.e("Sug: 常亮异常", __e_v0_2)
                return
            }
            return
        }

        @JvmStatic
        fun keepOnBy() {
            try {
                if (Cfg.sugKeep()) {
                    keepSrc = 0
                    keepPkg = null
                    SLog.i("SugK 全局常亮开始(直到息屏)")
                    keepOn()
                    return
                } else {
                    keepSrc = 2
                    keepPkg = fgPkg()
                    SLog.i("SugK 应用内常亮开始")
                    keepOn()
                    showHint()
                    return
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun launch(p15: String?) {
            try {
                lastAt = android.os.SystemClock.uptimeMillis()
            } catch (ignore: Throwable) {
            }
            if (p15 == null) {
                return
            }
            try {
                SLog.i("Launch[b" + Diag.BUILD + "]: " + p15)
                var c = ctx
                if (c == null) {
                    SLog.i("Launch: ctx null，尝试补取")
                    try {
                        init()
                    } catch (ignore: Throwable) {
                    }
                    c = ctx
                    if (c == null) {
                        c = Ctx.get()
                    }
                    if (c == null) {
                        c = Cfg.sysContext()
                    }
                    if (c != null) {
                        ctx = c
                    }
                }
                if (c == null) {
                    SLog.i("Launch: 仍无 ctx，放弃打开 " + p15)
                    return
                }
                if ("com.tencent.mm" == p15) {
                    val u = notifUserId()
                    if (u > 0) {
                        val niW = ni
                        if ((niW != null) && (zoomOpenAs(niW, u))) {
                            return
                        }
                        if (openAsUser()) {
                            SLog.i("Launch: 分身微信 -> 全屏兜底打开")
                            return
                        }
                    }
                    if (ni == null) {
                        if ((pi != null) && (piSendZoom())) {
                            SLog.i("Launch: 用通知 PendingIntent 小窗打开")
                            return
                        }
                    }
                    val niW3 = ni
                    if (niW3 != null) {
                        val comp = niW3.getComponent()
                        if ((comp != null)
                                && (!comp.getClassName().contains("Chatting"))
                                && (zoomOpen(niW3))) {
                            SLog.i("Launch: 主微信 -> 原始 Intent")
                            return
                        }
                    }
                    val chat = chatUser
                    noteChatId("com.tencent.mm", chat)
                    if (chat != null) {
                        chatUser = null
                        val ci = chatIntent(chat)
                        if (ci == null) {
                            SLog.i("Launch: no intent")
                            return
                        }
                        launchTail(ci, p15)
                        return
                    }
                }
                if (("com.tencent.mobileqq" == p15) && (kind == 2)) {
                    val niQ = ni
                    if (niQ != null) {
                        if (zoomOpen(niQ)) {
                            return
                        }
                        if (piBoundsSend()) {
                            return
                        }
                    } else if ((qqUin != null) && (qqType != null)) {
                        if (piBoundsSend()) {
                            return
                        }
                    } else {
                        val qq = android.content.Intent("android.intent.action.VIEW")
                        val ct = if ("2" == qqType) "group" else "wpa"
                        qq.setData(android.net.Uri.parse("mqqwpa://im/chat?chat_type=" + ct
                                + "&uin=" + qqUin + "&version=1&src_type=web"))
                        qq.setPackage(p15)
                        if (zoomOpen(qq)) {
                            return
                        }
                        if (piBoundsSend()) {
                            return
                        }
                    }
                }
                launchTail(null, p15)
                return
            } catch (__e_launch: Throwable) {
                SLog.e("Sug: 打开异常", __e_launch)
                return
            }
        }

        @JvmStatic
        fun launchTail(v1_1: android.content.Intent?, p15: String?) {
            var ctx: android.content.Context? = null
            try {
                ctx = ctx
                if (ctx == null) {
                    init()
                    ctx = ctx
                }
                if (ctx == null) {
                    ctx = Cfg.sysContext()
                }
                if (ctx == null) {
                    SLog.i("Launch: 无 ctx，放弃 " + p15)
                    return
                }
                var intent = v1_1
                if (intent == null) {
                    val lurl = lurl
                    Sug.lurl = null
                    if (lurl != null) {
                        intent = android.content.Intent("android.intent.action.VIEW")
                        intent.setData(android.net.Uri.parse(lurl))
                        intent.setPackage(p15)
                    } else {
                        intent = ctx.getPackageManager().getLaunchIntentForPackage(p15!!)
                    }
                }
                if (intent == null) {
                    SLog.i("Launch: no intent")
                    return
                }
                intent.addFlags(268435456)
                intent.addFlags(32)
                SLog.i("Launch: intent=" + intent)

                val fIntent = intent
                val fPkg = p15
                val fUser = notifUserId()
                ZoomGate.request(fPkg, fUser, object : ZoomGate.Opener {
                    override fun open() {
                        openZoomNow(fIntent, fPkg, fUser)
                    }
                })
            } catch (t: Throwable) {
                SLog.e("Sug: launchTail 异常", t)
            }
        }

        @JvmStatic
        fun openZoomNow(v1_1: android.content.Intent?, p15: String?, user: Int) {
            try {
                FlyH.go(v1_1!!, p15!!)
                SLog.i("Sug: 已交给 FlyH.go pkg=" + p15)
            } catch (t: Throwable) {
                SLog.e("Sug: FlyH.go 异常", t)
            }
            try {
                lastAt = 0L
                val h = Hooks.main()
                if (h != null) {
                    h.postDelayed(`Sug$ZFb`(v1_1!!, p15!!), 1200)
                }
            } catch (tz2: Throwable) {
                SLog.e("Sug: 调度 ZFb 异常", tz2)
            }
        }

        @JvmStatic
        fun launchFull(p5: String?): Boolean {
            try {
                if (p5 != null) {
                    val v0_1 = Cfg.sysContext()
                    if (v0_1 != null) {
                        var v1_0: android.content.Intent? = null
                        if ("com.tencent.mm" == p5) {
                            val v2_5 = chatUser
                            if (v2_5 != null) {
                                v1_0 = chatIntent(v2_5)
                            }
                        }
                        if (v1_0 == null) {
                            v1_0 = v0_1.getPackageManager().getLaunchIntentForPackage(p5)
                        }
                        if (v1_0 != null) {
                            v1_0.addFlags(268435456)
                            val v3 = notifUserId()
                            if (v3 == 0) {
                                v0_1.startActivity(v1_0)
                            } else {
                                FrameworkExt.startActivityAsUser(v0_1, v1_0, FrameworkExt.userHandleOf(v3))
                            }
                            SLog.k("Fire: 全屏兜底启动(pkg 启动 intent)")
                            return true
                        }
                    }
                }
            } catch (__e_v1_1: Throwable) {
                SLog.e("Launch: full fallback failed", __e_v1_1)
                return false
            }
            return false
        }

        @JvmStatic
        fun lg(p3: String?, p4: Int) {
            try {
                SLog.i(p3 + p4)
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        /**
         * 刚由我们发起打开的链接：短时间内只抑制**同一个 URL** 的重复气泡。
         * 同 App 的另一个链接（或同一 URL 过了 8s）都应该正常弹，否则会出现
         * "点/复制了链接却没气泡"。
         */
        @JvmStatic
        @JvmOverloads
        fun linkDup(p6: String?, p7: String? = null): Boolean {
            val g = runCatching { linkGuardPkg }.getOrNull() ?: return false
            if (g != p6) return false
            if (System.currentTimeMillis() - linkGuardAt >= 8000) return false
            if (p7 == null) return true
            return linkGuardUrl == p7
        }

        @JvmStatic
        fun lockNow(): Boolean {
            var v0_0 = false
            var v1_0: android.content.Context? = null
            try {
                v1_0 = ctx
            } catch (__e___ex: Throwable) {
                return false
            }
            if (v1_0 != null) {
                val v1_1 = v1_0.getSystemService("keyguard")
                if (v1_1 is android.app.KeyguardManager) {
                    v0_0 = (v1_1 as android.app.KeyguardManager).isKeyguardLocked()
                }
            }
            return v0_0
        }

        @JvmStatic
        fun mapPkg(p3: String?): String? = LinkMap.pkgOf(p3)

        @JvmStatic
        private fun senderOf(n: android.app.Notification?, title: String?, text: String?): String? {
            try {
                if (n == null) return null
                val ex = n.extras
                if (ex == null) return null
                val arr = ex.getParcelableArray("android.messages")
                if ((arr == null) || (arr.size == 0)) return null
                val last = arr[arr.size - 1]
                if (!(last is android.os.Bundle)) return null
                val b = last as android.os.Bundle
                var sender: String? = null
                try {
                    val o = b.getParcelable<android.os.Parcelable>("sender_person")
                    if (o is android.app.Person) {
                        val nm = (o as android.app.Person).getName()
                        if (nm != null) sender = nm.toString()
                    }
                } catch (ignore: Throwable) {
                }
                if (sender == null) {
                    val cs = b.getCharSequence("sender")
                    if (cs != null) sender = cs.toString()
                }
                if ((sender == null) || (sender.length == 0) || (sender.length > 20)) return null
                try {
                    val me = ex.getParcelable<android.os.Parcelable>("android.messagingUser")
                    if (me is android.app.Person) {
                        val mn = (me as android.app.Person).getName()
                        if ((mn != null) && sender == mn.toString()) return null
                    }
                } catch (ignore: Throwable) {
                }
                if ((title != null) && (title.length > 0) && title.contains(sender!!)) return null
                if ((text != null) && text.startsWith(sender!!)) return null
                return sender
            } catch (__e: Throwable) {
                return null
            }
        }

        @JvmStatic
        fun msgOf(p10: android.app.Notification?): String? {
            var v9_0: String? = null
            try {
                if (p10 != null) {
                    val v0 = p10.extras
                    if (v0 != null) {
                        val v1_1 = v0.getCharSequence("android.text")
                        val v2_1 = v0.getCharSequence("android.bigText")
                        val v3_1 = v0.getCharSequence("android.subText")
                        val v4_1 = v0.getCharSequence("android.title")
                        val v5_1 = StringBuilder()
                        v5_1.append("Sug: keys text=")
                        v5_1.append(v1_1)
                        v5_1.append(" big=")
                        v5_1.append(v2_1)
                        v5_1.append(" sub=")
                        v5_1.append(v3_1)
                        v5_1.append(" title=")
                        v5_1.append(v4_1)
                        SLog.i(v5_1.toString())
                        if (v1_1 == null) {
                            if (v2_1 == null) {
                                if (v3_1 == null) {
                                    if (v4_1 != null) {
                                        v9_0 = v4_1.toString()
                                    }
                                } else {
                                    v9_0 = v3_1.toString()
                                }
                            } else {
                                v9_0 = v2_1.toString()
                            }
                        } else {
                            v9_0 = v1_1.toString()
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return null
            }
            val titleCs0 = if (p10 == null || p10.extras == null) null else p10.extras.getCharSequence("android.title")
            val title0 = if (titleCs0 == null) null else titleCs0.toString()
            var out = cleanWithTitle(if (v9_0 == null) null else v9_0.toString(), title0)
            try {
                val title = title0
                val sender = senderOf(p10, title, out)
                if ((sender != null) && (out != null) && (out.length > 0)) {
                    SLog.i("Sug: 群聊发信人=" + sender + " title=" + title)
                    out = sender + ": " + out
                }
            } catch (ignore: Throwable) {
            }
            return out
        }

        @JvmStatic
        fun noteChat(p6: Any?) {
            if (p6 is android.content.Intent) {
                val v1 = (p6 as android.content.Intent).getComponent()
                if (v1 != null) {
                    val v2 = v1.getPackageName()
                    if (v2 != null) {
                        var v3: String? = null
                        if ("com.tencent.mm" != v2) {
                            if ("com.tencent.mobileqq" != v2) {
                                return
                            } else {
                                v3 = (p6 as android.content.Intent).getStringExtra("key_peerUin")
                                if (v3 == null) {
                                    v3 = (p6 as android.content.Intent).getStringExtra("uin")
                                }
                            }
                        } else {
                            v3 = (p6 as android.content.Intent).getStringExtra("Chat_User")
                        }
                        if ((v3 == null) || (v3.length <= 0)) {
                            curChat = null
                            curPkg = null
                        } else {
                            curPkg = v2
                            curChat = v3
                            val v4_10 = StringBuilder()
                            v4_10.append("Sug: curChat=")
                            v4_10.append(v3)
                            SLog.i(v4_10.toString())
                            return
                        }
                    }
                }
            }
            return
        }

        @JvmStatic
        fun noteChatId(p2: String?, p3: String?) {
            if ((p3 != null) && ((p3.length > 0) && (p2 != null))) {
                curPkg = p2
                curChat = p3
                val v0_3 = StringBuilder()
                v0_3.append("Sug: curChat=")
                v0_3.append(p3)
                SLog.i(v0_3.toString())
            }
            return
        }

        @JvmStatic
        fun notifOn(p5: String?, p6: Int, p7: Int): Boolean {
            var v0_0 = 1
            var v1_0: android.content.Context? = null
            try {
                v1_0 = ctx
            } catch (__e_v1: Throwable) {
                return true
            }
            if (v1_0 != null) {
                val v1_2 = v1_0.getSystemService("appops")
                if (v1_2 is android.app.AppOpsManager) {
                    if (p6 > 0) {
                        val v1_1 = FrameworkExt.appOpsCheck(v1_2, 11, p6, p5)
                        v0_0 = if (v1_1 == 0) 1 else 0
                        val v2_3 = StringBuilder()
                        v2_3.append("Sug: notif ")
                        v2_3.append(p5)
                        v2_3.append(" mode=")
                        v2_3.append(v1_1)
                        v2_3.append(" on=")
                        v2_3.append(v0_0)
                        v2_3.append(" uid=")
                        v2_3.append(p6)
                        v2_3.append(" u=")
                        v2_3.append(p7)
                        SLog.v(v2_3.toString())
                    }
                } else {
                }
            } else {
            }
            return v0_0 != 0
        }

        @JvmStatic
        fun notifUserId(): Int = notifUserIdFor(uid)

        private fun notifUserIdFor(userUid: Int): Int {
            if (userUid >= 10000) {
                if (userUid >= 100000) return userUid / 100000
            } else if (userUid != 0) {
                return userUid
            }
            return 0
        }

        @JvmStatic
        fun onBt() {
            try {
                var dbg: String
                try {
                    dbg = "Bt: 状态 master=" + Cfg.masterOn() +
                            " sug=" + Cfg.sugMaster() +
                            " music=" + Cfg.getInt("oupao_sug_music", 1) +
                            " guard=" + btGuard +
                            " now=" + System.currentTimeMillis() +
                            " ctx=" + (ctx != null) +
                            " pkg=[" + Cfg.getStr("oupao_music_pkg", "") + "]" +
                            " list=[" + Cfg.getStr("oupao_music_list", "") + "]"
                } catch (ignore: Throwable) {
                    dbg = "Bt: 状态(读取失败)"
                }
                SLog.i(dbg)

                if (System.currentTimeMillis() < btGuard) {
                    return
                }
                if (!Cfg.sugMusic()) {
                    return
                }
                val v0_2 = ctx
                if (v0_2 == null) {
                    return
                }
                val v1 = Mus.pick()
                if (v1 == null) {
                    SLog.i("Bt: pick() 返回 null")
                    return
                }
                val v2_0 = v0_2.getPackageManager()
                if (v2_0.getLaunchIntentForPackage(v1) == null) {
                    SLog.i("Bt: " + v1 + " 无启动入口")
                    return
                }
                val v2_1 = v2_0.getApplicationIcon(v1)
                var v3_1: android.graphics.Bitmap? = null
                if (v2_1 != null) {
                    val v4_1 = Ui.dp(v0_2, 96)
                    v3_1 = iconRound(iconOf(v2_1, v4_1), v4_1)
                }
                val v4_4 = StringBuilder()
                v4_4.append("Bt: 弹音乐气泡 ")
                v4_4.append(v1)
                SLog.i(v4_4.toString())
                showMusic(v1, v3_1)
            } catch (__e_v0: Throwable) {
                SLog.e("Bt: onBt 异常", __e_v0)
                return
            }
            return
        }

        @JvmStatic
        fun onClip(p2: String) {
            try {
                if (!p2.contains("http")) {
                    if (Cfg.wordOn()) {
                        val v0_4 = pickPkg(p2)
                        if (v0_4 != null) {
                            var v1_0 = ctx
                            if (v1_0 == null) {
                                v1_0 = Ctx.get()
                            } else {
                            }
                            if (v1_0 != null) {
                                ctx = v1_0
                                bubbleFor(v1_0, v0_4, p2)
                            }
                        }
                    }
                    return
                } else {
                    onClipOld(p2)
                    return
                }
            } catch (__e_v0_2: Throwable) {
                SLog.e("Clip: onClip 异常", __e_v0_2)
                return
            }
        }

        @JvmStatic
        fun onClipOld(p8: String) {
            try {
                if (!p8.contains("http")) {
                    if (p8.contains("抖音")) {
                        var v1_0 = ctx
                        if (v1_0 != null) {
                            v1_0 = Ctx.get()
                            if (v1_0 != null) {
                                SLog.i("Clip: 口令命中但 ctx 为空, 放弃")
                                return
                            }
                        } else {
                        }
                        val v2_5 = StringBuilder()
                        v2_5.append("Clip: 口令 -> 抖音气泡 len=")
                        v2_5.append(p8.length)
                        SLog.i(v2_5.toString())
                        SLog.flushNow()
                        word(v1_0, p8)
                        return
                    }
                } else {
                }
            } catch (__e_v0: Throwable) {
                return
            }
            if (Cfg.sugLink()) {
                val c = ctx
                if (c == null) {
                    SLog.i("Clip: ctx 为空, 放弃 len=" + p8.length)
                    return
                }
                val urls = extUrls(p8)
                if (urls.isEmpty()) {
                    SLog.i("Clip: 没识别出链接, 放弃 len=" + p8.length)
                    return
                }
                // 含 m.tb.cn / tb.cn 短链：先解析真实落地（可能落在闲鱼）再分组，
                // 否则短链一律按淘宝分组，闲鱼链接就"识别不出来"。
                val shorts = urls.filter { Idle.isTbShortHost(LinkMap.hostOf(it)) }
                if (shorts.isEmpty()) {
                    emitClipGroups(c, urls, java.util.HashMap())
                    return
                }
                SLog.i("Clip: 含 " + shorts.size + " 条淘宝短链，解析后分组")
                val t = Thread {
                    val resolved = java.util.HashMap<String, String>()
                    for (u in shorts) {
                        val real = runCatching { Idle.resolveShort(u) }.getOrNull()
                        if (!real.isNullOrEmpty()) resolved[u] = real
                    }
                    postMain(Runnable { emitClipGroups(c, urls, resolved) })
                }
                t.isDaemon = true
                t.start()
                return
            } else {
                val v0_5 = StringBuilder()
                v0_5.append("Clip: 链接气泡开关=关, 放弃 len=")
                v0_5.append(p8.length)
                SLog.i(v0_5.toString())
                return
            }
        }

        /**
         * 复制链接：把同一段文本里的链接按目标 App 分组。
         * 单个 App → 沿用原来的单气泡；多个 App → 每个 App 一颗圆泡（Bub.showAppStack），
         * 点某颗再展开它自己的链接列/直接打开。淘宝短链的真实落地由 [resolved] 提供（可能落在闲鱼）。
         */
        private fun emitClipGroups(
            c: android.content.Context,
            urls: java.util.ArrayList<String>,
            resolved: java.util.HashMap<String, String>
        ) {
            if (Cfg.sleepingNow()) return
            if (!testBypass && Cfg.gameBlockSug() && isGameFg()) return
            val pm = c.packageManager
            val byPkg = java.util.LinkedHashMap<String, java.util.ArrayList<String>>()
            for (u in urls) {
                val real = resolved[u]
                val idleReal = !real.isNullOrEmpty() && Idle.isIdleHost(LinkMap.hostOf(real))
                var p = if (idleReal) "com.taobao.idlefish" else mapPkg(u)
                if (p != null && pm.getLaunchIntentForPackage(p) == null) p = null
                if (p == null && Cfg.sugBrowser()) p = browserPkg(pm)
                val pkg = p ?: continue
                byPkg.getOrPut(pkg) { java.util.ArrayList() }.add(if (idleReal) real!! else u)
            }
            if (byPkg.isEmpty()) {
                SLog.i("Clip: 没有可打开的目标 App, 放弃")
                return
            }
            val groups = java.util.ArrayList<Bub.AppLinks>()
            for ((p, l) in byPkg) groups.add(Bub.AppLinks(p, l))
            SLog.i("Clip: 链接分组 n=" + groups.size + " -> " +
                groups.joinToString(",") { it.pkg + ":" + it.links.size })
            if (groups.size == 1) {
                showOneClipGroup(groups[0])
                return
            }
            // 多 App：当前前台那个 App 的分组去掉（4295「同应用不弹」的口径）
            val fg = fgPkg()
            val shown = groups.filter { it.pkg != fg }
            if (shown.isEmpty()) return
            if (shown.size == 1) {
                showOneClipGroup(shown[0])
                return
            }
            if (imeUp()) {
                pendingGroups = java.util.ArrayList(shown)
                SLog.k("Sug: 输入法在 → 多应用链接气泡挂起 n=" + shown.size)
                return
            }
            val anchor = suggestionBaseAnchor()
            // 图标（getApplicationIcon + circleFitIcon 的像素扫描）挪到后台线程算，
            // 否则 3~4 个 App 的图标计算全压在 system_server 主线程上，弹出那一下会卡。
            val iconSize = Ui.dp(c, 46)
            Thread {
                val icons = java.util.ArrayList<android.graphics.Bitmap?>()
                for (g in shown) {
                    icons.add(runCatching {
                        circleFitIcon(pm.getApplicationIcon(g.pkg), iconSize)
                    }.getOrNull())
                }
                postMain(Runnable {
                    if (!Bub.showAppStack(anchor, shown, icons)) {
                        SLog.i("Clip: 分组气泡展开失败，退回单气泡")
                        showOneClipGroup(shown[0])
                    }
                })
            }.apply { isDaemon = true }.start()
        }

        private fun showOneClipGroup(g: Bub.AppLinks) {
            val c = ctx ?: return
            var bmp: android.graphics.Bitmap? = null
            runCatching {
                val d = c.packageManager.getApplicationIcon(g.pkg)
                if (d != null) bmp = circleFitIcon(d, Ui.dp(c, 96))
            }
            SLog.i("Clip: 单 App 气泡 pkg=" + g.pkg + " n=" + g.links.size)
            showLink(g.pkg, g.links.first(), bmp, g.links)
        }

        /** 建议气泡（还没有气泡时）的屏幕锚点：圆左缘 x、窗口顶 y。 */
        @JvmStatic
        fun suggestionBaseAnchor(): IntArray? = runCatching {
            val c = ctx ?: return null
            // ★ 这里是建议/链接气泡（kind=4）。applyPos 会先看 posForSug()，
            //   它按 Sug.showKind==2 取"通知气泡位置"；不改这个值的话，
            //   上一条通知气泡刚显示过就会把分组气泡摆到通知气泡的位置（用户实测）。
            showKind = 4
            val size = Ui.dp(c, 46)
            val pad = Ui.dp(c, 6)
            val lp = android.view.WindowManager.LayoutParams()
            lp.width = size + pad * 2
            lp.height = size + pad * 2
            applyPos(lp)
            // 和 Sug.show 的建议气泡同口径：编辑器保存的是 46dp 圆本身，窗口往里收 pad
            lp.x -= pad
            lp.y -= pad
            val dm = c.resources.displayMetrics
            var x = lp.x
            var y = lp.y
            when (lp.gravity and android.view.Gravity.HORIZONTAL_GRAVITY_MASK) {
                android.view.Gravity.RIGHT -> x = dm.widthPixels - lp.width - lp.x
                android.view.Gravity.CENTER_HORIZONTAL ->
                    x = (dm.widthPixels - lp.width) / 2 + lp.x
            }
            when (lp.gravity and android.view.Gravity.VERTICAL_GRAVITY_MASK) {
                android.view.Gravity.BOTTOM -> y = dm.heightPixels - lp.height - lp.y
                android.view.Gravity.CENTER_VERTICAL ->
                    y = (dm.heightPixels - lp.height) / 2 + lp.y
            }
            intArrayOf(x + pad, y)
        }.getOrNull()

        @JvmStatic
        fun onHookPkg(p5: Array<Any?>?) {
            try {
                SLog.i("Inst: hookPkg")
            } catch (__e_v0_1: Throwable) {
                SLog.e("Inst: hookPkg 异常", __e_v0_1)
                return
            }
            try {
                if ((p5 != null) && (p5.size >= 1) && (p5[0] is String)) {
                    val act = p5[0] as String
                    if (act.startsWith("android.intent.action.PACKAGE_")
                            || "android.intent.action.EXTERNAL_APPLICATIONS_AVAILABLE" == act
                            || "android.intent.action.EXTERNAL_APPLICATIONS_UNAVAILABLE" == act) {
                        IdxBar.invalidateApps()
                    }
                }
            } catch (tInv: Throwable) {
                SLog.e("Inst: 应用缓存失效失败", tInv)
            }
            if (p5 != null) {
                val v0_0 = p5.size
                if (v0_0 >= 2) {
                    val v2_2 = p5[0]
                    if ((v2_2 is String) && ("android.intent.action.PACKAGE_ADDED" == v2_2)) {
                        val v2_0 = p5[1]
                        if (v2_0 is String) {
                            val v2_1 = v2_0 as String
                            if ((Cfg.sugInstall()) && (BuildConfig.APPLICATION_ID != v2_1)) {
                                if (v0_0 >= 2) {
                                    val v1_7 = p5[2]
                                    if (v1_7 is android.os.Bundle) {
                                        val v1_8 = v1_7 as android.os.Bundle
                                        if ((v1_8 != null) && (v1_8.getBoolean("android.intent.extra.REPLACING"))) {
                                            return
                                        }
                                    }
                                }
                                installSoon(v2_1)
                            }
                        }
                    }
                }
            }
            return
        }

        @JvmStatic
        fun onNotify(p7: String?, p8: android.app.Notification?, p9: Int, p10: Int) {
            try {
                SLog.i("Sug.onNotify enter pkg=" + p7 + " id=" + p9 + " uid=" + p10
                        + " ctx=" + (ctx != null)
                        + " on=" + notifOn(p7, p9, p10))
            } catch (ignore: Throwable) {
            }
            if (notifOn(p7, p9, p10)) {
                try {
                    if (((p8!!.flags and 2) == 0) || (isCall(p8))) {
                        if ((p10 / 100000) == 0) {
                            val v0_8 = Cfg.bubbleAppOn(p7 ?: "")
                            SLog.i("Sug.onNotify bubbleAppOn=" + v0_8 + " pkg=" + p7)
                            if (v0_8) {
                                val v0_9 = ctx
                                if (v0_9 != null) {
                                    val click = dumpNotif(p8)
                                    var v1_1: android.graphics.Bitmap? = null
                                    if ((isCall(p8)) || (!sameChat(p7, click.chatUser, click.qqUin))) {
                                        var v2_1: android.graphics.drawable.Drawable? = null
                                        var v4_0 = 0
                                        val v2_0 = p8.getLargeIcon()
                                        if (v2_0 == null) {
                                            v2_1 = v0_9.getPackageManager().getApplicationIcon(p7!!)
                                        } else {
                                            v2_1 = v2_0.loadDrawable(v0_9)
                                            if (v2_1 == null) {
                                            } else {
                                                v4_0 = 1
                                            }
                                        }
                                        if (v2_1 != null) {
                                            val v3_1 = Ui.dp(v0_9, 96)
                                            v1_1 = iconRound(iconOf(v2_1, v3_1), v3_1)
                                        }
                                        var v6_2 = 0
                                        val v5_6 = StringBuilder().append("Sug: avatar head=").append(v4_0).append(" w=")
                                        if (v1_1 == null) {
                                            v6_2 = -1
                                        } else {
                                            v6_2 = v1_1.getWidth()
                                        }
                                        SLog.i(v5_6.append(v6_2).toString())
                                        val v3_2 = msgOf(p8)
                                        val v4_2 = StringBuilder()
                                        v4_2.append("Sug: msg=")
                                        v4_2.append(v3_2)
                                        SLog.i(v4_2.toString())
                                        show2(p7, v3_2, v1_1, p10, click)
                                    } else {
                                        SLog.k("Sug: same chat page -> skip bubble")
                                        return
                                    }
                                }
                            }
                            return
                        } else {
                            return
                        }
                    } else {
                        return
                    }
                } catch (__e_v0_13: Throwable) {
                    SLog.e("Sug: 通知处理异常", __e_v0_13)
                    return
                }
            } else {
                SLog.k("Sug: notif off -> skip bubble")
                return
            }
        }

        @JvmStatic
        fun onPkg(p7: android.content.Intent?) {
            try {
                SLog.i("Inst: onPkg enter")
            } catch (__e_v0_1: Throwable) {
                SLog.e("Inst: onPkg 异常", __e_v0_1)
                return
            }
            if (p7 != null) {
                val v0_0 = Cfg.sugInstall()
                val v1_2 = p7.getBooleanExtra("android.intent.extra.REPLACING", false)
                val v2_0 = p7.getDataString()
                val v3_1 = StringBuilder()
                v3_1.append("Inst: on=")
                v3_1.append(v0_0)
                v3_1.append(" rep=")
                v3_1.append(v1_2)
                v3_1.append(" data=")
                v3_1.append(v2_0)
                SLog.i(v3_1.toString())
                if ((v0_0) && ((!v1_2) && ((v2_0 != null) && (!v2_0.startsWith(BuildConfig.APPLICATION_ID))))) {
                    val v5: String
                    if (v2_0.startsWith("package:")) {
                        v5 = v2_0.substring(8)
                    } else {
                        v5 = v2_0
                    }
                    if (v5 != null) {
                        installSoon(v5)
                    }
                }
            }
            return
        }

        @JvmStatic
        fun onPolicy() {
            var v0: Any? = null
            try {
                v0 = pg
            } catch (__e_v9: Throwable) {
                if (!errd) {
                    errd = true
                    SLog.e("DimDbg: onPolicy异常", __e_v9)
                }
                return
            }
            if (v0 != null) {
                if (!dbg) {
                    dbg = true
                    SLog.i("DimDbg: 已拿到 PowerGroup")
                }
                var v4 = pm
                if (v4 == null) {
                    v4 = Rt.methodByName(v0.javaClass, "getPolicyLocked", 0)
                    if (v4 == null) {
                        return
                    } else {
                        pm = v4
                    }
                }
                try {
                    val v5 = (Rt.invoke(v4, v0, null) as Int)
                    if (v5 != pol) {
                        pol = v5
                        lg("DimDbg: policy=", v5)
                    }
                    if (v5 != 2) {
                        if (dim) {
                            dim = false
                            if ((dimLocked) || (lockNow())) {
                                SLog.i("DimDbg: 半暗发生在锁屏/当前仍锁屏, 不建议临时常亮")
                                return
                            } else {
                                if ((v5 == 3) && (Cfg.appKeep())) {
                                    SLog.i("DimDbg: 半暗中点亮屏幕 → 弹")
                                    txt = "☀"
                                    bmp = null
                                    val v6_12 = main
                                    if (v6_12 == null) {
                                        show(3)
                                        return
                                    } else {
                                        v6_12.post(`Sug$K`())
                                        return
                                    }
                                }
                            }
                        }
                        return
                    } else {
                        dim = true
                        dimLocked = lockNow()
                        return
                    }
                } catch (__e_io: Throwable) {
                }
            } else {
                if (!dbg) {
                    dbg = true
                    SLog.i("DimDbg: pg为空(钩子未触发)")
                }
            }
            return
        }

        @JvmStatic
        fun onScreenOff() {
            var v0_0: android.os.PowerManager.WakeLock? = null
            try {
                v0_0 = keepWL
            } catch (__e_v0: Throwable) {
                return
            }
            if ((v0_0 != null) && (v0_0.isHeld())) {
                v0_0.release()
            }
            keepActive = false
            keepSrc = 0
            dismiss()
            SLog.i("Sug: 息屏，已恢复")
            return
        }

        @JvmStatic
        fun onTorch(p4: String?, p5: Boolean) {
            val was: Boolean
            try {
                was = torchOn
                torchId = p4
                torchOn = p5
            } catch (__e_v0: Throwable) {
                return
            }
            if (!p5) {
                cancelTorchFire()
                if (kind == 1) {
                    dismiss()
                }
            } else {
                if (was) {
                    return
                }
                if (Cfg.sugTorch()) {
                    pkg = null
                    kPkg = null
                    txt = "🔦"
                    bmp = null
                    val v1_2 = ctx
                    if (v1_2 != null) {
                        bmp = circle(torchIcon(Ui.dp(v1_2, 46)), Ui.dp(v1_2, 46))
                    }
                    val v0_0 = main
                    if (v0_0 != null) {
                        cancelTorchFire()
                        val r = `Sug$Torch`()
                        torchPend = r
                        v0_0.postDelayed(r, 5000)
                    } else {
                        show(1)
                    }
                }
            }
            return
        }

        @JvmStatic
        fun cancelTorchFire() {
            try {
                val r = torchPend
                torchPend = null
                if ((r != null) && (main != null)) {
                    main!!.removeCallbacks(r)
                }
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic
        fun onWebUrl(p7: String?) {
            try {
                if (Cfg.sugWeb()) {
                    if (Idle.suppressWebTip(p7)) {
                        return
                    }
                    val fg = fgPkg()
                    if ("com.taobao.taobao" == fg || "com.taobao.idlefish" == fg) {
                        return
                    }
                    val v0_1 = mapPkg(p7)
                    if (v0_1 != null) {
                        if (!linkDup(v0_1, p7)) {
                            val v1_2 = ctx
                            if (v1_2 != null) {
                                val v2 = v1_2.getPackageManager()
                                if (v2.getLaunchIntentForPackage(v0_1) != null) {
                                    var v4_0: android.graphics.Bitmap? = null
                                    val v5_0 = v2.getApplicationIcon(v0_1)
                                    if (v5_0 != null) {
                                        val v6_1 = Ui.dp(v1_2, 96)
                                        v4_0 = iconRound(iconOf(v5_0, v6_1), v6_1)
                                    }
                                    val v5_2 = StringBuilder()
                                    v5_2.append("Web: 匹配到 ")
                                    v5_2.append(v0_1)
                                    SLog.i(v5_2.toString())
                                    showLink(v0_1, p7, v4_0)
                                }
                            }
                        } else {
                            SLog.i("Web: 刚从小窗打开过, 跳过重复气泡")
                            return
                        }
                    } else {
                        var host = ""
                        try {
                            host = android.net.Uri.parse(p7).getHost() ?: ""
                        } catch (ignore: Throwable) {
                        }
                        SLog.r("Web", "Web: 未匹配 host=" + host, 3000L)
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun opaque(p8: android.graphics.Bitmap?): Int {
            var v0 = 0
            try {
                if (p8 != null) {
                    val v1 = p8.getWidth()
                    val v2 = p8.getHeight()
                    var v3 = 0
                    while (v3 < v2) {
                        var v4 = 0
                        while (v4 < v1) {
                            if ((p8.getPixel(v4, v3) ushr 24) > 8) {
                                v0++
                            }
                            v4 += 32
                        }
                        v3 += 32
                    }
                }
            } catch (__e_v1: Throwable) {
                return v0
            }
            return v0
        }

        @JvmStatic
        fun openAsUser(): Boolean {
            var v0_0: android.content.Intent? = null
            try {
                v0_0 = ni
            } catch (__e_v0: Throwable) {
                return false
            }
            if (v0_0 != null) {
                v0_0.addFlags(268435456)
                val v1_1 = ctx
                if (v1_1 != null) {
                    val v2 = notifUserId()
                    if (v2 == 0) {
                        v1_1.startActivity(v0_0)
                        return true
                    } else {
                        return openCrossUser(v2)
                    }
                }
            }
            return false
        }

        @JvmStatic
        fun openCrossUser(p3: Int): Boolean {
            var v0_0: android.content.Intent? = null
            var v1_0: android.content.Context? = null
            try {
                v0_0 = ni
                v1_0 = ctx
            } catch (__e_v0_1: Throwable) {
                SLog.e("Launch: cross-user open failed", __e_v0_1)
                return false
            }
            if ((v0_0 == null) || (v1_0 == null)) {
                return false
            } else {
                FrameworkExt.startActivityAsUser(v1_0, v0_0, FrameworkExt.userHandleOf(p3))
                return true
            }
        }

        @JvmStatic
        private fun openSmall(p4: String?) {
            try {
                if (p4 != null) {
                    var v2 = ctx
                    if (v2 == null) {
                        v2 = Ctx.get()
                        if (v2 == null) {
                            v2 = Cfg.sysContext()
                        } else {
                        }
                    } else {
                    }
                    if (v2 != null) {
                        var v0_0 = v2.getPackageManager().getLaunchIntentForPackage(p4)
                        if (v0_0 == null) {
                            v0_0 = android.content.Intent("android.intent.action.MAIN").addCategory("android.intent.category.LAUNCHER").setPackage(p4)
                        } else {
                        }
                        SLog.i("Clip: 口令气泡小窗打开")
                        FlyH.go(v0_0, p4)
                    }
                }
            } catch (__e_v0_4: Throwable) {
                SLog.e("Clip: openSmall 异常", __e_v0_4)
                return
            }
            return
        }

        @JvmStatic
        fun piBoundsSend(): Boolean {
            var v0: android.app.PendingIntent? = null
            try {
                v0 = pi
            } catch (__e_v2_6: Throwable) {
                SLog.e("piBoundsSend error", __e_v2_6)
                return false
            }
            if (v0 != null) {
                val v1 = ctx
                if (v1 != null) {
                    val v2_9 = v1.getResources().getDisplayMetrics()
                    val v3_0 = v2_9.widthPixels
                    val v4_0 = v2_9.heightPixels
                    val v5_1 = ((v3_0 * 85) / 100)
                    val v6_1 = ((v4_0 * 85) / 100)
                    val v7_1 = ((v3_0 - v5_1) / 2)
                    val v8_1 = ((v4_0 - v6_1) / 2)
                    val sent = FrameworkExt.pendingIntentSendFull(v0, v1, 0, null, null, null, null,
                            android.app.ActivityOptions.makeBasic().setLaunchBounds(
                                    android.graphics.Rect(v7_1, v8_1, (v7_1 + v5_1), (v8_1 + v6_1))).toBundle())
                    SLog.i("Launch: msg PI bounds sent=" + sent)
                    return sent
                }
            }
            return false
        }

        @JvmStatic
        fun piNativeSend(): Boolean {
            var v0: android.app.PendingIntent? = null
            try {
                v0 = pi
            } catch (__e_v0: Throwable) {
                return false
            }
            if (v0 != null) {
                val v1 = ctx
                if (v1 != null) {
                    val sent = FrameworkExt.pendingIntentSend(v0, v1)
                    pi = null
                    SLog.i("Launch: piNativeSend sent=" + sent)
                    return sent
                }
            }
            return false
        }

        @JvmStatic
        fun piSendZoom(): Boolean {
            var v0: android.app.PendingIntent? = null
            try {
                v0 = pi
            } catch (__e_v0: Throwable) {
                return false
            }
            if (v0 != null) {
                val v1 = ctx
                if (v1 != null) {
                    val v2_1 = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(0).toBundle()
                    v2_1.putInt("extra_window_mode", 100)
                    v2_1.putInt("android:activity.windowingMode", 100)
                    val sent = FrameworkExt.pendingIntentSendFull(v0, v1, 0, null, null, null, null, v2_1)
                    pi = null
                    SLog.i("Launch: piSendZoom sent=" + sent)
                    return sent
                }
            }
            return false
        }

        @JvmStatic
        private fun pickPkg(p2: String?): String? {
            try {
                if (p2 != null) {
                    if (!p2.contains("抖音")) {
                        if (!p2.contains("淘宝")) {
                            if (!p2.contains("淘口令")) {
                                if (!p2.contains("京东")) {
                                    if (!p2.contains("拼多多")) {
                                        if (!p2.contains("小红书")) {
                                            if (!p2.contains("快手")) {
                                                if (!p2.contains("微博")) {
                                                    if (!p2.contains("闲鱼")) {
                                                        if (!p2.contains("哔哩哔哩")) {
                                                            if (!p2.contains("B站")) {
                                                                if (p2.contains("夸克")) {
                                                                    return "com.quark.browser"
                                                                }
                                                            } else {
                                                                return "tv.danmaku.bili"
                                                            }
                                                        } else {
                                                            return "tv.danmaku.bili"
                                                        }
                                                    } else {
                                                        return "com.taobao.idlefish"
                                                    }
                                                } else {
                                                    return "com.sina.weibo"
                                                }
                                            } else {
                                                return "com.smile.gifmaker"
                                            }
                                        } else {
                                            return "com.xingin.xhs"
                                        }
                                    } else {
                                        return "com.xunmeng.pinduoduo"
                                    }
                                } else {
                                    return "com.jingdong.app.mall"
                                }
                            } else {
                                return "com.taobao.taobao"
                            }
                        } else {
                            return "com.taobao.taobao"
                        }
                    } else {
                        return "com.ss.android.ugc.aweme"
                    }
                }
            } catch (__e_v0: Throwable) {
                return null
            }
            return null
        }

        @JvmStatic
        fun postMain(p2: Runnable) {
            try {
                android.os.Handler(android.os.Looper.getMainLooper()).post(p2)
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun press() {
            try {
                if (prs) {
                    prs = false
                    val v0_3 = view
                    if (v0_3 != null) {
                        Bar.press(v0_3, false)
                    }
                } else {
                    prs = true
                    val v0_1 = view
                    if (v0_1 != null) {
                        Bar.press(v0_1, true)
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun regAudio() {
            var v0_0: android.content.Context? = null
            try {
                v0_0 = ctx
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null) {
                val v0_2 = (v0_0.getSystemService("audio") as android.media.AudioManager?)
                if (v0_2 != null) {
                    v0_2.registerAudioDeviceCallback(BtCb(), main)
                    SLog.i("Bt: 蓝牙音频监听已注册")
                }
            }
            return
        }

        @JvmStatic
        fun repostTick(p4: `Sug$Tick`) {
            var v0: android.os.Handler? = null
            try {
                v0 = main
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 == null) {
                tickOn = false
            } else {
                var v1_0 = 1000
                if (!Cfg.appKeep()) {
                    v1_0 = 2000
                } else {
                    if (dim) {
                        v1_0 = 250
                    }
                }
                v0.postDelayed(p4, v1_0.toLong())
            }
            return
        }

        @JvmStatic
        fun sameChat(p3: String?): Boolean = sameChat(p3, chatUser, qqUin)

        private fun sameChat(p3: String?, incomingChat: String?, incomingUin: String?): Boolean {
            if (sameChatId(p3, incomingChat, incomingUin)) {
                if (!Hooks.winOpen()) {
                    val v1_1 = Hooks.focusedInfo()
                    if (v1_1 != null) {
                        if (!v1_1.contains("chatting")) {
                            if (v1_1.contains("ChatActivity")) {
                                return true
                            }
                        } else {
                            return true
                        }
                    }
                } else {
                    return true
                }
            }
            return false
        }

        @JvmStatic
        fun isChatPage(cls: String?): Boolean {
            if (cls == null) {
                return false
            }
            val lc = cls.lowercase()
            return lc.contains("chatting") || lc.contains("chatactivity") || lc.contains("chatscreen")
        }

        @JvmStatic
        fun sameChatId(p3: String?): Boolean = sameChatId(p3, chatUser, qqUin)

        @JvmStatic
        fun sameChatId(p3: String?, incomingChat: String?, incomingUin: String?): Boolean {
            val current = curChat ?: return false
            if (curPkg != p3) return false
            val incoming = when (p3) {
                "com.tencent.mm" -> incomingChat
                "com.tencent.mobileqq" -> incomingUin
                else -> return false
            } ?: return false
            return incoming == current
        }

        @JvmStatic
        fun scan(p11: android.graphics.Bitmap?): Boolean {
            var v0_0 = 0
            var v1 = 0
            var v2 = 0
            try {
                v1 = p11!!.getWidth()
                v2 = p11.getHeight()
            } catch (__e_v9: Throwable) {
                return false
            }
            if ((v1 > 0) && (v2 > 0)) {
                var v3 = v1
                var v4 = v2
                var v5 = -1
                var v6 = -1
                var v7 = 0
                val px: IntArray
                try {
                    px = IntArray(v1 * v2)
                    p11.getPixels(px, 0, v1, 0, 0, v1, v2)
                } catch (__e_px: Throwable) {
                    return false
                }
                while (v7 < v2) {
                    val row = (v7 * v1)
                    var v8 = 0
                    while (v8 < v1) {
                        if ((px[row + v8] ushr 24) > 32) {
                            if (v8 < v3) {
                                v3 = v8
                            }
                            if (v8 > v5) {
                                v5 = v8
                            }
                            if (v7 < v4) {
                                v4 = v7
                            }
                            if (v7 > v6) {
                                v6 = v7
                            }
                        }
                        v8 += 3
                    }
                    v7 += 3
                }
                if (v5 >= 0) {
                    bbX1 = v3
                    bbY1 = v4
                    bbX2 = v5
                    bbY2 = v6
                    v0_0 = 1
                }
            }
            return v0_0 != 0
        }

        @JvmStatic
        private fun scheme(p2: String?): String? {
            try {
                if (p2 != null) {
                    if (p2 != "com.ss.android.ugc.aweme") {
                        if (p2 != "com.taobao.taobao") {
                            if (p2 != "com.xingin.xhs") {
                                if (p2 != "com.smile.gifmaker") {
                                    if (p2 != "com.xunmeng.pinduoduo") {
                                        if (p2 != "com.jingdong.app.mall") {
                                            if (p2 != "com.taobao.idlefish") {
                                                if (p2 != "com.sina.weibo") {
                                                    if (p2 != "tv.danmaku.bili") {
                                                        if (p2 == "com.quark.browser") {
                                                            return "quark://"
                                                        }
                                                    } else {
                                                        return "bilibili://"
                                                    }
                                                } else {
                                                    return "sinaweibo://"
                                                }
                                            } else {
                                                return "fleamarket://"
                                            }
                                        } else {
                                            return "openapp.jdmobile://"
                                        }
                                    } else {
                                        return "pinduoduo://"
                                    }
                                } else {
                                    return "kwai://"
                                }
                            } else {
                                return "xhsdiscover://"
                            }
                        } else {
                            return "taobao://"
                        }
                    } else {
                        return "snssdk1128://"
                    }
                }
            } catch (__e_v0: Throwable) {
                return null
            }
            return null
        }

        @JvmStatic
        fun setBubUid(p2: Int) {
            bubUid = if (p2 == 2) activeSnapshot?.notifUid ?: uid else 0
            return
        }

        @JvmStatic
        fun show(p11: Int) {
            if (p11 == 2 && !Cfg.msgMaster()) {
                return
            }
            // 4.0-4295：**链接气泡（kind=4）同应用一律不弹**。
            //   微信里点公众号/小程序时，链接解析出来的归属应用就是微信自己，
            //   气泡只会闪一下（紧接着进入同应用子页 → 收气泡），没有意义。
            //   下面那条"同一应用不弹"的规则把微信/QQ 排除了（为了消息气泡），
            //   这里专门给链接气泡补上，外部链接（归属别的 App/浏览器）不受影响。
            if (p11 == 4) {
                val pk = pkg
                if (pk != null && pk == fgPkg()) {
                    SLog.i("Sug: 同应用链接气泡 → 不弹 kind=4 pkg=" + pk)
                    return
                }
            }
            showKind = p11
            showStamp = android.os.SystemClock.uptimeMillis()
            if (p11 == 2) {
                applyNotificationSnapshot(currentNotificationSnapshot())
            }
            if (Bub.ignoreImeFor(p11) || !imeUp()) {
                fgLog("SugT")
                if (p11 != 1) {
                    val v0_17 = pkg
                    if (v0_17 != null) {
                        val v1_0 = fgPkg()
                        if ((!testBypass) && (v1_0 != null) && ((v0_17 == v1_0) && ((v0_17 != "com.tencent.mm") && (v0_17 != "com.tencent.mobileqq")))) {
                            SLog.i("Sug: 同一应用复制链接,不弹气泡(show)")
                            return
                        }
                    }
                }
                SLog.k("Sug: 输入法不在 → 正常显示气泡")
                val v0_9 = Cfg.gameBlockSug()
                gameDbg(v0_9, isGameFg())
                if (testBypass || !((v0_9) && (isGameFg()))) {
                    if (ctx == null) {
                        return
                    } else {
                        if (shown) {
                            if (Bub.mergedShown() && (p11 != 2)) {
                                SLog.i("Sug: 保留合并气泡，另开 kind=" + p11)
                                shown = false
                                view = null
                            } else if (keepOld(kind, p11)) {
                                return
                            } else {
                                dismiss()
                            }
                        }
                        val v0_15 = ctx ?: return
                        try {
                            val v1_7 = Ui.dp(v0_15, 46)
                            var v2_8: android.widget.TextView? = null
                            try {
                                v2_8 = android.widget.TextView(v0_15)
                            } catch (__e_v2_0: Throwable) {
                                SLog.e("Sug: 显示异常", __e_v2_0)
                                return
                            }
                            try {
                                val opX = if (bmp == null) -1 else opaque(bmp!!)
                                SLog.r("bmp-op", "Sug: bmp opaque=" + opX + " kind=" + p11
                                        + " pkg=" + pkg, 1000L)
                                val need = (p11 != 3) && (opX < 4)
                                if (need) {
                                    val pkgX = pkg
                                    val ctxX = ctx
                                    if ((pkgX != null) && (ctxX != null)) {
                                        val szX = Ui.dp(ctxX, 46)
                                        val adX = ctxX.getPackageManager().getApplicationIcon(pkgX)
                                        val bmX = circleFitIcon(adX, szX)
                                        if (bmX != null) {
                                            bmp = bmX
                                            // 兜底换上有效图标后必须同步回当前快照：
                                            // Bub.attach(snapshot) 用的是快照里的 bmp，
                                            // 不同步的话刚开机（大图标加载失败→透明位图）时圆圈就没图标
                                            if (p11 == 2) {
                                                activeSnapshot = activeSnapshot?.copy(bmp = bmX)
                                            }
                                        }
                                        SLog.i("Sug: bmp 兜底 pkg=" + pkgX
                                                + " icon=" + (adX != null) + " bmp=" + (bmX != null))
                                    }
                                }
                            } catch (tbx: Throwable) {
                                SLog.e("Sug: bmp 兜底异常", tbx)
                            }
                            if (bmp == null) {
                                v2_8!!.setText(txt)
                                v2_8.setTextSize(22.0f)
                                v2_8.setGravity(17)
                                v2_8.setTextColor(Ui.adaptText(-13421779))
                                v2_8.setBackground(Ui.bg(-218103809, v1_7.toFloat()))
                            } else {
                                var v3_14: android.graphics.Bitmap? = null
                                v2_8!!.setText("")
                                val v3_13 = bmp
                                val vWxQq = ("com.tencent.mm" == pkg)
                                        || ("com.tencent.mobileqq" == pkg)
                                if ((p11 == 2) && vWxQq) {
                                    v3_14 = badgeApp(circle(v3_13, v1_7), v1_7)
                                } else if (v3_13!!.getWidth() == v1_7) {
                                    v3_14 = v3_13
                                } else {
                                    v3_14 = circleFitIcon(
                                            android.graphics.drawable.BitmapDrawable(v0_15.getResources(), v3_13),
                                            v1_7)
                                    if (v3_14 == null) {
                                        v3_14 = iconRound(v3_13, v1_7)
                                    }
                                }
                                v2_8.setBackground(android.graphics.drawable.BitmapDrawable(v3_14))
                            }
                            val v3_17 = android.view.WindowManager.LayoutParams()
                            v3_17.type = 2003
                            v3_17.flags = 40
                            v3_17.format = 1
                            applyPos(v3_17)
                            if (p11 != 2) {
                                // 编辑器保存/预览的是 46dp 圆本身，而窗口外面还有 6dp 透明 pad；
                                // 窗口整体往里收 pad，可见圆才和"气泡位置"里设置的点完全重合。
                                val padS = Ui.dp(v0_15, 6)
                                v3_17.x -= padS
                                v3_17.y -= padS
                            }
                            v3_17.width = v1_7
                            v3_17.height = v1_7
                            // Aicy 建议改成通知气泡同款玻璃泡：圆形显示、不展开信息。
                            if (p11 != 2 && Bub.attachSuggestion(v2_8!!, v3_17, p11)) {
                                hideBanner()
                                shown = true
                                kind = p11
                                view = null
                                setBubUid(p11)
                                startFgWatch()
                                SLog.i("Sug: 建议气泡改用合并气泡样式 kind=" + p11)
                                return
                            }
                            v2_8!!.setOnTouchListener(`Sug$C1`())
                            SLog.i("Sug: bubble win type=2003")
                            wm!!.addView(v2_8, v3_17)
                            winViews.add(v2_8)
                            val bubV = v2_8
                            val wantX = v3_17.x
                            val wantY = v3_17.y
                            bubV.postDelayed(object : Runnable {
                                override fun run() {
                                    try {
                                        val p = IntArray(2)
                                        bubV.getLocationOnScreen(p)
                                        val w = IntArray(2)
                                        bubV.getLocationInWindow(w)
                                        SLog.i("Sug: bubble actual=" + p[0] + "," + p[1]
                                                + " win=" + w[0] + "," + w[1]
                                                + " inset=" + (p[0] - w[0]) + "," + (p[1] - w[1])
                                                + " want=" + wantX + "," + wantY
                                                + " d=" + (p[0] - wantX) + "," + (p[1] - wantY))
                                    } catch (ignore: Throwable) {
                                    }
                                }
                            }, 800)
                            Bar.jelly(v2_8)
                            view = v2_8
                            showBanner(v0_15, v3_17, p11)
                            shown = true
                            kind = p11
                            setBubUid(p11)
                            val v3_1 = main
                            if (v3_1 != null) {
                                var v5_1 = 0
                                cancelTimer()
                                if (p11 != 1) {
                                    val v4_1 = `Sug$C3`()
                                    timer = v4_1
                                    if (p11 != 2) {
                                        v5_1 = 3000
                                    } else {
                                        v5_1 = 5000
                                    }
                                    v3_1.postDelayed(v4_1, v5_1.toLong())
                                }
                            }
                            val v3_4 = StringBuilder("Sug: 气泡已显示 kind=")
                            v3_4.append(p11)
                            SLog.i(v3_4.toString())
                            if (p11 == 2) {
                                Bub.attach(activeSnapshot)
                            }
                            startFgWatch()
                            return
                        } catch (__e_v1: Throwable) {
                            SLog.e("Sug: 显示异常", __e_v1)
                            return
                        }
                    }
                } else {
                    SLog.k("Sug: 游戏模式生效(" + gameFgPkg + "), 屏蔽建议")
                    return
                }
            } else {
                pendOn = true
                pendKind = p11
                pendingSnapshot = if (p11 == 2) activeSnapshot else null
                SLog.k("Sug: 输入法在 → 气泡先挂起, 收起后显示")
                return
            }
        }

        private fun show2(
            p7: String?,
            p8: String?,
            p9: android.graphics.Bitmap?,
            notifUid: Int,
            click: NotificationClick
        ) {
            if (p7 != null) {
                val v1_5 = fgPkg()
                var fuS = fgTaskUser(p7)
                if (fuS < 0) {
                    fuS = Hooks.focusedUserId()
                }
                if ((v1_5 != null) && p7 == v1_5
                        && (fuS == notifUserIdFor(notifUid))) {
                    val v2_4 = StringBuilder()
                    v2_4.append("Sug: 同一应用复制链接,不弹气泡 ")
                    v2_4.append(p7)
                    v2_4.append(" fu=")
                    v2_4.append(Hooks.focusedUserId())
                    v2_4.append(" nu=")
                    v2_4.append(notifUserIdFor(notifUid))
                    SLog.i(v2_4.toString())
                    return
                }
            }
            val snapshot = NotificationSnapshot(
                p7!!,
                p8!!,
                p9!!,
                notifUid,
                notifUserIdFor(notifUid),
                p7,
                click.chatUser,
                click.qqUin,
                click.qqType,
                click.ni?.let { android.content.Intent(it) },
                click.pi
            )
            main?.post(`Sug$S`(snapshot))
        }

        private fun currentNotificationSnapshot(): NotificationSnapshot {
            val currentUid = uid
            return NotificationSnapshot(
                pkg,
                txt,
                bmp,
                currentUid,
                notifUserIdFor(currentUid),
                pkg,
                kChat,
                kUin,
                kType,
                kNi?.let { android.content.Intent(it) },
                kPi
            )
        }

        @JvmStatic
        fun applyNotificationSnapshot(snapshot: NotificationSnapshot) {
            activeSnapshot = snapshot
            pkg = snapshot.pkg
            txt = snapshot.txt
            bmp = snapshot.bmp
            uid = snapshot.notifUid
            bubbleUser = snapshot.bubbleUser
            bubUid = snapshot.notifUid
            kPkg = snapshot.kPkg
            kChat = snapshot.kChat
            kUin = snapshot.kUin
            kType = snapshot.kType
            kNi = snapshot.kNi?.let { android.content.Intent(it) }
            kPi = snapshot.kPi
            kUid = snapshot.notifUid
            chatUser = snapshot.kChat
            qqUin = snapshot.kUin
            qqType = snapshot.kType
            ni = snapshot.kNi?.let { android.content.Intent(it) }
            pi = snapshot.kPi
        }

        @JvmStatic
        fun resumePending(k: Int, snapshot: NotificationSnapshot?) {
            if (k == 2 && snapshot != null) {
                applyNotificationSnapshot(snapshot)
            }
            show(k)
        }

        @JvmStatic
        fun showBanner(p13: android.content.Context, p14: android.view.WindowManager.LayoutParams, p15: Int) {
            val v5_0 = pkg
            val v6_0 = fgPkg()
            val v7_19 = StringBuilder()
            v7_19.append("Sug DBG pkg=")
            v7_19.append(v5_0)
            v7_19.append(" fg=")
            v7_19.append(v6_0)
            v7_19.append(" eq=")
            var v8_4 = false
            if ((v5_0 != null) && (v6_0 != null)) {
                v8_4 = v5_0 == v6_0
            }
            v7_19.append(v8_4)
            SLog.i(v7_19.toString())
            val v0_0 = pkg
            if (v0_0 != null) {
                val v1_1 = fgPkg()
                var fuB = fgTaskUser(v1_1)
                if (fuB < 0) {
                    fuB = Hooks.focusedUserId()
                }
                if ((v1_1 != null) && v0_0 == v1_1
                        && (fuB == notifUserId())) {
                    val v2_1 = StringBuilder()
                    v2_1.append("Sug: 同一应用复制链接,不弹气泡 ")
                    v2_1.append(v0_0)
                    SLog.i(v2_1.toString())
                    return
                }
            }
            try {
                hideBanner()
                val v0_3 = StringBuilder()
                v0_3.append("Sug: banner enter kind=")
                v0_3.append(p15)
                v0_3.append(" txt=")
                v0_3.append(txt)
                SLog.i(v0_3.toString())
            } catch (__e_v0_1: Throwable) {
                SLog.e("Sug: banner 异常", __e_v0_1)
                return
            }
            if (p15 == 2) {
                val v1_6 = txt
                if ((v1_6 != null) && ((v1_6.length >= 1) && (infoOn()))) {
                    val v2_9 = wm
                    if (v2_9 != null) {
                        val v3_3 = android.widget.TextView(p13)
                        v3_3.setText(v1_6)
                        v3_3.setTextSize(2, 15.0f)
                        val v6_1 = v3_3.getPaint().measureText(v1_6).toInt()
                        val v5_2 = (((android.util.TypedValue.applyDimension(2, 15.0f, p13.getResources().getDisplayMetrics()) * 7f).toInt()) + (Ui.dp(p13, 11) + Ui.dp(p13, 11))) + Ui.dp(p13, 1)
                        v3_3.setMaxWidth(v5_2)
                        v3_3.setEllipsize(android.text.TextUtils.TruncateAt.END)
                        val v7_1 = StringBuilder()
                        v7_1.append("Sug: banner tw=")
                        v7_1.append(v6_1)
                        v7_1.append(" max=")
                        v7_1.append(v5_2)
                        SLog.i(v7_1.toString())
                        val v8_3 = v1_6.length
                        if (v8_3 > 7) {
                            val v10_1 = android.text.SpannableString(v1_6)
                            v10_1.setSpan(android.text.style.RelativeSizeSpan(0.92f), 7, v8_3, 33)
                            v3_3.setText(v10_1)
                        }
                        v3_3.setSingleLine(false)
                        v3_3.setMaxLines(2)
                        v3_3.setGravity(17)
                        v3_3.setTextColor(Ui.adaptText(-1))
                        v3_3.setBackground(Ui.bg(-870704614, Ui.dp(p13, 12).toFloat()))
                        v3_3.setPadding(Ui.dp(p13, 11), Ui.dp(p13, 4), Ui.dp(p13, 11), Ui.dp(p13, 4))
                        v3_3.setOnTouchListener(`Sug$C1`())
                        val v7_16 = android.view.WindowManager.LayoutParams()
                        v7_16.type = 2003
                        v7_16.flags = 40
                        v7_16.format = 1
                        v7_16.width = -2
                        v7_16.height = Ui.dp(p13, 46)
                        applyPos(v7_16)
                        val v8_16 = p13.getResources().getDisplayMetrics().widthPixels
                        v3_3.measure(0, 0)
                        val v9_2 = v3_3.getMeasuredWidth()
                        var v10_3 = (Ui.dp(p13, 52) + p14.x)
                        if (((v10_3 + v9_2) + Ui.dp(p13, 4)) > v8_16) {
                            v10_3 = ((p14.x - v9_2) - Ui.dp(p13, 6))
                            val v11_11 = Ui.dp(p13, 4)
                            if (v10_3 < v11_11) {
                                v10_3 = v11_11
                            }
                        }
                        v7_16.x = v10_3
                        val v11_13 = StringBuilder()
                        v11_13.append("Sug: banner span x=")
                        v11_13.append(v10_3)
                        v11_13.append(" mw=")
                        v11_13.append(v9_2)
                        v11_13.append(" sw=")
                        v11_13.append(v8_16)
                        v11_13.append(" bx=")
                        v11_13.append(p14.x)
                        SLog.i(v11_13.toString())
                        v2_9.addView(v3_3, v7_16)
                        winViews.add(v3_3)
                        SLog.i("Sug: banner ok")
                        banner = v3_3
                    }
                }
            }
            return
        }

        @JvmStatic
        fun showHint() {
            var v0_0: android.view.WindowManager? = null
            try {
                v0_0 = wm
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null) {
                val v1_0 = ctx
                if (v1_0 != null) {
                    hideHint()
                    val v2_1 = android.widget.TextView(v1_0)
                    v2_1.setText("屏幕常亮已临时开启\n离开应用后恢复自动锁屏")
                    v2_1.setTextSize(0, 28.0f)
                    v2_1.setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                    v2_1.setTextColor(Ui.adaptText(-16777216))
                    v2_1.setGravity(17)
                    v2_1.setBackground(Ui.bg(if (Ui.night()) 0x33FFFFFF.toInt() else -1711276033, Ui.dp(v1_0, 14).toFloat()))
                    Ui.pad(v2_1, 8, 6, 8, 6)
                    v2_1.measure(0, 0)
                    val v4_8 = ((v1_0.getResources().getDisplayMetrics().widthPixels - v2_1.getMeasuredWidth()) / 2)
                    var v5_2 = bubY()
                    val v7_0 = view
                    if (v7_0 != null) {
                        val v8_1 = IntArray(2)
                        v7_0.getLocationOnScreen(v8_1)
                        v5_2 = (v8_1[1] + ((v7_0.getHeight() - v2_1.getMeasuredHeight()) / 2))
                    }
                    val v6_2 = android.view.WindowManager.LayoutParams()
                    v6_2.type = 2003
                    v6_2.flags = 296
                    v6_2.format = 1
                    v6_2.width = -2
                    v6_2.height = -2
                    v6_2.gravity = 8388659
                    v6_2.x = v4_8
                    v6_2.y = v5_2
                    v0_0.addView(v2_1, v6_2)
                    winViews.add(v2_1)
                    hintV = v2_1
                    val v0_1 = main
                    if (v0_1 != null) {
                        v0_1.postDelayed(`Sug$H`(), 6000)
                    }
                }
            }
            return
        }

        @JvmStatic
        fun showInstall(p2: String?, p3: android.graphics.Bitmap?) {
            val v0 = main
            if (v0 != null) {
                v0.post(`Sug$I`(p2!!, p3!!))
            }
            return
        }

        /** 每条链接单独匹配应用：文本映射 → 文本给出的包 → 浏览器。 */
        @JvmStatic
        fun resolveLinkPkg(url: String, hintPkg: String?): String? {
            val c = ctx ?: Cfg.sysContext() ?: return hintPkg
            val pm = c.packageManager
            var pkg = mapPkg(url)
            if (pkg != null && pm.getLaunchIntentForPackage(pkg) == null) pkg = null
            if (pkg == null) pkg = hintPkg?.takeIf { pm.getLaunchIntentForPackage(it) != null }
            if (pkg == null && Cfg.sugBrowser()) pkg = browserPkg(pm)
            return pkg
        }

        /** 链接在气泡里显示的短文本：域名 + 路径。 */
        @JvmStatic
        fun prettyLink(url: String): String = runCatching {
            val u = android.net.Uri.parse(url)
            val host = u.host ?: return url
            val path = u.encodedPath ?: ""
            val q = if (u.query.isNullOrEmpty()) "" else "?\u2026"
            host + path + q
        }.getOrDefault(url)

        /** 打开用户选中的链接（链接列 / 选择框共用）。 */
        @JvmStatic
        fun openPicked(url: String, hintPkg: String?) {
            val c = ctx ?: Cfg.sysContext() ?: return
            val pkg = resolveLinkPkg(url, hintPkg)
            linkGuardPkg = pkg
            linkGuardUrl = url
            linkGuardAt = System.currentTimeMillis()
            if (pkg != null) {
                lurl = url
                launch(pkg)
                return
            }
            runCatching {
                val i = android.content.Intent(
                    android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)
                )
                i.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(i)
            }.onFailure { SLog.e("Sug: 直接打开链接失败", it) }
        }

        @JvmStatic
        fun showLink(p2: String?, p3: String?, p4: android.graphics.Bitmap?) {
            showLink(p2, p3, p4, null)
        }

        @JvmStatic
        fun showLink(
            p2: String?, p3: String?, p4: android.graphics.Bitmap?,
            links: java.util.ArrayList<String>?
        ) {
            val v0 = main
            if (v0 != null) {
                v0.post(`Sug$L`(p2, p3, p4, links))
            }
            return
        }

        @JvmStatic
        fun showMusic(p2: String?, p3: android.graphics.Bitmap?) {
            val v0 = main
            if (v0 != null) {
                v0.post(`Sug$M`(p2, p3))
            }
            return
        }

        @JvmStatic
        fun startTick() {
            try {
                if (!tickOn) {
                    val v0 = main
                    if (v0 != null) {
                        tickOn = true
                        v0.post(`Sug$Tick`())
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun tick() {
            try {
                onPolicy()
                appKeepTick()
                ZoomGate.trimExternal()
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun torchFire() {
            torchPend = null
            try {
                val torchOk = (kind == 0)
                        || (Bub.mergedShown() && (kind == 2))
                if ((torchOn) && torchOk && (ctx != null)) {
                    pkg = null
                    kPkg = null
                    SLog.k("Sug: 手电筒开启满 5 秒, 弹气泡")
                    txt = "🔦"
                    bmp = circle(torchIcon(Ui.dp(ctx!!, 46)), Ui.dp(ctx!!, 46))
                    show(1)
                }
            } catch (__e___ex: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun torchIcon(p6: Int): android.graphics.Bitmap? {
            var v0 = ticon
            if (v0 == null) {
                v0 = drawTorchIcon(p6)
                ticon = v0
            }
            return v0
        }

        @JvmStatic
        fun useBubUid() {
            uid = bubUid
            return
        }

        @JvmStatic
        fun vib(p6: Int) {
            try {
                if (Cfg.vibOn()) {
                    if (p6 != 0) {
                        val v2 = vibAmp(p6)
                        val v3 = vibDurMs(p6)
                        val v0_3 = ctx
                        if (v0_3 != null) {
                            val v0_0 = v0_3.getSystemService("vibrator")
                            if (v0_0 is android.os.Vibrator) {
                                (v0_0 as android.os.Vibrator).vibrate(android.os.VibrationEffect.createOneShot(v3.toLong(), v2))
                                val v1_4 = StringBuilder()
                                v1_4.append("Sug: vib ok lv=")
                                v1_4.append(p6)
                                v1_4.append(" amp=")
                                v1_4.append(v2)
                                v1_4.append(" dur=")
                                v1_4.append(v3)
                                SLog.i(v1_4.toString())
                            } else {
                                SLog.i("Sug: vib skip no-vibrator")
                                return
                            }
                        } else {
                            SLog.i("Sug: vib skip ctx=null")
                            return
                        }
                    }
                    return
                } else {
                    return
                }
            } catch (__e_v0_2: Throwable) {
                SLog.e("Sug: vib error", __e_v0_2)
                return
            }
        }

        @JvmStatic
        fun vibAmp(p1: Int): Int = Cfg.sysHapticAmp()

        @JvmStatic
        fun vibDurMs(p1: Int): Int = (((p1 * 28) / 100) + 12)

        @JvmStatic
        fun vibObj(p10: Any?) {
            try {
                if (p10 != null) {
                    val v1 = Cfg.flyVibLevel()
                    if (v1 != 0) {
                        val v2 = vibAmp(v1)
                        var v3_0 = (vibDurMs(v1) * 2)
                        if (v3_0 < 30) {
                            v3_0 = 30
                        }
                        val v5_1 = StringBuilder()
                        v5_1.append("VibObj: lv=")
                        v5_1.append(v1)
                        v5_1.append(" amp=")
                        v5_1.append(v2)
                        v5_1.append(" dur=")
                        v5_1.append(v3_0)
                        SLog.r("r-vibobj", v5_1.toString(), 1000L)
                        var v0 = 0
                        val v4_1 = android.os.VibrationEffect.createOneShot(v3_0.toLong(), v2)
                        if (v4_1 != null) {
                            val v5_4 = arrayOf<Class<*>>(android.os.VibrationEffect::class.java)
                            val v5_5 = p10.javaClass.getMethod("vibrate", *v5_4)
                            val v6_6 = arrayOf<Any?>(v4_1)
                            v5_5.invoke(p10, *v6_6)
                            SLog.r("r-vibobj-ok", "VibObj: VibrationEffect ok", 1000L)
                            v0 = 1
                        }
                        if (v0 == 0) {
                            SLog.i("VibObj: fallback vibrate(long)")
                            val v5_9 = arrayOf<Class<*>>(java.lang.Long.TYPE)
                            val v5_10 = p10.javaClass.getMethod("vibrate", *v5_9)
                            val v6_10 = arrayOf<Any?>(java.lang.Long.valueOf(v3_0.toLong()))
                            v5_10.invoke(p10, *v6_10)
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun word(p6: android.content.Context?, p7: String?) {
            var v1_0: android.content.pm.PackageManager? = null
            try {
                v1_0 = p6!!.getPackageManager()
            } catch (__e_v0: Throwable) {
                return
            }
            if (v1_0.getLaunchIntentForPackage("com.ss.android.ugc.aweme") == null) {
                SLog.i("Clip2: 抖音 launchIntent 为空(未安装/被禁用)")
            } else {
                val v3_0 = Ui.dp(p6, 96)
                try {
                    val v4 = v1_0.getApplicationIcon("com.ss.android.ugc.aweme")
                    var v5_0: android.graphics.Bitmap? = null
                    if (v4 == null) {
                        v5_0 = iconRound(iconOf(v4, v3_0), v3_0)
                    }
                    showLink("com.ss.android.ugc.aweme", p7, v5_0)
                    SLog.i("Clip2: showLink 已调用")
                    SLog.flushNow()
                    val v1_2 = StringBuilder()
                    v1_2.append("Clip: 口令 -> 抖音气泡 len=")
                    v1_2.append(p7!!.length)
                    SLog.i(v1_2.toString())
                } catch (__e_io: Throwable) {
                }
            }
            return
        }

        @JvmStatic
        fun hasClone(pkg: String?): Boolean {
            try {
                if ((pkg == null) || pkg.isEmpty()) {
                    return false
                }
                var c = ctx
                if (c == null) {
                    c = Cfg.sysContext()
                }
                if (c == null) {
                    return false
                }
                val pm = c.getPackageManager()
                val m = android.content.pm.PackageManager::class.java.getMethod(
                        "getApplicationInfoAsUser", String::class.java, Integer.TYPE, android.os.UserHandle::class.java)
                m.invoke(pm, pkg, 0, FrameworkExt.userHandleOf(999))
                return true
            } catch (t: Throwable) {
                return false
            }
        }

        @JvmStatic
        fun zoomOpen(p9: android.content.Intent?): Boolean {
            try {
                if (ctx == null) {
                    return false
                } else {
                    var tp = p9!!.getPackage()
                    if (tp == null) {
                        val cn = p9.getComponent()
                        if (cn != null) {
                            tp = cn.getPackageName()
                        }
                    }
                    val clone = hasClone(tp)
                    val caller = if (clone) tp else "com.coloros.smartsidebar"
                    if (clone) {
                        SLog.i("Sug: zoomOpen 分身 -> zoomOpenAs 统一调度 " + tp)
                        return zoomOpenAs(p9, notifUserId())
                    }
                    if (!clone) {
                        SLog.i("Sug: zoomOpen 统一入口 FlyH.go -> " + tp)
                        p9.addFlags(268435456)
                        p9.addFlags(32)
                        FlyH.go(p9, tp!!)
                        return true
                    }
                    return false
                }
            } catch (__e_v0_1: Throwable) {
                SLog.e("zoomOpen error", __e_v0_1)
                return false
            }
        }

        @JvmStatic
        fun zoomOpenAs(p8: android.content.Intent?, p9: Int): Boolean {
            try {
                var tp = if (p8 == null) null else p8.getPackage()
                if (tp == null && p8 != null && p8.getComponent() != null) {
                    tp = p8.getComponent()!!.getPackageName()
                }
                if (tp == null) {
                    return false
                }
                val fi = p8
                val fu = p9
                SLog.i("Sug: zoomOpenAs 统一调度 -> " + tp + " u=" + fu)
                ZoomGate.request(tp, fu, object : ZoomGate.Opener {
                    override fun open() {
                        zoomOpenAsNow(fi, fu)
                    }
                })
                return true
            } catch (t: Throwable) {
                SLog.e("Sug: zoomOpenAs 包装异常", t)
                return false
            }
        }

        @JvmStatic
        fun zoomOpenAsNow(p8: android.content.Intent?, p9: Int): Boolean {
            try {
                if ((ctx != null) && (p8 != null)) {
                    val v3_0 = android.app.ActivityOptions.makeBasic()
                    v3_0.setLaunchDisplayId(0)
                    val v3_1 = v3_0.toBundle()
                    v3_1.putInt("extra_window_mode", 100)
                    v3_1.putInt("android:activity.windowingMode", 100)
                    val v4_2 = arrayOf<Any?>(p8, v3_1, java.lang.Integer.valueOf(p9), "com.coloros.smartsidebar")
                    val v5_6 = Class.forName("com.oplus.zoomwindow.OplusZoomWindowManager")
                    val v6_4 = Rt.invoke(Rt.methodByName(v5_6, "getInstance", 0), null, null)
                    if (v6_4 != null) {
                        val v7_3 = Rt.methodByName(v5_6, "startZoomWindow", 4)
                        if (v7_3 != null) {
                            val v4_3 = Rt.invoke(v7_3, v6_4, v4_2)
                            if (ZoomGate.zoomRetOk(v4_3)) {
                                SLog.i("Sug: zoomOpenAs ok ret=" + java.lang.String.valueOf(v4_3))
                                return true
                            }
                            SLog.i("Sug: zoomOpenAs 被拒 ret=" + java.lang.String.valueOf(v4_3))
                        }
                    }
                }
            } catch (__e_v4_9: Throwable) {
                SLog.e("Sug: zoomOpenAs 失败", __e_v4_9)
                return false
            }
            return false
        }

    }
}
