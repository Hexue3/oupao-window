package com.oupao.wiz

/**
 * 名称：FlyGeom —— 扇形菜单的几何与手势判定（三个进程共用的一份真理）
 *
 * 进程/调用方：system_server（FlyH）、Launcher（FlyGate）、SystemUI（热区窗口）
 * 关键点：热区 = 以屏幕左下/右下角为圆心、半径 radius 的圆；
 *         手势必须两轴同时达标（向内 ≥ max(1.75×touchSlop, 14dp)、向上 ≥ max(0.5×touchSlop, 4dp)），
 *         反向超过 max(touchSlop, 8dp) 取消，防"先划出去又划回来"误判。
 *         本文件不依赖任何 Android 类，方便三进程复用与单测。
 */
object FlyGeom {

    /** 1 = 左下，2 = 右下，0 = 不在热区 */
    const val SIDE_NONE = 0
    const val SIDE_LEFT = 1
    const val SIDE_RIGHT = 2

    private const val INWARD_SLOP_MUL = 1.75f
    private const val UPWARD_SLOP_MUL = 0.50f
    private const val INWARD_DP = 14f
    private const val UPWARD_DP = 4f
    private const val REVERSE_TOL_DP = 8f
    // 说明：以上系数是实测校准值，正常点击（手指抖几 px）永远过不了线，点击不会被菜单抢走。

    /** 向内位移阈值（px） */
    @JvmStatic
    fun inwardThreshold(slopPx: Float, density: Float): Float {
        val d = if (density.isFinite() && density > 0f) density else 1f
        return Math.max(slopPx * INWARD_SLOP_MUL, d * INWARD_DP)
    }

    /** 向上位移阈值（px） */
    @JvmStatic
    fun upwardThreshold(slopPx: Float, density: Float): Float {
        val d = if (density.isFinite() && density > 0f) density else 1f
        return Math.max(slopPx * UPWARD_SLOP_MUL, d * UPWARD_DP)
    }

    /** 反向容忍（px） */
    @JvmStatic
    fun reverseTolerance(slopPx: Float, density: Float): Float {
        val d = if (density.isFinite() && density > 0f) density else 1f
        return Math.max(slopPx, d * REVERSE_TOL_DP)
    }

    /**
     * 这个点落在哪个角落热区里。
     *
     * @param lr 热区开关位：1=左下 2=右下（3=两个都开）、0=关
     */
    @JvmStatic
    fun side(
        x: Float,
        y: Float,
        screenW: Float,
        screenH: Float,
        radius: Float,
        lr: Int,
    ): Int {
        if (lr == 0 || radius <= 0f || screenW <= 0f || screenH <= 0f) return SIDE_NONE
        // 4176：手指常从**屏幕外**起手（压在边框/圆角外，坐标会略微超出显示区）。
        //   以前 `dy < 0 → SIDE_NONE` 把这类起手直接判成"不在热区"，最角落就永远呼不出。
        //   屏幕外的点交给半径判定：越远 dy² 越大，自然落在热区外。
        val dy = screenH - y
        val r2 = radius * radius
        // 4239：热区从「圆弧」扩成「圆弧 ∪ 底角矩形」。
        //   日志实证：用户「看着是角落」的落点是 165px（约 47dp），而半径只有 140px(40dp) → 被判圆外，
        //   于是连振动都没有（DOWN 就被丢掉）。矩形按半径的 1.7 倍覆盖底角整块，
        //   点击不受影响（DOWN 只是记录起点，真正呼出仍要 claimed 的 14dp/4dp 位移）。
        // 4258：矩形扩边从 1.7×半径收回到 1.0×半径 —— 用户反馈"触发范围和设置的大小不符"。
        //   现在角落最外侧由常驻触摸层 + transferTouch 兜底，不再需要靠放大矩形来救"最角落"。
        val rect = radius * 1.0f
        val out = radius * 0.3f
        if ((lr and 1) != 0) {
            if (x * x + dy * dy <= r2) return SIDE_LEFT
            if (x >= -out && x <= rect && dy <= rect) return SIDE_LEFT
        }
        if ((lr and 2) != 0) {
            val dx = screenW - x
            if (dx * dx + dy * dy <= r2) return SIDE_RIGHT
            if (dx >= -out && dx <= rect && dy <= rect) return SIDE_RIGHT
        }
        return SIDE_NONE
    }

    /**
     * 从 (ox,oy) 划到 (x,y) 是否已经够"像一个角落手势"（两轴同时达标）。
     *
     * @param side [side] 返回的边
     */
    @JvmStatic
    fun claimed(
        side: Int,
        ox: Float,
        oy: Float,
        x: Float,
        y: Float,
        slopPx: Float,
        density: Float,
    ): Boolean {
        if (side == SIDE_NONE) return false
        val inward = if (side == SIDE_LEFT) (x - ox) else (ox - x)
        val upward = oy - y
        val rev = reverseTolerance(slopPx, density)
        if (inward < -rev || upward < -rev) return false
        return inward >= inwardThreshold(slopPx, density) &&
            upward >= upwardThreshold(slopPx, density)
    }

    /** 这条位移是否已经"反向"到该取消的程度 */
    @JvmStatic
    fun reversed(side: Int, ox: Float, oy: Float, x: Float, y: Float, slopPx: Float, density: Float): Boolean {
        if (side == SIDE_NONE) return false
        val inward = if (side == SIDE_LEFT) (x - ox) else (ox - x)
        val upward = oy - y
        val rev = reverseTolerance(slopPx, density)
        return inward < -rev || upward < -rev
    }
}
