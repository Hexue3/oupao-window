package com.oupao.wiz

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Process

/**
 * 4.0-4382：全模块唯一的「应用列表」枚举入口。
 *
 * <p>以前每处 UI 都自己写一遍 `queryIntentActivities(MAIN/LAUNCHER, 0)`：
 * 引索条还要再并一份 `LauncherApps.getActivityList()`，`更多应用`/`消息提醒`/`音乐选择`/旧版
 * `AppPick` 各写一份。结果就是：**要加一条过滤规则（比如系统「应用隐藏 / 隐私模式」）得改四五个地方**，
 * 漏一处就出现「这边没了那边还在」。
 *
 * <p>现在所有「候选应用列表」都从这里出：
 * <ul>
 *   <li>{@link #current} —— 当前用户的桌面应用。PackageManager 是权威源（隐藏/禁用/未安装它自己会滤掉）；
 *       LauncherApps 只用来补 PM 在开机早期可能漏掉的条目，且必须过 {@link AppVis}。</li>
 *   <li>{@link #all} —— 当前用户 + 分身。分身**只读 cloneScan 写下的那份列表**
 *       （App 进程没有 QUERY_USERS，自己枚举不了分身用户）。</li>
 * </ul>
 *
 * <p>调用方不要再用 `queryIntentActivities` 自己拼列表；单包查询（取启动 Activity / 图标）除外。
 */
object AppList {

    /** 一条候选应用。tag 格式与面板一致：`包名#Activity`，分身再加 `#userId`。 */
    class E(
        @JvmField val label: String,
        @JvmField val pkg: String,
        @JvmField val cls: String,
        @JvmField val user: Int
    ) {
        fun tag(): String = if (user > 0) "$pkg#$cls#$user" else "$pkg#$cls"
    }

    /** 当前用户的桌面应用（按名称排序）。PM 漏掉的条目用 LauncherApps 补，隐藏应用在这里统一滤掉。 */
    @JvmStatic
    fun current(ctx: Context): ArrayList<E> {
        val t0 = android.os.SystemClock.uptimeMillis()
        val out = ArrayList<E>()
        val seen = java.util.HashSet<String>()
        // 过滤判据统一交给 AppVis.avail()（PMS 内存里的 isHidden()，system_server 里唯一准的判据）。
        var drop = 0
        var filterUs = 0L
        try {
            val pm = ctx.packageManager
            val it = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val list = pm.queryIntentActivities(it, 0)
            if (list != null) {
                for (i in list.indices) {
                    val ri = list[i] as android.content.pm.ResolveInfo
                    val ai = ri.activityInfo ?: continue
                    val ft = System.nanoTime()
                    val vis = AppVis.avail(ai.packageName)
                    filterUs += (System.nanoTime() - ft) / 1000L
                    if (!vis) {
                        drop++
                        continue
                    }
                    if (!seen.add(ai.packageName + "#" + ai.name)) {
                        continue
                    }
                    out.add(E(java.lang.String.valueOf(ri.loadLabel(pm)), ai.packageName, ai.name, 0))
                }
            }
        } catch (t: Throwable) {
            SLog.e("AppList: queryIntentActivities 失败", t)
        }
        try {
            val la = ctx.getSystemService("launcherapps") as LauncherApps?
            if (la != null) {
                val uh = Process.myUserHandle()
                val acts = la.getActivityList(null, uh)
                if (acts != null) {
                    for (i in acts.indices) {
                        val a = acts[i] as android.content.pm.LauncherActivityInfo
                        val cn = a.componentName ?: continue
                        // LauncherApps 同样不过滤 hidden，走同一个判据
                        val ft = System.nanoTime()
                        val vis = AppVis.avail(cn.packageName)
                        filterUs += (System.nanoTime() - ft) / 1000L
                        if (!vis) {
                            drop++
                            continue
                        }
                        if (!seen.add(cn.packageName + "#" + cn.className)) {
                            continue
                        }
                        out.add(E(java.lang.String.valueOf(a.label), cn.packageName, cn.className, 0))
                    }
                }
            }
        } catch (t: Throwable) {
            SLog.e("AppList: LauncherApps 失败", t)
        }
        sortByLabel(out)
        SLog.i("AppList: current n=" + out.size + " drop=" + drop
                + " ms=" + (android.os.SystemClock.uptimeMillis() - t0) + " filterUs=" + filterUs)
        try {
            android.util.Log.i("oupao", "AppList: current n=" + out.size + " drop=" + drop
                    + " ms=" + (android.os.SystemClock.uptimeMillis() - t0) + " filterUs=" + filterUs)
        } catch (ignore: Throwable) {
        }
        return out
    }

