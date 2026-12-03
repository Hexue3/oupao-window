package com.oupao.wiz

/**
 * 名称：UiInit —— SystemUI 侧自绘 UI 的初始化入口（找 Application 创建时机）
 *
 * 进程/调用方：SystemUI（由 Boot 在 systemui 进程安装）
 * 关键点：优先挂 SystemUIApplication.onCreate；匹配不到时退到
 *         Instrumentation.callApplicationOnCreate（此时要从第 0 个实参取 Application）；
 *         两种入口都只跑一次（installed/started 双标记），最终交给 FlyS.start。
 */
class UiInit private constructor(private var instrumentation: Boolean) : XMH() {

    companion object {

        private var installed = false
        private var started = false

        @Synchronized
        @JvmStatic
        fun install(p6: ClassLoader?) {
            if (installed) {
                return
            }
            // 能力位先置 0，等真正启动成功再改 1，设置页据此判断是否可用
            Diag.put("FlyUiReady", "0")
            var v6_1: Class<*>? = null
            try {
                v6_1 = Rt.cls(p6, "com.android.systemui.SystemUIApplication")
            } catch (e: Throwable) {
                SLog.e("FlyS: SystemUI 原入口安装失败", e)
            }
            val v6_2 = if (v6_1 != null) {
                Rt.methodByName(v6_1, "onCreate", 0)
            } else {
                null
            }
            if (v6_2 == null || XBridge.hookMethod(v6_2, UiInit(false)) == null) {
                try {
                    if (!installed &&
                        XBridge.hookMethod(
                            android.app.Instrumentation::class.java.getDeclaredMethod(
                                "callApplicationOnCreate",
                                android.app.Application::class.java
                            ),
                            UiInit(true)
                        ) != null
                    ) {
                        installed = true
                        Diag.put("FlyUiEntry", "Instrumentation.callApplicationOnCreate")
                        SLog.i("FlyS: SystemUI 原入口未匹配，已挂 Application 生命周期回退")
                    }
                } catch (e: Throwable) {
                    SLog.e("FlyS: SystemUI 回退入口安装失败", e)
                }
                if (!installed) {
                    Diag.put("FlyUiEntry", "failed")
                    SLog.i("FlyS: SystemUI 入口未安装")
                }
                try {
                    start(
                        Class.forName("android.app.ActivityThread")
                            .getDeclaredMethod("currentApplication")
                            .invoke(null)
                    )
                } catch (e: Throwable) {
                    SLog.e("FlyS: 查询当前 SystemUI Application 失败", e)
                }
                return
            } else {
                installed = true
                Diag.put("FlyUiEntry", "SystemUIApplication.onCreate")
                SLog.i("FlyS: SystemUI onCreate 钩子已挂")
            }
        }

        /** 真正的启动判定：必须是 SystemUI 包、主线程可用、WindowManager 已就绪，才交给 FlyS */
        @Synchronized
        private fun start(p3: Any?) {
            if (!started && p3 is android.content.Context) {
                try {
                    if ("com.android.systemui" == p3.packageName) {
                        if (android.os.Looper.getMainLooper() != null) {
                            if (p3.getSystemService("window") is android.view.WindowManager) {
                                FlyS.start(p3)
                                // 状态栏歌词：SystemUI Context 就绪后启动媒体状态旁听
                                runCatching { StatusLyrics.onSystemUiReady(p3) }
                                    .onFailure { SLog.e("FlyS: 状态栏歌词启动失败", it) }
                                started = true
                                Diag.put("FlyUiReady", "1")
                                SLog.i(
                                    "FlyS: SystemUI 初始化入口完成，Application=" +
                                        p3.javaClass.name
                                )
                            }
                        }
                        SLog.i("FlyS: SystemUI Context/主线程尚未就绪，等待创建回调")
                        return
                    } else {
                        return
                    }
                } catch (e: Throwable) {
                    SLog.e("FlyS: SystemUI 初始化失败", e)
                }
                return
            } else {
                return
            }
        }
    }

    /** 两种入口的 thisObject 不同：Instrumentation 那条要从 args[0] 取 Application */
    override fun afterHookedMethod(p3: XMP) {
        var v0_0: Any? = p3.thisObject
        if (instrumentation) {
            if (p3.args.isNotEmpty()) {
                v0_0 = p3.args[0]
            } else {
                return
            }
        }
        start(v0_0)
    }
}
