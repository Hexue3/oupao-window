package com.oupao.wiz

import java.util.ArrayList

/**
 * 名称：Pay —— 聚合支付的 4 个动作，以及「支付小窗」的识别状态
 *
 * 进程/调用方：system_server（扇形/PayPanel/工具页取标签，ContactBar 判断是否出条）
 * 关键点：支付动作通过 ColorOS 侧边栏工具启动，启动时记下目标包和当前 task；
 *         下一个同包的小窗（且不是启动前的旧 task）底部就显示 4 个支付功能。
 *         所有状态都是 @Volatile 且跨线程读写，状态变更靠 gen 递增通知外部。
 *
 * 扇形/PayPanel/工具页只从这里取标签，避免三处各写一份。
 */
object Pay {

    /** 基础动作（主应用） */
    private val MAIN = arrayOf(
        "wechat_paycode", "wechat_scan", "alipay_paycode", "alipay_scan"
    )
    /** 二级页最多显示 4 项 */
    private const val MAX_SLOTS = 4
    private const val PKG_WX = "com.tencent.mm"
    private const val PKG_ALI = "com.eg.android.AlipayGphone"
    private const val TTL_MS = 5L * 60L * 1000L
    private const val SKIP_OLD_TASK_MS = 5000L

    // ===== 4.0-4310：分身支持 =====
    // 别名编码：`wechat_paycode`（主）/ `wechat_paycode@999`（分身 999）
    @JvmStatic
    fun uidOf(alias: String?): Int =
        alias?.substringAfterLast('@', "")?.toIntOrNull() ?: 0

    @JvmStatic
    fun baseOf(alias: String?): String? = alias?.substringBefore('@')

    @JvmStatic
    fun isClone(alias: String?): Boolean = uidOf(alias) > 0

    @JvmStatic
    fun aliasOf(base: String, uid: Int): String = if (uid > 0) "$base@$uid" else base

    /** 设置项里用的动态键（每个用户一套） */
    @JvmStatic
    fun cfgKey(base: String, uid: Int): String =
        if (uid > 0) "oupao_pay_${base}@$uid" else "oupao_pay_$base"

    /** 分身用户列表缓存（数据来自模块已有的 `clones` 列表，10 秒） */
    private val cloneCache = HashMap<String, Array<Int>>()
    private val cloneAt = HashMap<String, Long>()

    /**
     * 从模块自己的分身列表 `clones` 里取该包的分身用户。
     *
     * 这份列表由 `FlyH.cloneScan()` 在 system_server 里扫好（格式
     * `名称\u0001包名#Activity#userId`，多条换行拼接），"更多应用"/引索条都靠它，
     * 也是模块里唯一已经验证能列出分身的数据源。
     */
    private fun cloneUsersFromList(pkg: String): Array<Int> {
        val s = runCatching { Cfg.ggetC(Cfg.sysContext(), "clones") }.getOrNull().orEmpty()
        if (s.isEmpty()) return arrayOf()
        val set = LinkedHashSet<Int>()
        for (line in s.split('\n')) {
            if (line.isBlank()) continue
            val parts = line.split('#')
            if (parts.size < 3) continue
            var p = parts[0]
            if (p.contains('\u0001')) p = p.substringAfter('\u0001')
            if (p.trim() != pkg) continue
            val uid = parts[parts.size - 1].trim().toIntOrNull() ?: continue
            if (uid > 0) set.add(uid)
        }
        val arr = set.toTypedArray()
        arr.sort()
        return arr
    }

    @JvmStatic
    fun cloneUsers(pkg: String): Array<Int> {
        val now = android.os.SystemClock.uptimeMillis()
        val at = cloneAt[pkg] ?: 0L
        if (now - at < 10_000L) {
            val c = cloneCache[pkg]
            if (c != null) return c
        }
        // 只认模块已有的分身列表（`FlyH.cloneScan` 生成），不再自己枚举用户
        val arr = cloneUsersFromList(pkg)
        SLog.i("Pay: cloneUsers pkg=" + pkg + " -> " + arr.toList())
        cloneCache[pkg] = arr
        cloneAt[pkg] = now
        return arr
    }

