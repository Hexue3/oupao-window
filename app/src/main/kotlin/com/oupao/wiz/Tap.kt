package com.oupao.wiz

/**
 * 名称：长按静音手势
 *
 * 进程/调用方：system_server（小窗 caption 的触摸回调）
 * 关键点：DOWN 后延时 480ms 触发，提前 cancel 即不生效；
 *   仅当任务处于小窗态（zoomState 2~3）时按 uid 调 Mute.toggle 切换静音。
 */
object Tap {
    private var sCap: Any? = null
    private var sOn = false
    private var sR: Runnable? = null

    @JvmStatic fun cancel() { sOn = false }

    @JvmStatic fun cap(): Any? = sCap

    @JvmStatic
    fun down(cap: Any?, x: Float, y: Float) {
        sCap = cap
        sOn = true
        Hooks.main()?.let { h ->
            sR?.let { h.removeCallbacks(it) }
            val r = Lp()
            sR = r
            h.postDelayed(r, 480)
        }
    }

    @JvmStatic
    fun fire() {
        if (!sOn) return
        sOn = false
        sR = null
        if (Cfg.muteDirect()) {
            var task = Win.capTask(sCap)
            if (task == null) task = Hooks.task()
            if (task != null) {
                val state = Win.zoomState(task)
                val pkg = Win.taskPkg(task)
                val uid = Win.taskUid(task)
                SLog.i("长按静音: state=$state pkg=$pkg")
                if (state in 2..3 && pkg != null && uid >= 0) {
                    Mute.toggle(uid, pkg)
                }
            }
        }
    }
}
