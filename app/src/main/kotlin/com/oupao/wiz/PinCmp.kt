package com.oupao.wiz

/**
 * 名称：PinCmp —— 固定应用列表的排序比较器（按拼音首字母分组）
 *
 * 进程/调用方：system_server（Pins/PinUI 构建列表时）
 * 关键点：标签格式为「显示名\u0001包名」，比较时先剥掉 \u0001 之后的部分；
 *         首字母为 "#"（非中文/字母）的一律排在最后，同组内再按显示名排序。
 */
class PinCmp : java.util.Comparator<Any?> {
    /** 取 "\u0001" 之前的显示名 */
    private fun lbl(p: String): String {
        val i = p.indexOf('\u0001')
        return if (i >= 0) p.substring(0, i) else p
    }

    /** 排序失败（标签不是 String 等）返回 0，保持原序而不是抛异常中断列表构建 */
    override fun compare(a: Any?, b: Any?): Int {
        return try {
            val l0 = lbl(a as String)
            val l1 = lbl(b as String)
            val f0 = PinUI.firstLetter(l0)
            val f1 = PinUI.firstLetter(l1)
            when {
                f0 != "#" && f1 != "#" -> {
                    val c = f0.compareTo(f1)
                    if (c == 0) l0.compareTo(l1) else c
                }
                f0 != "#" -> -1
                f1 == "#" -> l0.compareTo(l1)
                else -> 1
            }
        } catch (t: Throwable) {
            0
        }
    }
}
