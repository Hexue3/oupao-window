package com.oupao.wiz

import android.content.Context
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.Vibrator
import android.os.VibrationEffect
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator

/**
 * 名称：MiniUI —— 小窗「迷你态」叠层按钮的控制器（全部为静态方法 + 静态状态）
 *
 * 进程/调用方：system_server（由小窗侧的 hook / FlyH 等调用；View 与 WindowManager 操作要求主线程）
 * 关键点：叠层是一个覆盖在迷你窗上的普通 View，靠 32ms 定时器逐帧跟随窗口矩形；
 *         状态集中放在 companion object 的静态字段里（跨调用共享，非线程安全，注意主线程约束）。
 */
class MiniUI {
    companion object {
        /** 当前叠层绑定的 caption / 窗口；bScale 是「迷你态」的缩放比记忆值（由 size() 写入） */
        @JvmField var bScale: Float = 0f
        @JvmField var bigger: Boolean = false
        @JvmField var cap: Any? = null
        @JvmField var capKeep: Any? = null
        @JvmField var hideR: MiniR? = null
        @JvmField var hold: MiniR? = null
        @JvmField var idle: Int = 0
        @JvmField var lastAct: Long = 0L
        /** 3389：转迷你窗震动去重（内外两层 hook 同一手势只震一次） */
        @JvmField var lastBuzzAt: Long = 0L
        @JvmField var memAff: String? = null
        @JvmField var memOrg: Rect? = null
        /** 3998 同类：memOrg 记录时的屏幕方向；方向变了就不能拿旧矩形收回（布局宽/坐标都换代了） */
        @JvmField var memOrient: Int = 0
        @JvmField var memScale: Float = 0f
        @JvmField var memTask: Any? = null
        @JvmField var memTid: Int = 0
        @JvmField var memW: Int = 0
        @JvmField var miniOrg: Rect? = null
        @JvmField var muted: Boolean = false
        @JvmField var on: Boolean = false
        @JvmField var pendCtrl: Any? = null
        @JvmField var pendR: Rect? = null
        @JvmField var pendS: Float = 0f
        @JvmField var pendTask: Any? = null
        @JvmField var pnd: MiniR? = null
        @JvmField var poll: Boolean = false
        /** 4467：pin() 的节流时刻 */
        @JvmField var pinAt: Long = 0L
        @JvmField var pollR: MiniR? = null
        @JvmField var prev: Rect? = null
        @JvmField var rmR: MiniR? = null
        @JvmField var task: Any? = null
        @JvmField var tick: MiniR? = null
        @JvmField var tid: Int = 0
        @JvmField var tmp: Rect? = null
        @JvmField var trR: Rect? = null
        @JvmField var trS: Float = 0f
        @JvmField var v: MiniView? = null
        @JvmField var wm: WindowManager? = null

        // 3188：拖动"预测矩形"
        @JvmField var predBase: Rect? = null
        @JvmField var predRect: Rect? = null
        @JvmField var predX: Float = 0f
        @JvmField var predY: Float = 0f
        @JvmField var predTid: Int = 0
        @JvmField var predAt: Long = 0L
        @JvmField var obsLast: Rect? = null
        @JvmField var obsAt: Long = 0L
        @JvmField var dnX: Float = -1f
        @JvmField var dnY: Float = -1f
        /** rectBest 走预测分支的日志节流（32ms 一帧，逐帧写盘没意义） */
        @JvmField var predLogAt: Long = 0L

        // 3164
        @JvmField var revealed: Boolean = false
        @JvmField var lastSig: Long = 0L
        @JvmField var stableCnt: Int = 0
        @JvmField var showAt: Long = 0L
        @JvmField var lastDragAt: Long = 0L
        @JvmField var revealMinMs: Long = 200L
        @JvmField var lastShownRect: Rect? = null

        /** 撤销 [arm] 挂下的延时任务（长按没进入迷你态时不该再弹叠层） */
        @JvmStatic
        fun abort() {
            var v0_0: MiniR? = null
            try {
                v0_0 = hold
            } catch (__e_v0_1: Throwable) {
                ex(__e_v0_1)
                return
            }
            if (v0_0 != null) {
                lg("MiniUI: abort")
                val v1 = Hooks.main()
                hold = null
                if (v1 != null) v1.removeCallbacks(v0_0)
            }
        }

        /** 叠层上的动作：1 = 静音开关，2 = 切换大小，其余值只收起；执行完一律 [hide] */
        @JvmStatic
        fun act(p3: Int) {
            idle = 0
            try {
                if (p3 != 1) {
                    if (p3 == 2) size()
                } else {
                    mute()
                }
            } catch (__e_v0_6: Throwable) {
                ex(__e_v0_6)
                hide()
                return
            }
            val v0_2 = StringBuilder()
            v0_2.append("MiniUI: act ")
            v0_2.append(p3)
            lg(v0_2.toString())
            hide()
        }

        /**
         * 把「迷你目标尺寸 p14」贴到「锚点矩形 p15」的左上/右上角：
         * 锚点在屏幕右半边就右对齐，最后整体夹进屏幕范围内。
         * 拿不到屏幕尺寸或参数为空时原样返回 p14。
         */
        @JvmStatic
        fun anchor(p14: Rect?, p15: Rect?): Rect? {
            try {
                if (p14 != null && p15 != null) {
                    FlyH.dims()
                    val v0 = FlyH.sw
                    val v1 = FlyH.sh
                    if (v0 > 0 && v1 > 0) {
                        val v2 = p14.width()
                        val v3 = p14.height()
                        var v6_0 = p15.left
                        if (p15.centerX() > v0 / 2) v6_0 = p15.right - v2
                        var v7 = p15.top
                        if (v6_0 < 0) v6_0 = 0
                        if (v6_0 + v2 > v0) {
                            v6_0 = v0 - v2
                            if (v6_0 < 0) v6_0 = 0
                        }
                        if (v7 < 0) v7 = 0
                        if (v7 + v3 > v1) {
                            v7 = v1 - v3
                            if (v7 < 0) v7 = 0
                        }
                        val v10_1 = Rect(v6_0, v7, v6_0 + v2, v7 + v3)
                        val v12_1 = StringBuilder()
                        v12_1.append("MiniUI: anc ")
                        v12_1.append(p15)
                        v12_1.append(" -> ")
                        v12_1.append(v10_1)
                        lg(v12_1.toString())
                        return v10_1
                    }
                }
            } catch (__e_v0: Throwable) {
                return p14
            }
            return p14
        }

        /**
         * 长按触发入口：只有「已处于迷你态」且开着放大/直接静音时才记下 caption 与窗口，
         * 并在 400ms 后弹叠层（等长按手势稳定，避免刚按下就闪出来）。
         */
        @JvmStatic
        fun arm(p4: Any?) {
            idle = 0
            try {
                if ((Cfg.miniBig() || Cfg.muteDirect()) && p4 != null) {
                    val v0_1 = Win.capTask(p4)
                    val capMini = Rt.callNoArgQ(p4, "isMiniZoomState")
                    val mini = if (capMini is Boolean) capMini else isMini(v0_1)
                    if (v0_1 != null && mini) {
                        cap = p4
                        task = v0_1
                        tid = Win.taskId(v0_1)
                        val v1_2 = Hooks.main()
                        if (v1_2 != null) {
                            abort()
                            val v2_1 = MiniR(1)
                            hold = v2_1
                            v1_2.postDelayed(v2_1, 400)
                            lg("MiniUI: arm")
                        }
                    }
                }
            } catch (__e_v0_4: Throwable) {
                ex(__e_v0_4)
                return
            }
        }

        /** 惰性创建叠层 View 与 WindowManager 引用（只在第一次 [show] 时真正执行一次） */
        @JvmStatic
        fun build() {
            try {
                if (v == null || tmp == null) {
                    var v0_3: Context? = Cfg.sysContext()
                    if (v0_3 != null) v0_3 = FlyH.ctx
                    if (v0_3 != null) {
                        var v1_1 = v0_3.getSystemService("window") as WindowManager?
                        if (v1_1 != null) v1_1 = FlyH.wm
                        if (v1_1 != null) {
                            wm = v1_1
                            v = MiniView(v0_3)
                            tmp = Rect()
                        }
                    }
                    return
                } else {
                    return
                }
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
        }

        /** 震动反馈：250ms 内只震一次（同一手势会被内外两层 hook 各调一次） */
        @JvmStatic
        fun buzz() {
            try {
                val now = SystemClock.uptimeMillis()
                if (now - lastBuzzAt < 250L) return
                lastBuzzAt = now
                SLog.i("MiniUI: buzz")
                if (Cfg.vibOn()) {
                    val v0_2 = Cfg.sysContext()
                    if (v0_2 != null) {
                        val v0_3 = v0_2.getSystemService("vibrator")
                        if (v0_3 is Vibrator) {
                            v0_3.vibrate(
                                VibrationEffect.createOneShot(
                                    Sug.vibDurMs(Cfg.vibLevel()).toLong(),
                                    Cfg.sysHapticAmp()
                                )
                            )
                        }
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
        }

        /** 清空「大号记忆」与轮询状态（下次 [size] 会重新记录基线） */
        @JvmStatic
        fun clearMem() {
            poll = false
            memTid = 0
            memTask = null
            memAff = null
            memOrg = null
            memOrient = 0
            memW = 0
            lg("MiniUI: 记忆已清")
        }

        /**
         * 把 [size] 算好的目标矩形真正应用到窗口上。
         * 由 450ms 的延时任务调用 —— 等系统的弹簧动画先跑起来再落位，否则会被它覆盖回去。
         */
        @JvmStatic
        fun commit() {
            var v0_0: Any? = null
            try {
                v0_0 = pendTask
            } catch (__e_v0_3: Throwable) {
                ex(__e_v0_3)
                return
            }
            if (v0_0 != null) {
                val v1 = pendR
                if (v1 != null) {
                    Hooks.applyMiniRect(v1, v0_0, pendCtrl, pendS)
                    pendTask = null
                    val v0_1 = StringBuilder()
                    v0_1.append("MiniUI: commit ")
                    v0_1.append(v1)
                    lg(v0_1.toString())
                }
            }
        }

        /** 统一异常日志出口：吞掉异常只留一行日志，避免各方法重复拼串 */
        @JvmStatic
        fun ex(p2: Throwable) {
            try {
                val v0_1 = StringBuilder()
                v0_1.append("MiniUI: EX ")
                v0_1.append(p2)
                SLog.i(v0_1.toString())
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        /**
         * 按当前可见矩形 p6 推算迷你目标矩形与缩放比，结果写进 trR / trS（供后续过渡动画使用）。
         * @return 是否算出了有效结果（宽为 0 或参数为空都算失败）
         */
        @JvmStatic
        fun fit(p6: Rect?, p7: Any?): Boolean {
            var v0_0 = 0
            try {
                if (p6 != null && p7 != null) {
                    val v1_1 = Hooks.miniRect(p6)
                    if (v1_1 != null) {
                        val v1_2 = Hooks.clampRect(v1_1)
                        if (v1_2 != null) {
                            val v1_0 = anchor(v1_2, p6)
                            if (v1_0 != null) {
                                val v2_1 = Rt.callNoArg(p7, "getBounds")
                                if (v2_1 is Rect) {
                                    val v2_3 = v2_1.width()
                                    if (v2_3 > 0) {
                                        val v3_3 = v1_0.width().toFloat() / v2_3.toFloat()
                                        trR = v1_0
                                        trS = v3_3
                                        v0_0 = 1
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (__e_v1: Throwable) {
                return false
            }
            return v0_0 != 0
        }

        /** 淡出并移除叠层，同时清掉当前 caption / 窗口引用；非主线程调用会转投主线程 */
        @JvmStatic
        fun hide() {
            var v0_0: Handler? = null
            // 3795：View 只能在创建它的线程（main）上动
            if (Looper.myLooper() != Looper.getMainLooper()) {
                try {
                    val h = Hooks.main()
                    if (h != null) h.post { hide() }
                } catch (__e_v0_3: Throwable) {
                    ex(__e_v0_3)
                }
                return
            }
            try {
                v0_0 = Hooks.main()
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
            if (v0_0 != null) {
                val v1_7 = tick
                if (v1_7 != null) v0_0.removeCallbacks(v1_7)
            }
            if (v0_0 != null) {
                val v1_9 = hideR
                if (v1_9 != null) v0_0.removeCallbacks(v1_9)
            }
            val v0_1 = v
            if (v0_1 != null && on) {
                on = false
                lg("MiniUI: hide")
                v0_1.animate().alpha(0f).setDuration(150)
                    .setInterpolator(AccelerateInterpolator()).start()
                val v1_8 = Hooks.main()
                if (v1_8 != null) {
                    var v2_4 = rmR
                    if (v2_4 == null) {
                        v2_4 = MiniR(5)
                        rmR = v2_4
                    }
                    v1_8.removeCallbacks(v2_4)
                    v1_8.postDelayed(v2_4, 200)
                }
            }
            cap = null
            task = null
            dnX = -1f
            dnY = -1f
        }

        /** 3797：只把长按叠层淡出，但保留 task / predBase / 预测矩形。 */
        @JvmStatic
        private fun hideKeepTrack() {
            if (!on) return
            on = false
            val h = Hooks.main() ?: return
            h.post {
                if (tick != null) h.removeCallbacks(tick!!)
                if (hideR != null) h.removeCallbacks(hideR!!)
                val vv = v ?: return@post
                lg("MiniUI: 拖动 → 收起按钮(保留跟随)")
                vv.animate().alpha(0f).setDuration(150)
                    .setInterpolator(AccelerateInterpolator()).start()
                var r = rmR
                if (r == null) {
                    r = MiniR(5)
                    rmR = r
                }
                h.removeCallbacks(r)
                h.postDelayed(r, 200)
            }
        }

        /**
         * 是否已处于「放大」态：用缩放比判断（放大态 ≈ bScale × 百分比），
         * 不能比绝对宽度——旋转后布局宽/可见宽都换代了。
         * 记忆被清掉（已收回迷你）或不属于当前小窗时一律算否。
         */
        @JvmStatic
        fun isBig(): Boolean {
            try {
                val t = task ?: return false
                if (miniOrg == null || memTid == 0) return false
                if (Win.taskId(t) != memTid) return false
                val s = Hooks.scaleOf(t)
                if (bScale > 0f && s > 0f) return s > bScale * 1.05f
                // 比例取不到时才退回旧的宽度判据（同一方向下才成立）
                val v1_1 = tmp ?: return false
                if (!rectOf(t, v1_1)) return false
                val v0_1 = Hooks.miniRect(miniOrg!!) ?: return false
                return Math.abs(v1_1.width() - v0_1.width()) <= 4
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return false
            }
        }

        /** 当前屏幕方向（Configuration.orientation）；拿不到时按竖屏处理 */
        private fun orientNow(): Int = try {
            android.content.res.Resources.getSystem().configuration.orientation
        } catch (_: Throwable) {
            android.content.res.Configuration.ORIENTATION_PORTRAIT
        }

        /** 迷你态判定：Win.zoomState 返回 2 或 3 时视为迷你态（具体含义见 Win.zoomState） */
        @JvmStatic
        fun isMini(p4: Any?): Boolean {
            try {
                if (p4 == null) return false
                val zs = Win.zoomState(p4)
                return zs == 2 || zs == 3
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return false
            }
        }

        @JvmStatic
        fun lg(p0: String?) {
            try {
                SLog.v(p0 ?: "null")
                return
            } catch (__e_v0_1: Throwable) {
                ex(__e_v0_1)
                return
            }
        }

        @JvmStatic
        fun lg2(p2: String?, p3: Int, p4: Int) {
            try {
                val v0_1 = StringBuilder()
                v0_1.append(p2)
                v0_1.append(p3)
                v0_1.append("/")
                v0_1.append(p4)
                SLog.v(v0_1.toString())
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        /** 长按前的判定：当前触摸命中的窗口是否处于迷你态（决定要不要弹叠层） */
        @JvmStatic
        fun lp(): Boolean {
            var v2_0 = 0
            var v0_1: Any? = null
            try {
                v0_1 = Tap.cap()
            } catch (__e_v0_0: Throwable) {
                ex(__e_v0_0)
                return false
            }
            if (v0_1 != null) {
                val v1 = Win.capTask(v0_1)
                if (v1 != null && isMini(v1)) v2_0 = 1
            }
            return v2_0 != 0
        }

        /**
         * 叠层窗口参数：type=2024（应用覆盖层）、flags=1312（NOT_TOUCH_MODAL | LAYOUT_IN_SCREEN |
         * LAYOUT_INSET_DECOR）、全屏、透明格式、不参与 insets。
         */
        @JvmStatic
        fun mkLp(): WindowManager.LayoutParams? {
            try {
                val v0_1 = WindowManager.LayoutParams()
                v0_1.type = 2024
                v0_1.flags = 1312
                v0_1.width = -1
                v0_1.height = -1
                v0_1.format = -3
                v0_1.setFitInsetsTypes(0)
                v0_1.setTitle("oupao_mini_ui")
                FlyS.trust2(v0_1)
                return v0_1
            } catch (__e_v1: Throwable) {
                return null
            }
        }

        /** 切换当前小窗 App 的静音：先取 task 的 uid，取不到再按包名反查 uid */
        @JvmStatic
        fun mute() {
            try {
                if (Cfg.muteDirect()) {
                    val v0_1 = task
                    if (v0_1 != null) {
                        val v1 = pkgOf(v0_1)
                        if (v1 == null) {
                            lg("MiniUI: mute bail: 无包名")
                        } else {
                            var v4_0 = Win.taskUid(v0_1)
                            if (v4_0 < 0) v4_0 = uidOf(v1)
                            if (v4_0 < 0) {
                                val v5_1 = StringBuilder()
                                v5_1.append("MiniUI: mute bail 无 uid pkg=")
                                v5_1.append(v1)
                                v5_1.append(" u=")
                                v5_1.append(v4_0)
                                lg(v5_1.toString())
                            } else {
                                val v5_4 = StringBuilder()
                                v5_4.append("MiniUI: mute uid=")
                                v5_4.append(v4_0)
                                v5_4.append(" pkg=")
                                v5_4.append(v1)
                                lg(v5_4.toString())
                                Mute.toggle(v4_0, v1)
                                muted = !muted
                            }
                        }
                    }
                }
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
        }

        /** 取 task 包名：taskPkg → affinity → baseIntent.component → baseIntent.getPackage */
        @JvmStatic
        fun pkgOf(p7: Any?): String? {
            var v0_0: Any? = null
            if (p7 != null) {
                val v0_1 = Win.taskPkg(p7)
                if (v0_1 == null) {
                    val v0_2 = Rt.get(p7, "affinity") as? String
                    if (v0_2 !is String) {
                        v0_0 = null
                        val v1_1 = Rt.callNoArg(p7, "getBaseIntent")
                        if (v1_1 != null) {
                            val v2_1 = Rt.callNoArg(v1_1, "getComponent")
                            if (v2_1 != null) {
                                Rt.callNoArg(v2_1, "getPackageName")
                                v0_0 = "getPackageName"
                                if ("getPackageName" !is String) {
                                    lg("MiniUI: pkgOf cmp.pkg 非字符串")
                                    v0_0 = null
                                }
                            } else {
                                lg("MiniUI: pkgOf cmp=null")
                            }
                            if (v0_0 == null) {
                                lg("MiniUI: pkgOf 用 baseIntent.getPackage")
                                val v1_2 = Rt.callNoArg(v1_1, "getPackage")
                                if (v1_2 is String) v0_0 = v1_2
                            }
                        } else {
                            lg("MiniUI: pkgOf bi=null")
                        }
                    } else {
                        lg("MiniUI: pkgOf by affinity")
                        return v0_2
                    }
                } else {
                    lg("MiniUI: pkgOf by taskPkg")
                    return v0_1
                }
            }
            return v0_0 as String?
        }

        /** 3171：竖屏双击小白条 → 把当前小窗吸附到最近的左/右边缘。 */
        @JvmStatic
        fun dockNow(): Boolean = dockTask(task, cap, 0)

        /** 3175：dir>0 贴右、dir<0 贴左、0 = 按离哪边近自动选 */
        @JvmStatic
        fun dockTask(t: Any?, c: Any?, dir: Int): Boolean {
            try {
                if (t == null) return false
                FlyH.dims()
                var sw = FlyH.sw
                val r = Rect()
                if (!rectOf(t, r)) return false
                if (sw <= 0) sw = r.right
                val toRight = if (dir > 0) 1 else if (dir < 0) 0 else if (r.centerX() > sw / 2) 1 else 0
                var sc2 = Hooks.scaleOf(t)
                if (sc2 <= 0f || sc2 > 1f) sc2 = 1f
                val bw = Math.round(r.width() / sc2)
                val bh = Math.round(r.height() / sc2)
                val cx = if (toRight != 0) sw - r.width() / 2 else r.width() / 2
                val left = cx - bw / 2
                val top = r.centerY() - bh / 2
                val nr = Rect(left, top, left + bw, top + bh)
                var ctrl: Any? = null
                if (c != null) ctrl = Rt.get(c, "mFlexibleTaskController")
                Hooks.applyMiniRect(nr, t, ctrl, sc2)
                lg("MiniUI: dock vis=" + r + " bounds=" + nr + " sw=" + sw + " sc=" + sc2)
                return true
            } catch (__e: Throwable) {
                ex(__e)
            }
            return false
        }

        /**
         * 取 task 的可见矩形写进 p7。
         * 缩放比在 (0,1) 之间时用 Hooks.shrinkTo 换算成「视觉矩形」，否则直接用 getBounds。
         * @return 是否成功取到
         */
        @JvmStatic
        fun rectOf(p6: Any?, p7: Rect?): Boolean {
            var v3 = 0
            try {
                if (p6 != null && p7 != null) {
                    val v0_4 = Rt.callNoArg(p6, "getBounds")
                    if (v0_4 is Rect) {
                        val v0_5 = v0_4
                        val v1_0 = Hooks.scaleOf(p6)
                        if (v1_0 > 0 && v1_0 < 1.0f) {
                            val v0_0 = Hooks.shrinkTo(v0_5, v1_0)
                            if (v0_0 != null) {
                                p7.set(v0_0)
                                v3 = 1
                            }
                        } else {
                            p7.set(v0_5)
                            v3 = 1
                        }
                    }
                }
            } catch (__e_v0_1: Throwable) {
                ex(__e_v0_1)
                return false
            }
            return v3 != 0
        }

        /**
         * 4467：底部上滑手势一开始，ROM 就会把迷你窗"收拢"回默认迷你尺寸（随后轮询再放大，
         * 就是用户看到的"缩一下再放大"）。在系统手势事件里把窗口同步钉回放大尺寸，
         * 绕过 restore 的 1500ms 冷却，25ms 节流。
         */
        @JvmStatic
        /** `oupao_mini_big` 的 1 秒缓存：pin() 在**每一个触摸事件**上都会被调用
         *  （CornerInput.observe），原来每次都现读配置（prefs + 文件 stat）。 */
        @Volatile
        private var bigOnAt = 0L
        @Volatile
        private var bigOnVal = false

        private fun miniBigOn(): Boolean {
            val now = SystemClock.uptimeMillis()
            if ((now - bigOnAt) < 1000L) {
                return bigOnVal
            }
            val v = try {
                Cfg.miniBig()
            } catch (t: Throwable) {
                false
            }
            bigOnVal = v
            bigOnAt = now
            return v
        }

        fun pin() {
            try {
                // 先看有没有迷你窗会话（纯字段判断）；没有就立刻返回，不读配置。
                val t = memTask ?: return
                val w = memW
                val tid = memTid
                if (w == 0 || tid == 0) return
                if (!miniBigOn()) return
                if (Win.taskId(t) != tid) return
                if (!isMini(t)) return
                val now = SystemClock.uptimeMillis()
                if (now - pinAt < 25L) return
                val cur = Rect()
                if (!rectOf(t, cur)) return
                if (cur.width() >= w - 16) return
                val c = capKeep ?: CapR.byTid(tid) ?: Tap.cap() ?: return
                val ctrl = Rt.get(c, "mFlexibleTaskController") ?: return
                val bw = (Rt.callNoArg(t, "getBounds") as? Rect)?.width() ?: return
                if (bw <= 0) return
                val mr = Hooks.miniRect(cur) ?: return
                val big = anchor(Hooks.clampRect(mr), cur) ?: return
                pinAt = now
                Hooks.applyMiniRect(big, t, ctrl, big.width().toFloat() / bw.toFloat())
                lg("MiniUI: pin " + big)
            } catch (e: Throwable) {
                ex(e)
            }
        }

        /** 4467：记住每个窗口的迷你窗位置（tid → 可见矩形），窗口关闭时清除 */
        @JvmField
        val miniPos = java.util.HashMap<Int, Rect>()

        /** 4671：位置记录绑定的 Task 实例。系统会复用 taskId，只按 id 取会把上一扇窗的
         *  位置套到新开的窗口上（表现为"重新打开小窗后偏移到别处"）。 */
        private val miniPosTask = java.util.HashMap<Int, Any>()

        /** 4531：这扇小窗是从哪个角区菜单开的（tid → 1=左 2=右）；横屏转迷你落同侧 */
        @JvmField
        val openSides = java.util.HashMap<Int, Int>()

        @JvmStatic
        fun setOpenSide(tid: Int, side: Int) {
            if (tid <= 0 || (side != 1 && side != 2)) return
            if (openSides.size > 32) openSides.clear()
            openSides[tid] = side
        }

        /** 0 = 不是从角区菜单打开（或已忘记） */
        @JvmStatic
        fun openSideOf(t: Any?): Int {
            if (t == null) return 0
            val tid = runCatching { Win.taskId(t) }.getOrDefault(0)
            if (tid <= 0) return 0
            return openSides[tid] ?: 0
        }

        /** 记录一次迷你窗位置（仅"迷你尺寸"的矩形，拖动的最后一帧会成为最终值） */
        @JvmStatic
        fun rememberPos(t: Any?, r: Rect?) {
            try {
                if (!Cfg.miniKeepPos()) return
                if (t == null || r == null) return
                if (r.width() <= 0 || r.height() <= 0) return
                // 4526：用**该窗口布局宽的比例**判断迷你（横屏屏宽 2640，按屏宽 35% 会把正常小窗
                //   也当成迷你收进来，之后拿去当动画目标就是"跳顶部"）。迷你≈0.25~0.32，正常小窗≈0.8+
                val bw = (com.oupao.wiz.Rt.callNoArg(t, "getBounds") as? Rect)?.width() ?: 0
                if (bw <= 0) return
                if (r.width() > bw * 0.45f) return
                // 4523：只收**迷你态**（2=迷你 / 5=超小 / 8=ready）。
                val zs = Win.zoomState(t)
                if (zs != 2 && zs != 5 && zs != 8) return
                // 4526：屏外/越界矩形一律不收。横竖屏切换时 displayMetrics 可能还是旧方向，
                //   所以用长短边里的**较长边**做上界，避免把横屏合法矩形误判成越界。
                val c = Cfg.sysContext() ?: return
                val dm = c.resources.displayMetrics
                val maxDim = maxOf(dm.widthPixels, dm.heightPixels)
                if (maxDim <= 0) return
                if (r.left < 0 || r.top < 0 || r.right > maxDim || r.bottom > maxDim) return
                val tid = Win.taskId(t)
                if (tid <= 0) return
                if (miniPos.size > 32) {
                    miniPos.clear()
                    miniPosTask.clear()
                }
                miniPos[tid] = Rect(r)
                miniPosTask[tid] = t
            } catch (_: Throwable) {
            }
        }

        /** 取该窗口记住的迷你位置（越界/尺寸不对的记录直接丢弃，避免拿去当动画目标） */
        @JvmStatic
        fun posOf(t: Any?): Rect? {
            if (!Cfg.miniKeepPos() || t == null) return null
            val tid = Win.taskId(t)
            // 4671：只认**同一扇窗**（Task 实例）的记录，taskId 被系统复用时不串窗
            val owner = runCatching { miniPosTask[tid] }.getOrNull()
            if (owner == null || owner !== t) {
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                }
                return null
            }
            val r = runCatching { miniPos[tid] }.getOrNull() ?: return null
            // 4526：记录时按布局宽比例过滤；读取时再按当前窗口校验一次（旋转后布局宽会变）
            val bw = (com.oupao.wiz.Rt.callNoArg(t, "getBounds") as? Rect)?.width() ?: 0
            if (bw > 0 && r.width() > bw * 0.45f) {
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                }
                return null
            }
            val c = Cfg.sysContext() ?: return Rect(r)
            val dm = c.resources.displayMetrics
            val maxDim = maxOf(dm.widthPixels, dm.heightPixels)
            if (maxDim <= 0) return Rect(r)
            if (r.left < 0 || r.top < 0 || r.right > maxDim || r.bottom > maxDim) {
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                }
                return null
            }
            return Rect(r)
        }

        /** 窗口关闭：忘记它的迷你位置和来源侧别（下次重开必须回默认） */
        @JvmStatic
        fun clearPos(t: Any?) {
            if (t == null) return
            runCatching {
                val tid = Win.taskId(t)
                if (tid > 0) {
                    miniPos.remove(tid)
                    miniPosTask.remove(tid)
                    openSides.remove(tid)
                }
            }
        }

        /** 从「大号记忆」恢复窗口尺寸。
         *
         * 只在以下条件全满足时才动手：迷你态、包名与记忆一致、距上次动作 ≥1500ms（冷却）、
         * 当前可见宽明显小于记忆宽（`memW - 16`，容忍 16px 误差）。
         * 恢复时把记忆矩形重新按当前锚点/边界夹一次，缩放比按记忆宽与布局宽现算。
         */
        @JvmStatic
        fun restore(p14: Any?, p15: Any?) {
            try {
                if (p14 != null) {
                    if (p15 != null) {
                        if (Win.zoomState(p15) == 0) {
                            val v0_7 = memTid
                            if (v0_7 != 0 && Win.taskId(p15) == v0_7) clearMem()
                        }
                        if (memTask === p15) {
                            val v12_9 = memAff
                            if (v12_9 != null) {
                                val v13_0 = pkgOf(p15)
                                if (v13_0 != null) {
                                    if (v12_9 != v13_0) {
                                        lg("rst: 包名不匹配")
                                        return
                                    }
                                    if (SystemClock.uptimeMillis().toInt() - lastAct.toInt() >= 1500) {
                                        if (isMini(p15)) {
                                            val v4_1 = Rect()
                                            if (rectOf(p15, v4_1)) {
                                                if (v4_1.width() < memW - 16) {
                                                    val v5_0 = Rt.callNoArg(p15, "getBounds")
                                                    if (v5_0 is Rect) {
                                                        val v3 = v5_0.width()
                                                        if (v3 > 0) {
                                                            val v6 = Rt.get(p14, "mFlexibleTaskController")
                                                            if (v6 != null) {
                                                                val v5_2 = Hooks.miniRect(v4_1)
                                                                if (v5_2 != null) {
                                                                    val v5_4 = anchor(Hooks.clampRect(v5_2), v4_1) ?: return
                                                                    Hooks.applyMiniRect(
                                                                        v5_4, p15, v6,
                                                                        v5_4.width().toFloat() / v3.toFloat()
                                                                    )
                                                                    lastAct = SystemClock.uptimeMillis()
                                                                    val v12_13 = StringBuilder()
                                                                    v12_13.append("MiniUI: rst big ✔ ")
                                                                    v12_13.append(v5_4)
                                                                    lg(v12_13.toString())
                                                                    return
                                                                } else {
                                                                    lg("rst: 目标矩形为空")
                                                                    return
                                                                }
                                                            } else {
                                                                lg("rst: 无 ctrl")
                                                                return
                                                            }
                                                        } else {
                                                            lg("rst: 布局宽为0")
                                                            return
                                                        }
                                                    } else {
                                                        lg("rst: 布局矩形异常")
                                                        return
                                                    }
                                                } else {
                                                    lg("rst: 已是大号")
                                                    return
                                                }
                                            } else {
                                                lg("rst: 取不到可见矩形")
                                                return
                                            }
                                        } else {
                                            lg("rst: 非迷你态")
                                            return
                                        }
                                    } else {
                                        lg("rst: 冷却中")
                                        return
                                    }
                                }
                            }
                            val v0_1 = memTid
                            if (v0_1 == 0) {
                                lg("rst: 无记忆")
                                return
                            } else if (Win.taskId(p15) == v0_1) {
                                lg("rst: tid 不匹配")
                                return
                            }
                        }
                    } else {
                        lg("rst: task=null")
                        return
                    }
                } else {
                    lg("rst: cap=null")
                    return
                }
            } catch (__e_v0_0: Throwable) {
                ex(__e_v0_0)
                return
            }
        }

        @JvmStatic
        fun rm() {
            var v0_0: MiniView? = null
            try {
                v0_0 = v
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
            if (v0_0 != null && !on) {
                val v1_1 = wm
                if (v1_1 != null) {
                    v1_1.removeView(v0_0)
                    lg("MiniUI: rm")
                }
            }
        }

        /** 每 150ms 轮询一次：系统把窗口缩回迷你态是异步的，等它真的变小了再 [restore] */
        @JvmStatic
        fun rstPoll() {
            try {
                if (poll && memAff != null) {
                    val v0_2 = memTid
                    if (v0_2 != 0) {
                        var v1 = CapR.byTid(v0_2)
                        if (v1 == null) {
                            v1 = Tap.cap()
                            if (v1 == null) v1 = capKeep
                        }
                        if (v1 != null) {
                            var v2 = CapR.task(v1)
                            if (v2 == null) v2 = Hooks.task()
                            if (v2 != null && isMini(v2)) {
                                val v3_1 = tmp
                                if (v3_1 != null && rectOf(v2, v3_1) && v3_1.width() < memW - 16) {
                                    lg("MiniUI: poll rst")
                                    restore(v1, v2)
                                }
                            }
                        }
                        val v3_4 = Hooks.main()
                        if (v3_4 != null) {
                            var v4_3 = pollR
                            if (v4_3 == null) {
                                v4_3 = MiniR(6)
                                pollR = v4_3
                            }
                            v3_4.postDelayed(v4_3, 150)
                        }
                    }
                }
            } catch (__e_v0_4: Throwable) {
                ex(__e_v0_4)
                return
            }
        }

        /**
         * 显示叠层：取窗口当前可见矩形 → 建 View → 加窗 → 先缩小+透明再淡入。
         * 同时挂两条定时器：32ms 的跟随（tick）与 5000ms 的自动隐藏（hideR）。
         * 800ms 后仍未稳定则强制露面（若位置不成立则放弃本次露面，避免停在错位的矩形上）。
         */
        @JvmStatic
        fun show() {
            try {
                if (cap != null) {
                    val v0_3 = task
                    if (v0_3 != null && isMini(v0_3)) {
                        lg("show: 3mini ok")
                        build()
                        val v0_1 = v
                        if (v0_1 != null) {
                            lg("show: 4build ok")
                            val v1_2 = tmp
                            if (v1_2 != null) {
                                lg("show: 5tmp ok")
                                if (rectBest(task, v1_2)) {
                                    lg("show: 6rect ok")
                                    val v3_1 = isBig()
                                    bigger = v3_1
                                    v0_1.setState(muted, v3_1)
                                    v0_1.setMini(v1_2)
                                    if (on) {
                                        v0_1.alpha = 1.0f
                                        v0_1.scaleX = 1.0f
                                        v0_1.scaleY = 1.0f
                                        lg("MiniUI: show keep")
                                    } else {
                                        lg("show: 7isBig ok")
                                        val v3_5 = wm
                                        if (v3_5 == null) {
                                        } else {
                                            lg("show: 8wm ok")
                                            val v4_1 = mkLp()
                                            if (v4_1 == null) {
                                            } else {
                                                lg("show: 9lp ok")
                                                v3_5.addView(v0_1, v4_1)
                                                on = true
                                                buzz()
                                                v0_1.alpha = 0f
                                                v0_1.scaleX = 0.86f
                                                v0_1.scaleY = 0.86f
                                                v0_1.pivotX = v1_2.centerX().toFloat()
                                                v0_1.pivotY = v1_2.centerY().toFloat()
                                                revealed = false
                                                stableCnt = 0
                                                lastSig = 0L
                                                showAt = SystemClock.uptimeMillis()
                                                revealMinMs = 100L
                                                lastShownRect = Rect(v1_2)
                                                lg("MiniUI: revealMin=" + revealMinMs + " rect=" + v1_2)
                                                lg("MiniUI: show add")
                                                prev = null
                                                idle = 0
                                                for (d in longArrayOf(0, 50, 100, 160, 240, 340, 460, 600, 780, 1000, 1100)) {
                                                    resync(d)
                                                }
                                                v0_1.postDelayed({
                                                    if (!revealed) {
                                                        val rr = tmp
                                                        if (!hitOK(rr)) {
                                                            lg("MiniUI: 兜底位置不成立 → 放弃本次露面")
                                                            hide()
                                                            return@postDelayed
                                                        }
                                                        revealed = true
                                                        try {
                                                            if (rr != null) {
                                                                v0_1.pivotX = rr.centerX().toFloat()
                                                                v0_1.pivotY = rr.centerY().toFloat()
                                                            }
                                                        } catch (ignore: Throwable) {
                                                        }
                                                        v0_1.scaleX = 1.0f
                                                        v0_1.scaleY = 1.0f
                                                        v0_1.animate().alpha(1.0f).setDuration(120).start()
                                                        lg("MiniUI: 超时强制露面")
                                                    }
                                                }, 800)
                                            }
                                        }
                                    }
                                    v0_1.invalidate()
                                    val v0_4 = Hooks.main()
                                    if (v0_4 != null) {
                                        var v1_4 = tick
                                        if (v1_4 == null) {
                                            v1_4 = MiniR(2)
                                            tick = v1_4
                                        }
                                        v0_4.removeCallbacks(v1_4)
                                        v0_4.postDelayed(v1_4, 32)
                                        var v1_1 = hideR
                                        if (v1_1 == null) {
                                            v1_1 = MiniR(3)
                                            hideR = v1_1
                                        }
                                        v0_4.removeCallbacks(v1_1)
                                        v0_4.postDelayed(v1_1, 5000)
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (__e_v0_2: Throwable) {
                ex(__e_v0_2)
                return
            }
        }

        /**
         * 点「大小」按钮：把当前迷你几何记为基线（memOrg / memW / memScale / memTid / memOrient），
         * 然后把窗口弹回「大号」矩形（走系统自带的弹簧动画，450ms 后由 [commit] 落位）。
         * 已经是大号时则改用记忆矩形，并清掉记忆。
         * 放大态用缩放比判断；记忆只认同一扇小窗，旋转后不再直接复用旧坐标。
         */
        @JvmStatic
        fun size() {
            var v0_0: Any? = null
            try {
                v0_0 = task
            } catch (__e_v0_1: Throwable) {
                ex(__e_v0_1)
                return
            }
            if (v0_0 != null) {
                val v1_0 = cap
                if (v1_0 != null) {
                    val v1_1 = Rt.get(v1_0, "mFlexibleTaskController")
                    if (v1_1 != null) {
                        val v2_0 = Rt.callNoArg(v0_0, "getBounds")
                        if (v2_0 is Rect) {
                            val v3_1 = v2_0.width()
                            if (v3_1 > 0) {
                                val v4_1 = Rect()
                                if (rectOf(v0_0, v4_1)) {
                                    var v5_4 = 0f
                                    var v6_1: Rect? = null
                                    val curTid = Win.taskId(v0_0)
                                    // 记忆只对同一扇小窗有效：换了窗口就当没有记忆，按当前窗口重记基线
                                    if (memOrg != null && memTid != 0 && curTid != memTid) clearMem()
                                    val curScale = Hooks.scaleOf(v0_0)
                                    val mem0 = memOrg
                                    // 放大态用比例判定：旋转后布局宽会变，绝对宽度 memW 不再可靠
                                    val bigNow = mem0 != null && memTid != 0 && curTid == memTid &&
                                        (if (bScale > 0f && curScale > 0f) curScale > bScale * 1.05f
                                         else v4_1.width() >= memW - 16)
                                    if (!bigNow) {
                                        miniOrg = Rect(v4_1)
                                        memOrg = Rect(v4_1)
                                        bScale = curScale
                                        val v6_2 = Hooks.miniRect(v4_1)
                                        if (v6_2 == null) {
                                            return
                                        } else {
                                            v6_1 = anchor(Hooks.clampRect(v6_2), v4_1) ?: return
                                            v5_4 = v6_1.width().toFloat() / v3_1.toFloat()
                                            memTid = curTid
                                            memTask = v0_0
                                            memAff = pkgOf(v0_0)
                                            memScale = v5_4
                                            memW = v6_1.width()
                                            memOrient = orientNow()
                                            lastAct = SystemClock.uptimeMillis()
                                            poll = true
                                            lg("MiniUI: poll on")
                                            val v7_26 = Hooks.main()
                                            if (v7_26 != null) {
                                                var v8_9 = pollR
                                                if (v8_9 == null) {
                                                    v8_9 = MiniR(6)
                                                    pollR = v8_9
                                                }
                                                v7_26.postDelayed(v8_9, 150)
                                            }
                                        }
                                    } else {
                                        // 收回迷你：方向没变用记住的位置；方向变了按当前大窗中心反推
                                        val memR = mem0 ?: return
                                        val kNow = Cfg.miniScale() / 100f
                                        val mr = if (memOrient == orientNow() || kNow <= 1.001f) {
                                            Rect(memR)
                                        } else {
                                            val mw = Math.round(v4_1.width() / kNow)
                                            val mh = Math.round(v4_1.height() / kNow)
                                            val cx0 = v4_1.centerX()
                                            val cy0 = v4_1.centerY()
                                            Rect(cx0 - mw / 2, cy0 - mh / 2, cx0 + mw / 2, cy0 + mh / 2)
                                        }
                                        v6_1 = Hooks.clampRect(mr)
                                        v5_4 = v6_1.width().toFloat() / v3_1.toFloat()
                                        clearMem()
                                        lastAct = SystemClock.uptimeMillis()
                                    }
                                    if (v6_1 != null) {
                                        val v7_1 = StringBuilder()
                                        v7_1.append("MiniUI: size cur=")
                                        v7_1.append(v4_1)
                                        v7_1.append(" tgt=")
                                        v7_1.append(v6_1)
                                        v7_1.append(" sc=")
                                        v7_1.append(v5_4)
                                        lg(v7_1.toString())
                                        val v7_4 = Rt.callNoArg(v1_1, "getAnimator")
                                        if (v7_4 != null) {
                                            val v8_4 = arrayOf<Any?>(
                                                v4_1, v6_1, v0_0, v5_4, 0, 0
                                            )
                                            Rt.callLoose(v7_4, "startBottomHandleReboundTaskSpringAnim", v8_4)
                                        }
                                        pendR = v6_1
                                        pendS = v5_4
                                        pendTask = v0_0
                                        pendCtrl = v1_1
                                        val v7_5 = Hooks.main()
                                        if (v7_5 != null) {
                                            var v8_5 = pnd
                                            if (v8_5 == null) {
                                                v8_5 = MiniR(4)
                                                pnd = v8_5
                                            }
                                            v7_5.removeCallbacks(v8_5)
                                            v7_5.postDelayed(v8_5, 450)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        /** 3145：叠层立刻按当前窗口矩形重新对齐一次。 */
        @JvmStatic
        fun resync(p5: Long) {
            try {
                val v0 = Hooks.main() ?: return
                v0.postDelayed(MiniR(7), p5)
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /** 按下 caption：记下按下点与当时的可见矩形，作为拖动预测的基点。 */
        @JvmStatic
        fun dragDown(x: Float, y: Float) {
            try {
                dnX = x
                dnY = y
                val t = task ?: return
                val obs = Rect()
                if (!rectOf(t, obs)) return
                val now = SystemClock.uptimeMillis()
                if (obsLast == null) {
                    obsLast = Rect(obs)
                    obsAt = 0L
                } else if (obsLast != obs) {
                    obsLast = Rect(obs)
                    obsAt = now
                }
                val tid2 = tid
                if (predRect != null && predTid == tid2 && predAt > obsAt && now - predAt < 3000L) {
                    predBase = Rect(predRect)
                    predAt = now
                    lg("MiniUI: 长按续用拖动预测 " + predBase)
                } else {
                    predBase = obs
                    predRect = null
                }
                predX = x
                predY = y
                predTid = tid2
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /** 拖动中：窗口跟手指 1:1 平移 → 按位移推当前可见矩形。 */
        @JvmStatic
        fun dragMove(x: Float, y: Float) {
            try {
                if (on) {
                    val hx = x - dnX
                    val hy = y - dnY
                    if (Math.abs(hx) > 6f || Math.abs(hy) > 6f) hideKeepTrack()
                }
                if (predBase == null || task == null) return
                if (tid != predTid) return
                val dx = x - predX
                val dy = y - predY
                if (Math.abs(dx) < 6f && Math.abs(dy) < 6f) return
                dnX = x
                dnY = y
                var r = Rect(predBase)
                r.offset(Math.round(dx), Math.round(dy))
                val clamped = Hooks.clampRect(r)
                if (clamped != null) r = clamped
                predRect = r
                predAt = SystemClock.uptimeMillis()
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /** 取"当前可见矩形"：系统上报比预测新就用系统的，否则用预测的。 */
        @JvmStatic
        fun rectBest(t: Any?, out: Rect?): Boolean {
            try {
                val actual = out ?: return false
                if (!rectOf(t, actual)) return false
                val now = SystemClock.uptimeMillis()
                val observed = obsLast
                if (observed == null) {
                    obsLast = Rect(actual)
                    obsAt = now
                } else if (observed.left != actual.left || observed.top != actual.top ||
                    observed.right != actual.right || observed.bottom != actual.bottom
                ) {
                    observed.set(actual)
                    obsAt = now
                }
                if (predRect != null && predTid == Win.taskId(t) && predAt > obsAt && now - predAt < 3000L) {
                    actual.set(predRect!!)
                    if (now - predLogAt >= 1000L) {
                        predLogAt = now
                        lg("MiniUI: rectBest 用预测 " + actual + " (系统值还停在拖动前)")
                    }
                }
                return true
            } catch (__e: Throwable) {
                ex(__e)
                return false
            }
        }

        /** 叠层矩形至少要把"按下点"包住。 */
        @JvmStatic
        fun hitOK(r: Rect?): Boolean {
            try {
                if (dnX < 0f || dnY < 0f || r == null) return true
                return Rect(r.left - 12, r.top - 12, r.right + 12, r.bottom + 12)
                    .contains(dnX.toInt(), dnY.toInt())
            } catch (__e: Throwable) {
                return true
            }
        }

        /**
         * 首次露面判定：叠层贴到窗口当前矩形后，要求位置至少稳定 1 帧且矩形包住按下点才淡入。
         * 「信任拖动预测」时只需等 48ms，否则等 revealMinMs（首次 100ms / 默认 200ms）。
         */
        private fun syncRect(vv: MiniView, r: Rect) {
            vv.setMini(r)
            if (prev == null) prev = Rect(r) else prev!!.set(r)
            idle = 0
            val sig = (r.left.toLong() shl 48) xor (r.top.toLong() shl 32) xor
                    (r.right.toLong() shl 16) xor r.bottom.toLong()
            if (sig == lastSig) {
                stableCnt++
            } else {
                stableCnt = 0
                lastSig = sig
            }
            val trusted = predRect != null && predTid == tid && predAt > obsAt
            val need = if (trusted) 48L else revealMinMs
            if (!revealed && stableCnt >= 1 && hitOK(r) &&
                SystemClock.uptimeMillis() - showAt >= need
            ) {
                revealed = true
                vv.scaleX = 1.0f
                vv.scaleY = 1.0f
                vv.pivotX = r.centerX().toFloat()
                vv.pivotY = r.centerY().toFloat()
                vv.animate().alpha(1.0f).setDuration(120).start()
                lg("MiniUI: 位置稳定 → 淡入 " + r)
            }
        }

        @JvmStatic
        fun syncNow() {
            try {
                if (!on) return
                val t = task
                val vv = v
                val r = tmp
                if (t == null || vv == null || r == null) return
                if (rectBest(t, r)) syncRect(vv, r)
            } catch (__e: Throwable) {
                ex(__e)
            }
        }

        /**
         * 32ms 跟随循环：叠层贴到窗口当前矩形；矩形变了 idle 递增、没变就归零
         * （外部据此判断窗口是否已静止）。每帧结束后重新 post 自己，直到 [hide] 移除回调。
         */
        @JvmStatic
        fun step() {
            try {
                if (on) {
                    val v0_1 = task
                    val v1_0 = v
                    val v2 = tmp
                    if (v0_1 != null && v1_0 != null && v2 != null && rectBest(v0_1, v2)) {
                        // 未露面时沿用 syncNow 的稳定判定，但复用本次已读取的矩形。
                        if (!revealed) syncRect(v1_0, v2) else v1_0.setMini(v2)
                        val v4_0 = prev
                        var v5_0 = 1
                        if (v4_0 != null) {
                            if (v2.left != v4_0.left) {
                                if (v2.top != v4_0.top) {
                                    if (v2.right != v4_0.right) {
                                        if (v2.bottom != v4_0.bottom) {
                                            v5_0 = 0
                                        }
                                    }
                                }
                            }
                        }
                        if (v4_0 == null) prev = Rect(v2) else v4_0.set(v2)
                        if (v5_0 == 0) idle = idle + 1 else idle = 0
                        val v6_4 = 32
                        val v0_2 = Hooks.main()
                        if (v0_2 != null) {
                            val v1_1 = tick
                            if (v1_1 != null) v0_2.postDelayed(v1_1, v6_4.toLong())
                        }
                    }
                }
            } catch (__e_v0_3: Throwable) {
                ex(__e_v0_3)
                return
            }
        }

        /** 包名查 uid：有 Context 走 PackageManager（含 instant app 兜底），没有就走进程表 / 包名列表 */
        @JvmStatic
        fun uidOf(p4: String?): Int {
            var v0_0 = 0
            try {
                if (p4 != null) {
                    var v1_2: Context? = FlyH.ctx
                    if (v1_2 == null) v1_2 = Cfg.sysContext()
                    if (v1_2 == null) {
                        v0_0 = UChk.procUid(p4)
                        if (v0_0 < 0) v0_0 = UChk.uidFromList(p4)
                    } else {
                        v0_0 = UChk.pmUid(v1_2, p4)
                        if (v0_0 < 0) {
                            v0_0 = UChk.aiUid(v1_2, p4)
                        }
                    }
                    val v1_1 = StringBuilder()
                    v1_1.append("MiniUI: uidOf ")
                    v1_1.append(p4)
                    v1_1.append(" -> ")
                    v1_1.append(v0_0)
                    lg(v1_1.toString())
                }
            } catch (__e_v1: Throwable) {
                lg("MiniUI: uidOf EX")
                return -1
            }
            return v0_0
        }
    }
}
