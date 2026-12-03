package com.oupao.wiz

import android.content.Intent

/**
 * 名称：TransFix —— 放行「翻译 / 全局翻译」的启动
 *
 * 进程/调用方：system_server（挂在 OplusAppStartupManager.isAllowStartFromStartService 之前）
 * 关键点：第一次点全局翻译没反应，是因为被 ColorOS 的「应用自启动管理」拦下
 *         （AMS 那层已 Allowed）；这里只对「翻译类 action / 翻译应用目标」判成允许，
 *         其余情况保持 ROM 原判定。
 *
 * 现象：第一次点全局翻译没反应，第二次才行。
 *
 * 日志（logcat）实测：
 * ```
 * I ActivityManager: Background started FGS: Allowed [callingPackage: android; callingUid: 1000;
 *                    code:PROC_STATE_PERSISTENT]
 * I OplusAppStartupManager: prevent start com.coloros.translate/…ScreenTranslationService,
 *                    Intent { act=oplus.intent.action.GLOBAL_TRANSLATION } by android callingUid 1000, Type ss
 * W OplusAppStartupManager: isAllowStartFromStartService: prevent start com.coloros.translate
 * ```
 * 也就是说待机白名单、前台服务 appop 都已经放行（AMS 那层是 Allowed），
 * 最后拦下来的是 ColorOS 自己的「应用自启动管理」：
 *
 *   `com.android.server.am.OplusAppStartupManager#isAllowStartFromStartService(
 *        ProcessRecord callerApp, int callingPid, int callingUid,
 *        String callerPkgName, ServiceRecord s, Intent intent)`
 *
 * 这里只把「翻译类 intent 且目标就是翻译应用」这一种情况判成允许，其余判定保持 ROM 原样。
 */
object TransFix {

    private const val TAG = "TransFix"

    /** 目标应用（按 Tools.transPkg() 的顺序） */
    private val TARGETS = arrayOf(
        "com.oplus.translate",
        "com.coloros.translate",
        "com.coloros.ocrscanner"
    )

    /** 需要放行的 action */
    private val ACTIONS = arrayOf(
        "oplus.intent.action.GLOBAL_TRANSLATION",
        "oplus.intent.action.SCREEN_TRANSLATION",
        "coloros.intent.action.TRANSLATION.COMPASS"
    )

    @JvmStatic
    fun install(cl: ClassLoader?) {
        runCatching {
            val c = Rt.cls(cl, "com.android.server.am.OplusAppStartupManager")
            if (c == null) {
                SLog.i("$TAG: 未找到 OplusAppStartupManager（该 ROM 没有这段判定）")
                return@runCatching
            }
            val m = Rt.methodByName(c, "isAllowStartFromStartService", 6)
            if (m == null) {
                SLog.i("$TAG: 未找到 isAllowStartFromStartService(6 参)")
                return@runCatching
            }
            val ok = XBridge.hookMethod(m, XMH.before { p ->
                if (!Cfg.masterOn()) return@before
                val it = p.args.getOrNull(5) as? Intent ?: return@before
                val act = it.action ?: ""
                val pkg = it.`package` ?: ""
                if (!hitAction(act) && !hitPkg(pkg, act)) return@before
                // 直接判成允许：ROM 的 prevent start 分支不会再走
                p.setResult(true)
                SLog.r(TAG, "放行 " + act + " pkg=" + pkg, 400L)
            }) != null
            SLog.i("$TAG: isAllowStartFromStartService hook=" + ok)
        }.onFailure { SLog.e("$TAG: 安装失败", it) }
    }

    private fun hitAction(act: String): Boolean {
        for (a in ACTIONS) {
            if (a.equals(act, true)) return true
        }
        return false
    }

    private fun hitPkg(pkg: String, act: String): Boolean {
        if (pkg.isEmpty()) return false
        for (t in TARGETS) {
            if (t != pkg) continue
            return act.contains("TRANSLATION", true) || act.contains("OCR", true)
        }
        return false
    }
}
