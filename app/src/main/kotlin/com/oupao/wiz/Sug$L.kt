package com.oupao.wiz

/**
 * Sug$L：链接类气泡的展示 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：清空会话字段后按 wordBubble 旧值选 show(7) 或 show(4)。
 */
class `Sug$L`(
    private val pkg: String?,
    private val link: String?,
    private val bmp: android.graphics.Bitmap?,
    private val links: java.util.ArrayList<String>? = null
) : Runnable {
    override fun run() {
        var v0 = 4
        var wasWord = false
        try {
            Sug.pkg = pkg
            Sug.kPkg = pkg
            Sug.kChat = null
            Sug.kUin = null
            Sug.kType = null
            Sug.kNi = null
            Sug.kPi = null
            Sug.link = link
            Sug.linkList = links
            Sug.bmp = bmp
            Sug.txt = ""
            // sget-boolean v0, wordBubble（旧值必须先取）→ sput false → if-eqz 决定 7 还是 4
            wasWord = Sug.wordBubble
            Sug.wordBubble = false
        } catch (t: Throwable) {
            return
        }
        v0 = if (wasWord) 7 else 4
        Sug.show(v0)
    }
}
