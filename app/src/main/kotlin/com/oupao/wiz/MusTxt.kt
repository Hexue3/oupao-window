package com.oupao.wiz

/**
 * 音乐页那几个以换行分隔的列表（自定义包名 / 隐藏列表）的行级工具。
 *
 * 为什么不能用 contains()：
 *   contains 是**子串匹配**。比如 custom 里已经有 "com.tencent.mm"，
 *   再选 "com.tencent.mm.ui" 时 contains 命中 → 判定成「已存在」→ 不写入 → 添加无效；
 *   反过来 isHid 用 contains 判断隐藏，也会被子串误伤。
 *   所以一律改成**逐行精确比较**。
 */
object MusTxt {
    /** 列表里是否精确包含这一行 */
    @JvmStatic
    fun has(list: String?, item: String?): Boolean {
        if (list == null || item.isNullOrEmpty()) return false
        return list.split("\n").any { it.trim() == item }
    }

    /** 追加一行（已存在则不重复加） */
    @JvmStatic
    fun add(list: String?, item: String): String {
        val cur = list ?: ""
        if (has(cur, item)) return cur
        val sb = StringBuilder(cur)
        if (sb.isNotEmpty() && sb[sb.length - 1] != '\n') sb.append("\n")
        return sb.append(item).append("\n").toString()
    }

    /** 去掉一行 */
    @JvmStatic
    fun remove(list: String?, item: String): String {
        if (list.isNullOrEmpty()) return ""
        val sb = StringBuilder()
        for (line in list.split("\n")) {
            val t = line.trim()
            if (t.isNotEmpty() && t != item) sb.append(t).append("\n")
        }
        return sb.toString()
    }
}
