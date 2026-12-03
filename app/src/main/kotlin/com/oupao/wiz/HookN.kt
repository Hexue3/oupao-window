package com.oupao.wiz

/**
 * 名称：通知回调钩子
 *
 * 进程/调用方：system_server（通知服务）
 * 关键点：把回调参数原样转给 Hooks.onNotify 处理，异常一律吞掉，不影响通知链路。
 */
class HookN : com.oupao.wiz.XMH() {
    override fun beforeHookedMethod(p1: com.oupao.wiz.XMP) {
        try {
            com.oupao.wiz.Hooks.onNotify(p1)
        } catch (__e_v0: Throwable) {
        }
    }
}
