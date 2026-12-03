package com.oupao.wiz

/**
 * 名称：FlyBar$C16 —— C16 的贴边竖线钩子（浮标 mode 变化时增删 FlyLine）
 *
 * 进程/调用方：SystemUI（挂在浮标 View 的 updateIconStyle 之后）
 * 关键点：mCurrentMode==4 为半贴边态 —— 隐藏浮标 mFloatHandleView、在容器上画竖线；
 *         离开 4 时还原浮标、摘掉竖线；lastMode 去重，避免同模式重复刷新。
 *         字段名在不同小版本可能不同，取不到时退用 thisObject/rootView 与 parent。
 */
class `FlyBar$C16` : XMH() {
    companion object {
        /** 上次处理过的 mode；-1 表示尚未初始化 */
        @JvmField
        var lastMode: Int = -1
    }

    override fun afterHookedMethod(p7: XMP) {
        try {
            if (!Cfg.flyUi() || !Cfg.flyUiBar()) return
            val self = p7.thisObject ?: return

            var mode = -1
            val mv = Rt.get(self, "mCurrentMode")
            if (mv is Int) mode = mv
            if (mode < 0 && self is android.view.View) {
                val mv2 = Rt.get(self.rootView, "mCurrentMode")
                if (mv2 is Int) mode = mv2
            }
            if (mode == lastMode) return
            lastMode = mode

            var body: android.view.View? = null
            var container: android.view.ViewGroup? = null
            val bv = Rt.get(self, "mFloatHandleView")
            if (bv is android.view.View) body = bv
            val cv = Rt.get(self, "mFloatHandleViewContainer")
            if (cv is android.view.ViewGroup) container = cv
            if (body == null && self is android.view.View) body = self
            if (container == null && body != null && body.parent is android.view.ViewGroup) {
                container = body.parent as android.view.ViewGroup
            }
            if (body == null || container == null) {
                SLog.i("FlyBar C16: body/container 未找到 mode=$mode")
                return
            }

            if (mode == 4) {
                body.visibility = android.view.View.INVISIBLE
                FlyLine.add(container)
                SLog.i("FlyBar C16: HALF → 竖线 on")
            } else {
                body.visibility = android.view.View.VISIBLE
                FlyLine.remove(container)
                SLog.i("FlyBar C16: mode=$mode → 竖线 off")
            }
        } catch (t: Throwable) {
            SLog.e("FlyBar C16 EX", t)
        }
    }
}
