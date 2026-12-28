package com.oupao.wiz

/**
 * 名称：PinL —— 固定应用格子的点击启动
 *
 * 进程/调用方：system_server（Pins 页格子）
 * 关键点：标签 c 的格式决定走哪条路：
 *         "tool#<id>" → 发 TOOL 广播；"pkg#cls[#user]" → 发 CLONE 广播（分身）；
 *         普通包名 → 用 PackageManager 拿启动 Intent 直接拉起。
 *         无论哪条路，点完都关闭设置页。
 */
class PinL(private val c: String) : android.view.View.OnClickListener {
    override fun onClick(v: android.view.View) {
        val ctx = try {
            v.context
        } catch (t: Throwable) {
            MainActivity.finishNow()
            return
        }
        if (!c.startsWith("tool#")) {
            val parts = c.split("#")
            if (parts.size < 2) {
                val pkg = Pins.pkg(c)
                if (pkg != null) {
                    val intent = ctx.packageManager.getLaunchIntentForPackage(pkg)
                    if (intent != null) {
                        intent.addFlags(268435456)
                        ctx.startActivity(intent)
                    }
                }
            } else {
                val user = if (parts.size >= 3) parts[2].toIntOrNull() ?: 0 else 0
                ctx.sendBroadcast(
                    android.content.Intent("io.github.hexue3.oupao.ocr.CLONE")
                        .putExtra("pkg", parts[0])
                        .putExtra("cls", parts[1])
                        .putExtra("user", user)
                )
            }
        } else {
            ctx.sendBroadcast(
                android.content.Intent("io.github.hexue3.oupao.ocr.TOOL").putExtra("id", c.substring(5))
            )
        }
        MainActivity.finishNow()
    }
}
