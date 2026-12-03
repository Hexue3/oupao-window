package com.oupao.wiz

/**
 * 4.0-4394：系统「应用隐藏 / 隐私模式」应用过滤（全模块唯一判据）。
 *
 * <p>实测结论（本机 ColorOS 17 / SDK 37，`dumpsys package` 里是 `hidden=true、enabled=2`）：
 * <ul>
 *   <li>**从 system_server（uid 1000）发起的任何 PackageManager 查询都不会滤掉隐藏应用**：
 *       `queryIntentActivities` / `getInstalledApplications` / `getApplicationInfo` /
 *       `IPackageManager.isPackageAvailable` 全部返回「正常」（103 条；root 探针反而 100 条），
 *       `ApplicationInfo.enabled` 也是 true。LauncherApps 同理（同进程调用不换身份）。</li>
 *   <li>App 进程连 `IPackageManager$Stub$Proxy.mRemote` 的反射都被 hidden-api 拦。</li>
 * </ul>
 *
 * <p>唯一可靠来源是 system_server 里 PMS 的内存状态：
 * `PackageManagerService.mSettings.mPackages[包名]` → `getUserStateOrDefault(userId)`（PUBLIC 方法）
 * → `PackageUserState.hidden`。模块就在 system_server 里，直接反射读，不经调用方过滤。
 *
 * <p>读到的名单同步到 Settings.Global（`oupao_hidden_apps`）给 App 进程用；
 * 同步是独立步骤，失败只影响 App 侧，绝不影响 system_server 的过滤。
 */
object AppVis {

    private const val KEY = "hidden_apps"

    // ---------------- PMS（system_server） ----------------

    @Volatile
    private var map: Map<*, *>? = null

    @Volatile
    private var mapRetryAt = 0L

    @Volatile
    private var mapLogged = false

    /** 该用户下这个包是否可用（false = 隐藏 / 未安装 / 被禁用）。 */
    @JvmStatic
    fun avail(pkg: String?, userId: Int): Boolean {
        if (pkg == null) {
            return false
        }
        if (userId != 0) {
            return true   // 分身用户不套主用户的隐藏名单
        }
        val h = hidden(pkg, 0)
        if (h != null) {
            return !h
        }
        // PMS 取不到（App 进程）：用 system_server 同步过来的名单
        return !cfgHidden().contains(pkg)
    }

    /** 当前用户下这个包是否可用。 */
    @JvmStatic
    fun avail(pkg: String?): Boolean = avail(pkg, FrameworkExt.myUserId())

    /** @return true=隐藏，false=可见，null=取不到（非 system_server / 结构不符）。 */
    private fun hidden(pkg: String, userId: Int): Boolean? {
        val m = packages() ?: return null
        val ps = try {
            m[pkg]
        } catch (t: Throwable) {
            null
        } ?: return null
        return hiddenOf(ps, userId)
    }

    /**
     * 直接读 `PackageSetting.mUserStates`（`android.util.SparseArray<PackageUserStateImpl>`，
     * dex：字段 mUserStates : Landroid/util/SparseArray;）→ 该用户的 state → `isHidden()`。
     *
     * 注意 `PackageUserStateImpl` 里没有 `hidden` 字段：hidden 是 `mBooleans` 位域的一位，
     * 只能走公开的 `isHidden()`（dex 里确认存在）。这是 PMS 内存里的权威状态，
     * 不经过任何调用方过滤。
     *
     * 性能：字段/方法句柄按 Class 缓存一次（PackageSetting 只有一种实现），
     * 之后每次判断就是「Map 查 + SparseArray 查 + 一次 invoke」，约 1µs 量级。
     */
    private fun hiddenOf(ps: Any, userId: Int): Boolean? {
        return try {
            val f = userStatesField(ps.javaClass) ?: return null
            val sa = f.get(ps) as? android.util.SparseArray<*> ?: return null
            val st = sa.get(userId) ?: return null
            val m = hiddenMethod(st.javaClass) ?: return null
            m.invoke(st) as Boolean
        } catch (t: Throwable) {
            null
        }
    }

    private val fCache = java.util.concurrent.ConcurrentHashMap<Class<*>, java.lang.reflect.Field>()
    private val mCache = java.util.concurrent.ConcurrentHashMap<Class<*>, java.lang.reflect.Method>()

    private fun userStatesField(c: Class<*>): java.lang.reflect.Field? {
        fCache[c]?.let { return it }
        var k: Class<*>? = c
        while (k != null) {
            try {
                val f = k.getDeclaredField("mUserStates")
                f.isAccessible = true
                fCache[c] = f
                return f
            } catch (ignore: Throwable) {
            }
            k = k.superclass
        }
        return null
    }

    private fun hiddenMethod(c: Class<*>): java.lang.reflect.Method? {
        mCache[c]?.let { return it }
        return try {
            val m = c.getMethod("isHidden")
            mCache[c] = m
            m
        } catch (t: Throwable) {
            null
        }
    }

