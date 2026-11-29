package com.oupao.wiz

/**
 * 名称：Ico —— 应用图标的取用与缓存（含暗色变体）
 *
 * 进程/调用方：system_server / 模块App（扇形菜单、固定应用列表、预热）
 * 关键点：缓存键按包名 + 明暗后缀（@L/@D）分开，避免同一包在切换暗色后拿到旧图标；
 *         缓存的是 ConstantState，每次 newDrawable() 返回独立实例（同一 Drawable 不能多 View 共用）；
 *         暗色下走 FlyFan.darkIcon 做自适应前景 + 深底处理，与扇形菜单保持一致。
 */
object Ico {
    /** 包名(+明暗后缀) → 图标 ConstantState；懒创建 */
    @JvmField
    var m: java.util.HashMap<String, android.graphics.drawable.Drawable.ConstantState>? = null

    @JvmStatic
    fun d(p2: android.content.Context, p3: String): android.graphics.drawable.Drawable? {
        // 4009：按暗色分键，并且暗色下用 adaptive 前景层 + 深色底（与扇形菜单一致）
        val dk = Dark.isNight()
        val key = if (dk) "$p3@D" else "$p3@L"
        var map = m
        if (map == null) {
            map = java.util.HashMap()
            m = map
        }
        val cached = map[key]
        if (cached != null) {
            val d = cached.newDrawable()
            if (d != null) return d
        }
        return try {
            var d = p2.packageManager.getApplicationIcon(p3)
            if (dk) {
                d = FlyFan.darkIcon(d)
            }
            val state = d.constantState
            if (state != null) map[key] = state
            d
        } catch (t: Throwable) {
            null
        }
    }
}
