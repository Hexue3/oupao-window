package com.oupao.wiz

/**
 * 名称：Sug$I —— 「安装应用」气泡的显示动作（携带图标）
 *
 * 进程/调用方：system_server（Sug 内部投递到主线程）
 * 关键点：显示前把 Sug 的会话状态全部清空（聊天/uin/类型等），只留包名与图标，
 *         再用 mode=6 走安装类气泡的展示路径。
 */
class `Sug$I`(private val pkg: String, private val bmp: android.graphics.Bitmap) : Runnable {
    override fun run() {
        try {
            Sug.pkg = pkg
            Sug.kPkg = pkg
            Sug.kChat = null
            Sug.kUin = null
            Sug.kType = null
            Sug.kNi = null
            Sug.kPi = null
            Sug.bmp = bmp
            Sug.txt = ""
            Sug.show(6)
        } catch (t: Throwable) {
        }
    }
}
