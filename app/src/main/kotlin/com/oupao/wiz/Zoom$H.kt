package com.oupao.wiz

/**
 * 名称：小窗启动请求的旁听（startZoomWindow 前置）
 *
 * 进程/调用方：system_server（小窗窗口管理服务侧）
 * 关键点：只做诊断与防拉回——刚被关闭的包在冷却期内直接返回 2 拒绝启动，
 *   避免遗留的呼出请求把收尾中的小窗重新拉回前台；
 *   日志只打组件名与 extras 数量，避免 Intent 全量 toString 的开销。
 */
class `Zoom$H` : XMH() {
    override fun beforeHookedMethod(p7: XMP) {
        val args = try {
            p7.args
        } catch (t: Throwable) {
            return
        }
        if (args.size >= 4) {
            val v0 = args[0]
            // 原来直接 args[0].toString() = Intent 全量 toString（含 extras），
            // extras 带 Parcelable/Bitmap 时开销不可控。改成只打组件名 + extras 数量。
            if (v0 is android.content.Intent) {
                val ex = v0.extras
                SLog.v("Zoom: intent comp=${v0.component}" +
                    " extras=${if (ex == null) "none" else ex.keySet().size}")
                // 4133：刚被关闭的小窗，退出收尾没走完时，遗留的呼出请求
                // 会把它 TO_FRONT 拉回前台 —— 冷却期内对同包直接拒绝。
                var pkg = v0.getPackage()
                if (pkg == null && v0.component != null) {
                    pkg = v0.component!!.packageName
                }
                if (pkg != null && Hooks.closeCoolingPkg(pkg)) {
                    SLog.i("Zoom: 包刚被关闭 → 拒绝 startZoomWindow（防拉回）pkg=$pkg")
                    p7.setResult(2)
                    return
                }
            } else {
                SLog.v("Zoom: intent type=${if (v0 == null) "null" else v0.javaClass.name}")
            }
            SLog.v("Zoom: call=${args[3]}")
            SLog.v("Zoom: user=${args[2]}")
            Sug.noteChat(v0)
        }
    }
}
