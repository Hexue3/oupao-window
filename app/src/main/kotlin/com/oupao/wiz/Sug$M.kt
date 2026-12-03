package com.oupao.wiz

/**
 * Sug$M：图片类气泡的展示 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：清空会话字段后 show(5)。
 */
class `Sug$M`(private val pkg: String?, private val bmp: android.graphics.Bitmap?) : Runnable {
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
            Sug.show(5)
        } catch (t: Throwable) {
        }
    }
}
