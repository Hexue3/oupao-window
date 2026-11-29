package com.oupao.wiz

class `MA$MR`(private val d: android.app.Dialog) : android.view.View.OnClickListener, android.view.View.OnLongClickListener {
    companion object {
        private fun run(self: `MA$MR`) {
            // 必须两侧一起清（只删 App 侧会被 /data/system/oupao_cfg 的旧值盖住）
            try {
                val hid = Cfg.getStr("oupao_music_hidden", "")
                val cust = Cfg.getStr("oupao_music_custom", "")
                if (!hid.isNullOrEmpty() && !cust.isNullOrEmpty()) {
                    val move = StringBuilder()
                    for (line in hid.split("\n")) {
                        val t = line.trim()
                        if (t.isEmpty()) continue
                        if (MusTxt.has(cust, t)) {
                            // 曾经是手动添加的 → 迁到 custom_hid，继续保持「已移除」
                            if (!MusTxt.has(move.toString(), t)) {
                                move.append(t).append("\n")
                            }
                        }
                    }
                    if (move.isNotEmpty()) {
                        val old = Cfg.getStr("oupao_music_custom_hid", "")
                        Cfg.saveStr("oupao_music_custom_hid", (old ?: "") + move.toString())
                    }
                    // 其余（被隐藏的内置应用）**清掉 = 恢复**
                    Cfg.clearKey("oupao_music_hidden")
                } else {
                    Cfg.clearKey("oupao_music_hidden")
                }
            } catch (ignore: Throwable) {
                Cfg.clearKey("oupao_music_hidden")
            }
            self.d.dismiss()
            MainActivity.reMusic()
        }
    }

    override fun onClick(p4: android.view.View) {
        try {
            run(this)
        } catch (t: Throwable) {
        }
    }

    override fun onLongClick(p4: android.view.View): Boolean {
        try {
            run(this)
        } catch (t: Throwable) {
        }
        return true
    }
}