    /** 某个动作是否开启（主应用走老开关，分身走动态键） */
    @JvmStatic
    fun isEnabled(alias: String): Boolean {
        val base = baseOf(alias) ?: return false
        val uid = uidOf(alias)
        if (uid == 0) {
            return when (base) {
                "wechat_paycode" -> Cfg.payWechatPaycode()
                "wechat_scan" -> Cfg.payWechatScan()
                "alipay_paycode" -> Cfg.payAlipayPaycode()
                "alipay_scan" -> Cfg.payAlipayScan()
                else -> false
            }
        }
        return Cfg.getInt(cfgKey(base, uid), 0) == 1
    }

    @JvmStatic
    fun setEnabled(alias: String, on: Boolean) {
        val base = baseOf(alias) ?: return
        val uid = uidOf(alias)
        // ★ 必须用 Cfg.save（prefs + 广播），不能用 gset —— gset 只写 Settings.Global
        //   且会再加一层 oupao_ 前缀，读的是 prefs，写完等于没写（主应用开关点不动就是这个）。
        if (uid == 0) {
            when (base) {
                "wechat_paycode" -> Cfg.save(Cfg.K_PAY_WECHAT_PAYCODE, on)
                "wechat_scan" -> Cfg.save(Cfg.K_PAY_WECHAT_SCAN, on)
                "alipay_paycode" -> Cfg.save(Cfg.K_PAY_ALIPAY_PAYCODE, on)
                "alipay_scan" -> Cfg.save(Cfg.K_PAY_ALIPAY_SCAN, on)
            }
            return
        }
        Cfg.save(cfgKey(base, uid), on)
    }

    /**
     * 4.0-4318：支付动作图标（分身项在右下角画**分身角标**，不再靠文案标注）。
     *
     * @param sizePx 目标像素尺寸（0 = 用 96dp）
     */
    private val iconCache = HashMap<String, android.graphics.drawable.Drawable>()
    private val iconAt = HashMap<String, Long>()

    @JvmStatic
    fun icon(ctx: android.content.Context?, alias: String?, sizePx: Int): android.graphics.drawable.Drawable? {
        if (ctx == null || alias == null) return null
        val s = if (sizePx > 0) sizePx else (96 * ctx.resources.displayMetrics.density).toInt()
        val key = alias + "@" + s
        val now = android.os.SystemClock.uptimeMillis()
        val at = iconAt[key] ?: 0L
        if (now - at < 30_000L) {
            val c = iconCache[key]
            if (c != null) return c
        }
        val base = baseOf(alias) ?: return null
        val d = Tools.drawable(ctx, "tool#$base") ?: return null
        val uid = uidOf(alias)
        val out: android.graphics.drawable.Drawable? = if (uid <= 0) {
            val c = Sug.circleFitIcon(d, s)
            if (c != null) android.graphics.drawable.BitmapDrawable(ctx.resources, c) else d
        } else {
            composeBadged(ctx, d, s, uid)
        }
        if (out != null) {
            if (iconCache.size > 64) { iconCache.clear(); iconAt.clear() }
            iconCache[key] = out
            iconAt[key] = now
        }
        return out
    }

