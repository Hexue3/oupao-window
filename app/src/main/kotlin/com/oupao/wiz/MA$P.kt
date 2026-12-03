package com.oupao.wiz

/**
 * 名称：选择默认音乐应用
 *
 * 进程/调用方：模块 App（音乐页应用列表）
 * 关键点：保存 oupao_music_pkg 后就地刷新音乐页（不返回上一页）。
 */
class `MA$P`(private val p: String) : android.view.View.OnClickListener {
    override fun onClick(p3: android.view.View) {
        try {
            Cfg.saveStr("oupao_music_pkg", p)
            Cfg.push()
            // 不再跳回上一页（原版是 backTo(2)）：选中后就地刷新音乐页
            MainActivity.reMusic()
        } catch (t: Throwable) {
        }
    }
}
