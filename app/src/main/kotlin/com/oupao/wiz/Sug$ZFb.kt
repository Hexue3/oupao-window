package com.oupao.wiz

/**
 * Sug$ZFb：小窗未起来时的兜底打开 Runnable。
 *
 * 进程/调用方：system_server。
 * 关键点：目标已前台/已用 PendingIntent 打开则跳过；否则按通知用户启动。
 */
class `Sug$ZFb`(private val i: android.content.Intent, private val p: String) : Runnable {
    override fun run() {
        try {
            val it = i
            val want = p
            if (it == null || want == null) {
                SLog.i("ZFb: intent/pkg 为空，跳过")
                return
            }
            // 原实现：目标已在前台 → 说明小窗/聊天页已经起来了，不能再兜底
            val fg = Sug.fgPkg()
            val hit = fg != null && fg.startsWith(want)
            if (hit) {
                SLog.i("ZFb: 目标已在前台，跳过兜底 fg=$fg")
                return
            }
            val ctx = Sug.ctx
            if (ctx == null) {
                SLog.i("ZFb: ctx 为空，跳过")
                return
            }
            if (Sug.piSendZoom()) {
                SLog.i("ZFb: 已用通知 PendingIntent 打开，跳过")
                return
            }
            // 2910：必须用**通知来的那个用户**启动；否则 QQ/微信有分身时会弹「主应用/分身应用选择」。
            val u = Sug.notifUserId()
            if (u != 0) {
                FrameworkExt.startActivityAsUser(ctx, it, FrameworkExt.userHandleOf(u))
            } else {
                ctx.startActivity(it)
            }
            SLog.i("ZFb: 小窗未起来, 已普通打开 dat=${it.dataString} fg=$fg want=$want")
        } catch (t: Throwable) {
            SLog.e("ZFb: 异常", t)
        }
    }
}
