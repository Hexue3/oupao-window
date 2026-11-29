package com.oupao.wiz

/**
 * Diag$Recv：诊断结果广播接收器。
 *
 * 进程/调用方：模块 App。
 * 关键点：extra 为空时回退直读文件，避免卡片停在「正在读取」。
 */
class `Diag$Recv` : android.content.BroadcastReceiver() {
    override fun onReceive(p5: android.content.Context, p6: android.content.Intent) {
        try {
            SLog.i("Diag: recv ${p6.action}")
            var data = p6.getStringExtra("data")
            if (data.isNullOrEmpty()) {
                // 实测：回包能收到，但 data 里可能是空的 -> 卡片会一直停在"正在读取模块状态"。
                val sb = StringBuilder()
                Diag.readAll(sb)
                SLog.i("Diag: recv extra 为空, 回退读文件 len=${sb.length}")
                data = if (sb.isNotEmpty()) sb.toString() else null
            } else {
                SLog.i("Diag: recv extra len=${data.length}")
            }
            Diag.appData = data
            Diag.refresh()
        } catch (t: Throwable) {
        }
    }
}
