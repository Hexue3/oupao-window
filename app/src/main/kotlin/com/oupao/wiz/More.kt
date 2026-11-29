package com.oupao.wiz

/**
 * More：侧边栏工具触发。
 *
 * 进程/调用方：system_server。
 * 关键点：反射 ToolEntryHelper 取实例并按 alias 调 handle()。
 */
object More {
    @JvmStatic
    fun fireTool(alias: String): Boolean {
        var result = false
        val ctx = try {
            Cfg.sysContext()
        } catch (t: Throwable) {
            return false
        } ?: return false
        var cl = Hooks.CL ?: ctx.classLoader
        val cls = Rt.cls(cl, "com.oplus.smartsidebar.panelview.edgepanel.data.entrybeans.ToolEntryHelper")
            ?: return false
        var m = Rt.methodByName(cls, "getActiveInstance", 0)
        if (m == null) m = Rt.methodByName(cls, "createAndGetInstance", 0)
        if (m == null) return false
        val inst = Rt.invoke(m, null, null) ?: return false
        val get = Rt.method(inst.javaClass, "getToolByAlias", arrayOf<Class<*>>(String::class.java))
            ?: return false
        val tool = Rt.invoke(get, inst, arrayOf<Any?>(alias)) ?: return false
        val handle = Rt.methodByName(tool.javaClass, "handle", 0) ?: return false
        try {
            Rt.invoke(handle, tool.javaClass, null)
            SLog.i("More: tool fired alias=$alias")
            result = true
        } catch (t: Throwable) {
        }
        return result
    }
}
