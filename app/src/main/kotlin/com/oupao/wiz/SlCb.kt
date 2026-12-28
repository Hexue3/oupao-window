package com.oupao.wiz

/**
 * 名称：设置页滑条回调
 *
 * 进程/调用方：模块 App（Sl 构建的各类滑条）
 * 关键点：拖动中实时预览（fly_range → FlyArea，fly_scale → FlyPrev），松手才写配置并广播；
 *   其它配置键只更新右侧数值文本。
 */
class SlCb(
    private val k: String,
    private val mn: Int,
    private val ex: Any?,
) : android.widget.SeekBar.OnSeekBarChangeListener {

    @JvmField var tv: android.widget.TextView? = null

    override fun onProgressChanged(seekBar: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
        val t = try { tv } catch (t: Throwable) { return } ?: return
        val v = progress + mn
        t.text = Sl.text(v, mn, ex)
        if (k == "oupao_fly_range") FlyArea.setLive(v)
        if (k == "oupao_fly_scale") FlyPrev.setLive(v)
    }

    override fun onStartTrackingTouch(seekBar: android.widget.SeekBar) {
        try {
            if (k == "oupao_fly_scale") FlyPrev.setLive(seekBar.progress + mn)
        } catch (t: Throwable) {
            return
        }
        if (k == "oupao_fly_range") FlyArea.setLive(seekBar.progress + mn)
    }

    override fun onStopTrackingTouch(seekBar: android.widget.SeekBar) {
        try {
            val v = (mn + seekBar.progress).toString()
            Cfg.saveStr(k, v)
            Ev.send(Ev.it("io.github.hexue3.oupao.ocr.CFG").putExtra(k, v))
            Cfg.push()
        } catch (t: Throwable) {
            return
        }
        if (k == "oupao_fly_range") FlyArea.clear()
        if (k == "oupao_fly_scale") FlyPrev.clear()
    }
}
