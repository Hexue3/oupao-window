package com.oupao.wiz

/**
 * 名称：NoDock —— 拦截 ROM 的「自动贴边」，只保留手动贴边
 *
 * 进程/调用方：system_server（挂在 ExitFlexibleTaskToFloatStrategy.handleEvent）
 * 关键点：source 为 8（SOURCE_FROM_HANDLE_REPLACE_TO_FLOAT）且没有起始矩形时，
 *         判定为自动贴边并直接返回 false；手动贴边会带 mStartBounds，必须放行。
 *         上限收敛仍由 ZoomGate 负责，这里只管贴边。
 */
object NoDock {
    /** AbsFlexibleTaskExitStrategy.SOURCE_FROM_HANDLE_REPLACE_TO_FLOAT */
    private const val SRC_REPLACE_TO_FLOAT = 8

    @JvmStatic
    fun install(cl: ClassLoader?) {
        val c = Rt.cls(cl, "com.android.server.wm.ExitFlexibleTaskToFloatStrategy")
        if (c == null) {
            SLog.i("NoDock: 未找到 ExitFlexibleTaskToFloatStrategy")
            return
        }
        val m = Rt.methodByName(c, "handleEvent", 0)
        if (m == null) {
            SLog.i("NoDock: 未找到 handleEvent")
            return
        }
        val hooked = XBridge.hookMethod(m, object : XMH() {
            override fun beforeHookedMethod(p: XMP) {
                try {
                    if (!Cfg.zoomMaxSingle()) return
                    val src = Rt.callNoArg(p.thisObject, "getSourceFrom")
                    val s = (src as? Number)?.toInt() ?: -1
                    // 手动贴边的策略都会带「起始矩形」(setStartBounds)，自动的没有
                    val sb = Rt.get(p.thisObject, "mStartBounds")
                    val hasStart = sb is android.graphics.Rect && !sb.isEmpty
                    if (s != SRC_REPLACE_TO_FLOAT || hasStart) return
                    p.result = java.lang.Boolean.FALSE
                    p.returnEarly = true
                    SLog.i("NoDock: 中止自动贴边 tid=" +
                        Win.taskId(Rt.get(p.thisObject, "mTask")) +
                        " pkg=" + Win.taskPkg(Rt.get(p.thisObject, "mTask")))
                } catch (t: Throwable) {
                    SLog.e("NoDock: 拦截异常", t)
                }
            }
        })
        if (hooked != null) {
            SLog.i("NoDock: 已挂「禁止自动贴边」")
        } else {
            SLog.i("NoDock: handleEvent 挂钩失败")
        }
    }
}