    /** 反射取 `PackageManagerService.mSettings.mPackages`（只有 system_server 能成功）。 */
    private fun packages(): Map<*, *>? {
        map?.let { return it }
        val now = android.os.SystemClock.elapsedRealtime()
        if (now < mapRetryAt) {
            return null
        }
        mapRetryAt = now + 10000L
        try {
            val ipm = Class.forName("android.app.AppGlobals").getMethod("getPackageManager").invoke(null)
                ?: return null
            var target: Any? = ipm
            val remote = field(ipm.javaClass, "mRemote")
            if (remote != null) {
                remote.isAccessible = true
                target = remote.get(ipm)
            }
            if (target == null) {
                return null
            }
            var pms: Any? = null
            if (target.javaClass.name.endsWith("PackageManagerService")) {
                pms = target
            } else {
                for (f in target.javaClass.declaredFields) {
                    if (f.type.name.endsWith("PackageManagerService")) {
                        f.isAccessible = true
                        pms = f.get(target)
                        break
                    }
                }
            }
            if (pms == null) {
                return null
            }
            var settings: Any? = null
            for (f in pms.javaClass.declaredFields) {
                if (f.type.name.endsWith(".Settings")) {
                    f.isAccessible = true
                    settings = f.get(pms)
                    break
                }
            }
            if (settings == null) {
                return null
            }
            // ★ 精确取 mPackages（Settings 里还有 mDisabledSysPackages 等，别抓到错的）
            val chosen = field(settings.javaClass, "mPackages") ?: return null
            if (!Map::class.java.isAssignableFrom(chosen.type)) {
                return null
            }
            chosen.isAccessible = true
            val m = chosen.get(settings) as? Map<*, *> ?: return null
            map = m
            mapRetryAt = 0L
            if (!mapLogged) {
                mapLogged = true
                lg("AppVis: PMS 就绪 n=" + m.size)
            }
            maybeSync(m)
            return m
        } catch (t: Throwable) {
            return null
        }
    }

    // ---------------- 同步给 App 进程 ----------------

    @Volatile
    private var syncAt = 0L

    @Volatile
    private var syncLast = ""

    @Volatile
    private var prewarmed = false

    /**
     * 预热：解析 PMS 反射 + 跑一次名单同步。放到后台线程调用（system_server 启动时），
     * 否则第一次枚举会在主线程付掉这 0.5~0.7s。
     */
    @JvmStatic
    fun prewarm() {
        if (prewarmed) {
            return
        }
        prewarmed = true
        try {
            val m = packages() ?: return
            syncAt = android.os.SystemClock.elapsedRealtime()
            syncNow(m)
        } catch (ignore: Throwable) {
        }
    }

    /** 15s 一次，**丢到后台线程**，不占调用方（可能是 system_server 主线程）。 */
    private fun maybeSync(m: Map<*, *>) {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - syncAt < 15000L) {
            return
        }
        syncAt = now
        try {
            Thread({ syncNow(m) }, "Oupao-HiddenSync").start()
        } catch (ignore: Throwable) {
        }
    }

    /** 扫一遍 mPackages 得到 user 0 隐藏名单，变化时写到 Settings.Global。 */
    private fun syncNow(m: Map<*, *>) {
        try {
            val out = HashSet<String>()
            for (e in m.entries) {
                try {
                    val n = e.key as? String ?: continue
                    val ps = e.value ?: continue
                    if (hiddenOf(ps, 0) == true) {
                        out.add(n)
                    }
                } catch (ignore: Throwable) {
                }
            }
            val v = if (out.isEmpty()) "0" else out.joinToString(";")
            if (v != syncLast) {
                syncLast = v
                Cfg.gset(KEY, v)
                lg("AppVis: 隐藏名单已同步 n=" + out.size)
            }
        } catch (ignore: Throwable) {
        }
    }

    // ---------------- App 进程：读同步名单 ----------------

    @Volatile
    private var cfgSet: HashSet<String>? = null

    @Volatile
    private var cfgAt = 0L

    private fun cfgHidden(): HashSet<String> {
        val now = android.os.SystemClock.elapsedRealtime()
        val cur = cfgSet
        if (cur != null && now - cfgAt < 5000L) {
            return cur
        }
        val out = HashSet<String>()
        try {
            val v = Cfg.ggetC(Cfg.ctx, KEY)
            if (v.isNotEmpty() && v != "0") {
                for (s in v.split(";")) {
                    val p = s.trim()
                    if (p.isNotEmpty()) {
                        out.add(p)
                    }
                }
            }
        } catch (ignore: Throwable) {
        }
        cfgSet = out
        cfgAt = now
        return out
    }

    private fun field(c: Class<*>, name: String): java.lang.reflect.Field? {
        var k: Class<*>? = c
        while (k != null) {
            try {
                return k.getDeclaredField(name)
            } catch (ignore: Throwable) {
            }
            k = k.superclass
        }
        return null
    }

    private fun lg(m: String) {
        try {
            android.util.Log.i("oupao", m)
        } catch (ignore: Throwable) {
        }
    }
}
