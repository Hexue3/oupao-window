package com.oupao.wiz

/**
 * MainActivity$C1：设置开关的 OnCheckedChange 回调。
 *
 * 进程/调用方：模块 App。
 * 关键点：写 Cfg 并 Toast「立即生效」。
 */
class `MainActivity$C1`(
    private val this0: MainActivity,
    private val key: String
) : android.widget.CompoundButton.OnCheckedChangeListener {
    override fun onCheckedChanged(p7: android.widget.CompoundButton, p8: Boolean) {
        val v1: String
        try {
            v1 = key
            Cfg.save(v1, p8)
        } catch (t: Throwable) {
            return
        }
        val msg = if ("oupao_egg_master" != v1) "立即生效" else "已保存，立即生效"
        android.widget.Toast.makeText(this0, msg, 0).show()
    }
}
