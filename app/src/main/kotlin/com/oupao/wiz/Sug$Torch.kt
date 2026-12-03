package com.oupao.wiz

/**
 * Sug$Torch：手电筒触发 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：Sug.torchFire()。
 */
class `Sug$Torch` : Runnable {
    override fun run() {
        Sug.torchFire()
    }
}
