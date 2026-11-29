package com.oupao.wiz

/**
 * 名称：贴边状态清除（把手打开时）
 *
 * 进程/调用方：system_server（FloatHandleController.onFloatOpenAnimationStartInner 之前）
 * 关键点：用户从浮标重新打开窗口，说明已不再贴边，先清掉 Dock 记录的贴边任务。
 */
class `Dock$C2` : XMH() {
    override fun beforeHookedMethod(p2: XMP) {
        try {
            Dock.clear("把手打开")
        } catch (t: Throwable) {
        }
    }
}
