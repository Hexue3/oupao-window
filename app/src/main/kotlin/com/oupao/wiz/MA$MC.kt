package com.oupao.wiz

/**
 * MA$MC：音乐页「选择应用」按钮点击。
 *
 * 进程/调用方：模块 App。
 * 关键点：打开 MusPick 应用选择器；Context 兜底 Cfg.ctx。
 */
class `MA$MC`(private val d: android.app.Dialog) : android.view.View.OnClickListener {
    override fun onClick(p7: android.view.View) {
        var ctx: android.content.Context? = null
        try {
            if (p7 != null) {
                ctx = p7.context
            }
            if (ctx == null) {
                ctx = Cfg.ctx
            }
        } catch (t: Throwable) {
            return
        }
        if (ctx == null) {
            return
        }
        try {
            if (ctx is android.app.Activity && ctx.isFinishing()) {
                return
            }
        } catch (ignore: Throwable) {
        }
        // 直接弹出应用选择器（原来只能手输包名）；手输入作为选择器里的一个按钮保留
        MusPick.show(ctx)
    }
}