    /**
     * 4.0-4320：图形 + **系统原生分身角标**。
     *
     * 直接把角标贴在整张方形位图上会被画布边缘裁掉（小尺寸尤其明显），
     * 这里把图形缩到 82% 居中、角标取 40% 并留 2% 边距，
     * 角标大小与「更多应用/菜单」里分身应用的比例一致，且完整可见。
     */
    private fun composeBadged(
        ctx: android.content.Context,
        src: android.graphics.drawable.Drawable,
        s: Int,
        uid: Int
    ): android.graphics.drawable.Drawable? {
        return try {
            val out = android.graphics.Bitmap.createBitmap(s, s, android.graphics.Bitmap.Config.ARGB_8888)
            val cv = android.graphics.Canvas(out)
            // ★ 图形保持满幅（和普通图标一样大），角标画在右下角；
            //   扇形对分身项已经不再裁圆（ensureBmp 原样使用位图），所以角标不会被裁。
            val glyph = Sug.circleFitIcon(src, s)
            if (glyph != null) {
                cv.drawBitmap(glyph, 0f, 0f, null)
            } else {
                src.setBounds(0, 0, s, s)
                src.draw(cv)
            }
            val bd = Sug.nativeCloneBadge(uid)
            if (bd != null) {
                val bs = Math.max(8, (s * 0.40f).toInt())
                val inset = Math.max(1, (s * 0.03f).toInt())
                // ★ 先把角标单独画进 bs×bs 的位图再贴：部分 Oplus 角标 drawable 不遵守
                //   setBounds（按 intrinsic 尺寸画），直接 draw 到主画布会超出边界 → 看起来被裁。
                val bb = android.graphics.Bitmap.createBitmap(bs, bs, android.graphics.Bitmap.Config.ARGB_8888)
                val bc = android.graphics.Canvas(bb)
                bd.setBounds(0, 0, bs, bs)
                bd.draw(bc)
                cv.drawBitmap(bb, (s - bs - inset).toFloat(), (s - bs - inset).toFloat(), null)
            }
            android.graphics.drawable.BitmapDrawable(ctx.resources, out)
        } catch (t: Throwable) {
            SLog.e("Pay: 分身角标合成失败", t)
            null
        }
    }

    /** 一级动作 → 两个动作（付款码/扫一扫） */
    private val ACTIONS = arrayOf("paycode", "scan")

    /**
     * 设置页分组：左列 side=0（微信 + 微信分身），右列 side=1（支付宝 + 支付宝分身）。
     * 每组 = (卡片小标题, 别名列表, side)；主账号标题为空（列头已经写明应用名）。
     */
    @JvmStatic
    fun groups(): java.util.ArrayList<Array<Any>> {
        val out = java.util.ArrayList<Array<Any>>()
        out.add(arrayOf("", chain("wechat", 0), 0))
        for (uid in cloneUsers(PKG_WX)) {
            out.add(arrayOf("分身（" + uid + "）", chain("wechat", uid), 0))
        }
        out.add(arrayOf("", chain("alipay", 0), 1))
        for (uid in cloneUsers(PKG_ALI)) {
            out.add(arrayOf("分身（" + uid + "）", chain("alipay", uid), 1))
        }
        return out
    }

    private fun chain(app: String, uid: Int): Array<String> =
        arrayOf(aliasOf(app + "_paycode", uid), aliasOf(app + "_scan", uid))

    /** 设置页行文案：列头已经区分微信/支付宝，这里只显示动作 */
    @JvmStatic
    fun shortLabel(alias: String?): String {
        val base = baseOf(alias) ?: return ""
        return if (base.endsWith("_paycode")) "收付款" else "扫一扫"
    }

    @JvmStatic
    fun isAlias(alias: String?): Boolean {
        val b = baseOf(alias) ?: return false
        for (a in MAIN) {
            if (a == b) return true
        }
        return false
    }

    /** 按设置过滤后的动作；二级页只有 4 格 → 最多取前 4 个 */
    @JvmStatic
    fun tags(): Array<String> {
        val all = enabledAll()
        return if (all.size > MAX_SLOTS) all.subList(0, MAX_SLOTS).toTypedArray()
        else all.toTypedArray()
    }

    /** 所有已开启的动作（不截断），设置页用它判断"选满 4 项" */
    @JvmStatic
    fun enabledAll(): java.util.ArrayList<String> {
        val out = java.util.ArrayList<String>()
        if (!Cfg.payOn()) {
            return out
        }
        if (Cfg.payWechatPaycode()) out.add("wechat_paycode")
        if (Cfg.payWechatScan()) out.add("wechat_scan")
        if (Cfg.payAlipayPaycode()) out.add("alipay_paycode")
        if (Cfg.payAlipayScan()) out.add("alipay_scan")
        for (uid in cloneUsers(PKG_WX)) {
            for (a in ACTIONS) {
                val al = aliasOf("wechat_$a", uid)
                if (isEnabled(al)) out.add(al)
            }
        }
        for (uid in cloneUsers(PKG_ALI)) {
            for (a in ACTIONS) {
                val al = aliasOf("alipay_$a", uid)
                if (isEnabled(al)) out.add(al)
            }
        }
        return out
    }

