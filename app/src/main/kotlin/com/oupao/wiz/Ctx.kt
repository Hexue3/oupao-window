package com.oupao.wiz

import android.content.Context

/**
 * 名称：系统 Context 获取与缓存
 *
 * 进程/调用方：通用（system_server / SystemUI / 模块 App）
 * 关键点：反射 ActivityThread.currentActivityThread().getSystemContext() 取系统 Context；
 *   SystemUI 进程另走 getSystemUiContext（系统 Context 包名为 "android"，
 *   在 SystemUI 里读写 Settings 会被归属校验拒绝）。
 *   结果缓存，失败返回 null，调用方需自行判空。
 */
object Ctx {

    @Volatile
    private var sCtx: Context? = null

    /** getSystemUiContext() 的缓存，见 [sysUi] */
    @Volatile
    private var uiCtx: Context? = null

    @JvmStatic
    fun get(): Context? {
        sCtx?.let { return it }
        runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val current = atClass.getDeclaredMethod("currentActivityThread")
            current.isAccessible = true
            val at = current.invoke(null) ?: return@runCatching
            val sys = at.javaClass.getMethod("getSystemContext").invoke(at)
            if (sys is Context) sCtx = sys
        }
        return sCtx
    }

    /**
     * SystemUI 自己的 Context（包名 `com.android.systemui`）。
     *
     * 为什么要单独一个：`getSystemContext()` 拿到的 Context 包名是 **"android"**，
     * 在 SystemUI 进程（uid 10249）里用它访问 Settings / ContentProvider 会被拒：
     *   `SecurityException: Package android does not belong to 10249`
     * 实测这条路把 `Settings.Global` 的读取整个废掉（读回来恒为 null）。
     *
     * 取法按可靠性排序：
     *  1) `ActivityThread.getSystemUiContext()` —— 系统自己给 SystemUI 准备的 Context；
     *  2) 退回 `createPackageContext("com.android.systemui", 0)` —— 公开 API，
     *     拿到的 Context 包名与进程 uid 一致，归属校验能过。
     */
    @JvmStatic
    fun sysUi(allowCreate: Boolean = true): Context? {
        uiCtx?.let { return it }
        // 1) getSystemUiContext()
        runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val current = atClass.getDeclaredMethod("currentActivityThread")
            current.isAccessible = true
            val at = current.invoke(null) ?: return@runCatching
            val c = at.javaClass.getMethod("getSystemUiContext").invoke(at)
            if (c is Context && c.packageName != "android") uiCtx = c
        }
        uiCtx?.let { return it }
        // 2) createPackageContext
        // ★ 4059：SystemUI 刚加载、Application 还没创建时**绝不能**走这条。
        //   它会重入 LoadedApk 构造，其他模块挂在 Application.onCreate 上的钩子
        //   此时被提前触发、classloader 还是 null → NPE → 回退失败。
        //   实测：Lyricon 状态栏歌词模块被我们拖挂，关掉本模块 SystemUI 作用域即恢复。
        //   拿不到就先返回 null，Caps 会 3s 后重试；Application 就绪后再走。
        if (!allowCreate && isSystemUiProcess()) return null
        runCatching {
            val base = get() ?: return@runCatching
            val c = base.createPackageContext("com.android.systemui", 0)
            if (c != null) uiCtx = c
        }
        return uiCtx
    }

    /** 当前进程是不是 SystemUI（用 ActivityThread 的进程名/包名判断，失败按否处理） */
    private fun isSystemUiProcess(): Boolean = runCatching {
        val at = Class.forName("android.app.ActivityThread")
        val v = runCatching { at.getMethod("currentProcessName").invoke(null) as? String }.getOrNull()
            ?: runCatching { at.getMethod("currentPackageName").invoke(null) as? String }.getOrNull()
        v == "com.android.systemui"
    }.getOrDefault(false)

    /** dp → px；取不到 Context 时原值返回 */
    @JvmStatic
    fun dp(value: Int): Int {
        return runCatching {
            val c = get() ?: return value
            (value * c.resources.displayMetrics.density + 0.5f).toInt()
        }.getOrDefault(value)
    }

    @JvmStatic
    fun clear() {
        sCtx = null
        uiCtx = null
    }
}