    /**
     * 4.0-4795：「按应用设置」名单页专用 —— 桌面应用 + 系统应用。
     *
     * [current] 只查 MAIN/LAUNCHER，没有桌面入口的系统应用在名单页里根本搜不到。
     * 这里在 current() 之外再并一份系统自带的「应用」，按包名去重，同样过 [AppVis.avail]。
     *
     * 4.0-4796 收窄：不能再无脑 `getInstalledApplications(0)` —— 那会把一大票没有界面的
     * 系统服务（provider/service 包）也列进名单页（用户反馈「一堆系统服务」）。现在只收：
     *   - 系统自带：FLAG_SYSTEM / FLAG_UPDATED_SYSTEM_APP
     *   - 有 ACTION_MAIN 入口（有界面、能打开；纯服务包没有 Activity）
     *
     * 只给名单页用：其它页面（如「添加自定义应用」）仍走 [current]，不要越过权限扩大列表。
     */
    @JvmStatic
    fun withSystem(ctx: Context): ArrayList<E> {
        val out = current(ctx)
        val seen = java.util.HashSet<String>()
        for (e in out) seen.add(e.pkg)
        var added = 0
        try {
            val pm = ctx.packageManager
            // 有 ACTION_MAIN 入口的包集合：只认「能打开的界面」，筛掉纯系统服务包
            val mainPkgs = java.util.HashSet<String>()
            val mains = pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN), 0)
            if (mains != null) {
                for (i in mains.indices) {
                    val ai2 = mains[i].activityInfo ?: continue
                    mainPkgs.add(ai2.packageName)
                }
            }
            val sysFlags = android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
            val list = pm.getInstalledApplications(0)
            if (list != null) {
                for (i in list.indices) {
                    val ai = list[i] as? android.content.pm.ApplicationInfo ?: continue
                    val pkg = ai.packageName ?: continue
                    if (pkg.isEmpty() || !seen.add(pkg)) continue
                    if ((ai.flags and sysFlags) == 0) continue   // 只要系统自带
                    if (!mainPkgs.contains(pkg)) continue          // 只要「有界面的应用」，不要系统服务
                    if (!AppVis.avail(pkg)) continue
                    val label = runCatching { java.lang.String.valueOf(pm.getApplicationLabel(ai)) }.getOrDefault(pkg)
                    out.add(E(label, pkg, "", 0))
                    added++
                }
            }
        } catch (t: Throwable) {
            SLog.e("AppList: withSystem 枚举失败", t)
        }
        sortByLabel(out)
        SLog.i("AppList: withSystem n=" + out.size + " +" + added)
        return out
    }

    /** 当前用户 + 分身（分身来自 cloneScan 写下的列表，App 进程没有 QUERY_USERS）。 */
    @JvmStatic
    fun all(ctx: Context): ArrayList<E> {
        val out = current(ctx)
        val seen = java.util.HashSet<String>()
        for (e in out) {
            seen.add(e.tag())
        }
        val clones = try {
            Pins.clones(ctx)
        } catch (t: Throwable) {
            emptyArray<String>()
        }
        for (line in clones) {
            val c = line.indexOf('\u0001')
            if (c <= 0) {
                continue
            }
            val label = line.substring(0, c)
            val tag = line.substring(c + 1)
            val segs = tag.split("#")
            if (segs.size < 3) {
                continue
            }
            val u = try {
                segs[2].trim().toInt()
            } catch (t: Throwable) {
                0
            }
            if (u <= 0 || !seen.add(tag)) {
                continue
            }
            // 分身条目也要过隐藏校验（按各自 userId）
            if (!AppVis.avail(segs[0], u)) {
                continue
            }
            out.add(E(label, segs[0], segs[1], u))
        }
        sortByLabel(out)
        return out
    }

    private fun sortByLabel(list: ArrayList<E>) {
        try {
            list.sortWith { a, b ->
                val c = a.label.compareTo(b.label)
                if (c != 0) c else a.tag().compareTo(b.tag())
            }
        } catch (ignore: Throwable) {
        }
    }
}