    /** 已开启数量（用于"最多 4 项"限制） */
    @JvmStatic
    fun enabledCount(): Int = enabledAll().size

    @JvmStatic
    fun limit(): Int = MAX_SLOTS

    @JvmStatic
    fun label(alias: String?): String {
        val base = baseOf(alias) ?: return ""
        // 分身不再用文字标注（图标右下角有分身角标），这里统一返回动作名
        return when (base) {
            "wechat_paycode" -> "微信收付款"
            "wechat_scan" -> "微信扫一扫"
            "alipay_paycode" -> "支付宝付款码"
            else -> "支付宝扫一扫"
        }
    }

    @JvmStatic
    fun pkgFor(alias: String?): String? {
        val base = baseOf(alias) ?: return null
        if (base.startsWith("wechat_")) return PKG_WX
        if (base.startsWith("alipay_")) return PKG_ALI
        return null
    }

    @Volatile private var targetPkg: String? = null
    @Volatile private var targetTask: Int = 0
    @Volatile private var excludeTask: Int = 0
    @Volatile private var activatedAt: Long = 0
    @Volatile private var currentAlias: String? = null
    @Volatile private var auto: Boolean = false
    @Volatile private var detectAt: Long = 0
    @Volatile private var detectTask: Int = 0
    @Volatile private var gen: Int = 0
    @Volatile private var autoUntil: Long = 0
    @Volatile private var pendingAlias: String? = null
    @Volatile private var pendingUntil: Long = 0

    /** Tools.fireNow 在真正拉起支付动作前调用 */
    @JvmStatic
    fun activate(alias: String) {
        val p = pkgFor(alias) ?: return
        var old = 0
        try {
            val task = CapR.task(Hooks.sCaption)
            old = Win.taskId(task)
        } catch (ignore: Throwable) {
        }
        // 从支付功能条里再点一个动作：当前就是支付 task，不要把它排除 5s
        val fromPayBar = targetTask != 0 && targetTask == old
        targetPkg = p
        targetTask = 0
        excludeTask = if (fromPayBar) 0 else old
        activatedAt = System.currentTimeMillis()
        currentAlias = alias
        auto = false
        gen++
        pendingAlias = alias
        pendingUntil = activatedAt + 3000L
    }

    @JvmStatic
    fun gen(): Int {
        return gen
    }

    @JvmStatic
    fun isCurrent(alias: String?): Boolean {
        return alias != null && alias == currentAlias
    }

    @JvmStatic
    fun current(): String? {
        return currentAlias
    }

    @JvmStatic
    fun sameApp(a: String?, b: String?): Boolean {
        val pa = pkgFor(a)
        val pb = pkgFor(b)
        return pa != null && pa == pb
    }

