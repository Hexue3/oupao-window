package com.oupao.wiz

/**
 * 名称：RecentsHideC17 —— C17 专用的「多任务隐藏小窗应用」入口
 *
 * 进程/调用方：Launcher（由 Boot 在桌面进程按 isC17() 安装）
 * 关键点：C16 的过滤器类是 OplusRecentTasksFilter，C17 17.5.5 变成了 jn7（17.3.12 是 ko.a）；
 *         C17 的 GroupedTaskInfo 用 c()/d() 取两个 TaskInfo，字段 t 为 SplitBounds、
 *         字段 r==4 表示 mixed/分屏组；具体扫描与判据复用 RecentsHide.installC17。
 */
internal object RecentsHideC17 {

    fun install(cl: ClassLoader?): Boolean {
        val ok = runCatching { RecentsHide.installC17(cl) }.getOrDefault(false)
        SLog.i("RecentsHideC17: hooked=" + ok + "（17.5.5 走 jn7）")
        return ok
    }
}
