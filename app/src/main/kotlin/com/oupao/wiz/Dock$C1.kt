package com.oupao.wiz

/**
 * Dock$C1：startToFloatAnimation 的 before 钩子，记录被贴边的 task。
 *
 * 进程/调用方：system_server。
 * 关键点：反射取 mTask；为空只记日志，不阻断。
 */
class `Dock$C1` : XMH() {
    override fun beforeHookedMethod(p4: XMP) {
        val v0 = try {
            Rt.get(p4.thisObject, "mTask")
        } catch (t: Throwable) {
            SLog.e("Dock: 记录异常", t)
            return
        }
        if (v0 == null) {
            SLog.i(
                "Dock: startToFloatAnimation mTask=null cls=" +
                    (if (p4.thisObject == null) "null" else p4.thisObject!!.javaClass.name)
            )
        } else {
            Dock.mark(v0)
        }
    }
}
