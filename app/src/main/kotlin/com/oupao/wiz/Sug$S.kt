package com.oupao.wiz

/**
 * 名称：Sug$S —— 「文本 + 图标」气泡的显示动作（mode=2）
 *
 * 进程/调用方：system_server（Sug 内部投递到主线程）
 * 关键点：息屏时直接跳过，避免亮屏瞬间闪出一个过期气泡；
 *         气泡形态合并统一在 Sug.show() 末尾处理，这里不要重复做。
 */
class `Sug$S`(private val pkg: String, private val txt: String, private val bmp: android.graphics.Bitmap) : Runnable {
    override fun run() {
        try {
            if (!Dock.screenOff()) {
                Sug.pkg = pkg
                Sug.bmp = bmp
                Sug.txt = txt
                // 形态合并已统一放在 Sug.show() 末尾（覆盖所有显示路径），这里不再重复调用
                Sug.show(2)
            } else {
                SLog.k("Sug: 息屏 -> skip notify bubble")
            }
        } catch (t: Throwable) {
        }
    }
}
