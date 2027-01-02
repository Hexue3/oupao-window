package com.oupao.wiz

/**
 * 最近发过系统通知的包名记录器（给「按应用设置 / 黑名单」名单页用）。
 *
 * 为什么需要它：像「通话中」持续通知是 `com.android.server.telecom`（或 `com.android.incallui` 等）
 * 这类**没有桌面入口、没有 ACTION_MAIN Activity** 的系统服务发的，纯按界面枚举永远列不出来。
 * 这里在 system_server 收到通知时轻量记录包名到 Settings.Global（不受跨 UID 目录 SELinux 限制），
 * App 名单页直接读出来合并进列表。只收录「真的发过通知的包」，不会把几百个无关系统服务塞进列表。
 */
object NotifPkgs {
    private const val GLOBAL_KEY = "oupao_known_notif_pkgs"

    private val recentSet = java.util.LinkedHashSet<String>()
    private val lastWriteAt = HashMap<String, Long>()
    private val lock = Any()
    @Volatile private var lastPushAt = 0L

    /** system_server 通知回调里调用（内存 Set 命中直接返回；累计或 15s 节流批量写一次 Settings.Global） */
    @JvmStatic
    fun note(pkg: String?) {
        if (pkg.isNullOrEmpty() || pkg.length > 120 || !pkg.contains('.')) return
        runCatching {
            val now = android.os.SystemClock.uptimeMillis()
            synchronized(lock) {
                val last = lastWriteAt[pkg] ?: 0L
                if (now - last < 30_000L && recentSet.contains(pkg)) return
                lastWriteAt[pkg] = now
                if (recentSet.isEmpty()) {
                    // 首次（或开机后首次）先读回已有记录，避免软重启后覆盖掉开机前记录
                    runCatching {
                        val ctx0 = Cfg.sysContext() ?: Rx.ctxA() ?: return@runCatching
                        val old = android.provider.Settings.Global.getString(ctx0.contentResolver, GLOBAL_KEY)
                        if (!old.isNullOrEmpty()) {
                            for (p in old.split("|")) if (p.isNotBlank()) recentSet.add(p.trim())
                        }
                    }
                }
                recentSet.remove(pkg)
                recentSet.add(pkg)
                while (recentSet.size > 140) {
                    val it = recentSet.iterator()
                    it.next()
                    it.remove()
                }
                // 批量落盘节流：最多每 10 秒写一次（新增包也合并到下一次写，最多延迟 10 秒进名单）
                if (now - lastPushAt > 10_000L) {
                    lastPushAt = now
                    pushLocked()
                }
            }
        }
    }

    private fun pushLocked() {
        runCatching {
            val ctx = Cfg.sysContext() ?: Rx.ctxA() ?: return
            val txt = recentSet.toList().takeLast(140).joinToString("|").let {
                if (it.length > 2200) it.takeLast(2200) else it
            }
            android.provider.Settings.Global.putString(ctx.contentResolver, GLOBAL_KEY, txt)
        }
    }

    /** App 名单页读取最近通知包 */
    @JvmStatic
    fun loadRecent(ctx: android.content.Context?): List<String> = runCatching {
        if (ctx == null) return emptyList()
        val raw = android.provider.Settings.Global.getString(ctx.contentResolver, GLOBAL_KEY)
        if (raw.isNullOrBlank()) return emptyList()
        raw.split("|").map { it.trim() }.filter { it.isNotEmpty() && it.contains(".") }.distinct()
    }.getOrDefault(emptyList())

    /** 额外并入的通话服务候选包（只要系统里已安装该包，就列出来方便提前关闭通话气泡） */
    private val CALL_SERVICE_CANDIDATES = arrayOf(
        "com.android.server.telecom",
        "com.android.incallui",
        "com.android.phone",
    )

    /** 把最近通知包 + 通话服务候选并入给定列表（只追加尚未收录的 pkg） */
    internal fun appendMissingToEntries(
        ctx: android.content.Context,
        entries: MutableList<AppEntry>,
        labelOf: (String) -> String,
    ): Int {
        val seen = HashSet<String>()
        for (e in entries) seen.add(e.pkg)
        var added = 0
        val pm = ctx.packageManager

        val ordered = ArrayList<String>()
        ordered.addAll(loadRecent(ctx))
        for (c in CALL_SERVICE_CANDIDATES) ordered.add(c)

        for (pkg in ordered) {
            if (!seen.add(pkg)) continue
            val installed = runCatching {
                pm.getApplicationInfo(pkg, 0)
                true
            }.getOrDefault(false)
            if (!installed) continue
            entries.add(AppEntry(labelOf(pkg), pkg))
            added++
        }
        return added
    }

    /** 取包的应用标签；对纯系统服务给一个友好的名字，便于用户辨认 */
    @JvmStatic
    fun friendlyLabel(ctx: android.content.Context, pkg: String): String {
        return runCatching {
            val pm = ctx.packageManager
            val ai = pm.getApplicationInfo(pkg, 0)
            val raw = java.lang.String.valueOf(pm.getApplicationLabel(ai))
            val hasLauncher = pm.queryIntentActivities(
                android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                    .setPackage(pkg), 0
            )?.isNotEmpty() == true
            when {
                pkg == "com.android.incallui" || pkg.contains("incallui") -> "通话界面 InCallUI（来电/通话中气泡服务）"
                pkg == "com.android.server.telecom" -> "通话服务 Telecom（系统通话状态服务）"
                pkg == "com.android.phone" -> "电话框架 phone（不含通话气泡）"
                hasLauncher -> raw
                else -> "$raw（系统服务）"
            }
        }.getOrDefault("$pkg（系统服务）")
    }
}
