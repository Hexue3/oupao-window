package com.oupao.wiz

/**
 * 名称：WMS / ATMS 对象的字段读取工具
 *
 * 进程/调用方：通用（反射访问 Task / ActivityRecord / caption 等系统对象）
 * 关键点：全部按字段名/方法名反射，读不到返回 null 或 0；
 *   sameTask 以 taskId 比较，是「是否同一贴边/小窗任务」的核心判据。
 */
class Win {
    companion object {
        @JvmStatic
        fun actPkg(p2: Any?): String? {
            var v0_0: String? = null
            if (p2 != null) {
                val v1_1 = Rt.get(p2, "packageName")
                if (v1_1 !is String) {
                    v0_0 = null
                } else {
                    return v1_1
                }
            }
            return v0_0
        }

        @JvmStatic
        fun actTask(p3: Any?): Any? {
            var v0_0: Any? = null
            if (p3 != null) {
                val v1_3 = Rt.callNoArg(p3, "getTask")
                if (v1_3 == null) {
                    val v1_5 = Rt.get(p3, "mTaskFragment")
                    if (v1_5 != null) {
                        val v1_0 = Rt.callNoArg(v1_5, "getTask")
                        if (v1_0 != null) {
                            return v1_0
                        }
                    }
                    v0_0 = Rt.get(p3, "mTask")
                } else {
                    return v1_3
                }
            }
            return v0_0
        }

        @JvmStatic
        fun actUid(p3: Any?): Int {
            var v0 = 0
            if (p3 != null) {
                val v1_1 = Rt.callNoArg(p3, "getUid")
                if (v1_1 is Number) {
                    v0 = v1_1.toInt()
                }
            }
            return v0
        }

        @JvmStatic
        fun capTask(p1: Any?): Any? = Rt.get(p1, "mTask")

        @JvmStatic
        fun fragAct(p2: Any?): Any? {
            var v0_0: Any? = null
            if (p2 != null) {
                val v1_1 = Rt.get(p2, "mResumedActivity")
                if (v1_1 == null) {
                    v0_0 = Rt.get(p2, "mLastPausedActivity")
                } else {
                    return v1_1
                }
            }
            return v0_0
        }

        @JvmStatic
        fun sameTask(p3: Any?, p4: Any?): Boolean {
            // 原版 Win:164-200 —— 移植时这里丢了 return false，
            // 导致对任意两个非 null 对象都返回 true，进而 Dock.isDocked 把所有任务都当成贴边任务、
            // 全局挡 startPausing（多任务过渡卡死 → 上滑直接回桌面）。这里按原实现还原。
            return try {
                if (p3 == null || p4 == null) return false
                if (p3 === p4) return true
                val v1 = taskId(p3)
                val v2 = taskId(p4)
                if (v1 < 0) false else v1 == v2
            } catch (_: Throwable) {
                false
            }
        }

        /** 依次尝试 topRunningActivity / getRootActivity / getTopActivity，覆盖不同版本 */
        @JvmStatic
        fun taskAct(p4: Any?): Any? {
            if (p4 != null) {
                val v1_1 = arrayOf("topRunningActivity", "getRootActivity", "getTopActivity")
                var v2_1 = 0
                while (v2_1 < 3) {
                    val v3_3 = Rt.callNoArg(p4, v1_1[v2_1])
                    if (v3_3 == null) {
                        v2_1++
                    } else {
                        return v3_3
                    }
                }
            }
            return null
        }

        @JvmStatic
        fun taskId(p3: Any?): Int {
            var v0 = 0
            if (p3 != null) {
                val v1_1 = Rt.get(p3, "mTaskId")
                if (v1_1 is Number) {
                    v0 = v1_1.toInt()
                }
            }
            return v0
        }

        @JvmStatic
        fun taskPkg(p2: Any?): String? {
            var v0: String? = null
            val v1 = taskAct(p2)
            if (v1 != null) {
                v0 = actPkg(v1)
            }
            return v0
        }

        /** 当前栈顶 Activity 的类名（支付页检测用） */
        @JvmStatic
        fun taskTopClass(p2: Any?): String? {
            val a = taskAct(p2) ?: return null
            var c = Rt.get(a, "mActivityComponent")
            if (c is android.content.ComponentName) {
                return c.className
            }
            c = Rt.callNoArgQ(a, "getClassName")
            return if (c is String) c else null
        }

        @JvmStatic
        fun taskUid(p2: Any?): Int {
            var v0 = 0
            val v1 = taskAct(p2)
            if (v1 != null) {
                v0 = actUid(v1)
            }
            return v0
        }

        /**
         * 3245：这个 task 当前是否处在"弹性窗口自定义过渡"里（非 0 = 在过渡）。
         *
         * 对应 ROM 自己的判定（`FlexibleCaptionView.shouldIgnoreTouchEvent`）：
         * ```
         * mTask.getWrapper().getExtImpl().hasFlexibleCustomTransitionType(2048 = TRANSIT_FULL_SWITCH_TO_DEFAULT)
         * ```
         * 实测日志：`shouldIgnoreTouchEvent: task is in TRANSIT_FULL_SWITCH_TO_DEFAULT`
         * —— 快速"开小窗 → 点窗外关 → 再开"时，关窗/开窗那一刻窗口还在做过渡动画。
         * 过渡中途去开/关会被 ROM 排队或合并，表现就是"卡一下然后没动画直接变窗口 / 窗口显示不全"。
         */
        @JvmStatic
        fun flexTransition(task: Any?): Int {
            try {
                val w = Rt.callNoArg(task, "getWrapper")
                val ext = Rt.callNoArg(w, "getExtImpl")
                val v = Rt.callNoArg(ext, "getFlexibleCustomTransitionType")
                if (v is Number) {
                    return v.toInt()
                }
            } catch (_: Throwable) {
            }
            return 0
        }

        /**
         * 3255：把当前最近的几个任务打到日志里（诊断"黑底/图层残留"用）。
         *
         * 出问题时我们只能看到自己的日志，看不到 ROM 的图层栈；
         * 用 `ActivityTaskManager.getTasks(n)` 拿 RunningTaskInfo（taskId / 包名 / bounds / 是否可见），
         * 就能判断"小窗还在、后面那个 task 还在不在、它的 bounds 是不是已经变了但没重排"。
         */
        @JvmStatic
        fun dumpTop(tag: String) {
            try {
                val c = Class.forName("android.app.ActivityTaskManager")
                val svc = Rt.invoke(Rt.methodByName(c, "getService", 0), null, null)
                val list = Rt.callLoose(svc, "getTasks", arrayOf<Any?>(8))
                if (list !is List<*>) {
                    SLog.i("Dump($tag): getTasks 失败")
                    return
                }
                val sb = StringBuilder("Dump($tag):")
                for (t in list) {
                    val id = Rt.get(t, "taskId")
                    val top = Rt.get(t, "topActivity")
                    val bounds = Rt.get(t, "bounds")
                    val vis = Rt.get(t, "isVisible")
                    sb.append(" [").append(id)
                        .append(' ').append(Rt.callNoArg(top, "getPackageName"))
                        .append(' ').append(bounds)
                        .append(" vis=").append(vis).append(']')
                }
                SLog.i(sb.toString())
            } catch (t: Throwable) {
                SLog.i("Dump($tag) 异常: $t")
            }
        }

        @JvmStatic
        fun zoomState(p4: Any?): Int {
            var v0_0 = 0
            if (p4 != null) {
                val v4_1 = Rt.callNoArg(p4, "getWrapper")
                if (v4_1 != null) {
                    val v4_2 = Rt.callNoArg(v4_1, "getExtImpl")
                    if (v4_2 != null) {
                        val v2_0 = Rt.callNoArg(v4_2, "getFlexibleZoomState")
                        if (v2_0 !is Number) {
                            val v2_1 = Rt.get(v4_2, "mFlexibleZoomState")
                            if (v2_1 is Number) {
                                v0_0 = v2_1.toInt()
                            }
                        } else {
                            return v2_0.toInt()
                        }
                    }
                }
            }
            return v0_0
        }
    }
}
