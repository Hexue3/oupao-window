package com.oupao.wiz

/**
 * 名称：C17 浮标出现 → 记录对应 Task 为「贴边」
 *
 * 进程/调用方：system_server（float handle 控制器）
 * 关键点：从 addFloatHandle 的参数里取 taskId 并缓存 FloatHandleInfo；
 *   再用 FlyH.taskById 确认任务仍在，才交给 Dock.mark。
 */
class `DockKeepC17$H` : XMH() {
    override fun beforeHookedMethod(p: XMP) {
        try {
            DockKeepC17.onController(p.thisObject)
            if (p.args.isEmpty()) {
                SLog.i("DockKeepC17: addFloatHandle hook args 为空")
                return
            }
            val info = p.args[0]
            var id = Rt.get(info, "taskId")
            if (id !is Number) {
                id = Rt.get(info, "mTaskId")
            }
            if (id !is Number) {
                SLog.i("DockKeepC17: addFloatHandle 无 taskId cls=${info?.javaClass?.name ?: "null"}")
                return
            }
            val tid = id.toInt()
            DockKeepC17.cacheInfo(tid, info)
            val task = FlyH.taskById(tid)
            SLog.i("DockKeepC17: addFloatHandle hook tid=$tid task=${task != null}")
            if (task != null) {
                Dock.mark(task)
            }
        } catch (t: Throwable) {
            SLog.e("DockKeepC17: addFloatHandle 回调异常", t)
        }
    }
}
