package com.oupao.wiz

/**
 * 名称：FlyForgetSize —— 横屏小窗关闭后「不记住上次尺寸」
 *
 * 进程/调用方：system_server（挂在 FlexibleTaskLayoutController 的两个布局方法上）
 * 关键点：横屏时既不让「布局记忆」写入、也不让旧几何覆盖，这样 task 被复用时
 *         launchBounds 停在 ROM 现算的默认值；不碰 task 生命周期，不影响贴边/迷你往返。
 *         普通关闭只把 task 退回后台（bounds 保留），侧滑返回才销毁 task，
 *         两条路径分别由 updateLayoutInfo / changeFlexibleTaskInfo 触发。
 *
 * 现网结论（ColorOS services.jar）：
 *  - 普通关闭（X）走 ExitFlexibleTaskToBackStrategy → moveTaskToBack，bounds 原样保留；
 *    下次开窗要么 takeReusableOptionFromSource 直接用 task.getBounds()，要么
 *    changeFlexibleTaskInfo 用横屏记忆（键=包名|机型|横竖屏）覆盖。
 *  - 侧滑返回 → task 被真正销毁（removeFromRecents）→ 下次全新 task，
 *    adjustInfoForSmallRule 第一行 task==null 直接 return → 用 ROM 默认尺寸。
 */
object FlyForgetSize {

    /** 横屏 + 「关闭小窗后恢复默认大小」开关都开才生效 */
    private fun active(): Boolean = land() && Cfg.zoomForgetSize()

    private fun land(): Boolean = runCatching {
        android.content.res.Resources.getSystem().configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
    }.getOrDefault(false)

    @JvmStatic
    fun install(cl: ClassLoader?) {
        runCatching {
            val cls = Rt.cls(cl, "com.android.server.wm.FlexibleTaskLayoutController")
            if (cls == null) {
                SLog.i("FlyForgetSize: 未找到 FlexibleTaskLayoutController")
                return
            }
            var n = 0
            runCatching {
                val m = Ref.methodByName(cls, "updateLayoutInfo", 1) ?: return@runCatching
                XBridge.hookMethod(m, XMH.before { p ->
                    if (active()) {
                        p.returnEarly = true
                        SLog.r("FlyForgetSize", "横屏不写布局记忆", 2000L)
                    }
                })
                n++
            }.onFailure { SLog.e("FlyForgetSize: 挂 updateLayoutInfo 失败", it) }

            runCatching {
                val m = Ref.methodByName(cls, "changeFlexibleTaskInfo", 3) ?: return@runCatching
                XBridge.hookMethod(m, XMH.before { p ->
                    if (active()) {
                        p.returnEarly = true
                        SLog.r("FlyForgetSize", "横屏不用旧几何覆盖", 2000L)
                    }
                })
                n++
            }.onFailure { SLog.e("FlyForgetSize: 挂 changeFlexibleTaskInfo 失败", it) }

            SLog.i("FlyForgetSize: 已挂钩数=" + n)
        }.onFailure { SLog.e("FlyForgetSize: 安装失败", it) }
    }
}
