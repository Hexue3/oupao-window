package com.oupao.wiz

/**
 * 名称：Module —— 包加载分发的汇总点
 *
 * 进程/调用方：所有被 hook 的进程（由 XInit.dispatch 调用）
 * 关键点：Boot.dispatch 按包名装各功能 hook，Web.tryHook 单独处理浏览器（via/heytap）；
 *         整段包在 try 里 —— 任何一个模块装钩子失败都不能拖垮所在进程。
 */
class Module {

    fun handleLoadPackage(lp: LPP) {
        try {
            Boot.dispatch(lp)
            runCatching { Web.tryHook(lp.packageName, lp.classLoader) }
        } catch (t: Throwable) {
            SLog.e("oupao: handleLoadPackage 异常", t)
        }
    }
}
