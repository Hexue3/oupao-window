package com.oupao.wiz

/**
 * 名称：音乐应用长按菜单的「隐藏 / 取消隐藏」
 *
 * 进程/调用方：模块 App（音乐页列表项）
 * 关键点：不在自定义列表里就加入 hidden；在自定义列表里则移除，并同时写入 custom_hid，
 *   防止被「内置候选 / 名字含音乐」的规则重新加回来。
 */
class `MA$MQ`(private val p: String) : android.view.View.OnLongClickListener {
    override fun onLongClick(p8: android.view.View): Boolean {
        val pkg: String
        val custom: String
        try {
            pkg = p
            custom = Cfg.getStr("oupao_music_custom", "")
        } catch (t: Throwable) {
            return true
        }
        if (!MusTxt.has(custom, pkg)) {
            val hidden = Cfg.getStr("oupao_music_hidden", "")
            if (!MusTxt.has(hidden, pkg)) {
                Cfg.saveStr("oupao_music_hidden", MusTxt.add(hidden, pkg))
            }
        } else {
            Cfg.saveStr("oupao_music_custom", MusTxt.remove(custom, pkg))
            // 同时写进 hidden：否则它会被「内置候选 / 名字含音乐」重新加回来
            val hid = Cfg.getStr("oupao_music_custom_hid", "")
            if (!MusTxt.has(hid, pkg)) {
                Cfg.saveStr("oupao_music_custom_hid", MusTxt.add(hid, pkg))
            }
        }
        Cfg.push()
        MainActivity.reMusic()
        return true
    }
}
