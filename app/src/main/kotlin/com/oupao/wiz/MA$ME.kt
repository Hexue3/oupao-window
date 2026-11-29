package com.oupao.wiz

/**
 * MA$ME：音乐自定义包名输入框的确定回调。
 *
 * 进程/调用方：模块 App。
 * 关键点：校验非空、逐行去重写入 oupao_music_custom，并刷新。
 */
class `MA$ME`(private val e: android.widget.EditText, private val d: android.app.Dialog?) : android.content.DialogInterface.OnClickListener {
    override fun onClick(p6: android.content.DialogInterface, p7: Int) {
        val v0 = try {
            e.text.toString().trim()
        } catch (t: Throwable) {
            return
        }
        if (v0.isNotEmpty()) {
            val v1 = Cfg.getStr("oupao_music_custom", "")
            if (!v1.contains(v0)) {
                Cfg.saveStr("oupao_music_custom", v1 + v0 + "\n")
            }
            Cfg.saveStr("oupao_music_pkg", v0)
            Cfg.push()
            d?.dismiss()
            MainActivity.reMusic()
        }
    }
}