    /** 支付动作对应的显式 Activity；同应用切换时直接在当前小窗 task 里 start */
    @JvmStatic
    fun intentFor(alias: String?): android.content.Intent? {
        val b = baseOf(alias) ?: return null
        if ("wechat_paycode" == b) {
            return android.content.Intent().setClassName(
                "com.tencent.mm",
                "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI"
            )
        }
        if ("wechat_scan" == b) {
            return android.content.Intent().setClassName(
                "com.tencent.mm",
                "com.tencent.mm.plugin.scanner.ui.BaseScanUI"
            )
        }
        if ("alipay_paycode" == b) {
            return android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("alipays://platformapi/startapp?appId=20000056&chInfo=ch_oppoSide")
            ).setPackage("com.eg.android.AlipayGphone")
        }
        if ("alipay_scan" == b) {
            return android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("alipays://platformapi/startapp?appId=10000007&chInfo=ch_oppoSide")
            ).setPackage("com.eg.android.AlipayGphone")
        }
        // 4.0-4726：乘车码。appId=200011235 就是支付宝「乘车码」小程序（扫码入口同款）。
        // 不走 ShortcutsLauncherActivity：那个 Activity 未导出，shell/第三方都起不来；
        // 走 scheme 与 alipay_paycode/alipay_scan 完全同一条路径，实测直接落到乘车码页。
        if ("alipay_ridecode" == b) {
            return android.content.Intent(
                android.content.Intent.ACTION_VIEW,
                android.net.Uri.parse("alipays://platformapi/startapp?appId=200011235&chInfo=ch_oppoSide")
            ).setPackage("com.eg.android.AlipayGphone")
        }
        return null
    }

    /**
     * 这个 task 是否应该显示支付功能条。
     * 新 task 优先；如果支付工具复用了启动前的同一个 task，5s 后也允许。
     */
    @JvmStatic
    fun modeFor(task: Any?): Boolean {
        val p = targetPkg
        if (p == null || task == null) {
            return false
        }
        if (System.currentTimeMillis() - activatedAt > TTL_MS) {
            return false
        }
        if (p != Win.taskPkg(task)) {
            return false
        }
        val tid = Win.taskId(task)
        if (tid <= 0) {
            return false
        }
        val bound = targetTask
        if (bound != 0) {
            return bound == tid
        }
        if (tid == excludeTask && System.currentTimeMillis() - activatedAt < SKIP_OLD_TASK_MS) {
            return false
        }
        targetTask = tid
        return true
    }

    /**
     * 给 ContactBar 用：先按栈顶 Activity 自动识别支付页（用户从微信/支付宝
     * 自己点进收付款/扫一扫也能出条），再走 activate 的绑定。
     */
    @JvmStatic
    fun mode(task: Any?): Boolean {
        if (task == null) {
            return false
        }
        val tid = Win.taskId(task)
        val now = System.currentTimeMillis()
        if (tid != detectTask || now - detectAt > 300L) {
            detectTask = tid
            detectAt = now
            detect(task)
        }
        return modeFor(task)
    }

    private fun detect(task: Any): Boolean {
        val pkg = Win.taskPkg(task)
        val cls = Win.taskTopClass(task)
        val alias = aliasOf(pkg, cls)
        val tid = Win.taskId(task)
        val pend = pendingAlias
        if (pend != null) {
            val now = System.currentTimeMillis()
            if (now < pendingUntil) {
                if (alias != null && alias == pend) {
                    pendingAlias = null
                } else {
                    // 目标 Activity 还没真正到栈顶，别被旧的支付页/主页覆盖回联系人
                    return true
                }
            } else {
                pendingAlias = null
            }
        }
        if (alias != null) {
            if (pkg != targetPkg || targetTask != tid || alias != currentAlias) {
                targetPkg = pkg
                targetTask = tid
                currentAlias = alias
                activatedAt = System.currentTimeMillis()
                auto = true
                // 支付页内部会短暂切到安全手势/入口页，30s 内不因为栈顶暂时不匹配就退回联系人
                autoUntil = activatedAt + 30000L
                gen++
                SLog.i("Pay: detect $pkg $cls -> $alias")
            }
            autoUntil = System.currentTimeMillis() + 30000L
            return true
        }
        if (auto && targetTask == tid) {
            if (System.currentTimeMillis() < autoUntil) {
                return false
            }
            targetPkg = null
            targetTask = 0
            currentAlias = null
            auto = false
        }
        return false
    }

    private fun aliasOf(pkg: String?, cls: String?): String? {
        if (pkg == null || cls == null) {
            return null
        }
        val c = cls.lowercase(java.util.Locale.ROOT)
        if ("com.tencent.mm" == pkg) {
            if (c.contains("basescan") || c.contains("scanner")) {
                return "wechat_scan"
            }
            if (c.contains("offline") || c.contains("paycode")) {
                return "wechat_paycode"
            }
        } else if ("com.eg.android.AlipayGphone" == pkg) {
            if (c.contains("onsitepay") || c.contains("payee") || c.contains("barcode")) {
                return "alipay_paycode"
            }
            if (c.contains("scan")) {
                return "alipay_scan"
            }
        }
        return null
    }
}
