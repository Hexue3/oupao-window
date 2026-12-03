package com.oupao.wiz

/**
 * 名称：PowerGroup 策略旁听
 *
 * 进程/调用方：system_server（省电/屏幕策略侧）
 * 关键点：在方法前后抓 PowerGroup 实例存进 Sug.pg，并通知 Sug 重新评估屏幕策略；
 *   另用 Sug.hit / hit2 只打一次首帧日志，避免刷屏。
 */
class HookD : XMH() {
    override fun afterHookedMethod(p5: XMP) {
        val v0 = try {
            p5.thisObject
        } catch (t: Throwable) {
            return
        }
        if (v0 != null) {
            Sug.pg = v0
            val args = p5.args
            if (args != null && args.size == 5 && !Sug.hit2) {
                Sug.hit2 = true
                SLog.v("DimDbg: 屏幕策略钩子已触发")
            }
            Sug.onPolicy()
        }
    }

    override fun beforeHookedMethod(p3: XMP) {
        val v0 = try {
            p3.thisObject
        } catch (t: Throwable) {
            return
        }
        if (v0 == null) return
        Sug.pg = v0
        if (!Sug.hit) {
            Sug.hit = true
            SLog.v("DimDbg: 已捕获 PowerGroup 实例")
        }
    }
}
