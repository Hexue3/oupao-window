package com.oupao.wiz

/**
 * 名称：HookL —— 剪贴板写入的监听（复制链接 → 气泡/闲鱼解析）
 *
 * 进程/调用方：system_server（挂在 ClipboardService 的 setPrimaryClip 之前）
 * 关键点：第一个实参是 ClipData，只取第 0 条文本；
 *         同文本 1s 内重复触发直接跳过（App 常连写两三次剪贴板）；
 *         闲鱼短链先给 Idle 处理，Idle 不认领才交给 Sug 出普通链接气泡。
 */
class HookL : XMH() {
    companion object {
        /** 上次处理的文本与时间戳，用于去重 */
        @JvmField
        var lastTs: Long = 0
        @JvmField
        var lastTxt: String? = null
    }

    override fun beforeHookedMethod(p11: XMP) {
        val args = try {
            p11.args
        } catch (t: Throwable) {
            return
        }
        if (args.isNotEmpty()) {
            val v0 = args[0]
            if (v0 is android.content.ClipData && v0.itemCount > 0) {
                val text = v0.getItemAt(0)?.text?.toString()
                if (text != null) {
                    val now = android.os.SystemClock.uptimeMillis()
                    if (lastTxt == null || lastTxt != text || now - lastTs > 1000) {
                        lastTxt = text
                        lastTs = now
                        SLog.i("Clip: 钩子触发 len=${text.length}")
                        // 闲鱼链接先交给 Idle（它认得 m.tb.cn 短链、会先解析真实地址）。
                        var src: String? = null
                        if (args.size > 1 && args[1] is String) {
                            src = args[1] as String
                        }
                        if (Idle.onClip(text, src)) {
                            return
                        }
                        Sug.onClip(text)
                    }
                }
            }
        }
    }
}
