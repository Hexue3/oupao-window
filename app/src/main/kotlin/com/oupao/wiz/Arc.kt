package com.oupao.wiz

/**
 * 名称：Arc —— 角度制三角函数的近似计算（纯数学，无 Android 依赖）
 *
 * 进程/调用方：通用（扇形菜单的几何/图标摆位计算）
 * 关键点：用多项式展开代替 Math.cos/sin，省掉热点路径上的三角函数开销；
 *         精度只覆盖 0~90° 量级的小角度，不要拿去算大角度。
 */
object Arc {
    /** 角度制余弦近似：1 - x²/2 + x⁴/24 - x⁶/720（x 为弧度） */
    @JvmStatic
    fun cosDeg(p5: Float): Float {
        val v1 = (p5 * 0.01745329f) * (p5 * 0.01745329f)
        val v2 = v1 * v1
        return ((1.0f - v1 * 0.5f) + v2 * 0.04166667f) - v2 * v1 * 0.001388889f
    }

    /** 角度制正弦近似：x·(1 - x²/6 + x⁴/120 - x⁶/5040) */
    @JvmStatic
    fun sinDeg(p5: Float): Float {
        val v5 = p5 * 0.01745329f
        val v1 = v5 * v5
        val v2 = v1 * v1
        return v5 * (((1.0f - v1 * 0.1666667f) + v2 * 0.008333334f) - v2 * v1 * 0.0001984127f)
    }

    /**
     * 按格数 p4 估算可用半径：A/p4 - B/p4²。
     * 两个常数是实测标定的经验系数（不是数学常数），改动会直接改变扇形/图标间距。
     */
    @JvmStatic
    fun t0(p4: Int): Float {
        return (1113587712 / p4.toFloat()) - (1094084198 / (p4.toFloat() * p4.toFloat()))
    }
}
