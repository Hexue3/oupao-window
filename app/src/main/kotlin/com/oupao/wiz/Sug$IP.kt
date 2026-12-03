package com.oupao.wiz

/**
 * 名称：Sug$IP —— 「应用安装完成」气泡的显示动作
 *
 * 进程/调用方：system_server（Sug 内部投递到主线程）
 * 关键点：只按包名走 Sug.install() 的安装气泡路径，异常静默。
 */
class `Sug$IP`(private val p: String) : Runnable {
    override fun run() {
        try {
            Sug.install(p)
        } catch (t: Throwable) {
        }
    }
}
