package com.oupao.wiz

/**
 * 名称：Hook —— 按「模式号」分发的通用 hook 回调（历史遗留的统一入口）
 *
 * 进程/调用方：所有被 hook 的进程（大量安装点共用）
 * 关键点：原实现用 1~22 的整数模式号把逻辑集中到 Hooks.dispatch(mode, param)，
 *         本类只做「这个号在 before 还是 after 阶段分发」的判定；
 *         新模式请直接用 XMH.before / XMH.after lambda，不要再往这里加号。
 */
class Hook(val mode: Int) : XMH() {

    override fun beforeHookedMethod(param: XMP) {
        if (mode in BEFORE_MODES) {
            runCatching { Hooks.dispatch(mode, param) }
                .onFailure { SLog.x("hook.before", it) }
        }
    }

    override fun afterHookedMethod(param: XMP) {
        if (mode in AFTER_MODES) {
            runCatching { Hooks.dispatch(mode, param) }
                .onFailure { SLog.x("hook.after", it) }
        }
    }

    companion object {
        /** 在 before 阶段分发的模式号；before 出错只记日志、原方法照常执行 */
        private val BEFORE_MODES = setOf(2, 3, 7, 8, 12, 13, 15, 17, 20, 21, 22)

        /** 在 after 阶段分发的模式号 */
        private val AFTER_MODES = setOf(1, 4, 5, 6, 9, 10, 11, 14, 16, 18, 19)
    }
}
