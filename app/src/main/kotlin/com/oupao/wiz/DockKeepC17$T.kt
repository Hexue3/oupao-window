package com.oupao.wiz

/**
 * DockKeepC17$T：C17 创建贴边浮标的 before/after 钩子。
 *
 * 进程/调用方：system_server。
 * 关键点：before 记录第 4 参 Task；after 缓存 FloatHandleInfo 供 redock。
 */
class `DockKeepC17$T` : XMH() {
    override fun beforeHookedMethod(p: XMP) {
        try {
            DockKeepC17.onController(p.thisObject)
            if (p.args.size < 4) {
                return
            }
            val task = p.args[3]
            if (task != null) {
                Dock.mark(task)
                SLog.i("DockKeepC17: createFloatHandleInfo 记录 tid=${Win.taskId(task)}")
            }
        } catch (ignore: Throwable) {
        }
    }

    /** after：把产出的 FloatHandleInfo 缓存起来，供亮屏 redock 复用 */
    override fun afterHookedMethod(p: XMP) {
        try {
            if (p.args.size < 4) {
                return
            }
            val task = p.args[3] ?: return
            DockKeepC17.cacheInfo(Win.taskId(task), p.result)
        } catch (ignore: Throwable) {
        }
    }
}
