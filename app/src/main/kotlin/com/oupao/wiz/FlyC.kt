package com.oupao.wiz

/**
 * 名称：FlyC —— 把 FlyS 的状态同步动作投递到主线程执行
 *
 * 进程/调用方：SystemUI（FlyS 内部 post 到主线程）
 * 关键点：FlyS 的界面状态只能在主线程改，所以包成 Runnable 交给 Handler；
 *         同步失败一律吞掉，避免影响 SystemUI 主线程。
 */
class FlyC : Runnable {
    override fun run() {
        try {
            FlyS.syncMain()
        } catch (t: Throwable) {
            // 原实现里 catch 后直接 return，保持吞异常语义
        }
    }
}
