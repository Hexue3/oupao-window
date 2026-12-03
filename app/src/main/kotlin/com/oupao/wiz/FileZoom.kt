package com.oupao.wiz

import android.app.ActivityOptions
import android.content.Intent
import android.os.Bundle

/**
 * 4040：文件打开（content:// / file://）→ 用 ROM 自己的小窗启动通道，一次到位开成**正常小窗**。
 *
 * ## 之前那些版本为什么不对
 * 之前是「放行原启动 + 往它的 ActivityOptions 里注入
 * `extra_window_mode=100` / `windowingMode=100` / `mZoomLaunchFlags=5` / `LaunchScenario=1`」。
 * 实测（4032~4035 日志）这条链只把 task 的 windowingMode 变成 100，并没有走 ROM 的
 * zoom 启动流程：
 *  - `FlexibleTaskController` 把它当「柔性任务」初始化（LaunchScenario=1 + HasCaption），
 *    尺寸按默认 flexible scale 铺到大半个屏幕 —— 所以「大小不对、不是正常小窗」；
 *  - `OplusZoomStarter.updateTaskForZoom` 对**新 task** 不执行（要求 topNonFinishingActivity），
 *    所以 `OplusZoomStateManager.enterZoom/initZoomTaskState`（建 taskInfo、alwaysOnTop、
 *    rootTask.resize）从来没跑，root task 一直是显示区全屏；
 *  - 最后只能靠 900ms 后 `switchFocusedTaskToZoom` 兜底「缩」一下 —— 于是先全屏、再缩，
 *    并且会把当时的前台全屏 task 也卷进转换（用户反馈「把全屏前台拉成小窗」）。
 *
 * ## ROM 自己的正规通道
 * `OplusZoomWindowManagerService.startZoomWindow(intent, bundle, userId, callPkg, intentGrants)`
 * （`OplusZoomStarter.startZoomWindowWithGrants`）内部是：
 * ```
 * ActivityStarter s = mStartController.obtainStarter(intent, "startZoomWindow");
 * s.setCallingUid(callUid).setCallingPid(callPid).setCallingPackage(callPkg);
 * s.setIntentGrants(intentGrants);      // ← 原启动那份 URI 授权跟着走
 * s.setActivityOptions(newOptions, callPid, callUid).execute();
 * ```
 * 也就是说它把「原启动的 NeededUriGrants」一起交给新的 ActivityStarter，
 * 于是既是一次到位的小窗，content:// 读权限也不会丢。
 *
 * 这正是 ROM 自己 `FlexibleWindowManagerService.startZoomFromFlexibleWindow()`
 * （从柔性窗口拉起目标应用）的做法，参数是：
 * ```
 * extraBundle.putInt("androidx.activity.LaunchScenario", 0);
 * extraBundle.putBoolean("androidx.activity.LaunchEmbedded", false);
 * bundle.putInt("extra_window_mode", 100);
 * ```
 * 这一版就照抄这套参数，不再往 options 里塞别的键。
 */
object FileZoom {

    /** HookStarter 用来识别「这次启动是 FileZoom 自己发起的」，直接放行避免递归 */
    const val EXTRA_STARTED = "oupao.filezoom.started"

    /**
     * @param intent     原启动的 Intent（含 content:// 的 data 与授权 flag）
     * @param origOptions 原启动的 options bundle（保留它的原有内容，不覆盖）
     * @param grants     原启动 request 里的 NeededUriGrants —— 缺了它授权就会丢
     * @return true 表示已由 startZoomWindow 接管（调用方应取消原启动）
     */
    @JvmStatic
    fun open(
        intent: Intent?,
        origOptions: Bundle?,
        userId: Int,
        callPkg: String?,
        grants: Any?
    ): Boolean {
        if (intent == null) return false
        // 防递归：startZoomWindow 内部还会再走一次 ActivityStarter，
        // 打上标记让 HookStarter 对这次启动完全放行（不再接管）。
        runCatching { intent.putExtra(EXTRA_STARTED, 1) }
        val svc = zoomService() ?: run {
            SLog.r("FZoom", "FZoom: 拿不到 OplusZoomWindowManagerService")
            return false
        }
        val bundle = buildOptions(origOptions)
        val m = svc.javaClass.declaredMethods.firstOrNull {
            it.name == "startZoomWindow" && it.parameterCount == 5
        } ?: run {
            SLog.r("FZoom", "FZoom: 找不到 5 参 startZoomWindow")
            return false
        }
        m.isAccessible = true
        val ret = runCatching {
            m.invoke(svc, intent, bundle, userId, callPkg, grants) as? Int
        }.onFailure { SLog.e("FZoom: startZoomWindow 异常", it) }.getOrNull()
        SLog.r(
            "FZoom",
            "FZoom: startZoomWindow ret=" + ret + " grant=" + (grants != null) +
                " callPkg=" + callPkg + " u=" + userId +
                " dat=" + intent.dataString?.take(60), 600L
        )
        return ret != null && ret >= 0
    }

    private fun zoomService(): Any? = runCatching {
        val cl = Cfg.sysContext()?.classLoader ?: return@runCatching null
        val cls = Class.forName("com.android.server.wm.OplusZoomWindowManagerService", false, cl)
        val f = cls.getDeclaredField("sInstance")
        f.isAccessible = true
        f.get(null)
    }.getOrNull()

    /**
     * 照 ROM `startZoomFromFlexibleWindow()` 的参数：只加「是小窗启动」+「不是柔性任务」。
     * `ActivityOptions.fromBundle / getExtraBundle` 都是 @hide（编译期不可见），所以走反射。
     */
    private fun buildOptions(origOptions: Bundle?): Bundle {
        val cls = ActivityOptions::class.java
        val opts = runCatching {
            if (origOptions == null) null else
                cls.getMethod("fromBundle", Bundle::class.java).invoke(null, origOptions) as? ActivityOptions
        }.getOrNull() ?: ActivityOptions.makeBasic()
        // LaunchScenario=0 / 无 HasCaption：明确「这不是 FlexibleTask 的柔性启动」，
        // 免得 FlexibleTaskController 又按柔性任务的大尺寸去初始化。
        runCatching {
            val extra = cls.getMethod("getExtraBundle").invoke(opts) as? Bundle
            if (extra != null) {
                extra.putInt("androidx.activity.LaunchScenario", 0)
                extra.putBoolean("androidx.activity.LaunchEmbedded", false)
                extra.putBoolean("androidx.activity.HasCaption", false)
            }
        }
        val b = runCatching { opts.toBundle() }.getOrNull() ?: Bundle()
        b.putInt("extra_window_mode", 100)
        return b
    }
}
