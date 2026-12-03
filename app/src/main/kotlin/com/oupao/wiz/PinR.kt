package com.oupao.wiz

/**
 * 名称：把小窗页应用移出固定列表
 *
 * 进程/调用方：模块 App（固定列表）
 * 关键点：在列表中才移除并重建；异常一律静默（原实现就是 catch 后直接返回）。
 */
class PinR(private val c: String) : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        try {
            val list = Pins.listDesk()
            if (list.contains(c)) {
                list.removeAt(list.indexOf(c))
                Pins.saveDesk(Pins.join(list))
                Pins.build()
            }
        } catch (t: Throwable) {
            // 原实现里 catch 后 return
        }
    }
}
