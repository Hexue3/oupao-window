package com.oupao.wiz

/**
 * 名称：角落热区（FlyZone）的创建与几何同步
 *
 * 进程/调用方：SystemUI / system_server（Hooks.main 所在主线程）
 * 关键点：只负责发布热区半径与开关位，**不再自建 SPY 窗口**——角区抢流由
 *   CornerPilfer（InputMonitor）负责，菜单由 WMS 侧旁听驱动；自建窗口会在 DOWN
 *   期间改窗口属性而打断触摸流。几何经 FlyState 写入系统属性跨进程共享。
 */
class FlyS {

    companion object {
        @JvmField
        var ctx: android.content.Context? = null


        @JvmField
        var wm: android.view.WindowManager? = null

        @JvmField
        var zs = 0

        /** 3261：上一次建热区用的形状（0=角形 1=边条） */
        @JvmField
        var zoneMode = -1

        /**
         * 3130：几何的本地副本（pubR = 热区半径 px，pubLr = 1 左下 / 2 右下 / 3 两侧）。
         */
        @JvmField
        @Volatile
        var pubR = 0

        @JvmField
        @Volatile
        var pubLr = 0

        /** 本地几何兜底：属性读不到时用 [pubR]/[pubLr] */
        @JvmStatic
        fun lrNow(): Int {
            try {
                val v = FlyState.lr()
                if (v != 0) return v
            } catch (ignore: Throwable) {
            }
            return pubLr
        }

        /** 本地几何兜底：属性读不到时用 [pubR] */
        @JvmStatic
        fun radiusNow(): Int {
            try {
                val v = FlyState.radius()
                if (v > 0) return v
            } catch (ignore: Throwable) {
            }
            return pubR
        }

        /** 取系统 Context 与 WindowManager；拿不到 wm 时退回 WMS 自己的 mContext */
        @JvmStatic
        fun boot() {
            var v0: android.content.Context? = null
            try {
                v0 = Cfg.sysContext()
                ctx = v0
                FlyH.ctx = v0
                wm = null
            } catch (e: Throwable) {
                return
            }
            if (v0 != null) wm = v0!!.getSystemService("window") as android.view.WindowManager?
            if (wm == null) {
                val v2_0 = FlyH.wms
                if (v2_0 != null) {
                    val v2_1 = Rt.get(v2_0, "mContext")
                    if (v2_1 != null) {
                        val v2_2 = v2_1 as android.content.Context
                        ctx = v2_2
                        FlyH.ctx = v2_2
                        wm = v2_2.getSystemService("window") as android.view.WindowManager?
                    }
                }
            }
            if (wm == null) {
                SLog.i("FlyS: \u62ff\u4e0d\u5230 WindowManager\uff08\u70ed\u533a\u65e0\u6cd5\u5efa\uff09")
            } else {
                val v1_4 = Hooks.main()
                if (v1_4 != null) {
                    v1_4.postDelayed(FlyZ(), 15000)
                    SLog.i("FlyS: \u70ed\u533a\u5df2\u5b89\u6392\uff0815 \u79d2\u540e\uff09")
                    return
                }
            }
        }

        @JvmStatic
        fun install(p0: ClassLoader?) {
            UiInit.install(p0)
        }

        @JvmStatic
        fun kill() {
            val v0_0: android.view.WindowManager? = try {
                wm
            } catch (e: Throwable) {
                return
            }
            if (v0_0 != null) {
                zs = 0
            }
        }

        @JvmStatic
        fun lg(p2: String) {
            try {
                SLog.i(p2)
            } catch (e: Throwable) {
            }
        }

        /** 3125：游戏模式屏蔽热区触摸 */
        @JvmStatic
        fun setGameBlocked(blocked: Boolean) {
            try {
                val h = Hooks.main()
                if (h != null && android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                    h.post { applyGameBlocked(blocked) }
                    return
                }
            } catch (ignore: Throwable) {
            }
            applyGameBlocked(blocked)
        }

        private fun applyGameBlocked(blocked: Boolean) {
            // 4182：角区 SPY 窗口已删除，这里只需要把菜单收掉。
            if (blocked) {
                try {
                    FlyFanH.hide()
                    FlyState.setOpen(false)
                } catch (ignore: Throwable) {
                }
            }
            SLog.r("r-fly-game", "FlyS: 游戏模式 blocked=$blocked", 2000L)
        }


        @JvmStatic
        fun pick(): android.content.Context? {
            var v0_0: android.content.Context? = null
            try {
                v0_0 = ctx
            } catch (e: Throwable) {
                return null
            }
            if (!tryCtx(v0_0)) {
                val v0_6 = Cfg.sysContext()
                if (!tryCtx(v0_6)) {
                    val v0_7 = Sug.ctx
                    if (!tryCtx(v0_7)) {
                        val v0_1 = FlyH.wms
                        if (v0_1 != null) {
                            val v0_3 = Rt.get(v0_1, "mContext") as android.content.Context?
                            if (tryCtx(v0_3)) return v0_3
                        }
                        return null
                    } else {
                        return v0_7
                    }
                } else {
                    return v0_6
                }
            } else {
                return v0_0
            }
        }


        /** SystemUI 就绪后调用：记下 ctx/wm，10 秒后再同步热区（等窗口与输入通道稳定） */
        @JvmStatic
        fun start(p5: android.content.Context) {
            var v0_0: android.os.Handler? = null
            try {
                ctx = p5
                FlyH.ctx = p5
                wm = p5.getSystemService("window") as android.view.WindowManager?
                SLog.i("FlyS: start() \u62ff\u5230 ctx")
                v0_0 = Hooks.main()
            } catch (e: Throwable) {
                return
            }
            if (v0_0 != null) {
                v0_0!!.postDelayed(FlyZ(), 10000)
                SLog.i("FlyS: SystemUI \u5c31\u7eea\uff0c10 \u79d2\u540e\u5efa\u89d2\u843d\u70ed\u533a")
            }
        }

        @JvmStatic
        fun sync() {
            try {
                if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                    val v0_2 = Hooks.main()
                    if (v0_2 != null) {
                        v0_2.post(FlyC())
                        SLog.i("FlyS: sync -> main")
                        return
                    }
                }
            } catch (e: Throwable) {
                return
            }
            syncMain()
        }

