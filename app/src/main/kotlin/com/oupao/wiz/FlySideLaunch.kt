package com.oupao.wiz

import android.os.SystemClock

/**
 * 3997：横屏时「从哪个角落呼出菜单」决定小窗开在左边还是右边。
 *
 * 逆向结论（ColorOS 16/17，oplus-services.jar）：
 *  - 侧边栏是靠 ActivityOptions 里的 `start_zoom_at_other_side`
 *    （13 = FLAG_ON_START_DEFAULT_ZOOM_AT_LEFT_SIDE / 14 = ...RIGHT_SIDE）
 *    一路传到 `OplusFlexibleTaskLayoutPolicy#offsetSingleFlexibleBounds(rect, visibleSize, realSize, flag)`，
 *    由 flag 决定 `left = margin`（左）还是 `left = screenW - margin - w`（右）。
 *  - 系统**不按手指坐标**决定左右，所以想控制位置只能改这个 flag（或事后改 rect）。
 *
 * 这里不改 Bundle（历史上有被 PLK110 忽略的先例），直接在 system_server 里改写 flag。
 */
object FlySideLaunch {

    private const val FLAG_LEFT = 13
    private const val FLAG_RIGHT = 14
    private const val VALID_MS = 4000L

    @Volatile private var armedSide = 0
    @Volatile private var armedAt = 0L

    /** 扇形菜单呼出时调用：记下这一侧。只在横屏生效，竖屏完全保持 ROM 原行为 */
    @JvmStatic
    fun armSide(side: Int) {
        runCatching {
            // 3999：受「Flyme菜单」页总开关控制（关掉菜单功能时不要影响开窗位置）
            if (!Cfg.flyMaster()) {
                armedSide = 0
                return
            }
            val dm = Cfg.sysContext()?.resources?.displayMetrics ?: return
            if (dm.widthPixels <= dm.heightPixels) {
                armedSide = 0
                return
            }
            if (side != FlyGeom.SIDE_LEFT && side != FlyGeom.SIDE_RIGHT) {
                return
            }
            armedSide = side
            armedAt = SystemClock.uptimeMillis()
        }
    }

    /** 取一次就作废，避免影响后续（非本菜单发起的）开窗 */
    private fun consume(): Int {
        val s = armedSide
        if (s == 0) {
            return 0
        }
        if (SystemClock.uptimeMillis() - armedAt > VALID_MS) {
            armedSide = 0
            return 0
        }
        armedSide = 0
        return s
    }

    @JvmStatic
    fun install(cl: ClassLoader?) {
        runCatching {
            val cls = Rt.cls(cl, "com.android.server.wm.OplusFlexibleTaskLayoutPolicy")
            if (cls == null) {
                SLog.i("FlySideLaunch: 未找到 OplusFlexibleTaskLayoutPolicy")
                return
            }
            val m = Ref.methodByName(cls, "offsetSingleFlexibleBounds", 4)
            if (m == null) {
                SLog.i("FlySideLaunch: 未找到 offsetSingleFlexibleBounds")
                return
            }
            XBridge.hookMethod(m, XMH.before { p ->
                val s = consume()
                if (s == 0) {
                    return@before
                }
                val flag = if (s == FlyGeom.SIDE_LEFT) FLAG_LEFT else FLAG_RIGHT
                p.setArg(3, flag)
                SLog.r("FlySideLaunch", "改写开窗侧 flag=" + flag, 1000L)
            })
            SLog.i("FlySideLaunch: offsetSingleFlexibleBounds 已挂钩")
        }.onFailure { SLog.e("FlySideLaunch: 挂钩失败", it) }
    }
}
