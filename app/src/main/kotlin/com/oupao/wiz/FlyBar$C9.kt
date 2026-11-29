package com.oupao.wiz

/**
 * 名称：系统栏图标展开状态的旁听（多图标展开 → 切到自带栏）
 *
 * 进程/调用方：SystemUI（悬浮栏视图的 getView 回调之后）
 * 关键点：读 mIsMultiIconExpand 判断图标区是否展开，展开则隐藏系统图标条并让
 *   FlyBar 退出自带栏，收起则反向恢复；字段不存在的旧版本走整体同步的兼容路径。
 */
class `FlyBar$C9` : XMH() {
    companion object {
        @JvmField
        var last: Int = 0
    }

    override fun afterHookedMethod(p7: XMP) {
        try {
            if (!Cfg.flyUi() || !Cfg.flyUiBar()) return
            val v0 = p7.thisObject ?: return
            var v1 = 0
            val v2 = Rt.get(v0, "mIsMultiIconExpand")
            if (v2 == null) {
                // C16 兼容：没有这个字段 → 每次 getView 都按当前状态同步一次
                if (v0 is android.view.View) FlyBar.sync(v0)
                return
            }
            if (v2 is Boolean && v2) v1 = 1
            if (last != v1) {
                last = v1
                val v3 = Rt.get(v0, "mFloatIconListAnimationLayout")
                if (v3 is android.view.View) {
                    val parent = v3.parent
                    if (parent is android.view.ViewGroup) {
                        if (v1 != 0) {
                            v3.visibility = android.view.View.VISIBLE
                            FlyBar.exitBar(parent)
                            SLog.i("FlyBar ICON")
                        } else {
                            v3.visibility = android.view.View.INVISIBLE
                            FlyBar.enterBar(parent)
                            SLog.i("FlyBar BAR")
                        }
                    } else {
                        return
                    }
                } else {
                    // C16 兼容：字段不在自己身上 → 交给 apply 按类名去树里找
                    if (v0 is android.view.View) FlyBar.sync(v0)
                    return
                }
            }
        } catch (t: Throwable) {
            SLog.e("FlyBar PROBE-EX", t)
        }
    }
}