        /** 主线程的同步实现：总开关关闭时发布空几何（半径 0/开关 0）并清掉 zs */
        @JvmStatic
        fun syncMain() {
            try {
                if (Cfg.flyMaster()) {
                    SLog.r("r-fly-sync-in", "FlyS: sync 进入", 5000L)
                    var v1_0 = pick()
                    if (v1_0 == null) {
                        v1_0 = ctx
                        if (v1_0 == null) {
                            SLog.i("FlyS: sync no ctx")
                            return
                        }
                    }
                    ctx = v1_0
                    if (wm == null) wm = v1_0!!.getSystemService("window") as android.view.WindowManager?
                    val zrpx = (Cfg.flyRange().toFloat() * v1_0!!.resources.displayMetrics.density).toInt()
                    val v4_2 = Math.max(zrpx * 2, 160)
                    val v4mode = Cfg.flyZoneMode()
                    val modeChanged = zoneMode != v4mode
                    try {
                        publishGeometry(v1_0)
                        if (FlyH.win == null && FlyH.cat == null && FlyState.open()) FlyState.setOpen(false)
                    } catch (ignore: Throwable) {
                    }
                    SLog.r("r-fly-sync", "FlyS: sync zs=$zs new=$v4_2", 3000L)
                    // 4182：**不再创建角落 SPY 窗口**（与 Free 同结构）。
                    //   角区抢流由 SystemUI 进程的 CornerPilfer（InputMonitor）负责，
                    //   菜单由 WMS 旁听驱动；SPY 窗口既吃点击，又会在 DOWN 期间改窗口属性打断触摸流。
                    zs = v4_2
                    zoneMode = v4mode
                    try {
                        // 4270：FlyH.den 在 sync 阶段常常还是 0（它是 FlyH 捕获到 WMS 之后才填的），
                        //   这里算出来恒 0 → 日志误导（"r=0"）。改用真实 density。
                        val denNow = runCatching {
                            if (FlyH.den > 0f) FlyH.den else v1_0.resources.displayMetrics.density
                        }.getOrDefault(v1_0.resources.displayMetrics.density)
                        val r = (Cfg.flyRange().toFloat() * denNow).toInt()
                        Diag.put(
                            "FlyM",
                            (if (Cfg.flyMaster()) "1" else "0") + "/L" +
                                    (if (Cfg.flyLeft()) "1" else "0") + "R" +
                                    (if (Cfg.flyRight()) "1" else "0")
                        )
                        Diag.put("FlyR", java.lang.String.valueOf(r))
                        SLog.i(
                            "FlyS: 状态 fly=" + (if (Cfg.flyMaster()) 1 else 0) +
                                    " L" + (if (Cfg.flyLeft()) 1 else 0) +
                                    "R" + (if (Cfg.flyRight()) 1 else 0) +
                                    " r=$r zs=$zs"
                        )
                    } catch (ignore: Throwable) {
                    }
                    return
                } else {
                    publishGeometry(null)
                    kill()
                    return
                }
            } catch (e: Throwable) {
                SLog.i(java.lang.String.valueOf(e))
            }
        }

