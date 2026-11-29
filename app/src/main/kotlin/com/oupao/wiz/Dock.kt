package com.oupao.wiz

/**
 * 名称：贴边小窗保活（贴边 / 息屏时不被系统暂停）
 *
 * 进程/调用方：system_server（WMS 侧）
 * 关键点：记录最近一个贴边 Task（sTask/sId/sPkg），hook 悬浮窗打开动画与
 *   TaskFragment.startPausing；C16 与 C17 是两套独立实现，C17 在 DockKeepC17。
 */
class Dock {
    companion object {
        @JvmField
        var sId: Int = 0

        @JvmField
        var sMiss: Int = 0

        @JvmField
        var sPkg: String? = null

        @JvmField
        var sTask: Any? = null

        /**
         * 3260：最近一次贴边动画开始的时刻。
         *
         * 实测：贴边动画刚播完的那几百毫秒里，ROM 的过渡通道还是忙的，
         * 我们的 `switchFocusedTaskToZoom` 会被当成"已在进行中的过渡"合并掉 ——
         * 窗口 12ms 就落到小窗位置、**没有任何动画**（用户反馈"有贴边小窗时转小窗没动效"）。
         */
        @JvmField
        @Volatile
        var markedAt: Long = 0L

        @JvmStatic
        fun clear(p2: String?) {
            sMiss = 0
            sTask = null
            sPkg = null
            if (sTask != null) {
                SLog.i("DockKeep 清除($p2)")
            }
        }

        /** 贴边动画开始入口：打时间戳（markedAt），供后续「转小窗」避开过渡合并 */
        private fun hookFloat(p3: ClassLoader?) {
            val v0_4: Class<*>?
            try {
                v0_4 = Rt.cls(p3, "com.android.server.wm.ExitFlexibleTaskToFloatStrategy")
            } catch (e: Throwable) {
                SLog.e("Dock: hookFloat 异常", e)
                return
            }
            if (v0_4 == null) {
                SLog.i("Dock: 未找到 ExitFlexibleTaskToFloatStrategy")
                return
            }
            val v2_1 = arrayOf<Class<*>>()
            val v0_1 = Rt.method(v0_4, "startToFloatAnimation", v2_1)
            if (v0_1 == null) {
                SLog.i("Dock: 未找到 startToFloatAnimation")
                return
            }
            XBridge.hookMethod(v0_1, `Dock$C1`())
            SLog.i("Dock: 已挂钩 startToFloatAnimation")
        }

        private fun hookHandle(p6: ClassLoader?) {
            val v0_2: Class<*>?
            try {
                v0_2 = Rt.cls(p6, "com.android.server.wm.FloatHandleController")
            } catch (e: Throwable) {
                SLog.e("Dock: hookHandle 异常", e)
                return
            }
            if (v0_2 != null) {
                val v1_4 = Rt.cls(p6, "com.android.server.wm.Task")
                val v2_1 = Rt.cls(p6, "com.android.server.wm.floathandle.FloatHandleInfo")
                if (v1_4 != null && v2_1 != null) {
                    val v3_1 = arrayOf<Class<*>>(
                        v1_4,
                        java.lang.Boolean.TYPE,
                        android.graphics.Rect::class.java,
                        v2_1
                    )
                    val v0_3 = Rt.method(v0_2, "onFloatOpenAnimationStartInner", v3_1)
                    if (v0_3 == null) {
                        SLog.i("Dock: 未找到 onFloatOpenAnimationStartInner")
                        return
                    }
                    XBridge.hookMethod(v0_3, `Dock$C2`())
                    SLog.i("Dock: 已挂钩 onFloatOpenAnimationStartInner")
                    return
                }
            }
            SLog.i("Dock: FloatHandle 依赖类缺失")
        }

        /** 息屏保活：拦 TaskFragment.startPausing 的两个重载 + ActivityRecord.stopIfPossible */
        private fun hookSleep(p7: ClassLoader?) {
            val v0_1: Class<*>?
            try {
                v0_1 = Rt.cls(p7, "com.android.server.wm.TaskFragment")
            } catch (e: Throwable) {
                SLog.e("Dock: hookSleep 异常", e)
                return
            }
            if (v0_1 != null) {
                val v1_1 = Rt.cls(p7, "com.android.server.wm.ActivityRecord")
                if (v1_1 != null) {
                    val v2_1 = arrayOf<Class<*>>(
                        java.lang.Boolean.TYPE,
                        java.lang.Boolean.TYPE,
                        v1_1,
                        String::class.java
                    )
                    val v2_2 = Rt.method(v0_1, "startPausing", v2_1)
                    if (v2_2 != null) {
                        XBridge.hookMethod(v2_2, `Dock$C7`())
                        SLog.i("Dock: 已挂钩 startPausing(4)")
                    }
                    val v2_5 = arrayOf<Class<*>>(
                        java.lang.Boolean.TYPE,
                        v1_1,
                        String::class.java
                    )
                    val v2_6 = Rt.method(v0_1, "startPausing", v2_5)
                    if (v2_6 != null) {
                        XBridge.hookMethod(v2_6, `Dock$C8`())
                        SLog.i("Dock: 已挂钩 startPausing(3)")
                    }
                    val v2_9 = Rt.methodByName(v1_1, "stopIfPossible", 0)
                    if (v2_9 != null) {
                        XBridge.hookMethod(v2_9, `Dock$C9`())
                        SLog.i("Dock: 已挂钩 stopIfPossible")
                    }
                    return
                }
            }
            SLog.i("Dock: 息屏保活依赖类缺失")
        }

        @JvmStatic
        fun info(): String = "task#$sId pkg=" + Win.taskPkg(sTask)

        /** 3314/3377：C17 复用 C16 已验证的标记/暂停 hook。
         *  不直接改 C16 的 install 流程，只把这几个安装函数暴露给 DockKeepC17。 */
        @JvmStatic
        fun installC16Hooks(p1: ClassLoader?) {
            hookFloat(p1)
            hookHandle(p1)
            hookSleep(p1)
        }

        @JvmStatic
        fun install(p1: ClassLoader?) {
            // 3314：**C17 与 C16 隔离**。
            //   「小窗贴边时继续播放 / 贴边小窗息屏后继续播放」在 C17 上不生效
            //   （ROM 的 pause/stop 路径变了），这两个功能的 C17 实现单独放
            //   DockKeepC17；下面这套 C16 已验证过的 hook 一个字都不动。
            if (Cfg.isC17()) {
                try {
                    DockKeepC17.install(p1)
                } catch (t: Throwable) {
                    SLog.e("Dock: DockKeepC17 安装异常", t)
                }
                try {
                    Diag.flush()
                } catch (_: Throwable) {
                }
                SLog.i("Dock: C17 分支（DockKeepC17 已安装）")
                return
            }
            hookFloat(p1)
            hookHandle(p1)
            hookSleep(p1)
            try {
                Diag.flush()
                SLog.i("Dock: 安装流程结束")
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun isDocked(p3: Any?): Boolean {
            // 3377：C17 的贴边窗口由 DockKeepC17 维护。
            //   C16 这里依赖 Hooks.sTask（最近一个小窗的 caption）；C17 贴边后
            //   caption 可能被释放，sTask 变 null 会把状态误清掉。C17 只认
            //   Dock.sTask + taskId 是否还存在，见 DockKeepC17.isDocked。
            if (Cfg.isC17()) {
                return DockKeepC17.isDocked(p3)
            }
            var v0_0 = 0
            try {
                if (Win.sameTask(sTask, p3)) {
                    if (Win.sameTask(Hooks.task(), p3)) {
                        sMiss = 0
                        v0_0 = 1
                    } else {
                        val v1_3 = sMiss + 1
                        sMiss = v1_3
                        if (v1_3 <= 20) {
                            v0_0 = 1
                        } else {
                            SLog.i("DockKeep 自动清除(窗口已不在)")
                            clear("DockKeep 自动清除(窗口已不在)")
                        }
                    }
                } else {
                    sMiss = 0
                    // 注意：这里**不要**再加"边缘浮动小窗也算贴边"的兜底（1955 试过，已回退）。
                    // 原因：兜底会让更多窗口被当成贴边 → 上滑时系统要暂停它、被我们挡下 →
                    // 小窗一直 RESUMED，系统无法完成多任务过渡，表现为"上滑手势失效、直接回桌面"。
                }
            } catch (_: Throwable) {
                return false
            }
            return v0_0 != 0
        }

        @JvmStatic
        fun mark(p3: Any?) {
            sMiss = 0
            markedAt = android.os.SystemClock.uptimeMillis()   // 3260
            sTask = p3
            sPkg = Win.taskPkg(p3)
            sId = Win.taskId(p3)
            SLog.i("DockKeep 记录: ${info()}")
        }

        /**
         * 3379：C17 的两个开关必须独立生效。
         *
         * 旧逻辑 `dockKeep() || (screenKeep() && screenOff())`：
         *   只开「小窗贴边时继续播放」时，息屏也会被 dockKeep 挡住暂停，
         *   导致「贴边小窗息屏后继续播放」开关关掉仍生效。
         *
         * C17：
         *   - 非息屏：只看 dockKeep（小窗贴边）
         *   - 息屏：只看 screenKeep（贴边小窗息屏）
         * C16 保持原逻辑不变。
         */
        @JvmStatic
        fun keepOn(): Boolean {
            if (Cfg.isC17()) {
                if (screenOff()) {
                    return Cfg.screenKeep()
                }
                return Cfg.dockKeep()
            }
            return Cfg.dockKeep() || Cfg.screenKeep() && screenOff()
        }

        @JvmStatic
        fun screenOff(): Boolean {
            var v0 = 0
            val v1_2 = Ctx.get()
            if (v1_2 != null) {
                val v1_3 = v1_2.getSystemService("power")
                if (v1_3 != null && java.lang.Boolean.FALSE == Rt.callNoArg(v1_3, "isInteractive")) {
                    v0 = 1
                }
            }
            return v0 != 0
        }
    }
}
