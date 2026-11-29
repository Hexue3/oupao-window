package com.oupao.wiz

/**
 * 名称：Side$H —— 侧边栏滑动拦截的「微信放行」判断
 *
 * 进程/调用方：SystemUI（侧边栏手势判定链）
 * 关键点：第一个实参是前台包名；只有微信（com.tencent.mm）在前台时返回 false 放行，
 *         其余包名原样走 ROM 判定（避免把侧边栏手势挡死）。
 */
class `Side$H` : XMH() {
    override fun beforeHookedMethod(p3: XMP) {
        val args = try {
            p3.args
        } catch (t: Throwable) {
            return
        }
        if (args.isNotEmpty()) {
            val pkg = args[0] as String?
            if (pkg == null || "com.tencent.mm" != pkg) {
                return
            } else {
                SLog.i("Side: 微信在前台, 侧边栏放行")
                p3.setResult(java.lang.Boolean.FALSE)
            }
        }
    }
}