        /** 3792：热区几何的唯一发布入口 */
        @JvmStatic
        fun publishGeometry(c: android.content.Context?) {
            try {
                if (!Cfg.flyMaster()) {
                    FlyState.publish(0, 0)
                    pubR = 0
                    pubLr = 0
                    return
                }
                val den = if (c != null) {
                    c.resources.displayMetrics.density
                } else {
                    android.content.res.Resources.getSystem().displayMetrics.density
                }
                var rpx = (Cfg.flyRange().toFloat() * den).toInt()
                try {
                    val tr = FlyState.raw("sys.oupao_ocr.fly.test_r").trim().toInt()
                    if (tr > 0) rpx = tr
                } catch (ignore: Throwable) {
                }
                var lr = 0
                if (Cfg.flyLeft()) lr = lr or 1
                if (Cfg.flyRight()) lr = lr or 2
                FlyState.publish(rpx, lr)
                pubR = rpx
                pubLr = lr
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic
        fun syncWith(p3: android.content.Context?) {
            try {
                if (p3 != null) {
                    ctx = p3
                    FlyH.ctx = p3
                    val v0_2 = p3.getSystemService("window") as android.view.WindowManager?
                    wm = v0_2
                    if (v0_2 != null) {
                        SLog.r("r-fly-syncwith", "FlyS: syncWith 拿到 wm", 5000L)
                        sync()
                    }
                }
            } catch (e: Throwable) {
            }
        }

        /** 反射置受信任悬浮窗（setTrustedOverlay），并把 inputFeatures 的 bit 4 打开 */
        @JvmStatic
        fun trust(p5: android.view.WindowManager.LayoutParams) {
            try {
                p5.javaClass.getMethod("setTrustedOverlay").invoke(p5)
                try {
                    val v0_2 = p5.javaClass.getField("inputFeatures")
                    v0_2.isAccessible = true
                    v0_2.setInt(p5, v0_2.getInt(p5) or 4)
                } catch (e: Throwable) {
                }
            } catch (e: Throwable) {
            }
        }

        @JvmStatic
        fun trust2(p5: android.view.WindowManager.LayoutParams) {
            try {
                p5.javaClass.getMethod("setTrustedOverlay").invoke(p5)
                try {
                    val v0_2 = p5.javaClass.getField("inputFeatures")
                    v0_2.isAccessible = true
                    v0_2.setInt(p5, 0)
                } catch (e: Throwable) {
                }
            } catch (e: Throwable) {
            }
        }

        @JvmStatic
        fun tryCtx(p3: android.content.Context?): Boolean {
            try {
                if (p3 != null) {
                    val v0_4 = p3.getSystemService("window") as android.view.WindowManager?
                    if (v0_4 != null) {
                        ctx = p3
                        FlyH.ctx = p3
                        wm = v0_4
                        return true
                    }
                }
            } catch (e: Throwable) {
                return false
            }
            return false
        }
    }
}
