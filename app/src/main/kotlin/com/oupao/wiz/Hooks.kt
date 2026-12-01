package com.oupao.wiz

import android.app.ActivityOptions
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.ProviderInfo
import android.graphics.Point
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import java.lang.reflect.Method
import java.util.ArrayList
import java.util.HashMap

/**
 * Hooks：系统 hook 安装与回调总表。
 *
 * 进程/调用方：system_server / SystemUI。
 * 关键点：按进程/包名分发安装 WMS、caption、通知等 hook；保持全部 public static 方法/字段的 JVM 签名（@JvmStatic / @JvmField）。
 */
class Hooks private constructor() {

    companion object {

        @JvmField
        var CL: ClassLoader? = null

        private var miniOrg: Rect? = null
        private var miniScale = 0f
        private var miniTid = 0
        /** 3998：miniOrg 记录时的屏幕方向，方向变了就不能拿旧矩形恢复 */
        private var miniOrient = 0

        private fun orientNow(): Int = try {
            android.content.res.Resources.getSystem().configuration.orientation
        } catch (t: Throwable) {
            1
        }

        @JvmField
        var sCapH = 0

        @JvmField
        var sCapW = 0

        @JvmField
        var sCaption: Any? = null

        private var sDownT = 0L
        private var sDownX = 0f
        private var sDownY = 0f
        /** 3173：最近一次 MOVE 的位移（给小窗手势判定用：区分横向/纵向） */
        @JvmField
        var sMoveDx = 0f

        @JvmField
        var sMoveDy = 0f

        private var sLastT = 0L
        private var sLastX = 0f
        private var sLastY = 0f

        @JvmField
        var sLocX = 0f

        @JvmField
        var sLocY = 0f

        private var sMain: Handler? = null
        private var sOutT = 0

        @JvmField
        var sOutside = false

        private var sRawRect: Rect? = null

        @JvmField
        var sTapOK = false

        private var sTask: Any? = null
        private var sWriteFixDone = false

        @JvmField
        var sysDone = false

        private fun adoptNewest() {
            val v0: Any?
            try {
                v0 = CapR.newestCap()
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null && v0 !== sCaption) {
                val v1_2 = CapR.newestTask()
                if (v1_2 != null) {
                    sTask = v1_2
                }
                val v2 = CapR.newestRect()
                if (v2 != null) {
                    sRawRect = v2
                }
                sCaption = v0
                SLog.v("BarTap: \u63a5\u7ba1\u5269\u4e0b\u7684\u5c0f\u7a97\u4e3a\u5f53\u524d\u5c0f\u7a97")
            }
        }

        @JvmStatic
        fun applyMiniRect(p6: Rect, p7: Any?, p8: Any?, p9: Float) {
            try {
                if (p6 != null && p7 != null && p8 != null) {
                    val v0_5 = arrayOf<Any?>(p6, p7, java.lang.Float.valueOf(p9))
                    Rt.callLoose(p8, "resizeTaskByVisibleBounds", v0_5)
                    val v0_1 = arrayOf<Any?>(p7, java.lang.Integer.valueOf(2), p6, p6, java.lang.Float.valueOf(p9))
                    Rt.callLoose(p8, "updateTaskExtraInfo", v0_1)
                    val v0_4 = arrayOf<Any?>(p7)
                    val v0_6 = Rt.callLoose(p8, "getFlexibleInfoManager", v0_4)
                    if (v0_6 != null) {
                        val v1_10 = arrayOf<Any?>(java.lang.Boolean.TRUE)
                        Rt.callLoose(v0_6, "markVisibleBoundsManuallyChanged", v1_10)
                    }
                    val v0_8 = StringBuilder()
                    v0_8.append("MiniBig: apply ")
                    v0_8.append(p6)
                    SLog.i(v0_8.toString())
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        private fun barInfo(): String {
            if (viewRectNow() == null) {
                return "bar=null"
            } else {
                val v1_1 = StringBuilder()
                v1_1.append("bar=")
                v1_1.append(viewRectNow())
                return v1_1.toString()
            }
        }

        /** 关闭/全屏校验的公共流程 */
        private fun checkX(tag: String, timeoutMsg: String, done: String, n: Int, which: Int) {
            if (sCaption != null) {
                if (n >= 2) {
                    SLog.i(tag + ": \u6821\u9a8c\u8d85\u65f6(" + timeoutMsg + ")")
                    return
                } else {
                    if (which == 1) {
                        verifyClosed(n + 1)
                    } else {
                        verifyFull(n + 1)
                    }
                    return
                }
            } else {
                SLog.i(tag + ": " + done)
                return
            }
        }

        @JvmStatic
        fun checkClosed(p3: Int) {
            checkX("\u5173\u95ed\u5c0f\u7a97",
                "\u539f\u751f\u7b56\u7565\u5df2\u6267\u884c, \u53ef\u80fd\u4ecd\u5728\u8fc7\u6e21",
                "\u5df2\u786e\u8ba4\u5173\u95ed", p3, 1)
        }

        @JvmStatic
        fun checkFull(p3: Int) {
            checkX("\u5168\u5c4f",
                "\u53ef\u80fd\u4ecd\u5728\u8fc7\u6e21",
                "\u5df2\u786e\u8ba4\u79bb\u5f00\u5c0f\u7a97", p3, 2)
        }

        internal fun clampRect(p8: Rect): Rect {
            FlyH.dims()
            val v0 = FlyH.sw
            val v1 = FlyH.sh
            val v2 = p8.width()
            val v3 = p8.height()
            if (v2 > v0 || v3 > v1) {
                return p8
            } else {
                var v4 = p8.left
                if (v4 < 0) {
                    v4 = 0
                }
                if (v4 + v2 > v0) {
                    v4 = v0 - v2
                    if (v4 < 0) {
                        v4 = 0
                    }
                }
                var v5_1 = p8.top
                if (v5_1 < 0) {
                    v5_1 = 0
                }
                if (v5_1 + v3 > v1) {
                    v5_1 = v1 - v3
                    if (v5_1 < 0) {
                        v5_1 = 0
                    }
                }
                return Rect(v4, v5_1, v4 + v2, v5_1 + v3)
            }
        }

        private fun clickNativeCloseButton() {
            val v0_0 = sCaption
            if (v0_0 is View) {
                val v1_2 = Rt.get(v0_0, "mCloseView")
                if (v1_2 is View) {
                    val v2_2 = v0_0 as View
                    val v3_1 = v1_2 as View
                    try {
                        if (!v3_1.performClick()) {
                            val v4_2 = IntArray(2)
                            v3_1.getLocationInWindow(v4_2)
                            val v5_1 = IntArray(2)
                            v2_2.getLocationInWindow(v5_1)
                            val v7_1 = v4_2[1]
                            val v9_1 = v5_1[1]
                            val v10_4 = Math.max(1, v3_1.width / 2) + v4_2[0] - v5_1[0]
                            val v11_5 = Math.max(1, v3_1.height / 2) + v7_1 - v9_1
                            val v12_1 = SystemClock.uptimeMillis()
                            val v14_1 = v12_1 + 60
                            val v17 = v10_4.toFloat()
                            val v18 = v11_5.toFloat()
                            val v4_3 = MotionEvent.obtain(v12_1, v14_1, 0, v17, v18, 0)
                            val v5_2 = MotionEvent.obtain(v12_1, v14_1, 1, v17, v18, 0)
                            v2_2.dispatchTouchEvent(v4_3)
                            v2_2.dispatchTouchEvent(v5_2)
                            v4_3.recycle()
                            v5_2.recycle()
                            SLog.i("\u5173\u95ed\u5c0f\u7a97: \u5df2\u53d1\u9001\u5408\u6210\u70b9\u51fb")
                        } else {
                            SLog.i("\u5173\u95ed\u5c0f\u7a97: performClick=true")
                            return
                        }
                    } catch (__e_v0_1: Throwable) {
                        SLog.e("\u5173\u95ed\u5c0f\u7a97: \u5408\u6210\u70b9\u51fb\u5931\u8d25", __e_v0_1)
                        return
                    }
                }
            }
            return
        }

        private fun clipExtra(p3: ClassLoader) {
            val v0_1: Class<*>?
            try {
                v0_1 = Rt.cls(p3, "com.android.server.clipboard.ClipboardService\$ClipboardImpl")
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_1 != null) {
                val v1_2 = Rt.methodByName(v0_1, "checkAndSetPrimaryClip", 6)
                if (v1_2 != null) {
                    XBridge.hookRaw(v1_2, HookL())
                    SLog.i("Link: checkAndSetPrimaryClip \u5df2\u6302(\u7edf\u4e00\u5165\u53e3)")
                }
            }
            return
        }

        private fun closeFlexible() {
            val v0 = main()
            if (v0 == null) {
                doClose()
                return
            } else {
                v0.post(Act(1, 0))
                return
            }
        }

        /** 多开小窗：关闭指定 caption 的那扇窗（窗外点击必须走这条） */
        internal fun closeFlexibleFor(caption: Any?) {
            val h = main()
            if (h == null) {
                doCloseFor(caption)
                return
            }
            h.post(Runnable { doCloseFor(caption) })
        }

        @JvmStatic
        fun decide(p2: Boolean, p3: Int): Boolean {
            if (!p2) {
                return if (p3 < 1) false else true
            } else {
                return true
            }
        }

        @JvmStatic
        fun dispatch(p0: Int, p1: XMP) {
            when (p0) {
                1 -> onAttachInfo(p1)
                2 -> onWarn(p1)
                3 -> onVideoCheck(p1)
                28 -> onToggleRecents(p1)
                4 -> onCaptionCtor(p1)
                5 -> onCaptionRect(p1)
                6 -> onCaptionRect(p1)
                7 -> onCaptionRelease(p1)
                8 -> onCaptionTouch(p1)
                9 -> onCapStyle(p1)
                10 -> onCapStyle(p1)
                11 -> onCornerSetup(p1)
                12 -> onCornerAlpha(p1)
                13 -> onCornerAlpha(p1)
                14 -> onCapStyle(p1)
                15 -> onCapTap(p1)
                16 -> onCornerFlag(p1)
                17 -> onMenuShowing(p1)
                18 -> onGestureMode(p1)
                19 -> return
                20 -> onCapRegion(p1)
                21 -> onMiniAnim(p1)
                22 -> onMiniInfo(p1)
                23 -> return   // 2817 已废弃: onHandleRegion
                24, 25 -> return // 2817 已废弃: onScaleProbe
                26, 27 -> return // 2817 已废弃: onCapTouch
                else -> onAttachInfo(p1)
            }
        }

        // 3189：关闭去重
        private var closeCap: Any? = null
        private var closeTask: Any? = null
        private var closeAt = 0L

        @JvmStatic
        fun doClose() {
            doCloseTarget(sCaption, sTask)
        }

        /** 多开小窗：按当前 caption 对应的 task 关闭 */
        private fun doCloseFor(caption: Any?) {
            var task: Any? = null
            try {
                task = CapR.task(caption)
            } catch (ignore: Throwable) {
            }
            if (task == null) {
                try {
                    task = Rt.get(caption, "mTask")
                } catch (ignore: Throwable) {
                }
            }
            doCloseTarget(caption, task ?: sTask)
        }

        private fun doCloseTarget(caption: Any?, task: Any?) {
            val v1_0 = caption
            val v0_0 = task
            // 关窗动作一开始就收联系人卡片
            try { ContactBar.onZoomClosed(Win.taskId(v0_0)) } catch (ignore: Throwable) {}
            // 4467：窗口被关闭 → 忘记它记住的迷你窗位置（下次重新开窗回默认）
            runCatching { MiniUI.clearPos(v0_0) }
            val now = SystemClock.uptimeMillis()
            if (now - closeAt < 800L) {
                val sameCap = v1_0 != null && v1_0 === closeCap
                val sameTask = v0_0 != null && v0_0 === closeTask
                val nullish = v1_0 == null && v0_0 == null
                if (sameCap || sameTask || nullish) {
                    SLog.i("关闭小窗: 忽略重复请求 " + (now - closeAt) + "ms")
                    return
                }
            }
            closeCap = v1_0
            closeTask = v0_0
            closeAt = now
            SLog.i("\u5173\u95ed\u5c0f\u7a97: \u5f00\u59cb")
            noteClosedTask(v0_0)
            if (!tryNativeExitFor(v1_0, v0_0)) {
                SLog.i("\u5173\u95ed\u5c0f\u7a97: \u539f\u751f\u7b56\u7565\u4e0d\u53ef\u7528, \u56de\u9000\u5408\u6210\u70b9\u51fb")
                clickNativeCloseButton()
                return
            } else {
                verifyClosed(0)
                return
            }
        }

        private fun focus(p3: Any?) {
            try {
                if (p3 != null && sCaption !== p3) {
                    var v0_1: Any? = CapR.task(p3)
                    val v1 = CapR.rect(p3)
                    if (v0_1 == null) {
                        v0_1 = Rt.get(p3, "mTask")
                    }
                    if (v0_1 == null) {
                        if (v1 == null) {
                            SLog.v("BarTap: focus \u6ca1\u6709\u8be5\u5c0f\u7a97\u8bb0\u5f55")
                        }
                    } else {
                    }
                    sCaption = p3
                    if (v0_1 != null) {
                        sTask = v0_1
                    }
                    if (v1 != null) {
                        sRawRect = v1
                    }
                    SLog.v("BarTap: \u5df2\u5207\u5230\u6309\u4e0b\u7684\u90a3\u4e2a\u5c0f\u7a97")
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun focusedInfo(): String? {
            val v0_0: String?
            val v1_1: Any?
            try {
                v1_1 = Rt.invoke(Rt.methodByName(Class.forName("android.app.ActivityTaskManager"), "getService", 0), null, null)
            } catch (__e_v1: Throwable) {
                return null
            }
            if (v1_1 != null) {
                val v1_2 = Rt.callNoArgQ(v1_1, "getFocusedRootTaskInfo")
                if (v1_2 != null) {
                    val v2_2 = StringBuilder()
                    v2_2.append(Rt.get(v1_2, "taskId"))
                    v2_2.append("|")
                    val v3_4 = Rt.get(v1_2, "topActivity")
                    var v5 = ""
                    if (v3_4 is ComponentName) {
                        v5 = v3_4.className
                    }
                    v2_2.append(v5)
                    v0_0 = v2_2.toString()
                    return v0_0
                }
            }
            return null
        }

        @JvmStatic
        fun focusedUserId(): Int {
            val v1_1: Any?
            try {
                v1_1 = Rt.invoke(Rt.methodByName(Class.forName("android.app.ActivityTaskManager"), "getService", 0), null, null)
            } catch (__e_v1: Throwable) {
                return 0
            }
            if (v1_1 != null) {
                val v1_2 = Rt.callNoArgQ(v1_1, "getFocusedRootTaskInfo")
                if (v1_2 != null) {
                    val v1_3 = Rt.get(v1_2, "userId")
                    if (v1_3 is Integer) {
                        return v1_3.toInt()
                    }
                }
            }
            return 0
        }

        private fun fullscreenFlexible() {
            val v0 = sCaption
            if (v0 != null) {
                val v1_2 = Rt.get(v0, "mFlexibleTaskController")
                var v2: Any? = sTask
                if (v2 == null) {
                    v2 = Rt.get(v0, "mTask")
                }
                if (v1_2 != null && v2 != null) {
                    val v3_1 = Rt.cls(CL, "com.android.server.wm.ExitFlexibleTaskToFullStrategy")
                    if (v3_1 != null) {
                        val v4_2 = arrayOf<Any?>(v2, java.lang.Boolean.TRUE)
                        val v3_2 = Rt.newInstance(v3_1 as Class<*>, v4_2)
                        if (v3_2 != null) {
                            val v4_4 = arrayOf<Any?>(java.lang.Integer.valueOf(16384))
                            Rt.callLoose(v3_2, "setSourceFrom", v4_4)
                            val v4_6 = arrayOf<Any?>(v3_2)
                            Rt.callLoose(v1_2, "exitFlexibleTaskWindowInnerLocked", v4_6)
                            SLog.i("\u5168\u5c4f: \u5df2\u8c03\u7528\u539f\u751f\u5168\u5c4f\u7b56\u7565(0x4000)")
                            verifyFull(0)
                            return
                        }
                    }
                }
            }
            SLog.i("\u5168\u5c4f: \u7f3a\u5c11 caption/controller/task \u6216\u7b56\u7565\u4e0d\u53ef\u7528")
            return
        }

        @JvmStatic
        fun gameBlock(): Boolean {
            var v0_0 = false
            var v1 = false
            try {
                v0_0 = Cfg.gameBlock()
                v1 = Sug.gameOn
                val v2_2 = StringBuilder()
                v2_2.append("FlyGame: gameBlock=")
                v2_2.append(v0_0)
                v2_2.append(" gameOn=")
                v2_2.append(v1)
                SLog.r("r-fly-game", v2_2.toString(), 5000L)
            } catch (__e_v0: Throwable) {
                return false
            }
            if (!v0_0 || !v1) {
                return false
            } else {
                return true
            }
        }

        private fun handleTap(p12: Any?, p13: Float, p14: Float, p15: Long) {
            if (!sOutside) {
                val v0_3 = StringBuilder()
                v0_3.append("BarTap: tap x=")
                v0_3.append(p13.toInt())
                v0_3.append(" y=")
                v0_3.append(p14.toInt())
                SLog.v(v0_3.toString())
                val v0_1 = Cfg.doubleTapClose()
                val v1_2 = Cfg.landscapeFullscreen()
                if ((v0_1 or v1_2) != false) {
                    val v3_8 = sLastT
                    if (v3_8 > 0 && p15 - v3_8 <= 350) {
                        val v7_4 = Ctx.dp(80).toFloat()
                        if (Math.abs(p13 - sLastX) < v7_4 && Math.abs(p14 - sLastY) < v7_4) {
                            // 双击是否算"落在小白条上"
                            if (!HandBar.isForwardingNow() &&
                                (Cfg.handBar() || !onDoubleTapBar(p12, p13, p14))) {
                                val v3_11 = StringBuilder()
                                v3_11.append("\u53cc\u51fb\u5ffd\u7565: \u4e0d\u5728\u5c0f\u767d\u6761\u4e0a ")
                                v3_11.append(barInfo())
                                v3_11.append(" p1=")
                                v3_11.append(sLastX.toInt())
                                v3_11.append(",")
                                v3_11.append(sLastY.toInt())
                                v3_11.append(" p2=")
                                v3_11.append(p13.toInt())
                                v3_11.append(",")
                                v3_11.append(p14.toInt())
                                SLog.v(v3_11.toString())
                                sLastT = p15
                                sLastX = p13
                                sLastY = p14
                                return
                            } else {
                                if (sCaption == null) {
                                    SLog.v("\u53cc\u51fb\u5ffd\u7565: \u65e0\u5c0f\u7a97")
                                    sLastT = 0
                                    return
                                } else {
                                    if (!v1_2 || !isLandscape()) {
                                        // 3172：双击贴边已移除
                                        if (!v0_1) {
                                            SLog.v("\u53cc\u51fb\u5ffd\u7565: \u975e\u6a2a\u5c4f\u4e14\u5173\u95ed\u5df2\u5173(\u6216\u6a2a\u5c4f\u5168\u5c4f\u672a\u5f00)")
                                            sLastT = 0
                                            return
                                        } else {
                                            val v3_20 = StringBuilder()
                                            v3_20.append("\u53cc\u51fb\u5c0f\u767d\u6761\u5173\u95ed\u5c0f\u7a97 ")
                                            v3_20.append(barInfo())
                                            SLog.v(v3_20.toString())
                                            closeFlexible()
                                            sLastT = 0
                                            return
                                        }
                                    } else {
                                        val v3_3 = StringBuilder()
                                        v3_3.append("\u53cc\u51fb\u5c0f\u767d\u6761\u5168\u5c4f(\u6a2a\u5c4f) ")
                                        v3_3.append(barInfo())
                                        SLog.v(v3_3.toString())
                                        fullscreenFlexible()
                                        sLastT = 0
                                        return
                                    }
                                }
                            }
                        }
                    }
                    val v3_7 = StringBuilder()
                    v3_7.append("BarTap: \u5355\u51fb\u8bb0\u5f55 x=")
                    v3_7.append(p13.toInt())
                    v3_7.append(" y=")
                    v3_7.append(p14.toInt())
                    SLog.v(v3_7.toString())
                    sLastT = p15
                    sLastX = p13
                    sLastY = p14
                }
                return
            } else {
                return
            }
        }

        @JvmStatic
        fun hookHeadsUp(p5: ClassLoader?) {
            val v0_2: Class<*>?
            try {
                v0_2 = Rt.cls(p5, "com.android.systemui.statusbar.notification.headsup.HeadsUpManagerImpl")
            } catch (__e_v0_6: Throwable) {
                SLog.e("HU: hook \u5f02\u5e38", __e_v0_6)
                return
            }
            if (v0_2 != null) {
                // 先抓实例：构造时就存下来
                try {
                    val v9 = XBridge.hookAllConstructors(v0_2, `Hooks$HUC`())
                    SLog.i("HU: ctor hooked n=" + (if (v9 == null) 0 else v9.size))
                } catch (__e_c: Throwable) {
                    SLog.e("HU: ctor hook 失败", __e_c)
                }
                val entryCls = Rt.cls(p5, "com.android.systemui.statusbar.notification.collection.NotificationEntry")
                val v1_4 = arrayOf<Class<*>>(entryCls ?: Any::class.java, java.lang.Boolean.TYPE)
                val v0_1 = if (entryCls != null) Rt.method(v0_2, "showNotification", v1_4) else null
                if (v0_1 != null) {
                    XBridge.hookMethod(v0_1, `Hooks$HU`())
                    SLog.i("HU: hooked showNotification")
                    return
                } else {
                    SLog.i("HU: no showNotification")
                    return
                }
            } else {
                SLog.i("HU: no HeadsUpManagerImpl")
                return
            }
        }

        @JvmStatic
        fun hookHeadsUp2(p7: ClassLoader?) {
            val v0_3: Class<*>?
            try {
                v0_3 = Rt.cls(p7, "com.oplus.systemui.notification.interruption.PeekOplusFilter")
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_3 != null) {
                val entryCls = Rt.cls(p7, "com.android.systemui.statusbar.notification.collection.NotificationEntry")
                val v1_7 = arrayOf<Class<*>>(entryCls ?: Any::class.java)
                val v0_1 = if (entryCls != null) Rt.method(v0_3, "shouldSuppress", v1_7) else null
                if (v0_1 != null) {
                    XBridge.hookMethod(v0_1, `Hooks$P`())
                    SLog.i("HU2: hooked Peek")
                }
            }
            val v0_5 = Rt.cls(p7, "com.oplus.systemui.notification.interruption.PluseOplusFilter")
            if (v0_5 != null) {
                val entryCls = Rt.cls(p7, "com.android.systemui.statusbar.notification.collection.NotificationEntry")
                val v1_3 = arrayOf<Class<*>>(entryCls ?: Any::class.java)
                val v0_6 = if (entryCls != null) Rt.method(v0_5, "shouldSuppress", v1_3) else null
                if (v0_6 != null) {
                    XBridge.hookMethod(v0_6, `Hooks$P`())
                    SLog.i("HU2: hooked Pluse")
                }
            }
            return
        }

        private fun inStrip(p8: Float, p9: Float, p10: Rect?): Boolean {
            if (p10 != null && p10.width() > 0 && p10.height() > 0) {
                val v0_5 = Ctx.dp(32)
                val v1_1 = Ctx.dp(6)
                val v2_1 = Ctx.dp(3)
                val v3_2 = p10.width() * 15 / 100
                if (p8.toInt() >= p10.left + v3_2 - v1_1 && p8.toInt() <= p10.right - v3_2 + v1_1) {
                    val v4_3 = p10.bottom
                    if (p9.toInt() >= v4_3 - v0_5 && p9.toInt() <= v4_3 + v2_1) {
                        return true
                    }
                }
            }
            return false
        }

        internal fun imeShown(): Boolean {
            // 2824：验证用开关
            try {
                if ("1" == Cfg.getProp("persist.oupao.force_ime", "")) {
                    return true
                }
            } catch (ignore: Throwable) {
            }
            return Sug.imeVis != 0
        }

        /** 2812：InputMethodManagerService 实例（由 HookIme 抓到） */
        @JvmField
        var sIme: Any? = null

        /** 2807：为本次手势主动收起键盘的时刻 */
        private var miniHideImeAt = 0L

        private fun installFlyMini(p6: ClassLoader) {
            try {
                // 2817 已废弃: probeHandleRegion(p6)
            } catch (ignore: Throwable) {
            }
            try {
                // 2817 已废弃: installScaleProbe(p6)
            } catch (ignore: Throwable) {
            }
            try {
                // 2817 已废弃: installCapTouchProbe(p6)
            } catch (ignore: Throwable) {
            }
            val v0_1: Class<*>?
            try {
                v0_1 = Rt.cls(p6, "com.android.server.wm.FlexibleTaskScaleManager")
            } catch (__e_v0_7: Throwable) {
                SLog.e("FlyMini: \u6302\u94a9\u5f02\u5e38", __e_v0_7)
                return
            }
            if (v0_1 != null) {
                val v1_3 = arrayOf<Class<*>>(
                    java.lang.Double.TYPE, java.lang.Integer.TYPE, java.lang.Float.TYPE,
                    Point::class.java, Point::class.java
                )
                val v0_2 = Rt.method(v0_1, "getGestureMode", v1_3)
                if (v0_2 == null) {
                    SLog.i("FlyMini: getGestureMode \u672a\u627e\u5230(\u8df3\u8fc7)")
                } else {
                    XBridge.hookMethod(v0_2, Hook(18))
                    SLog.i("FlyMini: getGestureMode \u5df2\u6302\u94a9")
                    val v0_6 = Rt.cls(p6, "com.android.server.wm.FlexibleTaskScaleManager")
                    val v3_5 = arrayOf<Class<*>>(
                        java.lang.Integer.TYPE, FloatArray::class.java, java.lang.Integer.TYPE,
                        java.lang.Integer.TYPE, Point::class.java, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE
                    )
                    val v2_7 = Rt.method(v0_6, "getGestureModeByAngleAndDis", v3_5)
                    if (v2_7 != null) {
                        XBridge.hookMethod(v2_7, `FlyDiag$C1`())
                        SLog.i("FlyMini: getGestureModeByAngleAndDis \u5df2\u6302\u94a9(+\u63a2\u9488)")
                    }
                }
            }
            // ★ 3079：IME 守卫
            try {
                val ph: Class<*>? = Rt.cls(p6, "com.android.server.wm.FlexiblePointerHandler")
                if (ph == null) {
                    SLog.i("FlyMini: 找不到 FlexiblePointerHandler（IME 守卫不挂）")
                } else {
                    val mg: Method? = Rt.methodByName(ph, "isPhoneLandScreenAndImeShowing", 0)
                    if (mg == null) {
                        SLog.i("FlyMini: 未找到 isPhoneLandScreenAndImeShowing")
                    } else {
                        XBridge.hookMethod(mg, HookImeGuard())
                        SLog.i("FlyMini: isPhoneLandScreenAndImeShowing 已挂钩（窗口内放行）")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("FlyMini: IME 守卫挂钩异常", t)
            }
            return
        }

        /**
         * 4467：迷你窗放大后，底部上滑会让 ROM 启动"比例弹簧动画"把它缩回原生迷你尺寸
         * （bounds 不变、只改 scale，所以 Task.setBounds 抓不到）。放大态下直接跳过这个
         * 弹簧动画的启动，尺寸就不动。
         */
        private fun installMiniScaleKeep(p5: ClassLoader) {
            try {
                val cls = Rt.cls(p5, "com.android.server.wm.FlexibleTaskScaleManager") ?: run {
                    SLog.i("MiniBig: 未找到 FlexibleTaskScaleManager")
                    return
                }
                var n = 0
                for (m in cls.declaredMethods) {
                    if (m.name != "startSameRatioScaleSpringAnimInAnimHandler" &&
                        m.name != "startMultiRatioScaleSpringAnimInAnimHandler"
                    ) continue
                    XBridge.hookMethod(m, XMH.before { p ->
                        if (!Cfg.miniBig()) return@before
                        if (MiniUI.memW == 0 || MiniUI.memTid == 0) return@before
                        val t = p.argOrNull(0) ?: return@before
                        if (Win.taskId(t) != MiniUI.memTid) return@before
                        if (MiniUI.isMini(t) && !MiniUI.isBig()) return@before
                        p.result = null
                        p.returnEarly = true
                        SLog.r("r-miniup", "MiniBig: 跳过比例弹簧 " + m.name, 300L)
                    })
                    n++
                    SLog.i("MiniBig: 比例弹簧已挂钩 " + m.name)
                }
                SLog.i("MiniBig: 比例弹簧拦截 n=" + n)
            } catch (t: Throwable) {
                SLog.e("MiniBig: installMiniScaleKeep EX", t)
            }
        }

        /**
         * 4467：迷你窗的"默认几何"来自 OplusZoomDisplay.getDefaultZoomScaleBounds /
         * getDefaultMiniZoomScaleBounds（getZoomBounds 内部就是调它们）。
         * 放大态下把返回矩形按配置倍数放大，系统后续所有默认尺寸计算都会变大，
         * 上滑收拢也不会再缩回原始迷你尺寸。
         */
        private fun installMiniDisplayBounds(p5: ClassLoader) {
            try {
                val cls = Rt.cls(p5, "com.android.server.wm.OplusZoomDisplay") ?: run {
                    SLog.i("MiniBig: 未找到 OplusZoomDisplay")
                    return
                }
                var n = 0
                for (m in cls.declaredMethods) {
                    // 追踪证实：手势/旋转期间真正被查询的是这些"当前比例"取值方法。
                    // 放大态下统一按倍数放大返回值（float 是比例，int 是像素宽）。
                    if (m.name == "getCurrRatioMiniFlexibleScale" ||
                        m.name == "getCurrRatioMaxFlexibleScale" ||
                        m.name == "getCurrRatioMinFlexibleScale" ||
                        m.name == "getDefaultFlexibleScale" ||
                        m.name == "getCurrentRatioMiniVisualWidth" ||
                        m.name == "getCurrentRatioDefaultVisualWidth" ||
                        m.name == "getCurrentRatioMaxVisualWidth" ||
                        m.name == "getCurrentRatioMinVisualWidth"
                    ) {
                        val isFloat = m.returnType == Float::class.javaPrimitiveType
                        if (!isFloat && m.returnType != Integer.TYPE) continue
                        XBridge.hookMethod(m, XMH.after { p ->
                            if (!Cfg.miniBig()) return@after
                            if (MiniUI.memW == 0 || MiniUI.memTid == 0) return@after
                            // openMax 已把默认值拉到最大，此时不要再叠乘
                            if (m.name == "getDefaultFlexibleScale" && Cfg.openMax()) return@after
                            val k = Cfg.miniScale() / 100f
                            if (k <= 1.001f) return@after
                            if (isFloat) {
                                val f = (p.result as? Number)?.toFloat() ?: return@after
                                if (f <= 0.02f || f > 1.5f) return@after
                                val v = Math.min(f * k, 1f)
                                p.setResult(v)
                                SLog.r(
                                    "r-minikeep",
                                    "MiniBig: " + m.name + " " + f + " -> " + v, 400L
                                )
                            } else {
                                val w = (p.result as? Number)?.toInt() ?: return@after
                                if (w <= 0 || w > 4000) return@after
                                val v = Math.round(w * k)
                                p.setResult(v)
                                SLog.r(
                                    "r-minikeep",
                                    "MiniBig: " + m.name + " " + w + " -> " + v, 400L
                                )
                            }
                        })
                        n++
                        SLog.i("MiniBig: 尺寸取值已挂钩 " + m.name)
                    }
                    if (m.name != "getDefaultZoomScaleBounds" &&
                        m.name != "getDefaultMiniZoomScaleBounds"
                    ) continue
                    if (!android.graphics.Rect::class.java.isAssignableFrom(m.returnType)) continue
                    XBridge.hookMethod(m, XMH.after { p ->
                        if (!Cfg.miniBig()) return@after
                        if (MiniUI.memW == 0 || MiniUI.memTid == 0) return@after
                        val r = p.result as? Rect ?: return@after
                        if (r.width() <= 0 || r.width() >= MiniUI.memW - 16) return@after
                        val k = Cfg.miniScale() / 100f
                        if (k <= 1.001f) return@after
                        val w = Math.round(r.width() * k)
                        val h = Math.round(r.height() * k)
                        val x = r.left + (r.width() - w) / 2
                        val y = r.top + (r.height() - h) / 2
                        p.setResult(Rect(x, y, x + w, y + h))
                        SLog.r(
                            "r-minikeep",
                            "MiniBig: " + m.name + " 放大 " + r.width() + " -> " + w, 300L
                        )
                    })
                    n++
                    SLog.i("MiniBig: 默认几何已挂钩 " + m.name)
                }
                SLog.i("MiniBig: 默认几何放大 n=" + n)
            } catch (t: Throwable) {
                SLog.e("MiniBig: installMiniDisplayBounds EX", t)
            }
        }

        /**
         * 返回挪到所选角落后的小矩形；不需要挪（0=关闭 / 不是迷你尺寸）返回 null。
         *
         * @param bw      该窗口布局宽（按比例判断是否迷你，横竖屏通用）
         * @param screenW/screenH 当前方向的屏幕尺寸（取该窗口 displayArea 的 bounds；拿不到用 displayMetrics）
         */
        internal fun applyCornerRect(
            r: Rect, bw: Int = 0, screenW: Int = 0, screenH: Int = 0,
            cornerCode: Int = Cfg.miniCorner()
        ): Rect? {
            val corner = cornerCode
            if (corner == 0) return null
            if (r.width() <= 0 || r.height() <= 0) return null
            val c = Cfg.sysContext() ?: return null
            val dm = c.resources.displayMetrics
            val sw = if (screenW > 0) screenW else dm.widthPixels
            val sh = if (screenH > 0) screenH else dm.heightPixels
            if (sw <= 0 || sh <= 0) return null
            // 只有"迷你窗"尺寸才挪：按布局宽比例（迷你≈0.25~0.32；小窗≈0.8+）
            if (bw > 0) {
                if (r.width() > bw * 0.45f) return null
            } else if (r.width() > maxOf(sw, sh) * 0.35f) return null
            // 4529：间距不再写死 dp，而是**从系统默认落点反推**（默认在右上）。
            //   这样左下/右下和默认右上用的是同一份边距 —— 横屏、窄边距、不同机型都一致。
            //   取短边那一侧（默认贴右上时是右/上边距），避免默认在别处时算出大得离谱的间距。
            val sideGap = Math.max(0, Math.min(r.left, sw - r.right))
            val vertGap = Math.max(0, Math.min(r.top, sh - r.bottom))
            // 角码：1=左上 2=左下 3=右下（0=关闭，跟随系统默认，不动）
            val x = if (corner == 1 || corner == 2) sideGap else sw - r.width() - sideGap
            val y = if (corner == 1) vertGap else sh - r.height() - vertGap
            return Rect(x, y, x + r.width(), y + r.height())
        }

        /**
         * 4467：记住迷你窗位置 —— 逐帧回调里记录"迷你尺寸"的可见矩形；
         * 小窗缩回迷你窗时（onMiniAnim）用它作为动画目标，回到拖走前的位置。
         */
        private fun installMiniKeepPos(p5: ClassLoader) {
            try {
                val cls = Rt.cls(p5, "com.android.server.wm.FlexibleTaskController") ?: run {
                    SLog.i("MiniKeepPos: 未找到 FlexibleTaskController")
                    return
                }
                val m = cls.declaredMethods.firstOrNull {
                    it.name == "notifyFlexibleTaskChanged" && it.parameterCount == 6
                } ?: run {
                    SLog.i("MiniKeepPos: 未找到 notifyFlexibleTaskChanged(6)")
                    return
                }
                XBridge.hookMethod(m, XMH.after { p ->
                    if (!Cfg.miniKeepPos()) return@after
                    val task = p.argOrNull(1) ?: return@after
                    val rect = p.argOrNull(2) as? Rect ?: return@after
                    MiniUI.rememberPos(task, rect)
                })
                SLog.i("MiniKeepPos: 已挂钩")
            } catch (t: Throwable) {
                SLog.e("MiniKeepPos: install EX", t)
            }
        }

        private fun installMiniAnim(p5: ClassLoader) {
            installMiniKeepPos(p5)
            installMiniScaleKeep(p5)
            installMiniDisplayBounds(p5)
            var v0_3: Class<*>? = null
            try {
                v0_3 = Rt.cls(p5, "com.android.server.wm.FlexibleWindowAnimator")
            } catch (__e_v0_1: Throwable) {
                SLog.e("MiniAnim: anim install EX", __e_v0_1)
                val v0_4: Class<*>?
                try {
                    v0_4 = Rt.cls(p5, "com.android.server.wm.FlexibleTaskController")
                } catch (v0_5: Throwable) {
                    SLog.e("MiniAnim: info install EX", v0_5)
                    return
                }
                if (v0_4 != null) {
                    val v1_3 = Rt.methodByName(v0_4, "updateTaskExtraInfo", 5)
                    if (v1_3 != null) {
                        XBridge.hookMethod(v1_3, Hook(22))
                        SLog.i("MiniAnim: info \u5df2\u6302\u94a9")
                    }
                }
                return
            }
            if (v0_3 == null) {
            } else {
                val v1_7 = Rt.methodByName(v0_3, "startBottomHandleReboundTaskSpringAnim", 6)
                if (v1_7 == null) {
                } else {
                    XBridge.hookMethod(v1_7, Hook(21))
                    SLog.i("MiniAnim: anim \u5df2\u6302\u94a9")
                }
            }
        }

        @JvmStatic
        fun installSystem(p10: ClassLoader) {
            if (XBridge.xp == null) {
                return
            }
            if (sysDone) {
                SLog.i("oupao: installSystem 已锁定(本次启动不再重复安装)")
                clipExtra(p10)
                return
            }
            Cfg.dump()
            CL = p10
            SLog.i("oupao: installSystem 开始")
            HookC.install(p10)
            FlyBar.install(p10)
            try {
                Idx.start()
            } catch (ignore: Throwable) {
            }
            // 4396：PMS 反射 + 隐藏名单同步的首次开销（~0.5s）放后台，别压在主线程的首次枚举里
            try {
                Thread({ AppVis.prewarm() }, "Oupao-AppVis").start()
            } catch (ignore: Throwable) {
            }
            Diag.put("android", "1")
            Diag.put("SDK", java.lang.String.valueOf(Sys.sdk()))
            val hasCapView = Rt.cls(p10, "com.android.server.wm.FlexibleCaptionView") != null
            Diag.put("Bar", if (hasCapView) "1" else "0")
            Diag.put("ZoomSvc",
                if (Rt.cls(p10, "com.android.server.wm.OplusZoomWindowManagerService") == null) "0" else "1")
            // 2829
            Caps.report("flex", hasCapView)

            // ===== 段0：通知 Sug 延迟初始化 =====
            try {
                Sug.delayInit()
            } catch (t: Throwable) {
                SLog.e("Sug初始化异常", t)
            }

            // ===== 段0b：Idle =====
            try {
                val nIdle = Idle.install(p10)
                SLog.i("Idle: 钩子已挂 n=" + nIdle)
            } catch (t: Throwable) {
                SLog.e("Idle: 安装异常", t)
            }

            // ===== 段1：Msg =====
            try {
                val v0_43 = Rt.cls(p10, "com.android.server.notification.NotificationManagerService")
                if (v0_43 == null) {
                    SLog.i("Msg: 未找到 NotificationManagerService")
                } else {
                    val v0_44 = Rt.methodByName(v0_43, "enqueueNotificationInternal", 12)
                    if (v0_44 == null) {
                        SLog.i("Msg: 未找到 enqueueNotificationInternal")
                    } else {
                        XBridge.hookMethod(v0_44, HookN())
                        XBridge.hookMethod(v0_44, HookNAfter())
                        // 直接扫方法名
                        try {
                            SLog.i("Msg: NMS 类 = " + v0_43.name)
                            var all: Array<Method>? = null
                            val pool = ArrayList<Method>()
                            var cc: Class<*>? = v0_43
                            while (cc != null) {
                                val dm = cc.declaredMethods
                                for (x in dm) pool.add(x)
                                cc = cc.superclass
                            }
                            all = pool.toArray(arrayOfNulls<Method>(0))
                            SLog.i("Msg: NMS 方法总数 = " + all.size)
                            for (mm in all) {
                                val nm = mm.name
                                if (nm.lowercase().contains("cancel") && nm.lowercase().contains("notification")) {
                                    SLog.i("Msg: 取消候选 " + nm + "/" + mm.parameterTypes.size)
                                    if ("cancelNotificationInternal" == nm || "cancelNotification" == nm) {
                                        try {
                                            XBridge.hookMethod(mm, HookNC())
                                            SLog.i("Msg: 取消钩子挂上 " + nm + "/" + mm.parameterTypes.size)
                                        } catch (ignore2: Throwable) {
                                        }
                                    }
                                }
                            }
                        } catch (ignore: Throwable) {
                        }
                        SLog.i("Msg: 取消钩子安装结束")
                        SLog.i("Msg: 通知钩子已挂")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Msg段异常", t)
            }

            // ===== 段2：Dim =====
            try {
                val v0_49 = Rt.cls(p10, "com.android.server.power.PowerGroup")
                if (v0_49 == null) {
                    SLog.i("Dim: PowerGroup 未找到")
                } else {
                    XBridge.hookAllConstructors(v0_49, HookD())
                    val v0_51 = Rt.methodByName(v0_49, "updateScreenPolicyLocked", 5)
                    if (v0_51 == null) {
                        SLog.i("Dim: 未找到 updateScreenPolicyLocked")
                    } else if (XBridge.hookRaw(v0_51, HookD()) != null) {
                        SLog.i("Dim: 屏幕策略钩子已挂")
                    } else {
                        SLog.i("Dim: 钩子安装失败")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Dim段异常", t)
            }

            // ===== 段3：Link =====
            try {
                val v0_57 = Rt.cls(p10, "com.android.server.clipboard.ClipboardService\$ClipboardImpl")
                if (v0_57 == null) {
                    SLog.i("Link: ClipboardImpl 未找到")
                } else {
                    val v0_58 = Rt.methodByName(v0_57, "setPrimaryClip", 5)
                    if (v0_58 != null) {
                        if (XBridge.hookRaw(v0_58, HookL()) != null) {
                            SLog.i("Link: 剪贴板钩子已挂")
                        } else {
                            SLog.i("Link: 钩子安装失败")
                        }
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Link段异常", t)
            }
            try {
                clipExtra(p10)
            } catch (t: Throwable) {
                SLog.e("Link: clipExtra 异常", t)
            }
            try {
                Act.install(p10)
            } catch (t: Throwable) {
                SLog.e("Act: 安装异常", t)
            }
            try {
                val v0_6 = Rt.cls(p10, "com.android.server.inputmethod.InputMethodManagerService")
                if (v0_6 == null) {
                    SLog.i("ImeHook: cls not found")
                } else {
                    val v0_7 = Rt.methodByName(v0_6, "setImeWindowStatusLocked", 3)
                    if (v0_7 == null) {
                        SLog.i("ImeHook: method not found")
                    } else if (XBridge.hookRaw(v0_7, HookIme()) != null) {
                        SLog.i("ImeHook: installed")
                    } else {
                        SLog.i("ImeHook: hook failed")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("ImeHook: ex", t)
            }

            // ===== 段4：WriteFix + 段5：VideoNoPause =====
            Caps.report("video", false)
            try {
                tryWriteFix(Rt.cls(p10, "com.android.providers.settings.SettingsProvider"))
            } catch (t: Throwable) {
                SLog.e("段4(WriteFix)异常", t)
            }
            try {
                val v0_18 = Rt.cls(p10, "com.android.server.wm.TaskFragmentExtImpl")
                if (v0_18 == null) {
                    SLog.i("VideoNoPause: 未找到类(跳过)")
                } else {
                    val v0_20 = Rt.methodByName(v0_18, "shouldSkipPauseInRecentsAnim", 0)
                    if (v0_20 == null) {
                        SLog.i("VideoNoPause: 未找到方法")
                    } else {
                        XBridge.hookMethod(v0_20, Hook(3))
                        SLog.i("VideoNoPause: 已挂钩 shouldSkipPauseInRecentsAnim")
                        Caps.report("video", true)
                    }
                }
            } catch (t: Throwable) {
                SLog.e("段5(VideoNoPause)异常", t)
            }

            // ===== 段6：BarTap =====
            try {
                val v0_26 = Rt.cls(p10, "com.android.server.wm.FlexibleCaptionView")
                if (v0_26 == null) {
                    SLog.i("BarTap: 未找到类(跳过)")
                } else {
                    XBridge.hookAllConstructors(v0_26, Hook(4))
                    SLog.i("BarTap: caption 构造函数已挂钩")
                    val v6_1 = Rt.cls(p10, "com.android.server.wm.Task")
                    if (v6_1 == null) {
                        SLog.i("BarTap: 未找到类 Task(跳过)")
                    } else {
                        val v1_20 = arrayOf<Class<*>>(v6_1, Rect::class.java)
                        val v2_7 = Rt.method(v0_26, "initCaptionViewAndAttachToTask", v1_20)
                        if (v2_7 != null) {
                            XBridge.hookMethod(v2_7, Hook(5))
                            SLog.i("BarTap: initCaption 已挂钩")
                        }
                        val v2_10 = Rt.method(v0_26, "relayout", v1_20)
                        if (v2_10 != null) {
                            XBridge.hookMethod(v2_10, Hook(6))
                            SLog.i("BarTap: relayout 已挂钩")
                        }
                        val v2_13 = arrayOf<Class<*>>(v6_1)
                        val v3_8 = Rt.method(v0_26, "releaseFlexibleTaskCaptionView", v2_13)
                        if (v3_8 != null) {
                            XBridge.hookMethod(v3_8, Hook(7))
                            SLog.i("BarTap: release(Task) 已挂钩")
                        }
                        val v2_15 = arrayOf<Class<*>>(v6_1, String::class.java)
                        val v3_13 = Rt.method(v0_26, "releaseFlexibleTaskCaptionView", v2_15)
                        if (v3_13 != null) {
                            XBridge.hookMethod(v3_13, Hook(7))
                            SLog.i("BarTap: release(Task,String) 已挂钩")
                        }
                    }
                    val v2_17 = Rt.cls(p10, "com.android.server.wm.FlexibleTaskCaptionView")
                    if (v2_17 != null) {
                        val v3_16 = emptyArray<Class<*>>()
                        val v3_17 = Rt.method(v2_17, "onCaptionViewRelease", v3_16)
                        if (v3_17 != null) {
                            XBridge.hookMethod(v3_17, Hook(7))
                            SLog.i("BarTap: onCaptionViewRelease 已挂钩")
                        }
                    }
                    val v3_20 = arrayOf<Class<*>>(MotionEvent::class.java)
                    val v3_21 = Rt.method(v0_26, "dispatchTouchEvent", v3_20)
                    if (v3_21 != null) {
                        // 3184：重新挂钩
                        XBridge.hookMethod(v3_21, Hook(8))
                        SLog.i("BarTap: dispatchTouchEvent 已挂钩")
                    }
                    val v1_25 = arrayOf<Class<*>>(Region::class.java)
                    val v1_26 = Rt.method(v0_26, "updateTouchableRegion", v1_25)
                    if (v1_26 == null) {
                        SLog.i("FlyClose: 未找到 updateTouchableRegion")
                    } else {
                        XBridge.hookMethod(v1_26, Hook(20))
                        SLog.i("FlyClose: updateTouchableRegion 已挂钩")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("段6(BarTap)异常", t)
            }

            // ===== 段6b：close-to-back 动画开始 =====
            try {
                val ctrl = Rt.cls(p10, "com.android.server.wm.FlexibleTaskController")
                val close = if (ctrl == null) null else Rt.methodByName(ctrl, "prepareCloseToBackAnim", 1)
                if (close != null) {
                    XBridge.hookMethod(close, object : XMH() {
                        override fun beforeHookedMethod(p: XMP) {
                            try {
                                val task = if (p.args == null) null else p.args[0]
                                val tid = Win.taskId(task)
                                if (tid <= 0) {
                                    return
                                }
                                SLog.i("CloseSync: close-to-back task=" + tid + " → 收底部条")
                                ContactBar.onZoomClosed(tid)
                                HandBar.onZoomClosed(tid)
                            } catch (ignore: Throwable) {
                            }
                        }
                    })
                    SLog.i("CloseSync: prepareCloseToBackAnim 已挂钩")
                }
            } catch (t: Throwable) {
                SLog.e("段6b(closeToBack)异常", t)
            }

            // ===== 段7：attachInfo =====
            try {
                val v0_33 = Rt.cls(p10, "android.content.ContentProvider")
                if (v0_33 != null) {
                    val v1_31 = arrayOf<Class<*>>(Context::class.java, ProviderInfo::class.java)
                    val v0_34 = Rt.method(v0_33, "attachInfo", v1_31)
                    if (v0_34 != null) {
                        XBridge.hookMethod(v0_34, Hook(1))
                        SLog.i("WriteFix: attachInfo 监听已安装")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("段7(attachInfo)异常", t)
            }

            // ===== 段8：迷你窗 / 迷你动画 / 标题栏 =====
            try {
                installRecentsHook(p10)
            } catch (ignore: Throwable) {
            }
            try {
                val b4 = XBridge.hookCount
                installFlyMini(p10)
                Caps.report("mini", XBridge.hookCount > b4)
            } catch (t: Throwable) {
                Caps.report("mini", false)
                SLog.e("FlyMini异常", t)
            }
            try {
                installMiniAnim(p10)
            } catch (t: Throwable) {
                SLog.e("MiniAnim异常", t)
            }
            try {
                Cap.install(p10)
            } catch (t: Throwable) {
                SLog.e("Cap异常", t)
            }

            Diag.put("SplitFinish", if (Rt.cls(p10, "com.android.server.wm.ActivityRecord") == null) "0" else "1")
            SLog.i("oupao: installSystem 完成")
            Diag.flush()
            sysDone = true
        }

        private fun isLandscape(): Boolean {
            val v0_0: Context?
            try {
                v0_0 = Ctx.get()
            } catch (__e_v0: Throwable) {
                return false
            }
            if (v0_0 == null || v0_0.resources.configuration.orientation != 2) {
                return false
            } else {
                return true
            }
        }

        @JvmStatic
        fun main(): Handler? {
            var v0_0 = sMain
            if (v0_0 == null) {
                v0_0 = Handler(Looper.getMainLooper())
                sMain = v0_0
            }
            return v0_0
        }

        @JvmStatic
        fun markOf(p3: Any?): Boolean {
            val v0_7: Any?
            try {
                v0_7 = Rt.callLoose(p3, "getSbn", emptyArray())
            } catch (__e_v0: Throwable) {
                return false
            }
            if (v0_7 != null) {
                val v0_1 = Rt.callLoose(v0_7, "getNotification", emptyArray())
                if (v0_1 != null) {
                    val v0_3 = (v0_1 as Notification).extras
                    if (v0_3 != null) {
                        return v0_3.getBoolean("oupao_nohu", false)
                    }
                }
            }
            return false
        }

        @JvmStatic
        fun nohuKey(p6: String?): String = "oupao_nohu_all"

        @JvmStatic
        fun nohuShouldBlock(p7: Any?, p8: String?): Boolean {
            if (p8 == null) {
                return false
            }
            val cfg = Cfg.probeSys(nohuKey(p8))
            if (cfg >= 0) {
                try {
                    if (Cfg.listReadable(Cfg.K_NOHU_APPS)) {
                        return Cfg.nohuAppOn(p8)
                    }
                } catch (t: Throwable) {
                    return cfg >= 1
                }
            }
            return markOf(p7)
        }

        // ---------- HeadsUpManager 实例 ----------
        @Volatile
        private var sHuMgr: Any? = null

        @JvmStatic
        fun setHuMgr(p1: Any?) {
            if (p1 != null) {
                sHuMgr = p1
            }
        }

        @JvmStatic
        fun huMgr(): Any? = sHuMgr

        @JvmStatic
        fun dismissHeadsUp(p4: String?): Boolean {
            val v0 = sHuMgr
            if (v0 == null || p4 == null) {
                return false
            }
            try {
                val v1 = Rt.callLoose(v0, "isHeadsUpEntry", arrayOf<Any?>(p4))
                if (v1 !is Boolean || !v1) {
                    return false
                }
                Rt.callLoose(v0, "removeNotification", arrayOf<Any?>(p4, java.lang.Boolean.TRUE, "oupao"))
                SLog.i("NFly: 横幅已先收起 key=" + p4)
                return true
            } catch (t: Throwable) {
                return false
            }
        }

        @JvmStatic
        fun maybeNoHeadsUp(p3: String?, p4: Notification) {
            var v0_4 = false
            try {
                v0_4 = Cfg.nohuAppOn(p3!!)
            } catch (__e_v0: Throwable) {
                return
            }
            val v2_2 = StringBuilder()
            v2_2.append("Msg: nofloat pkg=")
            v2_2.append(p3)
            v2_2.append(" on=")
            v2_2.append(v0_4)
            SLog.i(v2_2.toString())
            if (v0_4) {
                p4.priority = 0
                val v0_3 = p4.extras
                if (v0_3 != null) {
                    v0_3.putBoolean("oupao_nohu", true)
                }
            } else {
                val v0_5 = p4.extras
                if (v0_5 != null) {
                    v0_5.remove("oupao_nohu")
                }
            }
            return
        }

        @JvmStatic
        fun miniBig(): Boolean {
            var v0_0 = false
            try {
                v0_0 = Cfg.miniBig()
            } catch (__e_v0_1: Throwable) {
                val v1_10 = StringBuilder()
                v1_10.append("MiniBig: ex ")
                v1_10.append(__e_v0_1.toString())
                SLog.i(v1_10.toString())
                return false
            }
            if (!v0_0) {
                SLog.i("MiniBig: enter")
                val v0_3 = Tap.cap()
                if (v0_3 != null) {
                    if (Rt.callNoArg(v0_3, "isMiniZoomState") === java.lang.Boolean.TRUE) {
                        var v2_2: Any? = Win.capTask(v0_3)
                        if (v2_2 == null) {
                            v2_2 = task()
                        }
                        if (v2_2 != null) {
                            val v3 = Rt.get(v0_3, "mFlexibleTaskController")
                            if (v3 != null) {
                                val v4_0 = Rt.callNoArg(v2_2, "getBounds")
                                if (v4_0 is Rect) {
                                    val v4_1 = v4_0 as Rect
                                    val v10_3 = Rt.callNoArg(v2_2, "getTaskId")
                                    if (v10_3 is Integer) {
                                        val v5 = v10_3.toInt()
                                        val v6 = scaleOf(v2_2)
                                        if (v6 > 0) {
                                            val v7_2 = shrinkTo(Rect(v4_1), v6)
                                            var v10_7 = 0
                                            val v11_1 = miniOrg
                                            if (v11_1 != null && miniTid == v5 && miniOrient == orientNow()) {
                                                val v12_1 = miniRect(v11_1)
                                                if (v12_1 != null && Math.abs(v7_2.width() - v12_1.width()) <= 4) {
                                                    v10_7 = 1
                                                }
                                            }
                                            var v9_1 = 0f
                                            var v8_1: Rect? = null
                                            if (v10_7 == 0) {
                                                miniOrg = v7_2
                                                miniScale = v6
                                                miniTid = v5
                                                miniOrient = orientNow()
                                                val v8_0 = miniRect(v7_2)
                                                if (v8_0 == null) {
                                                    SLog.i("MiniBig: bail")
                                                    return false
                                                } else {
                                                    v8_1 = clampRect(v8_0)
                                                    v9_1 = v8_1!!.width().toFloat() / v4_1.width().toFloat()
                                                }
                                            } else {
                                                v8_1 = clampRect(miniOrg!!)
                                                v9_1 = miniScale
                                                miniOrg = null
                                                miniTid = 0
                                            }
                                            val v10_13 = arrayOf<Any?>(v8_1, v2_2, java.lang.Float.valueOf(v9_1))
                                            Rt.callLoose(v3, "resizeTaskByVisibleBounds", v10_13)
                                            miniInfo(v3, v2_2, v7_2, v8_1, v9_1)
                                            miniLog(v5, v4_1, v7_2, v8_1, v9_1)
                                            return true
                                        } else {
                                            SLog.i("MiniBig: no scale")
                                        }
                                    } else {
                                        SLog.i("MiniBig: no taskId")
                                    }
                                } else {
                                    SLog.i("MiniBig: no bounds")
                                }
                            } else {
                                SLog.i("MiniBig: no ctrl")
                            }
                        } else {
                            SLog.i("MiniBig: no task")
                        }
                    } else {
                        SLog.i("MiniBig: not mini")
                    }
                } else {
                    SLog.i("MiniBig: no cap")
                }
                SLog.i("MiniBig: bail")
                return false
            } else {
                return v0_0
            }
        }

        private fun miniInfo(p6: Any?, p7: Any?, p8: Rect?, p9: Rect?, p10: Float) {
            val v0_4: Any?
            try {
                val v0_1 = arrayOf<Any?>(p7, java.lang.Integer.valueOf(2), p8, p9, java.lang.Float.valueOf(p10))
                Rt.callLoose(p6, "updateTaskExtraInfo", v0_1)
                val v0_3 = arrayOf<Any?>(p7)
                v0_4 = Rt.callLoose(p6, "getFlexibleInfoManager", v0_3)
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_4 != null) {
                val v1_7 = arrayOf<Any?>(java.lang.Boolean.TRUE)
                Rt.callLoose(v0_4, "markVisibleBoundsManuallyChanged", v1_7)
            }
            return
        }

        private fun miniLog(p5: Int, p6: Rect, p7: Rect, p8: Rect?, p9: Float) {
            try {
                val v0_1 = StringBuilder()
                v0_1.append("MiniBig: tid=")
                v0_1.append(p5)
                v0_1.append(" scale=")
                v0_1.append(p9)
                v0_1.append(" layout=")
                v0_1.append(p6)
                v0_1.append(" cur=")
                v0_1.append(p7)
                v0_1.append(" tgt=")
                v0_1.append(p8)
                SLog.i(v0_1.toString())
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        internal fun miniRect(p9: Rect): Rect? {
            try {
                val v0_0 = Cfg.miniScale()
                val v1_2 = p9.width() * v0_0 / 100
                val v2_2 = p9.height() * v0_0 / 100
                val v5_1 = p9.centerX() - v1_2 / 2
                val v6_1 = p9.centerY() - v2_2 / 2
                return Rect(v5_1, v6_1, v5_1 + v1_2, v6_1 + v2_2)
            } catch (__e_v0: Throwable) {
                return null
            }
        }

        private fun onAttachInfo(p4: XMP) {
            val v0 = p4.thisObject
            Rx.lazy(v0)
            if (v0 != null) {
                val v1 = v0.javaClass
                if ("com.android.providers.settings.SettingsProvider" == v1.name) {
                    tryWriteFix(v1)
                    Diag.put("WriteFix", "1")
                }
            }
            return
        }

        private fun onCapRegion(p9: XMP) {
            try {
                if (flyCloseFor(p9.thisObject) == 0) return
                if (p9.args == null || p9.args.isEmpty()) return
                if (p9.args[0] !is Region) return
                val capObj = p9.thisObject
                if (capObj !is View) return
                val capView = capObj as View
                val original = p9.args[0] as Region

                if (Rt.callNoArg(capView, "isMiniZoomState") === java.lang.Boolean.TRUE) {
                    SLog.i("FlyClose: 迷你态 不扩展(保持原区域)")
                    return
                }
                val cw = capView.width
                val ch = capView.height
                if (miniScale()) {
                    SLog.i("FlyClose: 迷你窗(缩放) 不扩展")
                    return
                }
                if (mostlyOffScreen(capView)) {
                    SLog.i("FlyClose: 窗口离屏 不扩展(保持原区域)")
                    return
                }
                if (cw <= 0 || ch <= 0) return

                val out = Region(-20000, -20000, 20000, 20000)
                out.op(Region(0, 0, cw, ch), Region.Op.DIFFERENCE)
                var vg = 0
                try {
                    val gi = gestureInsets(capView)
                    val sc = screenSize(capView)
                    if (gi != null && sc[0] > 0 && sc[1] > 0) {
                        val loc = IntArray(2)
                        capView.getLocationOnScreen(loc)
                        val sl = -loc[0]
                        val st = -loc[1]
                        val sr = sc[0] - loc[0]
                        val sb = sc[1] - loc[1]
                        if (gi[3] > 0) {
                            out.op(Region(sl, sb - gi[3], sr, sb), Region.Op.DIFFERENCE)
                            vg = vg or 1
                        }
                        if (gi[0] > 0) {
                            out.op(Region(sl, st, sl + gi[0], sb), Region.Op.DIFFERENCE)
                            vg = vg or 2
                        }
                        if (gi[2] > 0) {
                            out.op(Region(sr - gi[2], st, sr, sb), Region.Op.DIFFERENCE)
                            vg = vg or 4
                        }
                    }
                } catch (ignore: Throwable) {
                }
                out.op(original, Region.Op.UNION)
                p9.args[0] = out
                SLog.i("FlyClose: \u53ef\u89e6\u533a\u57df\u5df2\u6269\u5c55 w=" + cw + " h=" + ch + " \u8ba9\u51fa\u624b\u52bf\u533a=" + vg)
            } catch (__e_v0_1: Throwable) {
                SLog.e("FlyClose: onCapRegion \u5f02\u5e38", __e_v0_1)
                return
            }
            return
        }

        private fun onCapStyle(p2: XMP) {
            try {
                Cap.applyTop(p2.thisObject)
                // 独立小白条
                try {
                    HandBar.keepHidden(p2.thisObject)
                } catch (ignore: Throwable) {
                }
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        /** 三点菜单是否屏蔽 */
        private fun menuBlocked(cap: Any?): Boolean {
            if (Cfg.capClean()) return true
            if (!Cfg.flymeWin() || !Cfg.dualMode()) return false
            val conv = HandBar.isConvenientOrNull(cap)
            return java.lang.Boolean.TRUE == conv
        }

        private fun onCapTap(p5: XMP) {
            try {
                if (!menuBlocked(p5.thisObject)) return
                val v1_1 = p5.args
                if (v1_1 == null || v1_1.size < 2) return
                val v1_2 = v1_1[1]
                if (v1_2 is Integer && v1_2.toInt() == 1) {
                    p5.setResult(false)
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        private fun onCaptionCtor(p3: XMP) {
            val v0_0 = p3.thisObject
            sCaption = v0_0
            Cap.applyTop(v0_0)
            SLog.v("BarTap: \u8bb0\u5f55\u6700\u65b0\u5c0f\u7a97")
            try {
                HandBar.noteCaption(v0_0)
            } catch (ignore: Throwable) {
            }
            return
        }

        private fun onCaptionRect(p5: XMP) {
            val v0_0: Array<Any?>?
            try {
                v0_0 = p5.args
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null && v0_0.size >= 2) {
                val v1_4 = v0_0[0]
                sTask = v1_4
                val v2_9 = p5.thisObject
                MiniUI.capKeep = v2_9
                MiniUI.restore(v2_9, v1_4)
                var v1_1: Rect? = v0_0[1] as Rect
                if (v1_1 is Rect) {
                    v1_1 = v1_1 as Rect
                    sRawRect = v1_1
                    val v2_2 = StringBuilder()
                    v2_2.append("BarTap: \u5c0f\u7a97\u77e9\u5f62 ")
                    v2_2.append(v1_1.left)
                    v2_2.append(",")
                    v2_2.append(v1_1.top)
                    v2_2.append(",")
                    v2_2.append(v1_1.right)
                    v2_2.append(",")
                    v2_2.append(v1_1.bottom)
                    SLog.i(v2_2.toString())
                    val v4 = viewRectNow()
                    val v2_6 = StringBuilder()
                    v2_6.append("BarTap: \u53ef\u89c6\u77e9\u5f62 ")
                    v2_6.append(v4)
                    SLog.i(v2_6.toString())
                }
                CapR.put(p5.thisObject, v0_0[0], v1_1)
                // 独立小白条
                try {
                    if (Cfg.handBar()) {
                        HandBar.attach(p5.thisObject, v0_0[0], if (v1_1 is Rect) v1_1 as Rect else null)
                    }
                } catch (ignore: Throwable) {
                }
                // 小窗底部联系人头像
                try {
                    if (Cfg.contactBar()) {
                        ContactBar.attach(p5.thisObject, v0_0[0])
                    }
                } catch (ignore: Throwable) {
                }
                val v0_1 = p5.thisObject
                sCaption = v0_1
                Cap.applyTop(v0_1)
                SLog.v("BarTap: \u5c0f\u7a97\u77e9\u5f62\u5df2\u66f4\u65b0")
                // ColorOS17 自愈（1953）
                try {
                    val cap = p5.thisObject
                    if (cap != null && (miniScale() || mostlyOffScreen(cap))) {
                        SLog.i("FlyClose: \u7a97\u53e3\u53d8\u52a8(\u8ff7\u4f60/\u79bb\u5c4f) \u91cd\u7b97\u53ef\u89e6\u533a")
                        val h = main()
                        if (h != null) {
                            h.post(Runnable {
                                try {
                                    Rt.callNoArg(cap, "updateTouchableRegion")
                                } catch (ignore: Throwable) {
                                }
                            })
                        }
                    }
                } catch (ignore: Throwable) {
                }
            }
            return
        }

        private fun onCaptionRelease(p5: XMP) {
            MiniUI.clearMem()
            // 3255：任务栈快照
            try {
                Win.dumpTop("释放")
            } catch (ignore: Throwable) {
            }
            val v0_0 = p5.thisObject
            CapR.remove(v0_0)
            try {
                HandBar.detach(v0_0)
            } catch (ignore: Throwable) {
            }
            try {
                ContactBar.detach(v0_0)
            } catch (ignore: Throwable) {
            }
            if (v0_0 === sCaption) {
                sCaption = null
                sTask = null
                sRawRect = null
                Sug.curChat = null
                Sug.curPkg = null
                SLog.k("BarTap: \u666e\u901a\u5c0f\u7a97\u91ca\u653e, \u4e0d\u6062\u590d")
                adoptNewest()
            } else {
                val v0_3 = p5.args
                if (v0_3 != null && v0_3.isNotEmpty()) {
                    val v0_1 = v0_3[0]
                    if (v0_1 != null && v0_1 === sTask) {
                        sCaption = null
                        sTask = null
                        sRawRect = null
                        Sug.curChat = null
                        Sug.curPkg = null
                        SLog.k("BarTap: \u666e\u901a\u5c0f\u7a97\u91ca\u653e, \u4e0d\u6062\u590d")
                        adoptNewest()
                    }
                }
            }
            return
        }

        private fun onCaptionTouch(p8: XMP) {
            val v0_3: Array<Any?>?
            try {
                Rx.lazy(p8.thisObject)
                v0_3 = p8.args
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_3 != null && v0_3.isNotEmpty()) {
                val v0_4 = v0_3[0]
                if (v0_4 is MotionEvent) {
                    val v0_1 = v0_4 as MotionEvent
                    val v1_1 = v0_1.actionMasked
                    if (v1_1 == 1 || v1_1 == 0) {
                        val v2_7 = StringBuilder()
                        v2_7.append("BarTap: \u89e6\u6478 a=")
                        v2_7.append(v1_1)
                        v2_7.append(" x=")
                        v2_7.append(v0_1.rawX.toInt())
                        v2_7.append(" y=")
                        v2_7.append(v0_1.rawY.toInt())
                        v2_7.append(" t=")
                        v2_7.append(v0_1.eventTime)
                        SLog.v(v2_7.toString())
                    } else {
                    }
                    if (v1_1 == 0) {
                        sDownX = v0_1.rawX
                        sDownY = v0_1.rawY
                        sMoveDx = 0f
                        sMoveDy = 0f
                        sDownT = v0_1.eventTime
                        sTapOK = true
                        val v3_10 = p8.thisObject
                        Tap.down(v3_10, v0_1.rawX, v0_1.rawY)
                        MiniUI.arm(v3_10)
                        // 3188
                        MiniUI.dragDown(v0_1.rawX, v0_1.rawY)
                        // ColorOS17 自愈（1953）
                        if (mostlyOffScreen(v3_10)) {
                            SLog.i("FlyClose: \u7a97\u53e3\u79bb\u5c4f \u91cd\u7b97\u53ef\u89e6\u533a")
                            Rt.callNoArg(v3_10, "updateTouchableRegion")
                        }
                        return
                    } else {
                        // 1820fix: 三分支还原
                        if (v1_1 == 1) {
                            // ACTION_UP
                            // 3188
                            if (Cfg.flyMiniEasy()) {
                                sMoveDx = v0_1.rawX - sDownX
                                sMoveDy = v0_1.rawY - sDownY
                            }
                            MiniUI.dragMove(v0_1.rawX, v0_1.rawY)
                            Tap.cancel()
                            MiniUI.abort()
                            if (!sTapOK || v0_1.eventTime - sDownT > 400) {
                                return
                            } else {
                                val v2_3 = v0_1.rawX
                                val v3_0 = v0_1.rawY
                                val v4_2 = v0_1.eventTime
                                val v1_0 = p8.thisObject
                                val v6_1 = v0_1.x
                                val v7 = v0_1.y
                                sLocX = v6_1
                                sLocY = v7
                                onOutsideTap(v1_0, v2_3, v3_0, v4_2)
                                if (!sOutside) {
                                    handleTap(v1_0, v2_3, v3_0, v4_2)
                                }
                                return
                            }
                        } else {
                            if (v1_1 == 2) {
                                // 3172 诊断
                                try {
                                    val ddx = v0_1.rawX - sDownX
                                    val ddy = v0_1.rawY - sDownY
                                    sMoveDx = ddx
                                    sMoveDy = ddy
                                    // 3188
                                    MiniUI.dragMove(v0_1.rawX, v0_1.rawY)
                                    if (Math.abs(ddx) > 60 && Math.abs(ddx) > Math.abs(ddy)) {
                                        SLog.r("r-cap-move",
                                            "BarTap: 横向滑动 dx=" + ddx.toInt() + " dy=" + ddy.toInt(), 800L)
                                    }
                                } catch (ignore: Throwable) {
                                }
                                if (Math.abs(v0_1.rawX - sDownX) <= 40f) {
                                    if (Math.abs(v0_1.rawY - sDownY) <= 40f) {
                                        return
                                    } else {
                                        Tap.cancel()
                                        MiniUI.abort()
                                        sTapOK = false
                                        return
                                    }
                                } else {
                                    Tap.cancel()
                                    MiniUI.abort()
                                    sTapOK = false
                                    return
                                }
                            } else {
                                Tap.cancel()
                                MiniUI.abort()
                                sTapOK = false
                            }
                        }
                    }
                }
            }
            return
        }

        private fun onCornerAlpha(p3: XMP) {
            try {
                if (Cfg.cornerOff()) {
                    val v1 = p3.args
                    if (v1 != null && v1.isNotEmpty()) {
                        v1[0] = java.lang.Float.valueOf(0f)
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        private fun onCornerFlag(p4: XMP) {
            try {
                val v0_1 = p4.result
                if (v0_1 is Integer) {
                    val flag = v0_1.toInt()
                    // 小窗手势类型（FlexibleCaptionViewTouchRegionMgr.getFlexibleTaskActionFlag）：
                    //   1=顶部拖动  2=关闭  3=全屏  4=左下角缩放  5=左边缘缩放
                    //   6=右下角缩放  7=右边缘缩放  8=底部条  9=最小化  10=无
                    if (Cfg.cornerOff() && (flag == 4 || flag == 6)) {
                        p4.setResult(java.lang.Integer.valueOf(0))
                    } else if (Cfg.noSideDrag() && (flag == 5 || flag == 7)) {
                        // 4327：屏蔽左右两侧的边缘缩放/拖动（C17 新增，误触率高）
                        p4.setResult(java.lang.Integer.valueOf(0))
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        private fun onCornerSetup(p2: XMP) {
            val v0_0: Array<Any?>?
            try {
                v0_0 = p2.args
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null && v0_0.isNotEmpty()) {
                Cap.cornerOff(v0_0[0])
            }
            return
        }

        private fun onDoubleTapBar(p4: Any?, p5: Float, p6: Float): Boolean {
            focus(p4)
            val v0_2 = viewRectNow()
            return v0_2 != null && inStrip(sLastX, sLastY, v0_2) && inStrip(p5, p6, v0_2)
        }

        internal fun onGestureMode(p4: XMP) {
            var v0_1: StringBuilder? = null
            var v1_0: Array<Any?>? = null
            try {
                v0_1 = StringBuilder()
                v0_1.append("FlyMini: res=")
                v0_1.append(java.lang.String.valueOf(p4.result))
                v0_1.append(" a1=")
                v1_0 = p4.args
            } catch (__e_v0: Throwable) {
                return
            }
            if (v1_0 == null || v1_0.size < 2) {
                v0_1.append("?")
            } else {
                v0_1.append(java.lang.String.valueOf(v1_0[1]))
            }
            SLog.i(v0_1.toString())
            val outer = v1_0 != null && v1_0.size >= 2 && v1_0[1] !is Integer
            // ★ 2814
            if (Cfg.flyMini()) {
                val v0_4 = p4.result
                if (v0_4 is Integer) {
                    val mode = v0_4.toInt()
                    // ★★ 3078
                    val ime = imeShown()
                    if (ime && (mode == 0 || mode == 3)) {
                        // ★★ 3080
                        imeMiniUntil = SystemClock.uptimeMillis() + 900L
                        p4.setResult(java.lang.Integer.valueOf(4))
                        SLog.i("FlyMini: 键盘在 → 立刻转迷你(放行守卫 + 快重试) 原 mode=" + mode)
                        miniRetry(0)
                        MiniUI.buzz()
                        return
                    }
                    // ★★ 3186
                    val mdy = sMoveDy
                    val mdx = sMoveDx
                    val isUp = mdy < 0f && Math.abs(mdy) > Math.abs(mdx) * 1.2f
                    val easy = Cfg.flyMiniEasy()
                    if (easy) {
                        // 一点点滑动
                        if (outer && (mode == -1 || mode == 6) && isUp) {
                            p4.setResult(java.lang.Integer.valueOf(4))
                            SLog.i("FlyMini: 一点点滑动外层兜底(dy=" + mdy.toInt() + " dx=" + mdx.toInt() + ") → 迷你窗")
                            return
                        }
                        if (isUp && (mode == 0 || mode == 3)) {
                            p4.setResult(java.lang.Integer.valueOf(4))
                            SLog.i("FlyMini: 一点点滑动(dy=" + mdy.toInt() + " dx=" + mdx.toInt() + ") → 迷你窗")
                        }
                    } else {
                        // 快速上滑
                        val unknownUp = mdy == 0f && mdx == 0f && mode == 0
                        if ((isUp || unknownUp) && (mode == 0 || mode == 3)) {
                            p4.setResult(java.lang.Integer.valueOf(4))
                            SLog.i("FlyMini: 快速上滑(dy=" + mdy.toInt() + " dx=" + mdx.toInt() + ") 重映射为迷你窗(原 mode=" + mode + ")")
                        }
                    }
                }
            }
            // 3389
            if (outer && p4.result is Integer && (p4.result as Integer).toInt() == 4) {
                MiniUI.buzz()
            }
            return
        }

        private fun onMenuShowing(p3: XMP) {
            try {
                if (menuBlocked(sCaption)) {
                    val v1 = p3.args
                    if (v1 != null && v1.isNotEmpty()) {
                        val v0_1 = false
                        v1[0] = v0_1
                        p3.setResult(v0_1)
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        private fun onMiniAnim(p8: XMP) {
            try {
                // 4467：转迷你窗的回弹动画目标直接改到所选角落（动画一开始就朝目标走，不再闪）
                val a0 = p8.args
                if (a0 != null && a0.size >= 6) {
                    val tgt = a0[1] as? Rect
                    val task = a0[2]
                    if (tgt != null && task != null) {
                        // 4467：优先级 —— 设置了「停靠位置」就固定落那个角；
                        //   只有「关闭」（0）时才用「记住迷你窗位置」。
                        // 4530：之前是先看记住的位置，所以设了"左下"也会被上次拖到的位置覆盖
                        //   （现象：有时左上、有时左下）。用户的显式设置必须优先。
                        val kept = MiniUI.posOf(task)
                        val bw = (Rt.callNoArg(task, "getBounds") as? Rect)?.width() ?: 0
                        // 4526：不能用"屏宽的 35%"判断迷你 —— 横屏屏宽 2640，正常小窗只有 ~900，
                        //   会被误判成迷你目标，于是切便捷/自由时弹簧目标又被换成旧迷你矩形（跳顶部）。
                        //   改成按**该窗口布局宽的比例**（迷你 ≈0.25~0.32，便捷/自由 ≈0.8+），横竖屏通用。
                        val miniTarget = bw > 0 && tgt.width() <= bw * 0.45f
                        val use = if (kept != null && miniTarget && kept.width() <= bw * 0.45f) kept else null
                        // displayArea 的 bounds 是**当前方向**的真实屏幕尺寸（displayMetrics 可能还没转过来）
                        val disp = runCatching {
                            Rt.callNoArg(
                                Rt.callNoArg(task, "getDisplayArea"), "getBounds"
                            ) as? Rect
                        }.getOrNull()
                        // 4533/4534：横屏落点按呼出侧 —— 左侧菜单 → 左上，右侧菜单 → 系统默认右上；
                        //   横屏**不看**「停靠位置」设置，但「记住迷你窗位置」仍然优先参与（见下方 chosen）。
                        val dispW = disp?.width() ?: 0
                        val dispH = disp?.height() ?: 0
                        val land = dispW > 0 && dispH > 0 && dispW > dispH
                        val side = MiniUI.openSideOf(task)
                        val cornerCode = if (land) {
                            if (side == 1) 1 else -1   // -1 = 不改目标（保持系统默认右上）
                        } else Cfg.miniCorner()
                        if (land) {
                            SLog.r("r-minicorner", "MiniCorner: 横屏 side=" + side +
                                (if (cornerCode == 1) " -> 左上" else " -> 系统默认右上"), 300L)
                        }
                        val cornerRect = if (cornerCode >= 0)
                            applyCornerRect(tgt, bw, dispW, dispH, cornerCode) else null
                        // 4534：横屏仍然要支持「记住迷你窗位置」——
                        //   横屏优先级 = 记住的位置 > 呼出侧（左上/系统默认右上）；
                        //   竖屏保持 = 停靠位置设置 > 记住的位置。
                        val chosen: Rect? = if (land) (use ?: cornerRect) else (cornerRect ?: use)
                        if (chosen != null) {
                            a0[1] = chosen
                            if (bw > 0) {
                                a0[3] = java.lang.Float.valueOf(
                                    chosen.width().toFloat() / bw.toFloat()
                                )
                            }
                            if (chosen === use) {
                                SLog.r("r-minikeep", "MiniKeepPos: 回到记住位置 -> " + chosen, 300L)
                            } else {
                                SLog.r("r-minicorner", "MiniCorner: anim 落点 -> " + chosen, 300L)
                            }
                        }
                    }
                }
                if (Cfg.miniBig() && MiniUI.memW != 0 && MiniUI.memTid != 0) {
                    val v1_1 = p8.args
                    if (v1_1 != null && v1_1.size >= 6) {
                        val v2_0 = v1_1[1]
                        if (v2_0 is Rect) {
                            val v4 = v1_1[2]
                            if (v4 != null) {
                                val v2_1 = v2_0 as Rect
                                if (v2_1.width() < MiniUI.memW - 16 && Win.taskId(v4) == MiniUI.memTid && MiniUI.fit(v2_1, v4)) {
                                    v1_1[1] = MiniUI.trR
                                    v1_1[3] = java.lang.Float.valueOf(MiniUI.trS)
                                    MiniUI.lg2("MiniUI: tr anim ", v2_1.width(), MiniUI.trR!!.width())
                                }
                            }
                        }
                    }
                }
            } catch (__e_v0_2: Throwable) {
                SLog.e("MiniAnim: onMiniAnim EX", __e_v0_2)
                return
            }
            return
        }

        private fun onMiniInfo(p8: XMP) {
            try {
                if (Cfg.miniBig() && MiniUI.memW != 0 && MiniUI.memTid != 0) {
                    val v1_1 = p8.args
                    if (v1_1 != null && v1_1.size >= 5) {
                        val v2_0 = v1_1[0]
                        if (v2_0 != null) {
                            val v3_1 = v1_1[1]
                            if (v3_1 is Integer && v3_1.toInt() == 2) {
                                val v3_4 = v1_1[3]
                                if (v3_4 is Rect) {
                                    val v3_5 = v3_4 as Rect
                                    if (v3_5.width() < MiniUI.memW - 16 && Win.taskId(v2_0) == MiniUI.memTid && MiniUI.fit(v3_5, v2_0)) {
                                        v1_1[3] = MiniUI.trR
                                        v1_1[4] = java.lang.Float.valueOf(MiniUI.trS)
                                        MiniUI.lg2("MiniUI: tr info ", v3_5.width(), MiniUI.trR!!.width())
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (__e_v0_3: Throwable) {
                SLog.e("MiniAnim: onMiniInfo EX", __e_v0_3)
                return
            }
            return
        }

        @JvmStatic
        fun onNotifCancel(p6: XMP) {
            try {
                val a = p6.args
                if (a == null) {
                    return
                }
                val cur = Sug.pkg
                if (cur == null) {
                    return
                }
                var hit = false
                for (o in a) {
                    if (o is String && cur == o) {
                        hit = true
                        break
                    }
                }
                val age = SystemClock.uptimeMillis() - Sug.showStamp
                if (hit) {
                    SLog.i("NotifCancel: 命中 pkg=" + cur + " age=" + age)
                    // ★常驻语义
                    // 3192
                    val fg = Sug.fgPkg()
                    val inApp = fg != null && fg == cur && focusedUserId() == Sug.bubbleUser
                    if (!inApp) {
                        SLog.i("NotifCancel: 不在前台 fg=" + fg + " cur=" + cur +
                            " fu=" + focusedUserId() + " bu=" + Sug.bubbleUser + " → 气泡保留")
                        return
                    }
                    if (age > 1200L) {
                        SLog.i("NotifCancel: 通知被取消 -> 延时收气泡 " + cur)
                        Bub.hideSoon(3000L)
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun onNotify(p6: XMP) {
            val v0: Array<Any?>?
            try {
                v0 = p6.args
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null && v0.size >= 7) {
                val v1_2 = v0[0]
                if (v1_2 is String) {
                    val v1_3 = v1_2 as String
                    SLog.i("NotifHook: enter pkg=" + v1_3 + " len=" + v0.size +
                        " bubbleOn=" + Cfg.bubbleAppOn(v1_3))
                    val v1_4 = "com.tencent.mm" == v1_3 || "com.tencent.mobileqq" == v1_3
                    val v2_5 = v0[6]
                    if (v2_5 is Notification) {
                        var v3_3 = 0
                        val v2_6 = v2_5 as Notification
                        val v3_2 = v0[2]
                        if (v3_2 !is Integer) {
                            v3_3 = 0
                        } else {
                            v3_3 = v3_2.toInt()
                        }
                        var v4_3 = 0
                        val v4_2 = v0[7]
                        if (v4_2 !is Integer) {
                            v4_3 = 0
                        } else {
                            v4_3 = v4_2.toInt()
                        }
                        // 小窗底部联系人头像
                        try {
                            var nu = v4_3
                            if (nu >= 100000) {
                                nu /= 100000
                            }
                            NotifContacts.onNotify(v1_3, v2_6, nu)
                        } catch (ignore: Throwable) {
                        }
                        // 首次收到通知时
                        try {
                            NotifContacts.seedActive(p6.thisObject)
                        } catch (ignore: Throwable) {
                        }
                        // 屏蔽悬浮通知
                        maybeNoHeadsUp(v1_3, v2_6)
                        // 气泡
                        if (!Cfg.bubbleAppOn(v1_3)) {
                            SLog.k("NotifHook: bubbleAppOn=false, 不弹气泡 pkg=" + v1_3)
                            return
                        }
                        Sug.onNotify(v1_3, v2_6, v3_3, v4_3)
                    }
                }
            }
            return
        }

        @JvmStatic
        fun onNotifyAfter(p6: XMP) {
            try {
                val a = p6.args
                if (a == null || a.size < 7) {
                    return
                }
                val pkg = a[0]
                val n = a[6]
                val uid = a[7]
                if (pkg !is String || n !is Notification) {
                    return
                }
                val p = pkg as String
                if ("com.tencent.mm" != p && "com.tencent.mobileqq" != p && "com.tencent.tim" != p) {
                    return
                }
                var user = if (uid is Integer) uid.toInt() else 0
                if (user >= 100000) {
                    user /= 100000
                }
                NotifContacts.onNotify(p, n as Notification, user)
                NotifContacts.seedActive(p6.thisObject)
            } catch (ignore: Throwable) {
            }
        }

        /** 窗外关闭的有效值 */
        private fun flyCloseFor(cap: Any?): Int {
            val v = Cfg.flyClose()
            if (!Cfg.dualMode()) return v
            if (HandBar.isConvenient(cap)) {
                return if (v == 0) 1 else v
            }
            return 0
        }

        private fun onOutsideTap(p10: Any?, p11: Float, p12: Float, p13: Long) {
            var v0_3 = 0
            try {
                sOutside = false
                v0_3 = flyCloseFor(p10)
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_3 != 0 && p10 != null) {
                // 3245
                try {
                    val ft = Win.flexTransition(Win.capTask(p10))
                    if (ft != 0) {
                        SLog.i("FlyClose: 窗口过渡中(0x" + Integer.toHexString(ft) + ") -> 本次不关")
                        return
                    }
                } catch (ignore: Throwable) {
                }
                // 3248
                try {
                    val since = SystemClock.uptimeMillis() - FlyFanH.hideAt
                    if (FlyState.open() || since < 400L) {
                        SLog.i("FlyClose: 扇形菜单展开/刚收起(" + since + "ms) → 不算窗外，不关")
                        return
                    }
                } catch (ignore: Throwable) {
                }
                // 窗口已被推出屏幕
                if (mostlyOffScreen(p10)) {
                    SLog.i("FlyClose: 窗口离屏 不关 + 重算可触区")
                    Rt.callNoArg(p10, "updateTouchableRegion")
                    return
                }
                if (miniScale()) {
                    SLog.i("FlyClose: \u8ff7\u4f60\u7a97(\u7f29\u653e) \u4e0d\u5173")
                    return
                }
                if (Rt.callNoArg(p10, "isMiniZoomState") !== java.lang.Boolean.TRUE) {
                    val v2_1 = (p10 as View).width
                    val v3_3 = (p10 as View).height
                    sCapW = v2_1
                    sCapH = v3_3
                    if (v2_1 > 0 && v3_3 > 0) {
                        val vb = viewRectNowFor(p10)
                        if (vb == null || !vb.contains(p11.toInt(), p12.toInt())) {
                            val v4_1 = sLocX
                            val v5_4 = sLocY
                            if (v4_1 < 0 || v5_4 < 0 || v4_1 >= v2_1.toFloat() || v5_4 >= v3_3.toFloat()) {
                                sOutside = true
                                // 单击关闭
                                if (v0_3 == 1) {
                                    sOutT = 0
                                    SLog.i("FlyClose: 窗外单击 -> 关闭小窗 x=" + p11.toInt() +
                                        " y=" + p12.toInt() + " w=" + sCapW + " h=" + sCapH)
                                    closeFlexibleFor(p10)
                                    return
                                }
                                if (v0_3 != 1) {
                                    val v4_2 = sOutT
                                    val v8_1 = StringBuilder()
                                    v8_1.append("Dbl: now=")
                                    v8_1.append(p13.toInt())
                                    v8_1.append(" last=")
                                    v8_1.append(v4_2)
                                    SLog.i(v8_1.toString())
                                    if (v4_2 > 0) {
                                        if (p13.toInt() - v4_2 <= 500) {
                                            sOutT = 0
                                            sOutT = 0
                                            val v1_22 = StringBuilder()
                                            v1_22.append("FlyClose: \u7a97\u5916\u70b9\u51fb -> \u5173\u95ed\u5c0f\u7a97 x=")
                                            v1_22.append(p11.toInt())
                                            v1_22.append(" y=")
                                            v1_22.append(p12.toInt())
                                            v1_22.append(" w=")
                                            v1_22.append(sCapW)
                                            v1_22.append(" h=")
                                            v1_22.append(sCapH)
                                            SLog.i(v1_22.toString())
                                            closeFlexibleFor(p10)
                                            return
                                        } else {
                                            sOutT = p13.toInt()
                                        }
                                    } else {
                                        sOutT = p13.toInt()
                                    }
                                    val v0_1 = StringBuilder()
                                    v0_1.append("FlyClose: \u7a97\u5916\u7b2c\u4e00\u6b21\u70b9\u51fb x=")
                                    v0_1.append(p11.toInt())
                                    v0_1.append(" y=")
                                    v0_1.append(p12.toInt())
                                    v0_1.append(" loc=")
                                    v0_1.append(sLocX.toInt())
                                    v0_1.append(",")
                                    v0_1.append(sLocY.toInt())
                                    SLog.i(v0_1.toString())
                                    return
                                }
                            } else {
                                SLog.i("FlyClose: \u7a97\u5185(\u672c\u5730) \u4e0d\u5173")
                            }
                        } else {
                            SLog.i("FlyClose: \u7a97\u5185(\u77e9\u5f62) \u4e0d\u5173")
                        }
                    }
                } else {
                    SLog.i("FlyClose: \u8ff7\u4f60\u7a97(\u72b6\u6001) \u4e0d\u5173")
                }
            }
            return
        }

        @JvmStatic
        fun onPeek(p11: XMP) {
            try {
                if (p11 != null) {
                    val v0 = p11.args
                    if (v0 != null && v0.isNotEmpty()) {
                        val v1_2 = v0[0]
                        if (v1_2 != null) {
                            val v2 = pkgOfEntry(v1_2)
                            // ★ 混合判定
                            if (v2 != null && nohuShouldBlock(v1_2, v2)) {
                                val v4_1 = emptyArray<Any?>()
                                val v3_6 = Rt.callLoose(v1_2, "getSbn", v4_1)
                                if (v3_6 != null) {
                                    val v5_1 = emptyArray<Any?>()
                                    val v3_7 = Rt.callLoose(v3_6, "getNotification", v5_1)
                                    if (v3_7 is Notification) {
                                        val v3_8 = v3_7 as Notification
                                        val v4_4 = v3_8.category
                                        if ((v4_4 == null || "call" != v4_4) && v3_8.fullScreenIntent == null) {
                                            p11.setResult(true)
                                            val v3_12 = StringBuilder()
                                            v3_12.append("HU2: peek blocked ")
                                            v3_12.append(v2)
                                            SLog.i(v3_12.toString())
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        /** 装「简洁横幅」拦截钩子 */
        @JvmStatic
        fun hookSimpleBanner(p5: ClassLoader?) {
            try {
                val c = Rt.cls(p5, "com.oplus.systemui.notification.interruption.fullscreenbanner.FullScreenBannerHelper")
                if (c == null) {
                    SLog.i("SB: 未找到 FullScreenBannerHelper")
                    return
                }
                val m = Rt.methodByName(c, "isSimpleBannerEnable", 2)
                if (m == null) {
                    SLog.i("SB: 未找到 isSimpleBannerEnable")
                    return
                }
                if (XBridge.hookMethod(m, `Hooks$SB`()) != null) {
                    SLog.i("SB: 简洁横幅钩子已挂")
                } else {
                    SLog.i("SB: 简洁横幅钩子安装失败")
                }
            } catch (t: Throwable) {
                SLog.e("SB: hook 异常", t)
            }
        }

        /** isSimpleBannerEnable 的 before 回调 */
        @JvmStatic
        fun onSimpleBanner(p6: XMP) {
            try {
                val v0 = p6.args
                if (v0 == null || v0.size < 1) {
                    return
                }
                val v1 = v0[0]
                if (v1 == null) {
                    return
                }
                val v2 = pkgOfEntry(v1)
                if (v2 == null) {
                    return
                }
                SLog.r("SBask", "SB: ask " + v2, 1000L)
                val v2k = nohuKey(v2)
                // ★ 混合判定
                if (!nohuShouldBlock(v1, v2)) {
                    return
                }
                // 来电 / 全屏 intent 不拦
                val v3_0 = emptyArray<Any?>()
                val v3_1 = Rt.callLoose(v1, "getSbn", v3_0)
                if (v3_1 != null) {
                    val v4_0 = emptyArray<Any?>()
                    val v3_2 = Rt.callLoose(v3_1, "getNotification", v4_0)
                    if (v3_2 is Notification) {
                        val v3_3 = v3_2 as Notification
                        val v4_1 = v3_3.category
                        if ("call" == v4_1 || v3_3.fullScreenIntent != null) {
                            return
                        }
                    }
                }
                p6.setResult(java.lang.Boolean.FALSE)
                SLog.i("SB: 简洁横幅已拦 " + v2)
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        /** 2817：最近任务时间戳 */
        private var recentsAt = 0L

        private fun noteRecents() {
            recentsAt = SystemClock.uptimeMillis()
        }

        @JvmStatic
        fun recentsAgeMs(): Long {
            if (recentsAt <= 0L) {
                return Long.MAX_VALUE
            }
            return SystemClock.uptimeMillis() - recentsAt
        }

        @JvmStatic
        fun recentsAtMs(): Long = recentsAt

        /** 2834：400ms 缓存 */
        @Volatile
        private var ovCacheAt = 0L

        @Volatile
        private var ovCacheVal = false

        @JvmStatic
        fun inRecentsWindow(): Boolean {
            val nowMs = SystemClock.uptimeMillis()
            if (nowMs - ovCacheAt < 400L) {
                return ovCacheVal
            }
            val r = inRecentsWindowRaw()
            ovCacheAt = nowMs
            ovCacheVal = r
            return r
        }

        private fun inRecentsWindowRaw(): Boolean {
            // 2842
            try {
                val c0 = Cfg.sysContext()
                if (c0 != null) {
                    val v0 = Cfg.ggetC(c0, "oupao_recents_visible")
                    if ("0" == v0) {
                        return false
                    }
                }
            } catch (ignore: Throwable) {
            }
            // 桌面进程
            try {
                val c = Cfg.sysContext()
                if (c != null) {
                    val v = Cfg.ggetC(c, "oupao_recents_visible")
                    if ("1" == v) {
                        val now = SystemClock.uptimeMillis()
                        if (now - ovLogAt > 3000L) {
                            ovLogAt = now
                            SLog.i("FlyRecents: 判定在多任务界面(oupao_recents_visible=1)")
                        }
                        return true
                    }
                }
            } catch (ignore: Throwable) {
            }
            return SystemClock.uptimeMillis() - recentsAt < 8000L
        }

        private var ovLogAt = 0L

        private fun onToggleRecents(p: XMP) {
            try {
                noteRecents()
                SLog.i("FlyRecents: toggleRecentApps")
            } catch (ignore: Throwable) {
            }
        }

        /** 2821 */
        private fun installRecentsHook(p6: ClassLoader) {
            val cls = arrayOf(
                "com.android.server.statusbar.StatusBarManagerService",
                "com.android.server.wm.ActivityTaskManagerService",
                "com.android.server.am.ActivityManagerService"
            )
            for (i in cls.indices) {
                try {
                    val c = Rt.cls(p6, cls[i])
                    if (c == null) {
                        continue
                    }
                    val ms = c.declaredMethods
                    for (k in ms.indices) {
                        if ("toggleRecentApps" != ms[k].name) {
                            continue
                        }
                        ms[k].isAccessible = true
                        if (XBridge.hookMethod(ms[k], Hook(28)) != null) {
                            SLog.i("FlyRecents: toggleRecentApps 已挂钩@" + cls[i])
                        }
                    }
                } catch (ignore: Throwable) {
                }
            }
        }

        private fun onVideoCheck(p2: XMP) {
            try {
                noteRecents()
            } catch (ignore: Throwable) {
            }
            if (Cfg.videoNoPause()) {
                p2.setResult(java.lang.Boolean.TRUE)
                SLog.i("VideoNoPause: \u8df3\u8fc7\u8fc7\u6e21\u6682\u505c")
            }
            return
        }

        private fun onWarn(p4: XMP) {
            val v0_0 = p4.args
            if (v0_0 != null && v0_0.size >= 3) {
                val v0_3 = v0_0[2]
                if (v0_3 is String) {
                    val v0_4 = v0_3 as String
                    if (v0_4.startsWith("oupao_")) {
                        val v1_3 = StringBuilder()
                        v1_3.append("WriteFix: \u653e\u884c ")
                        v1_3.append(v0_4)
                        SLog.i(v1_3.toString())
                        p4.setResult(null)
                    }
                }
            }
            return
        }

        @JvmStatic
        fun pkgOfEntry(p3: Any?): String? {
            val v1_2: Array<Any?>
            val v0_5: Any?
            try {
                v1_2 = emptyArray()
                v0_5 = Rt.callLoose(p3, "getSbn", v1_2)
            } catch (__e_v0: Throwable) {
                return null
            }
            if (v0_5 != null) {
                val v2_1 = emptyArray<Any?>()
                val v0_1 = Rt.callLoose(v0_5, "getPackageName", v2_1)
                if (v0_1 is String) {
                    return v0_1 as String
                }
            }
            return null
        }

        internal fun scaleOf(p8: Any?): Float {
            if (p8 != null) {
                val v1_1 = Rt.callNoArg(p8, "getWrapper")
                if (v1_1 != null) {
                    val v1_2 = Rt.callNoArg(v1_1, "getExtImpl")
                    if (v1_2 != null) {
                        val v2_1 = arrayOf("getScale", "getCurrentScale", "getAdjustedScale")
                        var v3_3 = 0
                        while (v3_3 < 3) {
                            val v5_2 = Rt.callNoArg(v1_2, v2_1[v3_3])
                            if (v5_2 is Number) {
                                val v6_3 = (v5_2 as Number).toFloat()
                                if (v6_3 > 0 && v6_3 <= 2.0f) {
                                    return v6_3
                                }
                            }
                            v3_3++
                        }
                        val v2_3 = arrayOf("mScale", "mCurrentScale", "mAdjustedScale")
                        var v3_7 = 0
                        while (v3_7 < 3) {
                            val v5_0 = Rt.get(v1_2, v2_3[v3_7])
                            if (v5_0 is Number) {
                                val v6_1 = (v5_0 as Number).toFloat()
                                if (v6_1 > 0 && v6_1 <= 2.0f) {
                                    return v6_1
                                }
                            }
                            v3_7++
                        }
                    }
                }
            }
            return 0f
        }

        internal fun shrinkTo(p6: Rect, p7: Float): Rect {
            val v3 = p6.left
            val v4 = p6.top
            return Rect(v3, v4, v3 + Math.round(p6.width().toFloat() * p7), Math.round(p6.height().toFloat() * p7) + v4)
        }

        @JvmStatic
        fun task(): Any? = sTask

        /** 2942：直接调 ROM 自己的「转迷你窗」入口 */
        private fun tryNativeMini(): Boolean {
            try {
                if (miniScale()) {
                    SLog.i("转迷你窗: 已经是迷你态，跳过")
                    return true
                }
                val cap = sCaption
                var ctrl = if (cap == null) null else Rt.get(cap, "mFlexibleTaskController")
                var task = sTask
                if (task == null && cap != null) {
                    task = Rt.get(cap, "mTask")
                }
                if (ctrl == null) {
                    // caption 没抓到
                    val w = wms()
                    if (w != null) {
                        ctrl = Rt.callNoArg(w, "getFlexibleTaskController")
                    }
                }
                if (task == null) {
                    val w2 = wms()
                    if (w2 != null) {
                        task = Rt.callNoArg(w2, "getTopFlexibleTask")
                    }
                }
                if (ctrl == null || task == null) {
                    SLog.i("转迷你窗: 缺 controller/task ctrl=" + (ctrl != null) + " task=" + (task != null))
                    return false
                }
                var ar: Any? = null
                val tops = arrayOf("getTopActivity", "topRunningActivity", "getTopNonFinishingActivity")
                var i = 0
                while (i < tops.size && ar == null) {
                    ar = Rt.callNoArg(task, tops[i])
                    i++
                }
                if (ar == null) {
                    SLog.i("转迷你窗: 拿不到 top ActivityRecord")
                    return false
                }
                val opts = ActivityOptions.makeBasic()
                // ★ 3076
                var miniM: Method? = null
                val cand = StringBuilder()
                var cc: Class<*> = ctrl.javaClass
                var depth = 0
                while (cc != Any::class.java && depth < 6) {
                    var ms: Array<Method>
                    try {
                        ms = cc.declaredMethods
                    } catch (t2: Throwable) {
                        ms = emptyArray()
                    }
                    for (m in ms) {
                        val nm = m.name
                        if (nm.indexOf("Mini") < 0) continue
                        if (cand.isNotEmpty()) cand.append(" | ")
                        cand.append(nm).append('(')
                        val ps = m.parameterTypes
                        for (j in ps.indices) {
                            if (j > 0) cand.append(',')
                            cand.append(ps[j].simpleName)
                        }
                        cand.append(')')
                        if (miniM == null) miniM = m
                        if (nm == "maySwitchStateToMini") miniM = m
                    }
                    cc = cc.superclass ?: break
                    depth++
                }
                if (!miniSigLogged) {
                    miniSigLogged = true
                    SLog.i("转迷你窗: 控制类 " + ctrl.javaClass.simpleName +
                        " 的 Mini 方法 = " + (if (cand.isEmpty()) "无" else cand.toString()))
                }
                if (miniM == null) {
                    SLog.i("转迷你窗: 控制类里没有 *Mini* 方法，放弃")
                    return false
                }
                try {
                    miniM!!.isAccessible = true
                } catch (t3: Throwable) {
                }
                val pts = miniM!!.parameterTypes
                val argv = arrayOfNulls<Any>(pts.size)
                for (j in pts.indices) {
                    val t = pts[j]
                    if (t.isInstance(task)) argv[j] = task
                    else if (t.isInstance(ar)) argv[j] = ar
                    else if (ActivityOptions::class.java.isAssignableFrom(t)) argv[j] = opts
                    else if (t === java.lang.Integer.TYPE) argv[j] = java.lang.Integer.valueOf(0)
                    else if (t === java.lang.Boolean.TYPE) argv[j] = java.lang.Boolean.FALSE
                    else argv[j] = null
                }
                val r: Any?
                try {
                    r = miniM!!.invoke(ctrl, *argv)
                } catch (t4: Throwable) {
                    SLog.e("转迷你窗: 调用 " + miniM!!.name + "/" + argv.size + " 失败", t4)
                    return false
                }
                SLog.i("转迷你窗: 调 " + miniM!!.name + "/" + argv.size + " ret=" + r)
                return true
            } catch (t: Throwable) {
                SLog.e("转迷你窗: tryNativeMini 异常", t)
                return false
            }
        }

        private fun tryNativeExit(): Boolean = tryNativeExitFor(sCaption, sTask)

        private fun tryNativeExitFor(caption: Any?, task: Any?): Boolean {
            val v1_0 = caption
            if (v1_0 != null) {
                val v2_1 = Rt.get(v1_0, "mFlexibleTaskController")
                var v3: Any? = task
                if (v3 == null) {
                    v3 = Rt.get(v1_0, "mTask")
                }
                if (v2_1 != null && v3 != null) {
                    val v4_1 = arrayOf<Any?>(v3)
                    Rt.callLoose(v2_1, "handleCloseEventForLightOpenIfNeed", v4_1)
                    val v4_3 = Rt.cls(CL, "com.android.server.wm.ExitFlexibleTaskToBackStrategy")
                    if (v4_3 != null) {
                        val v5_4 = arrayOf<Any?>(v3, java.lang.Boolean.TRUE)
                        val v4_4 = Rt.newInstance(v4_3, v5_4)
                        if (v4_4 != null) {
                            val v5_6 = arrayOf<Any?>(java.lang.Integer.valueOf(512))
                            Rt.callLoose(v4_4, "setSourceFrom", v5_6)
                            val v5_8 = arrayOf<Any?>(v4_4)
                            Rt.callLoose(v2_1, "exitFlexibleTaskWindowInnerLocked", v5_8)
                            SLog.i("\u5173\u95ed\u5c0f\u7a97: \u5df2\u8c03\u7528\u539f\u751f\u9000\u51fa\u7b56\u7565")
                            return true
                        }
                    }
                }
            }
            SLog.i("\u5173\u95ed\u5c0f\u7a97: \u7f3a\u5c11 caption/controller/task \u6216\u7b56\u7565\u4e0d\u53ef\u7528")
            return false
        }

        // ────────────────────────────────────────────────────────────────
        // 3226：「限制小窗数量」超上限时关闭最早的小窗

        /** 3238：这个迷你窗是不是贴边小窗 */
        internal fun isDockedZoom(t: Any?): Boolean {
            try {
                return Win.zoomState(t) == 4
            } catch (e: Throwable) {
                return false
            }
        }

        /** 当前活着的迷你窗数量 */
        private fun liveZoomCount(): Int {
            var n = 0
            try {
                CapR.newestIdx()
                val caps = CapR.sCap
                val tasks = CapR.sTask
                if (caps == null || tasks == null) {
                    return 0
                }
                for (i in caps.indices) {
                    val c = caps[i]
                    val t = tasks[i]
                    if (c == null || t == null) {
                        continue
                    }
                    if (Win.taskId(t) <= 0) {
                        continue
                    }
                    // 3228
                    // 3257
                    if (Win.zoomState(t) == 0) {
                        continue
                    }
                    n++
                }
            } catch (ignore: Throwable) {
            }
            return n
        }

        /** 4133：刚被关闭的 task → 关闭时刻 */
        @JvmField
        val closeCool = HashMap<Int, Long>()

        private const val CLOSE_COOL_MS = 2000L

        private fun noteClosed(tid: Int) {
            if (tid > 0) {
                synchronized(closeCool) { closeCool[tid] = SystemClock.uptimeMillis() }
            }
        }

        /** 关闭时把包名也记上 */
        private fun noteClosedTask(task: Any?) {
            val tid = Win.taskId(task)
            noteClosed(tid)
            if (task != null) {
                noteClosedPkg(Win.taskPkg(task))
            }
        }

        /** 4133：包名维度冷却 */
        @JvmField
        val closeCoolPkg = HashMap<String, Long>()

        private fun noteClosedPkg(pkg: String?) {
            if (pkg == null || pkg.isEmpty()) return
            synchronized(closeCoolPkg) { closeCoolPkg[pkg] = SystemClock.uptimeMillis() }
        }

        @JvmStatic
        fun closeCoolingPkg(pkg: String?): Boolean {
            if (pkg == null) return false
            val at: Long?
            synchronized(closeCoolPkg) { at = closeCoolPkg[pkg] }
            if (at == null) return false
            if (SystemClock.uptimeMillis() - at > CLOSE_COOL_MS) {
                synchronized(closeCoolPkg) { closeCoolPkg.remove(pkg) }
                return false
            }
            return true
        }

        @JvmStatic
        fun closeCooling(tid: Int): Boolean {
            if (tid <= 0) return false
            val at: Long?
            synchronized(closeCool) { at = closeCool[tid] }
            if (at == null) return false
            if (SystemClock.uptimeMillis() - at > CLOSE_COOL_MS) {
                synchronized(closeCool) { closeCool.remove(tid) }
                return false
            }
            return true
        }

        @JvmStatic
        fun samePkgZoomOpen(pkg: String?, userId: Int): Boolean {
            try {
                if (pkg == null) {
                    return false
                }
                CapR.newestIdx()
                val caps = CapR.sCap
                val tasks = CapR.sTask
                if (caps == null || tasks == null) {
                    return false
                }
                for (i in caps.indices) {
                    val c = caps[i]
                    val t = tasks[i]
                    if (c == null || t == null) {
                        continue
                    }
                    val tid = Win.taskId(t)
                    if (tid <= 0) {
                        continue
                    }
                    if (pkg != Win.taskPkg(t)) {
                        continue
                    }
                    // 4133
                    if (closeCooling(tid)) {
                        continue
                    }
                    // 3259：贴边窗不算
                    if (isDockedZoom(t)) {
                        continue
                    }
                    if (userId >= 0) {
                        val tu = Win.taskUid(t) / 100000
                        if (tu != 0 && tu != userId) {
                            continue
                        }
                    }
                    return true
                }
            } catch (ignore: Throwable) {
            }
            return false
        }

        /** 3298：拿到当前所有 root task */
        @JvmStatic
        fun allRootTasks(): ArrayList<Any?>? {
            try {
                val w = wms()
                var atms = Rt.get(w, "mAtms")
                if (atms == null) {
                    atms = Rt.get(w, "mAtmService")
                }
                val root = Rt.get(atms, "mRootWindowContainer")
                var list = Rt.callNoArg(root, "getAllRootTasks")
                if (list !is List<*>) {
                    list = Rt.callNoArg(root, "getTasks")
                }
                if (list !is List<*>) {
                    return null
                }
                val out = ArrayList<Any?>()
                for (o in list) {
                    if (o != null) {
                        out.add(o)
                    }
                }
                return out
            } catch (ignore: Throwable) {
                return null
            }
        }

        private fun tryWriteFix(p4: Class<*>?) {
            if (p4 == null) {
                SLog.i("WriteFix: \u672a\u627e\u5230\u7c7b(\u8df3\u8fc7)")
                return
            } else {
                if (!sWriteFixDone) {
                    val v0_7 = arrayOf<Class<*>>(Context::class.java, java.lang.Integer.TYPE, String::class.java)
                    val v0_1 = Rt.method(p4, "warnOrThrowForUndesiredSecureSettingsMutationForTargetSdk", v0_7)
                    if (v0_1 == null) {
                        SLog.i("WriteFix: \u672a\u627e\u5230 warnOrThrow \u65b9\u6cd5")
                    } else {
                        XBridge.hookMethod(v0_1, Hook(2))
                        sWriteFixDone = true
                        SLog.i("WriteFix: \u8bbe\u7f6e\u5199\u5165\u653e\u884c\u5df2\u5b89\u88c5")
                        return
                    }
                }
                return
            }
        }

        private fun verifyClosed(p4: Int) {
            val v0 = main()
            if (v0 != null) {
                v0.postDelayed(Act(2, p4), 400)
            }
            return
        }

        private fun verifyFull(p4: Int) {
            val v0 = main()
            if (v0 != null) {
                v0.postDelayed(Act(3, p4), 400)
            }
            return
        }

        /** 当前显示尺寸（px）；拿不到返回 {0,0} */
        private fun screenSize(v: View): IntArray {
            val r = IntArray(2)
            try {
                val d = v.display
                if (d != null) {
                    val dm = DisplayMetrics()
                    d.getRealMetrics(dm)
                    r[0] = dm.widthPixels
                    r[1] = dm.heightPixels
                }
            } catch (ignore: Throwable) {
            }
            return r
        }

        /** 系统手势区 insets */
        private fun gestureInsets(v: View): IntArray? {
            try {
                val wi = v.rootWindowInsets
                if (wi == null) {
                    return null
                }
                val r = IntArray(4)
                if (Build.VERSION.SDK_INT >= 30) {
                    val g = wi.getInsets(WindowInsets.Type.systemGestures())
                    val n = wi.getInsets(WindowInsets.Type.navigationBars())
                    r[0] = Math.max(g.left, n.left)
                    r[1] = Math.max(g.top, n.top)
                    r[2] = Math.max(g.right, n.right)
                    r[3] = Math.max(g.bottom, n.bottom)
                } else {
                    r[3] = wi.systemWindowInsetBottom
                }
                if (r[0] <= 0 && r[1] <= 0 && r[2] <= 0 && r[3] <= 0) {
                    return null
                }
                return r
            } catch (t: Throwable) {
                return null
            }
        }

        /** 3076：控制类里 *Mini* 方法的签名只在第一次打印 */
        @JvmField
        var miniSigLogged = false

        /** 3076 */
        @JvmField
        var lastMiniTask: Any? = null

        /** 3076 */
        @JvmField
        var miniPending = false

        @JvmField
        var miniPendingAt = 0L

        /** 3079：IME 守卫放行窗口 */
        @JvmField
        @Volatile
        var imeMiniUntil = 0L

        /** 2948 */
        internal fun miniRetry(step: Int) {
            // ★ 3080
            val DELAYS = longArrayOf(0L, 60L, 120L, 200L, 300L, 420L, 560L)
            try {
                if (miniScale()) {
                    SLog.i("FlyMini: 已是迷你态 ✓ (step=" + step + ")")
                    miniPending = false
                    return
                }
                tryNativeMini()
                if (step + 1 >= DELAYS.size) {
                    miniPending = false
                    SLog.i("FlyMini: 试完 " + DELAYS.size + " 次都没进迷你态（看上面「控制类的 Mini 方法」那行签名）")
                    return
                }
                Handler(Looper.getMainLooper()).postDelayed(Runnable { miniRetry(step + 1) }, DELAYS[step])
            } catch (t: Throwable) {
                SLog.e("FlyMini: miniRetry 异常", t)
            }
        }

        private fun miniScale(): Boolean {
            try {
                // 3076
                var t = sTask
                if (t == null) t = lastMiniTask
                val s = scaleOf(t)
                return s > 0.0f && s < 0.35f
            } catch (t: Throwable) {
                return false
            }
        }

        /** 小窗是否已经基本不在屏幕上 */
        private fun mostlyOffScreen(p3: Any?): Boolean {
            try {
                var sw = 0
                var sh = 0
                if (p3 is View) {
                    val s = screenSize(p3 as View)
                    sw = s[0]
                    sh = s[1]
                }
                var r = viewRectNow()
                if (r == null || r.width() <= 0 || r.height() <= 0) {
                    if (p3 !is View) {
                        return false
                    }
                    val v = p3 as View
                    val w = v.width
                    val h = v.height
                    if (w <= 0 || h <= 0) {
                        return true
                    }
                    val loc = IntArray(2)
                    v.getLocationOnScreen(loc)
                    r = Rect(loc[0], loc[1], loc[0] + w, loc[1] + h)
                }
                if (sw <= 0 || sh <= 0) {
                    return false
                }
                val vw = Math.min(r.right, sw) - Math.max(r.left, 0)
                val vh = Math.min(r.bottom, sh) - Math.max(r.top, 0)
                if (vw <= 0 || vh <= 0) {
                    return true
                }
                val vis = vw.toLong() * vh.toLong()
                val all = r.width().toLong() * r.height().toLong()
                if (all <= 0) {
                    return true
                }
                return vis * 2L < all
            } catch (t: Throwable) {
                return false
            }
        }

        /** 2830：横条此刻在屏幕上的中心点 */
        private fun captionPointNow(): IntArray? {
            val o = sCaption
            if (o !is View) {
                return null
            }
            val v = o as View
            if (v.width <= 0 || v.height <= 0 || !v.isAttachedToWindow) {
                return null
            }
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            return intArrayOf(loc[0] + v.width / 2, loc[1] + v.height / 2)
        }

        /** 2830：等窗口矩形稳定 */
        private fun settleRect(oldRect: Rect?, tries: Int, gap: Long): Rect? {
            var prev: Rect? = null
            var cur: Rect? = null
            for (i in 0 until tries) {
                try {
                    Thread.sleep(gap)
                } catch (ignore: Throwable) {
                }
                val now = curRect()
                if (now == null) {
                    continue
                }
                val moved = oldRect == null || now != oldRect
                if (moved && prev != null && now == prev) {
                    return now
                }
                prev = now
                cur = now
            }
            return cur
        }

        /** 2831：拿 WindowManagerService 本体 */
        private var sWms: Any? = null

        @JvmStatic
        fun wms(): Any? {
            if (sWms != null) {
                return sWms
            }
            try {
                val sm = Class.forName("android.os.ServiceManager")
                val m = sm.getMethod("getService", String::class.java)
                val b = m.invoke(null, "window")
                if (b != null) {
                    sWms = b
                }
            } catch (ignore: Throwable) {
            }
            return sWms
        }

        /** 2831：输入法窗口的上边界 */
        private fun imeTop(): Int {
            try {
                val w = wms()
                if (w == null) {
                    return -1
                }
                var ime = Rt.get(w, "mInputMethodWindow")
                if (ime == null) {
                    ime = Rt.callNoArg(w, "getInputMethodWindowLocked")
                }
                val f = Rt.get(ime, "mFrame")
                if (f is Rect) {
                    val r = f as Rect
                    if (r.top > 0 && r.height() > 0) {
                        return r.top
                    }
                }
            } catch (ignore: Throwable) {
            }
            return -1
        }

        /** 2831：当前小窗的整体矩形（含底部横条） */
        private fun curRect(): Rect? {
            val r = viewRectNow()
            if (r != null && r.width() > 0 && r.height() > 0) {
                return r
            }
            try {
                val w = wms()
                if (w != null) {
                    val win = Rt.get(w, "mFocusedWindow")
                    val f = Rt.get(win, "mFrame")
                    if (f is Rect) {
                        val rr = Rect(f as Rect)
                        if (rr.width() > 0 && rr.height() > 0) {
                            return rr
                        }
                    }
                }
            } catch (ignore: Throwable) {
            }
            return null
        }

        /** 2831：判横条用的矩形 */
        private fun stripRect(): Rect? {
            var dispW = 1216
            var dispH = 2640
            try {
                val c = Cfg.sysContext()
                if (c != null) {
                    val dm = c.resources.displayMetrics
                    dispW = dm.widthPixels
                    dispH = dm.heightPixels
                }
            } catch (ignore: Throwable) {
            }
            var r = curRect()
            // 满屏矩形说明取到的是全屏窗口
            if (r != null && r.height() >= dispH - 8) {
                r = null
            }
            if (r != null) {
                return r
            }
            val top = imeTop()
            if (top <= 0) {
                return null
            }
            return Rect(0, 0, dispW, top)
        }

        // 2940
        private var srAt = 0L
        private var srCache: Rect? = null
        private var srValid = false

        private fun stripRectCached(): Rect? {
            val now = SystemClock.uptimeMillis()
            if (srValid && now - srAt < 350L) {
                return srCache
            }
            var r: Rect? = null
            try {
                r = stripRect()
            } catch (ignore: Throwable) {
            }
            srCache = r
            srAt = now
            srValid = true
            return r
        }

        private fun viewRectNow(): Rect? = viewRectOfTask(sTask)

        /** 3325：按「当前这个 caption 对应的 task」取可见矩形 */
        private fun viewRectNowFor(caption: Any?): Rect? {
            var t: Any? = null
            try {
                t = CapR.task(caption)
            } catch (ignore: Throwable) {
            }
            if (t == null) {
                try {
                    t = Rt.get(caption, "mTask")
                } catch (ignore: Throwable) {
                }
            }
            return viewRectOfTask(if (t != null) t else sTask)
        }

        private fun viewRectOfTask(v1: Any?): Rect? {
            var v0_0 = sRawRect
            if (v1 != null) {
                val v2_1 = Rt.callNoArg(v1, "getBounds")
                if (v2_1 is Rect) {
                    val v2_2 = v2_1 as Rect
                    val v3_0 = scaleOf(v1)
                    if (v3_0 > 0 && v3_0 < 1.0f) {
                        v0_0 = Rect(v2_2.left, v2_2.top,
                            v2_2.left + Math.round(v2_2.width().toFloat() * v3_0),
                            v2_2.top + Math.round(v2_2.height().toFloat() * v3_0))
                    } else {
                        v0_0 = Rect(v2_2)
                    }
                }
            }
            return v0_0
        }

        @JvmStatic
        fun winOpen(): Boolean {
            if (sTask == null) {
                return false
            } else {
                return true
            }
        }
    }
}
