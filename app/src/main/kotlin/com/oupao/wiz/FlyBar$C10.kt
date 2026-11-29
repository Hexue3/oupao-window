package com.oupao.wiz

/**
 * 名称：FlyBar$C10 —— 贴边浮标状态变更后同步自绘贴边条
 *
 * 进程/调用方：SystemUI（挂在浮标 View 的状态更新方法上）
 * 关键点：thisObject 必须是 View 才能拿到浮标容器，否则直接跳过；
 *         实际绘制逻辑在 FlyBar.sync()。
 */
class `FlyBar$C10` : XMH() {
    override fun afterHookedMethod(p3: XMP) {
        val v0 = try {
            p3.thisObject
        } catch (t: Throwable) {
            return
        }
        if (v0 is android.view.View) {
            FlyBar.sync(v0)
        }
    }
}
