package com.oupao.wiz

/**
 * FlyH（扇形菜单 / 小窗启动总控）。
 *
 * 静态字段/方法全部放在 companion object 里，用 @JvmField / @JvmStatic 保持
 * 与调用方一致的签名。FlyH() 构造函数保留（原实现有 public 无参构造）。
 */
class FlyH {
    companion object {
        @JvmField
        var act: Boolean = false

        @JvmField
        var FAN: FloatArray? = null

        @JvmField
        var POS: FloatArray = FloatArray(2)

        @JvmField
        var arcH: Int = 0

        @JvmField
        var arcS: Int = 0

        @JvmField
        var bk: Any? = null

        @JvmField
        var cat: android.view.View? = null

        @JvmField
        var cloneAt: Long = 0L

        @JvmField
        var cnt: Int = 0

        @JvmField
        var comps: Array<String?>? = null

        @JvmField
        var ctx: android.content.Context? = null

        @JvmField
        var den: Float = 0f

        @JvmField
        var dthr: Float = 0f

        @JvmField
        var items: Array<android.view.View?>? = null

        @JvmField
        var pilOk: Boolean = false

        @JvmField
        var prs: android.view.View? = null

        @JvmField
        var rad: Float = 0f

        @JvmField
        var reg: Boolean = false

        @JvmField
        var rox: Int = 0

        @JvmField
        var roy: Int = 0

        @JvmField
        var sched: Boolean = false

        @JvmField
        var shownAt: Long = 0L

        @JvmField
        var sel: Int = 0

        @JvmField
        var sh: Int = 0

        @JvmField
        var side: Int = 0

        @JvmField
        var slop: Float = 0f

        @JvmField
        var st: Int = 0

        @JvmField
        var stick: Boolean = false

        @JvmField
        var sw: Int = 0

        @JvmField
        var win: android.view.View? = null

        @JvmField
        var wm: android.view.WindowManager? = null

        @JvmField
        var wms: Any? = null

        @JvmField
        var rv: Float = 1.0f

        @JvmField
        var dvx: FloatArray? = null

        @JvmField
        var dvy: FloatArray? = null

        @JvmStatic
        fun bindBack() {
            val v0 = try {
                cat
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                val v1 = v0.findOnBackInvokedDispatcher()
                if (v1 != null) {
                    val v2_1 = FlyBk()
                    v1.registerOnBackInvokedCallback(0, v2_1)
                    bk = v2_1
                }
            }
        }

        @JvmStatic
        fun buzz() {
            try {
                // buzz 是高频路径：字母索引每换一个字母、扇形菜单每次点开都会震一下。
                // 正常路径全部降到 verbose（开 oupao_dbg 才看），只保留「跳过的原因」为 info，
                // 否则滑动一次索引条就能刷出十几条日志。
                SLog.r("r-buzz", "Fly: buzz in", 1000L)
            } catch (__e_v0_7: Throwable) {
                val v1_4 = StringBuilder()
                v1_4.append("Fly: vib err ")
                v1_4.append(java.lang.String.valueOf(__e_v0_7))
                SLog.i(v1_4.toString())
                return
            }
            if (!Cfg.flyVib()) {
                SLog.i("Fly: vib skip off")
                return
            } else {
                var v0_1 = Cfg.sysContext()
                if (v0_1 == null) {
                    v0_1 = ctx
                    if (v0_1 == null) {
                        v0_1 = Sug.ctx
                        if (v0_1 == null) {
                            SLog.i("Fly: vib skip no ctx")
                            return
                        }
                    }
                }
                // 原移植逻辑是「先取 vibrator，再取 vibrator_manager，取不到 manager 就 return」——
                // 这会让没有 VibratorManager（API < 31）的设备直接震不了，且取到的 vibrator 被丢弃。
                // 正确做法：优先 manager（API 31+，defVib 的 getDefaultVibrator 只在它上面有），
                // 拿不到 manager 就退回 Vibrator（vibObj 反射的 vibrate(VibrationEffect) 在
                // API 26+ 的 Vibrator 上也有，所以这条路依然能震）。
                var v1_1: Any? = null
                if (android.os.Build.VERSION.SDK_INT >= 31) {
                    v1_1 = v0_1.getSystemService("vibrator_manager")
                }
                if (v1_1 == null) {
                    v1_1 = v0_1.getSystemService("vibrator")
                }
                if (v1_1 == null) {
                    SLog.i("Fly: vib skip no service")
                    return
                }
                var v2_0: Any = v1_1
                val v3_0 = defVib(v1_1)
                if (v3_0 != null) {
                    v2_0 = v3_0
                }
                val v3_1 = Cfg.flyVibLevel()
                if (v3_1 == 0) {
                    SLog.i("Fly: vib skip lv=0")
                    return
                } else {
                    var v3_3 = Sug.vibDurMs(v3_1) * 2
                    if (v3_3 < 30) {
                        v3_3 = 30
                    }
                    Sug.vibObj(v2_0)
                    val v4_2 = StringBuilder()
                    v4_2.append("Fly: vib ok ms=")
                    v4_2.append(v3_3)
                    v4_2.append(" ")
                    v4_2.append(v2_0.javaClass.name)
                    SLog.v(v4_2.toString())
                    return
                }
            }
        }

        @JvmStatic
        fun callReg(p3: java.lang.reflect.Method, p4: Any?, p5: Array<Any?>?): Boolean {
            try {
                p3.isAccessible = true
                p3.invoke(p4, *(p5 ?: emptyArray()))
                return true
            } catch (v0: Throwable) {
                SLog.e("Fly: 注册指针监听失败", v0)
                val v1 = v0.cause
                if (v1 != null) {
                    SLog.e("Fly: 注册失败原因", v1)
                }
                return false
            }
        }

        @JvmStatic
        fun cancel() {
            try {
                hide()
                st = 0
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun cloneLaunch(p11: String, p12: String, p13: Int, side: Int = 0) {
            var v0_3: android.content.ComponentName? = null
            var v1_1: android.content.Intent? = null
            try {
                val v0_1 = StringBuilder()
                v0_1.append("Fly: 分身启动 ")
                v0_1.append(p11)
                v0_1.append(" u=")
                v0_1.append(p13)
                SLog.i(v0_1.toString())
                v0_3 = android.content.ComponentName(p11, p12)
                v1_1 = android.content.Intent("android.intent.action.MAIN")
                v1_1!!.addCategory("android.intent.category.LAUNCHER")
                v1_1!!.setComponent(v0_3)
                v1_1!!.setPackage(p11)
                v1_1!!.addFlags(268435456)
            } catch (__e_v0_4: Throwable) {
                SLog.e("Fly: 分身启动失败", __e_v0_4)
                return
            }
            // 3246：分身应用正在前台全屏时，先走 ROM 的「全屏→小窗」过渡（和普通应用同一条路）。
            //   之前分身直接 `zoomOpen` → `startZoomWindow`，所以 QQ/微信分身"全屏转小窗"没有动效。
            // 3303：所有开窗请求统一交给 ZoomGate 串行调度（关旧窗 / 收敛 / 聚焦都在那里）。
            val fIntent = v1_1
            val fCn = v0_3
            val fPkg = p11
            val fUser = p13
            ZoomGate.request(fPkg, fUser, object : ZoomGate.Opener {
                override fun open() {
                    cloneLaunchNow(fIntent, fCn, fPkg, fUser)
                }
            }, side)
            return
        }

        /** 3258：分身启动的实际动作（完成分辨率/过渡后调 cloneOpen） */
        @JvmStatic
        fun cloneLaunchNow(
            fIntent: android.content.Intent?, fCn: android.content.ComponentName?,
            fPkg: String, fUser: Int
        ) {
            val fGen = ++zoomGen
            // ★ 3351：**分身**全屏停在二级页 → 走平行小窗（和主应用同一条路），
            //   布防时带上 userId，返回兜底才不会跳到主应用上。
            if (SplitGuard.isSecondaryFullscreen(fPkg, fUser)) {
                SplitGuard.armFromCurrent(fPkg, fUser)
                SLog.k("Fly: 二级页(分身) $fPkg u=$fUser -> 平行小窗(主页)")
                cloneOpen(fIntent!!, fCn!!, fUser)
                return
            }
            if (tryFullscreenToZoom(fPkg, fUser, null, null, null,
                    object : Runnable {
                        override fun run() {
                            cloneOpen(fIntent!!, fCn!!, fUser)
                        }
                    }, fGen)) {
                return
            }
            cloneOpen(fIntent!!, fCn!!, fUser)
        }

        /** 3246：分身开窗的实际动作（过渡不可用/没生效时的兜底，抽出来给 fallback 用） */
        @JvmStatic
        fun cloneOpen(intent: android.content.Intent, cn: android.content.ComponentName, userId: Int) {
            cloneOpen(intent, cn, userId, 1)
        }

        /** 3251：`zoomOpen` 返回非 0（ROM 拒绝，通常是上一个窗口还在退场）时补一次 */
        @JvmStatic
        fun cloneOpen(
            intent: android.content.Intent, cn: android.content.ComponentName,
            userId: Int, retry: Int
        ) {
            if (!zoomOpen(intent, userId)) {
                if (retry > 0) {
                    SLog.i("Fly: 分身开窗被拒 → 300ms 后重试 u=$userId 剩 $retry")
                    val h = Hooks.main()
                    if (h != null) {
                        h.postDelayed(object : Runnable {
                            override fun run() {
                                cloneOpen(intent, cn, userId, retry - 1)
                            }
                        }, 300L)
                        return
                    }
                }
                var v2_4 = ctx
                if (v2_4 == null) {
                    v2_4 = Cfg.sysContext()
                }
                if (v2_4 != null) {
                    val v3_1 = v2_4.getSystemService("launcherapps")
                    if (v3_1 != null) {
                        val v3_2 = v3_1 as android.content.pm.LauncherApps
                        val v4 = FrameworkExt.userHandleOf(userId)
                        val v5_0 = android.app.ActivityOptions.makeBasic()
                        v5_0.setLaunchDisplayId(0)
                        val v5_1 = v5_0.toBundle()
                        v5_1.putInt("extra_window_mode", 100)
                        v3_2.startMainActivity(cn, v4, null, v5_1)
                        SLog.i("Fly: 分身已启动(LauncherApps)")
                    }
                }
                return
            } else {
                SLog.i("Fly: 分身已开小窗")
                return
            }
        }

        @JvmStatic
        fun cloneScan() {
            val v0_0 = try {
                Cfg.sysContext()
            } catch (__e_v0_1: Throwable) {
                SLog.e("Fly: 分身扫描异常", __e_v0_1)
                return
            }
            if (v0_0 != null) {
                val v1_2 = v0_0.getSystemService("launcherapps")
                if (v1_2 != null) {
                    val v1_3 = v1_2 as android.content.pm.LauncherApps
                    val v2_0 = v0_0.getSystemService("user")
                    if (v2_0 != null) {
                        val v3 = FrameworkExt.usersOf(v2_0 as android.os.UserManager)
                        if (v3 != null) {
                            SLog.i("Fly: 分身扫描进入")
                            val v4_1 = StringBuilder()
                            val v5 = FrameworkExt.myUserId()
                            val v6 = v3.iterator()
                            while (v6.hasNext()) {
                                val v8 = FrameworkExt.userInfoId(v6.next())
                                if (v8 != v5) {
                                    val v9_2 = v1_3.getActivityList(null, FrameworkExt.userHandleOf(v8))
                                    var v13_2 = 0
                                    if (v9_2 != null) {
                                        v13_2 = v9_2.size
                                    }
                                    lg("Fly: 分身用户 u=", v8, v13_2, v13_2)
                                    if (v9_2 != null) {
                                        val v10_3 = v9_2.iterator()
                                        while (v10_3.hasNext()) {
                                            val v11_7 = v10_3.next() as android.content.pm.LauncherActivityInfo
                                            val v12_8 = v11_7.getComponentName()
                                            if (v12_8 != null) {
                                                // 4386：统一用 AppVis.avail（按用户判 hidden/禁用/未装）
                                                if (!com.oupao.wiz.AppVis.avail(v12_8.getPackageName(), v8)) {
                                                    continue
                                                }
                                                v4_1.append(v11_7.getLabel())
                                                v4_1.append("（分身）")
                                                v4_1.append("\u0001")
                                                v4_1.append(v12_8.getPackageName())
                                                v4_1.append("#")
                                                v4_1.append(v12_8.getClassName())
                                                v4_1.append("#")
                                                v4_1.append(v8)
                                                v4_1.append("\n")
                                            }
                                        }
                                    }
                                }
                            }
                            val v13_1 = v4_1.toString()
                            Cfg.saveStr("clones", v13_1)
                            try {
                                java.io.File("/data/system/oupao_cfg").mkdirs()
                                val v12_5 = java.io.File("/data/system/oupao_cfg/clones")
                                val v11_3 = java.io.FileOutputStream(v12_5)
                                v11_3.write(v13_1.toByteArray())
                                v11_3.close()
                                v12_5.setReadable(true, false)
                                Cfg.gset("clones", v13_1)
                                lg("Fly: 分身列表已写入 len=", v13_1.length, v13_1.length, v13_1.length)
                            } catch (__e_io: Throwable) {
                                // 写不进系统通道 → 「更多应用/引索条」会看不到分身（2639 同款坑），不能再静默
                                SLog.e("Fly: 分身列表写 /data/system/oupao_cfg/clones 失败", __e_io)
                            }
                        }
                    }
                }
            }
            return
        }

        @JvmStatic
        fun cloneTick() {
            var v0_0: Long = 0
            var v2: Long = 0
            try {
                v0_0 = android.os.SystemClock.elapsedRealtime()
                v2 = cloneAt
            } catch (__e_v0: Throwable) {
                return
            }
            if (v2 != 0L) {
                if (v0_0 - v2 >= 60000) {
                    SLog.i("Fly: 分身扫描启动线程")
                    cloneAt = v0_0
                    Thread(CloneR()).start()
                }
            } else {
                // 第一次（cloneAt 还是 0）也必须扫一次。
                // 原来这里是个空 else，而 cloneAt 只会在这个 if 分支里被赋值 ——
                // 于是 cloneAt 永远是 0，分身扫描**一次都不会启动**，
                // 表现就是「更多应用」里一个分身应用都没有。
                SLog.i("Fly: 分身扫描首次启动线程")
                cloneAt = if (v0_0 != 0L) v0_0 else 1
                Thread(CloneR()).start()
            }
            return
        }

        @JvmStatic
        fun close() {
            try {
                buzz()
                sel = -1
                hide()
                st = 0
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun commit() {
            var v0_1 = 0
            try {
                reveal(1.0f)
                hide()
                st = 0
                v0_1 = sel
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_1 >= 0) {
                val v1_1 = comps
                if (v1_1 != null && v0_1 < v1_1.size) {
                    val v0_2 = v1_1[v0_1] ?: return
                    lg("Fly: commit sel", sel, sel, sel)
                    launch(v0_2)
                }
            }
            return
        }

        @JvmStatic
        fun defVib(p4: Any?): Any? {
            try {
                if (p4 == null) {
                    return null
                }
                return p4.javaClass.getMethod("getDefaultVibrator").invoke(p4)
            } catch (__e_v0: Throwable) {
                return null
            }
        }

        @JvmStatic
        fun dims() {
            val v0_0 = try {
                Cfg.sysContext()
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_0 != null) {
                val v0_9 = v0_0.resources.displayMetrics
                val v1_3 = v0_9.widthPixels
                val v2 = v0_9.heightPixels
                val v3 = v0_9.density
                if (v1_3 >= 200 && v2 >= 200) {
                    if (sw != v1_3 || sh != v2) {
                        SLog.v(StringBuilder("Fly: dims ").append(v1_3).append("x").append(v2).toString())
                    }
                    sw = v1_3
                    sh = v2
                    den = v3
                    try {
                        // scaledTouchSlop 在公开 SDK 里不可见 → 反射取；取不到按 8dp 兜底
                        val vc = android.view.ViewConfiguration.get(v0_0)
                        val mSlop = android.view.ViewConfiguration::class.java.getMethod("getScaledTouchSlop")
                        slop = (mSlop.invoke(vc) as Number).toFloat()
                    } catch (ignore: Throwable) {
                        slop = v3 * 8.0f
                    }
                    return
                }
            }
            sw = 1216
            sh = 2640
            den = 3.5f
            SLog.v("Fly: dims 用兜底 1216x2640")
            return
        }

        @JvmStatic
        fun go(p10: android.content.Intent, p11: String, side: Int = 0) {
            // 3303：所有开窗请求统一走 ZoomGate：
            //   - 串行执行（上一扇窗真正出现后再开下一扇）；
            //   - 开窗前收敛 / 开窗后复查都在那里；
            //   - 同一应用已有可见小窗 → 只聚焦；
            //   - 忙时只保留最新的请求。
            // 4531：side = 这次从哪个角区菜单呼出的（横屏转迷你时落同侧）
            ZoomGate.request(p11, -1, object : ZoomGate.Opener {
                override fun open() {
                    goNow(p10, p11)
                }
            }, side)
        }

        @JvmStatic
        fun goNow(p10: android.content.Intent, p11: String) {
            var v0_0: android.content.Context? = try {
                ctx
            } catch (__e_v0_1: Throwable) {
                SLog.e("Fly: 小窗启动失败，退回普通启动", __e_v0_1)
                try {
                    val v1_3 = android.os.Bundle()
                    v1_3.putInt("android.activity.windowingMode", 100)
                    v1_3.putInt("android:activity.mZoomLaunchFlags", 5)
                    // 2851：ColorOS 的启动契约——LaunchScenario 缺了就退全屏
                    v1_3.putInt("androidx.activity.LaunchScenario", 1)
                    v1_3.putBoolean("androidx.activity.AdjustInputMethod", true)
                    Cfg.sysContext()?.startActivity(p10, v1_3)
                    return
                } catch (v0: Throwable) {
                    return
                }
            }
            if (v0_0 == null) {
                v0_0 = Cfg.sysContext()
            }
            try {
                v0_0!!.packageManager.getApplicationInfo(p11, 0)
                val v3_0 = android.app.ActivityOptions.makeBasic()
                v3_0.setLaunchDisplayId(0)
                val v3_1 = v3_0.toBundle()
                v3_1.putInt("extra_window_mode", 100)
                v3_1.putInt("android.activity.splashScreenStyle", 1)
                try {
                    val v4_4 = Class.forName("com.oplus.zoomwindow.OplusZoomWindowManager")
                    val v5_4 = Rt.invoke(Rt.methodByName(v4_4, "getInstance", 0), null, null)
                    val v6_3 = arrayOf<Any?>(p10, v3_1, java.lang.Integer.valueOf(0), "com.coloros.smartsidebar")
                    val v4_5 = Rt.methodByName(v4_4, "startZoomWindow", 4)
                    if (v4_5 != null) {
                        // 3189：见 startZoomWhenReady 的注释 —— ROM 在"桌面转场中"会把这次启动
                        // 推迟到转场结束（另有 2 秒兜底 timer），推迟执行时 topTask 已经变了。
                        // 连续呼出时只保留最后一次请求（后一次取代前一次），避免同时开出多扇窗。
                        val myGen = ++zoomGen
                        // ★ 3339：**全屏停在二级页**（微信朋友圈/聊天页、QQ 聊天页）时不走原地转换。
                        //   原地转会把"二级页本身"变成小窗；用户要的是「全屏二级页留着 + 小窗显示主页」
                        //   （老版本 v212 的 Split 机制）。这里先布防（记 splitTask/splitClass），
                        //   再新开一扇小窗 —— 之后在二级页按返回会被 SplitGuard 接住，回到主界面。
                        if (SplitGuard.isSecondaryFullscreen(p11, 0)) {
                            SplitGuard.armFromCurrent(p11)
                            SLog.k("Fly: 二级页 $p11 -> 平行小窗(主页)")
                            zoomWhenIdle(v5_4, v4_5, v6_3, myGen, p11, android.os.SystemClock.uptimeMillis())
                            return
                        }
                        // 3241：目标就是"当前全屏前台应用"时，优先走 ROM 自己的全屏→小窗过渡
                        //   （FlexibleWindowManagerService.switchFocusedTaskToZoom → fullscreenToZoom，
                        //    内部会建一个 Transition(1106) 并 setFullTaskChangingToZoom(true)，有动画）。
                        //   直接 startZoomWindow 的话 ROM 是把整屏任务瞬间缩成小窗，没有任何过渡。
                        if (tryFullscreenToZoom(p11, v5_4, v4_5, v6_3, myGen)) {
                            return
                        }
                        zoomWhenIdle(v5_4, v4_5, v6_3, myGen, p11, android.os.SystemClock.uptimeMillis())
                        return
                    } else {
                        SLog.i("Fly: zw no method startZoomWindow")
                        return
                    }
                } catch (tcls: Throwable) {
                    SLog.e("Fly: 小窗启动反射失败(OplusZoomWindowManager)", tcls)
                }
            } catch (tgo: Throwable) {
                SLog.e("Fly: 小窗启动失败(applicationInfo/opts) pkg=$p11", tgo)
            }
        }

        /**
         * 4111：开小窗前先等 ROM 的转场空闲。
         *
         * 实测（repro6，00:08:52）：用户在桌面上滑手势里打开扇形菜单选应用，我们立刻调用
         * `startFlexibleTask`，ROM 认为"桌面还在转场"→ 打出
         * `wait for HomeTransitionFinish startFlexibleTask`，把它挂到
         * `setOnHomeTransitionListener` + 2s 兜底 timer 上（还会 repost 一次），**返回 0**。
         * 4 秒后才真正执行，而那时 topTask 已经不是按下那一刻的任务 —— 表现就是
         * "选完应用卡半天、然后全屏被强制退掉、小窗才出来"。
         *
         * 所以下发前先看 `TransitionController` 有没有 collecting/playing/queued 的过渡；
         * 全部结束最多等 600ms，超时照样下发（宁可晚一点，也不要被 ROM 挂起 4 秒）。
         */
        @JvmStatic
        fun zoomWhenIdle(
            mgr: Any?, method: java.lang.reflect.Method?,
            args: Array<Any?>?, gen: Int, pkg: String?, start: Long
        ) {
            val waited = android.os.SystemClock.uptimeMillis() - start
            val busy = busyQuiet()
            if (!busy || waited >= 600L) {
                if (waited >= 40L) {
                    SLog.i("Fly: 下发前等转场空闲 ${waited}ms busy=$busy pkg=$pkg")
                }
                startZoomWhenReady(mgr, method, args, 38, gen, pkg)
                return
            }
            val h = Hooks.main()
            if (h == null) {
                startZoomWhenReady(mgr, method, args, 38, gen, pkg)
                return
            }
            h.postDelayed(object : Runnable {
                override fun run() {
                    zoomWhenIdle(mgr, method, args, gen, pkg, start)
                }
            }, 40L)
        }

        private fun busyQuiet(): Boolean {
            try {
                return ZoomGate.transitionBusy(null)
            } catch (t: Throwable) {
                return false
            }
        }

        /**
         * 3189：等"桌面转场"结束再启动小窗。
         *
         * 反编译 `OplusZoomWindowManagerService.startZoomWindow` 后确认：它在启动前会看
         * `getHomeActivity().isInTransition()`，在转场中就**不启动**，而是把这次请求挂到
         * `setOnHomeTransitionListener` 上（另有 2000ms 兜底 timer），**并且立刻返回 0**。
         * 日志实证：`OplusZoomWindowManagerService: wait for HomeTransitionFinish startZoomWindow`
         * → `startZoomWindow when HomeTransitionFinish`。表现就是"选了应用没反应，过一会才弹出来"。
         *
         * 更糟的是推迟执行时 topTask 已经不是按下那一刻的任务了，ROM 的 `updateTaskForZoom`
         * 会按"当时的 top 任务"做 setWindowingMode(0) / exitZoomWindow /
         * restartProcessIfVisibleIfNeeded —— 用户看到的就是"顺带把正在用的全屏应用关掉了"。
         *
         * 所以我们自己按 40ms 轮询等转场结束（最多 1.5s）再调；启动时刻的 top 任务就是桌面，
         * ROM 没有机会动错窗口。
         */
        @JvmStatic
        fun homeInTransition(): Boolean {
            try {
                val w = Hooks.wms()
                var atms = Rt.get(w, "mAtms")
                if (atms == null) {
                    atms = Rt.get(w, "mAtmService")
                }
                val sup = Rt.get(atms, "mTaskSupervisor")
                val root = Rt.get(sup, "mRootWindowContainer")
                val da = Rt.callNoArg(root, "getDefaultTaskDisplayArea")
                val home = Rt.callNoArg(da, "getHomeActivity")
                if (home == null) {
                    return false
                }
                return java.lang.Boolean.TRUE == Rt.callNoArg(home, "isInTransition")
            } catch (t: Throwable) {
                return false
            }
        }

        /** 3189：启动请求代号。连续呼出时只有最后一次有效（避免一次开出多扇小窗）。 */
        @JvmField
        @Volatile
        var zoomGen: Int = 0

        // 3254：上一次「全屏→小窗」过渡的 task 与时刻。
        //   实测（3253，快速来回）：同一个 task 在 2 秒内被连续发起两次过渡，
        //   ROM 把后一次合并/丢弃（`No transition roots … so abort`），
        //   结果窗口瞬间变成小窗 → 用户看到"没动效 + 闪一下"。
        @Volatile
        private var lastTransTid: Int = 0

        @Volatile
        private var lastTransAt: Long = 0L

        /** 同一个 task 的过渡还在播 → 返回还需要等的毫秒数（0 = 可以立刻发起） */
        @JvmStatic
        fun sameTaskTransitionBusy(tid: Int): Long {
            if (tid > 0 && tid == lastTransTid) {
                val d = 800L - (android.os.SystemClock.uptimeMillis() - lastTransAt)
                if (d > 0L) {
                    return d
                }
            }
            return 0L
        }

        /**
         * 3294：按 taskId 取 Task（用于从 RunningTaskInfo 反查真实 Task）。
         * `RootWindowContainer.anyTaskForId(int)` / `anyTaskForId(int,int)` 两个版本都试。
         */
        @JvmStatic
        fun taskById(id: Int): Any? {
            try {
                val w = Hooks.wms()
                var atms = Rt.get(w, "mAtms")
                if (atms == null) {
                    atms = Rt.get(w, "mAtmService")
                }
                val root = Rt.get(atms, "mRootWindowContainer")
                val t = Rt.callLoose(root, "anyTaskForId", arrayOf<Any?>(java.lang.Integer.valueOf(id)))
                if (t != null) {
                    return t
                }
                return Rt.callLoose(root, "anyTaskForId", arrayOf<Any?>(java.lang.Integer.valueOf(id), java.lang.Integer.valueOf(0)))
            } catch (ignore: Throwable) {
                return null
            }
        }

        /**
         * 3294：按包名/用户找**全屏（非缩放态）**的 task。
         *
         * 场景：全屏 A 后面有个普通小窗 B 在前台，选 A 时 `topTask()` 是 B、
         * `resumedTask()` 也可能还是 B；但 ROM 的 `switchFocusedTaskToZoom(A)` 只要求
         * 传进去的是 `getRunningTaskWithoutZoomAndPip()` 那个全屏 task。
         * 这里用 `ActivityTaskManager.getTasks()` 找到 A 的 taskId，再反查 Task。
         */
        @JvmStatic
        fun fullscreenTaskOf(pkg: String?, userId: Int): Any? {
            try {
                if (pkg == null) {
                    return null
                }
                val c = Class.forName("android.app.ActivityTaskManager")
                val svc = Rt.invoke(Rt.methodByName(c, "getService", 0), null, null)
                val list = Rt.callLoose(svc, "getTasks", arrayOf<Any?>(java.lang.Integer.valueOf(30)))
                if (list !is List<*>) {
                    return null
                }
                for (info in list) {
                    val vis = Rt.get(info, "isVisible")
                    if (vis is Boolean && !vis) {
                        continue
                    }
                    val top = Rt.get(info, "topActivity")
                    val pn = Rt.callNoArg(top, "getPackageName")
                    if (pn !is String || pkg != pn) {
                        continue
                    }
                    val id = Rt.get(info, "taskId")
                    if (id !is Number) {
                        continue
                    }
                    val t = taskById(id.toInt()) ?: continue
                    if (pkg != Win.taskPkg(t)) {
                        continue
                    }
                    if (userId >= 0 && Win.taskUid(t) / 100000 != userId) {
                        continue
                    }
                    if (Win.zoomState(t) != 0) {
                        continue                       // 只要全屏 task，小窗 task 不算
                    }
                    SLog.i("Fly: fullscreenTaskOf 命中 pkg=$pkg tid=${Win.taskId(t)}" +
                        (if (userId >= 0) " u=$userId" else ""))
                    return t
                }
            } catch (ignore: Throwable) {
            }
            return null
        }

        /** 3241：当前焦点的 root task（应用任务），拿不到返回 null */
        @JvmStatic
        fun topTask(): Any? {
            try {
                val w = Hooks.wms()
                var atms = Rt.get(w, "mAtms")
                if (atms == null) {
                    atms = Rt.get(w, "mAtmService")
                }
                val root = Rt.get(atms, "mRootWindowContainer")
                var t = Rt.callNoArgQ(root, "getTopDisplayFocusedRootTask")
                if (t != null) {
                    return t
                }
                val da = Rt.callNoArgQ(root, "getDefaultTaskDisplayArea")
                t = Rt.callNoArgQ(da, "getTopRootTask")
                if (t != null) {
                    return t
                }
                val act = Rt.get(atms, "mLastResumedActivity")
                t = Rt.callNoArgQ(act, "getTask")
                if (t != null) {
                    return t
                }
                SLog.i("Fly: topTask 取不到 w=${w != null} atms=${atms != null} root=${root != null} " +
                    "da=${da != null} act=${act != null}")
            } catch (ignore: Throwable) {
            }
            return null
        }

        /**
         * 3244：最近 resume 的 Activity 所在的 task。
         *
         * 有贴边小窗时 `getTopDisplayFocusedRootTask()` 可能返回那个浮条任务，
         * 用它兜一层来定位"真正的全屏前台应用"。
         */
        @JvmStatic
        fun resumedTask(): Any? {
            try {
                val w = Hooks.wms()
                var atms = Rt.get(w, "mAtms")
                if (atms == null) {
                    atms = Rt.get(w, "mAtmService")
                }
                val act = Rt.get(atms, "mLastResumedActivity")
                return Rt.callNoArgQ(act, "getTask")
            } catch (t: Throwable) {
                return null
            }
        }

        /**
         * 3241：**全屏 → 小窗的过渡动画**（用户反馈"直接被拉成小窗，没有任何过渡，很生硬"）。
         *
         * 反编译 `FlexibleWindowManagerService`：
         * ```
         * switchFocusedTaskToZoom(Task)        // 焦点任务在全屏时
         *   └─ fullscreenToZoom(Task)
         *        ├─ notifyFlexibleTaskEvent(2015)
         *        ├─ new Transition(1106, …) + startCollectOrQueue(…)
         *        └─ setFullTaskChangingToZoom(true) / collect / setReady
         * ```
         * 也就是说 ROM 自己有一条「整屏任务变成小窗」的过渡动画（快捷键/手势用的就是它），
         * 我们直接借用，比 `startZoomWindow` 把任务瞬间缩成小窗要自然得多。
         *
         * 只在**目标包 == 当前全屏前台应用、且当前没有小窗**时启用；其余情况原路返回 false。
         * 发起后 700ms 校验：没出现小窗就回退到 `startZoomWindow`（不会卡死）。
         */
        @JvmStatic
        fun tryFullscreenToZoom(
            pkg: String, mgr: Any?, method: java.lang.reflect.Method?,
            args: Array<Any?>?, gen: Int
        ): Boolean {
            // 3250：普通（非分身）启动也要校验用户 = 主用户 0。
            //   否则"分身微信全屏 + 从菜单选主微信"会把分身那个 task 转成小窗（和 3249 的坑对称）。
            return tryFullscreenToZoom(pkg, 0, mgr, method, args, null, gen, 8)
        }

        /**
         * 3246：分身（u=999）也要能走这条过渡。
         *
         * 分身走的是 `cloneLaunch` → `zoomOpen` → `startZoomWindow`，根本没进这里，
         * 所以 QQ/微信分身"全屏→小窗"一直没有动效（普通版有）。
         * 现在 `cloneLaunch` 先调本方法：`userId >= 0` 时同时校验**焦点窗口的用户**和
         * **目标 task 的用户**，避免把主应用的分身/主应用搞混。
         *
         * @param fallback 过渡没生效时的兜底（分身传 `zoomOpen(intent, userId)`；普通路径传 null，
         *                 用 `startZoomWhenReady` 兜底）
         */
        @JvmStatic
        fun tryFullscreenToZoom(
            pkg: String, userId: Int, mgr: Any?, method: java.lang.reflect.Method?,
            args: Array<Any?>?, fallback: Runnable?, gen: Int
        ): Boolean {
            return tryFullscreenToZoom(pkg, userId, mgr, method, args, fallback, gen, 8)
        }

        /**
         * 3245：`tries` = 目标 task 还在自己的过渡动画里时，还能重试几次（每次 60ms）。
         *
         * 实测：从迷你窗上滑放成全屏（`swipeDownToMaximized` → `resetFlexibleTaskToFullScreen`
         * → `fullscreenFlexibleTask sourceFrom:65536`）大约 0.6 秒内，用户再从扇形菜单选应用，
         * 这时 ROM 的 `fullscreenToZoom` 会被 `startCollectOrQueue` 排队/合并 → 合并掉就没有动画，
         * 极端情况窗口只画出一半。所以先等这个 task 的自定义过渡结束再发起。
         */
        @JvmStatic
        fun tryFullscreenToZoom(
            pkg: String?, userId: Int, mgr: Any?, method: java.lang.reflect.Method?,
            args: Array<Any?>?, fallback: Runnable?, gen: Int, tries: Int
        ): Boolean {
            try {
                if (pkg == null || (mgr == null && fallback == null)) {
                    return false
                }
                // 3244：**不再用"有没有小窗"挡过渡**。
                //   只要目标就是当前全屏前台应用（下面两条门），ROM 的 switchFocusedTaskToZoom
                //   就能用：它取 getRunningTaskWithoutZoomAndPip()（排除缩放态任务），
                //   fullscreenToZoom 本身也不检查已有浮窗 —— 贴边小窗、甚至普通小窗浮在前面时，
                //   后面的全屏应用仍然是那个 running task，过渡照样成立。
                //   3241~3243 在这里用 winOpen() 一刀切，导致"有贴边小窗时全屏转小窗没有动效"。
                // 3293：有浮窗时焦点窗口可能就是那个小窗（普通小窗可获焦，不只是贴边浮条），
                //   此时 `fgPkgWin()` 返回的是小窗应用而不是后面的全屏应用。
                //   下面两个“焦点必须是目标”的门不能一刀切，否则全屏 A + 浮窗 B 时选 A
                //   会被判成“前台不是目标”而跳过过渡 → 用户看到的就是“没动效”。
                //   有浮窗时放行，真正的目标校验交给后面的 topTask/resumedTask + zoomState + taskUid。
                val floatOpen = Hooks.winOpen()
                if (floatOpen) {
                    SLog.i("Fly: 全屏→小窗 已有小窗，仍尝试 ROM 过渡 pkg=$pkg")
                }
                // 3249：**同一个应用**已经有小窗了 → 不能再转一个小窗出来。
                //   否则 ROM 到上限会把原来那个关掉/贴边（实测 `NoDock: 已关掉本要贴边的窗口`），
                //   一开一关两套动画叠着演 = 连续呼出时明显卡顿。交给 startZoomWindow 聚焦已有窗口。
                if (Hooks.samePkgZoomOpen(pkg, userId)) {
                    SLog.i("Fly: 全屏→小窗 跳过(该应用已有小窗) pkg=$pkg" +
                        (if (userId >= 0) " u=$userId" else ""))
                    return false
                }
                var fg = Sug.fgPkgWin()
                if (fg == null) {
                    fg = Sug.fgPkg()
                }
                if (pkg != fg) {
                    // 3294：**不要再用焦点包名否决**。普通小窗可获焦，fg 会是小窗应用；
                    //   真伪交给下面的 topTask/resumedTask/fullscreenTaskOf + zoomState + taskUid。
                    SLog.i("Fly: 全屏→小窗 前台不是目标($fg) → 用目标全屏 task 继续尝试 pkg=$pkg")
                }
                if (userId >= 0) {
                    val fu = Sug.fgUserWin()
                    // 3247：`fgUserWin()` 取不到时返回 -1（扇形菜单刚收起、焦点窗口还没落定就会这样），
                    //   这种情况**不能当成"用户不符"**，否则分身永远进不来（日志 `跳过(前台用户不符) fg=-1`）。
                    //   真正的权威判据是下面"目标 task 自己的用户"。
                    if (fu >= 0 && fu != userId) {
                        // 3294：同理，焦点可能在别的小窗/别的用户上，后面用 task 的 uid 严格判定。
                        SLog.i("Fly: 全屏→小窗 焦点用户不是目标(u=$fu) → 用 task 用户判定 pkg=$pkg want=$userId")
                    }
                    if (fu < 0) {
                        SLog.i("Fly: 全屏→小窗 焦点用户未知(-1) → 用 task 用户判定 pkg=$pkg want=$userId")
                    }
                }
                // 3244：先取任务，再判"是不是全屏"。
                //   有贴边小窗时 `getTopDisplayFocusedRootTask()` 可能指向那个浮条任务，
                //   所以要再用"最近 resume 的 Activity 所在 task"兜一层。
                var task = topTask()
                if (task == null || pkg != Win.taskPkg(task)) {
                    val alt = resumedTask()
                    if (alt != null && pkg == Win.taskPkg(alt)) {
                        SLog.i("Fly: 全屏→小窗 用 resumedTask 定位 pkg=$pkg tid=${Win.taskId(alt)}")
                        task = alt
                    } else {
                        // 3294：top/resumed 都被小窗占了 → 直接按包名找全屏 task
                        val fs = fullscreenTaskOf(pkg, userId)
                        if (fs != null) {
                            task = fs
                        }
                    }
                } else if (Win.zoomState(task) != 0) {
                    // topTask 命中了同包的小窗 task；如果还有一个全屏 task，优先转全屏那个
                    val fs = fullscreenTaskOf(pkg, userId)
                    if (fs != null) {
                        task = fs
                    }
                }
                if (task == null) {
                    SLog.i("Fly: 全屏→小窗 跳过(取不到 topTask)")
                    return false
                }
                if (pkg != Win.taskPkg(task)) {
                    SLog.i("Fly: 全屏→小窗 跳过(task 包名不符) pkg=$pkg task=${Win.taskPkg(task)}")
                    return false
                }
                if (userId >= 0) {
                    val tu = Win.taskUid(task) / 100000
                    // 3250：**必须严格相等**。
                    //   3247 为了兼容"取不到用户"放过了 tu==0，结果主微信全屏时选分身 →
                    //   把主微信那个 task（user 0）转成了小窗（实测日志 want=998 / tid=33119）。
                    if (tu != userId) {
                        SLog.i("Fly: 全屏→小窗 跳过(task 用户不符) pkg=$pkg want=$userId task=$tu")
                        return false
                    }
                }
                // 3254：同一个 task 上一次过渡还在播（<800ms）→ 等它演完再发起。
                //   否则 ROM 会合并/丢弃（日志 `No transition roots … so abort`），
                //   窗口瞬间变小窗 = 用户说的"没动效 + 闪一下"。
                run {
                    val busy = sameTaskTransitionBusy(Win.taskId(task))
                    if (busy > 0L) {
                        if (gen == zoomGen && tries > 0) {
                            SLog.i("Fly: 全屏→小窗 同一窗口过渡还没完 → ${busy}ms 后再试 pkg=$pkg")
                            val bh = Hooks.main()
                            if (bh != null) {
                                val bdelay = busy
                                bh.postDelayed(object : Runnable {
                                    override fun run() {
                                        tryFullscreenToZoom(pkg, userId, mgr, method,
                                            args, fallback, gen, tries - 1)
                                    }
                                }, bdelay)
                                return true                   // 已接管
                            }
                        }
                        SLog.i("Fly: 全屏→小窗 跳过(该窗口过渡中, 等不了) pkg=$pkg")
                        return false
                    }
                }
                // 3260：刚做完贴边动画（<700ms）→ 等通道空下来再发起。
                //   否则 ROM 会把这次过渡合并掉：窗口 12ms 就落位、完全没有动画
                //   （实测：`DockKeep 贴边…挡下暂停` 后紧接着的那次转换就是这种）。
                run {
                    val dockAt = Dock.markedAt
                    if (dockAt > 0L) {
                        val left = 700L - (android.os.SystemClock.uptimeMillis() - dockAt)
                        if (left > 0L) {
                            if (gen == zoomGen && tries > 0) {
                                SLog.i("Fly: 全屏→小窗 刚贴边完 → ${left}ms 后再发起 pkg=$pkg")
                                val dh = Hooks.main()
                                if (dh != null) {
                                    val ddelay = left
                                    dh.postDelayed(object : Runnable {
                                        override fun run() {
                                            tryFullscreenToZoom(pkg, userId, mgr, method,
                                                args, fallback, gen, tries - 1)
                                        }
                                    }, ddelay)
                                    return true
                                }
                            }
                            SLog.i("Fly: 全屏→小窗 跳过(刚贴边完, 等不了) pkg=$pkg")
                            return false
                        }
                    }
                }
                if (!Sug.fgFull()) {
                    // 有贴边小窗时焦点 root task 可能就是那个浮条 → fgFull() 会为假。
                    // 只要目标 task 自己不在缩放态，就仍然让 ROM 去判（它内部还会再校验一次
                    // getRunningTaskWithoutZoomAndPip，不匹配就直接 return，不会乱开窗）。
                    if (Win.zoomState(task) != 0) {
                        SLog.i("Fly: 全屏→小窗 跳过(前台非全屏) pkg=$pkg")
                        return false
                    }
                    SLog.i("Fly: 全屏→小窗 焦点不在全屏任务(有浮窗) → 仍尝试 ROM 过渡 pkg=$pkg")
                }
                // 3245：目标 task 还在自己的过渡里（迷你→全屏 / 缩放调整…）→ 等它结束再发起，
                //   否则 ROM 会把这次 fullscreenToZoom 合并进上一条过渡（没动画）或画一半。
                val ft = Win.flexTransition(task)
                if (ft != 0) {
                    if (gen != zoomGen) {
                        return true                       // 已被后一次呼出取代
                    }
                    if (tries > 0) {
                        SLog.i("Fly: 全屏→小窗 目标还在过渡中(0x" + Integer.toHexString(ft) +
                            ") → 60ms 后重试 pkg=$pkg 剩 $tries")
                        val h = Hooks.main()
                        if (h != null) {
                            h.postDelayed(object : Runnable {
                                override fun run() {
                                    tryFullscreenToZoom(pkg, userId, mgr, method,
                                        args, fallback, gen, tries - 1)
                                }
                            }, 60L)
                            return true                   // 已接管（goNow 不要再走 startZoomWindow）
                        }
                    }
                    SLog.i("Fly: 全屏→小窗 过渡一直没结束 → 直接 startZoomWindow pkg=$pkg")
                    if (tries < 8) {
                        // 这次是"延迟重试"进来的：goNow 早已 return，必须自己兜底开窗
                        if (mgr != null && method != null) {
                            startZoomWhenReady(mgr, method, args, 38, gen, pkg)
                        } else if (fallback != null) {
                            fallback.run()
                        }
                        return true
                    }
                    return false
                }
                val c = Rt.cls(Hooks.CL, "com.android.server.wm.FlexibleWindowManagerService")
                    ?: run {
                        SLog.i("Fly: 全屏→小窗 跳过(无 FlexibleWindowManagerService)")
                        return false
                    }
                val gi = Rt.methodByName(c, "getInstance", 1)
                    ?: run {
                        SLog.i("Fly: 全屏→小窗 跳过(无 getInstance/1)")
                        return false
                    }
                val svc = Rt.invoke(gi, null, arrayOf<Any?>(null))
                    ?: run {
                        SLog.i("Fly: 全屏→小窗 跳过(getInstance 返回 null)")
                        return false
                    }
                val m = Rt.methodByName(c, "switchFocusedTaskToZoom", 1)
                    ?: run {
                        SLog.i("Fly: 未找到 switchFocusedTaskToZoom")
                        return false
                    }
                val ftask = task
                val ftid = Win.taskId(task)
                // ★ 全屏→小窗：上限=1 时先关旧小窗，再发起 ROM 的整屏→小窗过渡。
                //   3304 的 ZoomGate 是“先开新窗再关旧窗”，这里如果照做，用户会看到
                //   新小窗已经出来了、旧小窗才在后面退场。此时目标全屏 task 还在，
                //   先关旧窗不会露桌面，正好符合 C16 的旧时序。
                //
                // 3464：**不再固定等 300ms**。C17 实测旧窗的 TO_BACK 退场过渡要 ~530ms，
                //   300ms 就发 switchFocusedTaskToZoom 必然和它在同时播，Shell 会把
                //   后者 merge 进前一条（"ready while … still animating … can be merged"）
                //   → fullscreen→zoom 动画被吞、窗口直接落位成小窗。
                //   现在等旧窗真正退场结束（task 不可见/回到全屏 + 过渡控制器空闲）再转。
                val oldTid = ZoomGate.preCloseForFullscreenToZoom(ftid)
                val fire = Runnable {
                    fireFullscreenToZoom(m, svc, ftask, ftid, pkg, mgr, method, args, gen, fallback)
                }
                if (oldTid > 0) {
                    SLog.i("Fly: 全屏→小窗 先关旧窗 tid=$oldTid，等退场结束再转 pkg=$pkg tid=$ftid")
                    ZoomGate.whenOldClosed(oldTid, gen, fire)
                } else {
                    // 没有旧窗：若上一条过渡还在播，也稍等（很短，避免被 merge）
                    ZoomGate.whenTransitionsIdle(gen, fire)
                }
                return true
            } catch (t: Throwable) {
                SLog.e("Fly: 全屏→小窗 过渡异常", t)
                return false
            }
        }

        /** 真正发起 `switchFocusedTaskToZoom`，并做 700ms 成败校验/回退 */
        private fun fireFullscreenToZoom(
            m: java.lang.reflect.Method, svc: Any,
            ftask: Any, ftid: Int, pkg: String,
            mgr: Any?, method: java.lang.reflect.Method?,
            args: Array<Any?>?, gen: Int,
            fallback: Runnable?
        ) {
            try {
                // 3254：记下来，800ms 内同一个 task 不再重复发起过渡（会被 ROM 合并成"无动画"）
                lastTransTid = ftid
                lastTransAt = android.os.SystemClock.uptimeMillis()
                Rt.invoke(m, svc, arrayOf<Any?>(ftask))
                SLog.i("Fly: 全屏→小窗 走 ROM 过渡 pkg=$pkg tid=$ftid")
                val h = Hooks.main()
                if (h != null) {
                    h.postDelayed(object : Runnable {
                        override fun run() {
                            try {
                                // 3244：不能用 winOpen() 判成败 —— 有贴边小窗时它恒为真，
                                //   过渡失败也会被误判成"成功"（窗口其实是 700ms 后才被别的路径开出来）。
                                //   改成看"目标 task 自己有没有进入缩放态 / 有没有注册 caption"。
                                val ok = Win.zoomState(ftask) != 0 || CapR.byTid(ftid) != null
                                if (ok) {
                                    SLog.i("Fly: 全屏→小窗 过渡成功 pkg=$pkg tid=$ftid")
                                    Win.dumpTop("过渡后")   // 3255 诊断
                                    return
                                }
                                SLog.i("Fly: 全屏→小窗 过渡没生效 → 回退 pkg=$pkg")
                                if (mgr != null && method != null) {
                                    startZoomWhenReady(mgr, method, args, 38, gen, pkg)
                                } else if (fallback != null) {
                                    fallback.run()
                                }
                            } catch (ignore: Throwable) {
                            }
                        }
                    }, 700L)
                }
            } catch (t: Throwable) {
                SLog.e("Fly: 全屏→小窗 过渡异常", t)
            }
        }

        @JvmStatic
        fun startZoomWhenReady(
            mgr: Any?, method: java.lang.reflect.Method?,
            args: Array<Any?>?, tries: Int, gen: Int, pkg: String?
        ) {
            startZoomWhenReady(mgr, method, args, tries, gen, pkg, 2)
        }

        /**
         * 3251：`retry` = `startZoomWindow` 返回非 0 时还能补几次（每次 300ms）。
         *
         * 实测（3250，连续快速呼出）：窗口正在退场时 ROM 直接 `return 2` 拒绝启动，
         * 我们只打一行 `startZoomWindow ret=2` 就放弃 → 用户看到"点了没反应"，
         * 于是再点一次，又叠一层开/关，越点越卡。退场一般 300~600ms 结束，补两次就够。
         */
        @JvmStatic
        fun startZoomWhenReady(
            mgr: Any?, method: java.lang.reflect.Method?,
            args: Array<Any?>?, tries: Int, gen: Int, pkg: String?, retry: Int
        ) {
            try {
                if (gen != zoomGen) {
                    SLog.i("Fly: 已被后一次呼出取代，放弃 pkg=$pkg")
                    return
                }
                if (tries > 0 && homeInTransition()) {
                    if (tries == 38) {
                        SLog.i("Fly: 桌面转场中 → 等转场结束再启动 pkg=$pkg")
                    }
                    val h = Hooks.main()
                    if (h != null) {
                        h.postDelayed(object : Runnable {
                            override fun run() {
                                startZoomWhenReady(mgr, method, args, tries - 1, gen, pkg, retry)
                            }
                        }, 40L)
                        return
                    }
                }
                if (tries <= 0) {
                    SLog.i("Fly: 等转场超时 1.5s，直接启动 pkg=$pkg")
                } else if (tries < 38) {
                    SLog.i("Fly: 转场已结束，启动 pkg=$pkg 等了 ${(38 - tries) * 40}ms")
                }
                val r = Rt.invoke(method, mgr, args)
                SLog.i("Fly: startZoomWindow ret=$r")
                val code = if (r is Number) r.toInt() else 0
                // 3391：ActivityStarter.execute() 的 2/3 不是失败：
                //   2 = START_TASK_TO_FRONT，3 = START_DELIVERED_TO_TOP，都是已启动成功。
                //   之前把非 0 一律当“被拒”并 300ms 重试，会在第一个小窗正在入场时
                //   再调一次 startZoomWindow → 窗口重复入场的抖动。
                if (code == 2 || code == 3) {
                    SLog.i("Fly: startZoomWindow ret=$code 已成功(TASK_TO_FRONT/DELIVERED) 不再重试")
                    return
                }
                if (code != 0 && retry > 0) {
                    SLog.i("Fly: startZoomWindow 被拒(ret=$code) → 300ms 后重试 pkg=$pkg 剩 $retry")
                    val h = Hooks.main()
                    if (h != null) {
                        h.postDelayed(object : Runnable {
                            override fun run() {
                                startZoomWhenReady(mgr, method, args, 38, gen, pkg, retry - 1)
                            }
                        }, 300L)
                    }
                    return
                }
                SLog.i("Fly: startZoomWindow 已调用")
            } catch (t: Throwable) {
                SLog.e("Fly: startZoomWindow 调用失败 pkg=$pkg", t)
            }
        }

        /**
         * 手势期间的两个配置快照（flyMaster / flyRange）。
         *
         * 为什么要缓存：{@link CornerInput#post} 是 `Hooks.main().post(Runnable)`，
         * 所以 {@link #handle} 跑在 **system_server 主 looper** 上，而它每次 MOVE 事件都被调
         * （120Hz 采样下一次边缘滑动手势就是上百次）。原来每个 MOVE 都读一遍
         * `Cfg.flyMaster()` + `Cfg.flyRange()`，即使 masterOn 已加 TTL，也还有
         * getInt/getStr 的 probe + 文件读。
         *
         * 语义：一次手势内配置恒定（配置在手势中途变的概率极低，且下一次 DOWN 会刷新）。
         * TTL 1s，与 Cfg.masterOn 同思路；action==0（DOWN）时强制刷新。
         */
        @Volatile
        private var hCfgAt: Long = 0L

        @Volatile
        private var hFlyMaster: Boolean = true

        @Volatile
        private var hFlyRange: Int = 0

        private fun hCfgRefresh(force: Boolean) {
            val now = android.os.SystemClock.uptimeMillis()
            if (!force && now - hCfgAt <= 1000L) {
                return
            }
            hCfgAt = now
            hFlyMaster = Cfg.flyMaster()
            hFlyRange = Cfg.flyRange()
        }

        /**
         * 当前手指离角落有多远 → 呼出进度 0~1。
         *
         * 0 = 刚过触发线（菜单还是个点），1 = 划到扇区半径（完全展开）。
         * 这样菜单的呈现可以**全程跟着手指**，而不是"啪一下"全出来。
         */
        /**
         * 按进度把扇区"长"出来：每个图标有轻微错峰 + 缩放 + 上浮 + 淡入（smoothstep 缓动）。
         * 只在呼出过程中调用（MOVE 每帧一次），完全展开时 p=1 → 恢复原始状态。
         */
        /** 每个图标当前因为"从角落飞出去"而产生的位移（命中判定也要跟着加） */
        /** 当前扇形整体缩放比（1 = 原始大小）；Bar.hit 命中判定要按它换算 */
        @JvmStatic
        fun dv(i: Int, x: Boolean): Float {
            try {
                val a = if (x) dvx else dvy
                if (a == null || i < 0 || i >= a.size) {
                    return 0.0f
                }
                return a[i]
            } catch (__e: Throwable) {
                return 0.0f
            }
        }

        /**
         * ★ 2732：跟手呼出**暂时关掉**，回到"一次显示完整扇形"。
         *
         * 原因（实测结论，别再重复踩）：
         *  - 跟手要每帧 MOVE 才能算进度，但热区窗口是 SPY（只收副本）时，
         *    ColorOS 底部拦截带的那条手势流会被桌面接管，**MOVE 根本不到我们这里**
         *    （日志里只有 `Fly: activate`，没有 `Fly: update`）；
         *  - 结果进度停在激活那一帧（很小）→ 只显示 1 个图标，还停在"飞出途中"的错误位置（用户截图）。
         *  - 只有热区窗口改成"消费型"才收得到 MOVE，但那样下层 App 的点击就没了，
         *    这次实验（2721/2722/2726）反复证明"消费 + 自注入重放"在这台机器上和点击互斥。
         *
         * 所以这里退化为：始终保持"完全展开"状态（位移 0、不透明），
         * 行为与老扇形完全一致，不会再出现半残。
         */
        /**
         * 跟手呼出：**一出来就是完整扇形，整体从角落缩放长大**。
         *
         * - 图标一律留在扇形上的最终位置（不位移、不改 alpha，`Bar` 自己的淡入照旧）；
         * - 缩放作用在**菜单容器**上，轴心 = 屏幕角落 → 看起来就是整个扇形从角里"长出来"；
         * - 缩放比同步存进 [rv]，`Bar.hit()` 用它把每个图标的中心点换算到缩放后的位置，
         *   所以任何进度下"手指下是哪个扇区"都算得对。
         */
        /**
         * 跟手呼出：**一出来就是完整扇形，整体从角落缩放长大**。
         *
         * 实现要点（2737 实证：动容器 `win` 的缩放会让整个菜单不渲染，所以一律**逐图标**做）：
         *  - 图标在扇形上的最终中心 c，缩放后的中心 c' = 角落 + (c − 角落) × s；
         *  - 位移 = c' − c，同时图标自身 scale = s（看起来就是整个扇形整体缩小/放大）；
         *  - 只改 translation/scale，**不改 alpha**（`Bar` 的淡入动画保持原样）；
         *  - s 同步进 [rv]，`Bar.hit()` 按同样的缩放算中心点，命中判定与视觉一致。
         */
        /**
         * 跟手呼出：**一出来就是完整扇形，整体从角落缩放长大**。
         *
         * 只缩放**菜单容器**（不逐图标动，逐图标会打断 `Bar` 的淡入 → 只剩一个图标）。
         * 轴心必须用**屏幕尺寸**算（`FlyH.sw/sh`）：菜单刚建时 `win.getWidth()` 还是 0，
         * 用它会得到轴心 (0,0)，整个扇形被缩到屏幕左上角外面（2736 的坑）。
         *
         * 缩放比同步进 [rv]，`Bar.hit()` 按同样比例换算图标中心，命中判定与视觉一致。
         */
        @JvmStatic
        fun reveal(p: Float) {
            // 2739 实测：动容器 scale 或逐图标的 translation/scale 都会让菜单渲染异常
            // （只剩一个图标、或整片空白），而完全不动 transform 时扇形渲染完全正常（2737 验证）。
            // 所以这里保持空实现；"跟手缩放"必须改成**自绘**（自定义 View 用 Canvas 画整个扇形）才能安全实现。
            return
        }

        @JvmStatic
        fun hide() {
            var v0: android.view.View? = null
            var v2: Array<android.view.View?>? = null
            // ★ 菜单一收就立刻放开闸门（FlyState）。放在最前面、单独兜异常：
            //   后面任何一步失败都不能让其它进程以为「菜单还开着」。
            try {
                FlyState.setOpen(false)
            } catch (ignore: Throwable) {
            }
            try {
                pressUp()
                unstick()
                v0 = win
                win = null
                v2 = items
                items = null
            } catch (__e_v7: Throwable) {
                return
            }
            if (v0 != null) {
                val v3 = wm
                if (v3 != null) {
                    if (v2 != null) {
                        val v1_0 = v2.size
                        var v4_0 = 0
                        while (v4_0 < v1_0) {
                            val v5_1 = v2[v4_0]
                            if (v5_1 != null) {
                                Bar.fadeOut(v5_1)
                            }
                            v4_0++
                        }
                    }
                    android.os.Handler(android.os.Looper.getMainLooper())
                        .postDelayed(BarOut(v3, v0), 150)
                }
            }
            return
        }

        @JvmStatic
        fun install(p3: ClassLoader?) {
            val v0_2 = try {
                Rt.cls(p3, "com.android.server.wm.WindowManagerService")
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0_2 == null) {
                SLog.i("Fly: 找不到 WindowManagerService")
                return
            } else {
                XBridge.hookAllConstructors(v0_2, FlyW())
                // 3440：**构造钩子经常抢不到**（模块装载晚于 WMS 构造 → `FlyH.wms` 一直是 null，
                //   于是"焦点窗口标题 = NotificationShade"这条判据始终拿不到值）。
                //   再挂 addWindow/removeWindow：任何窗口增删都会走到，拿到本体就存一份。
                try {
                    val wms = v0_2.declaredMethods
                    var nh = 0
                    for (wi in wms.indices) {
                        val nm = wms[wi].name
                        if ("addWindow" != nm && "removeWindow" != nm) {
                            continue
                        }
                        wms[wi].isAccessible = true
                        if (XBridge.hookMethod(wms[wi], FlyW()) != null) {
                            nh++
                        }
                    }
                    SLog.i("Fly: WMS 方法兜底钩子 $nh 个")
                } catch (__e_w: Throwable) {
                    SLog.e("Fly: WMS 方法钩子失败", __e_w)
                }
                SLog.i("Fly: WMS 构造钩子已挂")
                // 3339：平行小窗（全屏二级页 + 小窗主页）的返回兜底
                try {
                    SplitGuard.install(p3)
                } catch (__e_split: Throwable) {
                    SLog.e("Split: SplitGuard.install 失败", __e_split)
                }
                // 4162：全屏 App 里从底角上滑会被系统手势监听先接走 → 菜单呼不出。
                //   吞掉角落起手的整条系统手势流（只影响系统手势这一路）。
                try {
                    SystemGestureGate.install(p3)
                } catch (__e_sg: Throwable) {
                    SLog.e("SysGesture: install 失败", __e_sg)
                }
                regClone()
                return
            }
        }

        @JvmStatic
        fun launch(p7: String) {
            try {
                // 4531：菜单呼出时 FlyH.show 已把侧别写进 Pins.curSide；
                //   带上它，横屏转迷你时窗口落同一侧（左角菜单→左、右角菜单→右）。
                val sd = com.oupao.wiz.Pins.curSide
                if (!p7.startsWith("tool#")) {
                    if (p7 != "@more") {
                        val v0_1 = p7.split("#").toTypedArray()
                        val v2_0 = v0_1[0]
                        val v3_0 = v0_1[1]
                        if (v0_1.size >= 3) {
                            val v1_6 = Integer.parseInt(v0_1[2])
                            if (v1_6 > 0) {
                                cloneLaunch(v2_0, v3_0, v1_6, sd)
                                return
                            }
                        }
                        val v4_1 = android.content.ComponentName(v2_0, v3_0)
                        val v5_1 = android.content.Intent("android.intent.action.MAIN")
                        v5_1.addCategory("android.intent.category.LAUNCHER")
                        v5_1.setComponent(v4_1)
                        v5_1.setPackage(v2_0)
                        v5_1.addFlags(268435456)
                        go(v5_1, v2_0, sd)
                    } else {
                        // 4.0-4307：已彻底移除「更多应用小窗模式」，@more 一律弹悬浮面板
                        SLog.i("Fly: @more -> panel")
                        MorePanel.show()
                    }
                    return
                } else {
                    Tools.fire(Cfg.sysContext(), p7.substring(5))
                    return
                }
            } catch (__e_v0_7: Throwable) {
                SLog.e("FlyH: launch failed", __e_v0_7)
                return
            }
        }

        /**
         * 按「更多应用方式」立刻打开界面 —— 4.0-4307 起只剩悬浮面板：
         *   system_server → 直接弹；App 进程 → 发广播请 system_server 弹。
         */
        @JvmStatic
        fun openMore() {
            try {
                if (android.os.Process.myUid() == 1000) {
                    MorePanel.show()
                    SLog.i("Fly: openMore -> panel")
                } else {
                    val c2 = Cfg.sysContext()
                    if (c2 != null) {
                        c2.sendBroadcast(android.content.Intent("io.github.hexue3.oupao.SHOWMORE")
                            .setPackage("android"))
                        SLog.i("Fly: openMore -> 请求 system_server 弹面板")
                    }
                }
            } catch (t: Throwable) {
                SLog.e("Fly: openMore 失败", t)
            }
        }

        @JvmStatic
        fun lg(p3: String, p4: Int, p5: Int, p6: Int) {
            try {
                val v0_1 = StringBuilder(p3)
                v0_1.append(" ")
                v0_1.append(p4)
                v0_1.append(" ")
                v0_1.append(p5)
                v0_1.append(" ")
                v0_1.append(p6)
                SLog.v(v0_1.toString())
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun mark(p8: Int) {
            val v0 = try {
                items
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                var v1 = 0
                while (v1 < v0.size) {
                    val v2_1 = v0[v1]
                    if (v2_1 != null) {
                        Bar.grow(v2_1, v1)
                        if (v1 == p8) {
                            Bar.boost(v2_1, v1)
                        }
                        val v3_0 = v2_1.background
                        if (v3_0 is android.graphics.drawable.GradientDrawable) {
                            val v3_1 = v3_0
                            if (v1 != p8) {
                                v3_1.setStroke(0, 0)
                            } else {
                                v3_1.setStroke(10, -13730570)
                            }
                        }
                    }
                    v1++
                }
            }
            return
        }

        @JvmStatic
        fun onEvent(p0: android.view.MotionEvent) {
            CornerInput.post(p0)
            return
        }

        @JvmStatic
        fun onWms() {
            try {
                if (!sched) {
                    sched = true
                    SLog.i("Fly: 拿到 WMS，1.2 秒后注册指针监听")
                    FlyS.boot()
                    val v0_3 = Hooks.main()
                    if (v0_3 != null) {
                        // 3442：原来 20s（开机后菜单要等很久才能划）；现在 1.2s 起 + 每 400ms 重试
                        v0_3.postDelayed(RegRetry(), 1200)
                        v0_3.postDelayed(CloneT(), 25000)
                    }
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun pressDown(p4: Float, p5: Float) {
            val v0 = try {
                Bar.hit(p4, p5)
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 >= 0 && v0 < cnt) {
                val v1_1 = items
                if (v1_1 != null) {
                    val v2 = v1_1[v0]
                    if (v2 != null) {
                        pressUp()
                        prs = v2
                        Bar.press(v2, true)
                    }
                }
            }
            return
        }

        @JvmStatic
        fun pressUp() {
            val v0 = try {
                val v = prs
                prs = null
                v
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                Bar.press(v0, false)
            }
            return
        }

        @JvmStatic
        fun reg() {
            val v0 = try {
                FlyS.sync()
                wms
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                val v1 = Cfg.sysContext()
                if (v1 != null) {
                    ctx = v1
                    wm = v1.getSystemService("window") as? android.view.WindowManager
                    val v3_1 = v0.javaClass.classLoader
                    val v4_1 = Rt.cls(v3_1, "android.view.WindowManagerPolicyConstants\$PointerEventListener")
                    if (v4_1 != null) {
                        val v5_1 = arrayOf<Class<*>>(v4_1)
                        val v5_2 = java.lang.reflect.Proxy.newProxyInstance(v3_1, v5_1, PointerProxy())
                        val v6_4 = Rt.methodByName(v0.javaClass, "registerPointerEventListener", 2)
                        if (v6_4 == null) {
                            SLog.i("Fly: 没有 registerPointerEventListener")
                        } else {
                            val v7_2 = arrayOf<Any?>(v5_2, java.lang.Integer.valueOf(0))
                            if (!callReg(v6_4, v0, v7_2)) {
                                SLog.i("Fly: 指针监听未注册（不会收事件）")
                                return
                            } else {
                                reg = true
                                SLog.i("Fly: 指针监听已注册")
                                return
                            }
                        }
                    }
                }
            }
            return
        }

        @JvmStatic
        fun regClone() {
            SLog.i("Fly: 分身通道走 Rx 广播(b856)")
            return
        }

        @JvmStatic
        fun selLog(p3: Float, p4: Float, p5: Int) {
            try {
                val v0_1 = StringBuilder()
                v0_1.append("Fly: sel=")
                v0_1.append(p5)
                v0_1.append(" xy=")
                v0_1.append(p3.toInt())
                v0_1.append(",")
                v0_1.append(p4.toInt())
                SLog.r("r-fly-sel", v0_1.toString(), 2000L)
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun show(p13: Int, p14: Float, p15: Float) {
            if (p13 == 1 || p13 == 2) com.oupao.wiz.Pins.curSide = p13
            try {
                SLog.i("FlyH: show side=$p13 st=$st x=${p14.toInt()} y=${p15.toInt()}")
            } catch (ignore: Throwable) {
            }
            var v1_1: android.content.Context? = null
            try {
                pilOk = false
                hide()
                v1_1 = ctx
            } catch (__e_v1_0: Throwable) {
                SLog.e("Fly: show 失败", __e_v1_0)
                hide()
                return
            }
            if (v1_1 == null) {
                v1_1 = Cfg.sysContext()
            }
            if (v1_1 != null) {
                ctx = v1_1
                val v2_3 = v1_1.getSystemService("window") as? android.view.WindowManager
                wm = v2_3
                if (v2_3 != null) {
                    val v3_1 = Pins.parse(Cfg.fanPins())
                    val v3_2 = Pins.cap5(v3_1, v3_1.size)
                    val v4_1 = v3_2.size
                    if (v4_1 <= 0) {
                        SLog.i("Fly: 没有固定应用(仍显示更多应用)")
                    }
                    val v10 = v4_1 + 1
                    cnt = v10
                    val v5_1 = spx(v1_1, 200)
                    rad = v5_1.toFloat()
                    val v6_6 = spxR(v1_1, 36) / 2
                    arcH = v6_6
                    dthr = spx(v1_1, 54).toFloat()
                    val v8_1 = v5_1 + v6_6 + spx(v1_1, 24)
                    arcS = v8_1
                    Bar.fan()
                    val v9_1 = android.widget.FrameLayout(v1_1)
                    v9_1.isClickable = true
                    Bar.arc(v1_1, v9_1, v3_2, p13)
                    val v5_2 = arrayOfNulls<String>(v10)
                    comps = v5_2
                    v5_2[0] = "@more"
                    var v6_2 = 0
                    while (v6_2 < v4_1) {
                        v5_2[v6_2 + 1] = v3_2[v6_2] as String
                        v6_2++
                    }
                    var v5_8 = sw - v8_1
                    if (1 == p13) {
                        v5_8 = 0
                    }
                    rox = v5_8
                    roy = sh - v8_1
                    Bar.place()
                    val v5_8lp = android.view.WindowManager.LayoutParams()
                    v5_8lp.type = 2003
                    v5_8lp.flags = 826
                    v5_8lp.dimAmount = 0.2f
                    v5_8lp.width = v8_1
                    v5_8lp.height = v8_1
                    v5_8lp.format = -3
                    if (1 != p13) {
                        v5_8lp.gravity = 85
                    } else {
                        v5_8lp.gravity = 83
                    }
                    v5_8lp.setFitInsetsTypes(0)
                    FlyS.trust2(v5_8lp)
                    v2_3.addView(v9_1, v5_8lp)
                    // 4182：不再做窗口级抢流 —— 抢流统一由 SystemUI 的 CornerPilfer 负责
                    //   （Free 结构：一个抢流者，窗口只负责画/接点击）。
                    win = v9_1
                    // 2768：窗口还没测量完时 Bar.place() 算出来是 0 → 图标画不出来；布局后再排一次
                    try {
                        v9_1.post(object : Runnable {
                            override fun run() {
                                try {
                                    Bar.place()
                                } catch (ignore: Throwable) {
                                }
                            }
                        })
                    } catch (ignore: Throwable) {
                    }
                    reveal(0.0f)
                    shownAt = android.os.SystemClock.uptimeMillis()
                    // ★ 2725：**不要**在这里建全屏接盘窗口（FlyCat）。
                    //   2724 试过"菜单一出现就立全屏窗口去接住桌面重放的那一下点击"，
                    //   结果全屏窗口在拖动中途插进窗口栈，把正在进行的那条流抢走了 →
                    //   扇区不再更新、菜单里什么都选不了。接盘窗口仍只在松手后 stay() 里建。
                    SLog.i("Fly: 菜单已显示")
                    // ★ 告诉其余进程「菜单开了」（Launcher 手势闸门 / SystemUI 热区都要看这个）：FlyState
                    try {
                        FlyState.setOpen(true)
                    } catch (ignore: Throwable) {
                    }
                    buzz()
                    cloneTick()
                    Bar.wobble()
                }
            }
            return
        }

        /**
         * spx/spxIcon 的公共实现：按给定百分比缩放 dp 值。
         * 原来两份只差用 flyScale 还是 iconSize。
         */
        private fun spxBy(p3: android.content.Context, p4: Int, pct: Int): Int {
            try {
                return Ui.dp(p3, p4) * pct / 100
            } catch (__e_v0: Throwable) {
                return Ui.dp(p3, p4)
            }
        }

        @JvmStatic
        fun spx(p3: android.content.Context, p4: Int): Int {
            return spxBy(p3, p4, Cfg.flyScale())
        }

        @JvmStatic
        fun spxIcon(p3: android.content.Context, p4: Int): Int {
            return spxBy(p3, p4, Cfg.iconSize())
        }

        @JvmStatic
        fun spxR(p3: android.content.Context, p4: Int): Int {
            try {
                return spx(p3, p4) * 130 / 100
            } catch (__e_v0: Throwable) {
                return spx(p3, p4)
            }
        }

        /**
         * 建全屏"接盘"窗口（FlyCat）：菜单开着的时候由它吃掉整个屏幕的触摸。
         *
         * 2724 起它**在菜单弹出的那一刻就建**（以前只在松手后 stay() 里建）：
         * 因为 ColorOS 底部那条带（homegesture 拦截区）的点击是由桌面 consumer **重放**给下层 App 的，
         * 这个重放有可能在菜单弹出之后才落地 —— 于是会"穿透"到 QQ 底部 tap 栏这种地方，点掉一下。
         * 全屏窗口先立在最上面，重放出来的那一下就被我们接住，落不到 App 上。
         *
         * 注意：这里**只建窗口，不设 stick** —— 设了 stick 会让 handle() 提前 return，拖动中的选扇区就废了。
         */
        @JvmStatic
        fun catcher() {
            try {
                if (cat != null) {
                    return
                }
                val v0_1 = ctx ?: return
                val v1 = wm ?: return
                val v2_1 = FlyCat(v0_1)
                val v3_1 = android.view.WindowManager.LayoutParams()
                v3_1.type = 2003
                v3_1.flags = 1312
                v3_1.width = -1
                v3_1.height = -1
                v3_1.format = -3
                v3_1.setFitInsetsTypes(0)
                FlyS.trust2(v3_1)
                v1.addView(v2_1, v3_1)
                cat = v2_1
                SLog.i("Fly: catcher 已建")
            } catch (e: Throwable) {
                SLog.e("Fly: catcher 建立失败", e)
            }
            return
        }

        @JvmStatic
        fun stay() {
            try {
                // 没划满就松手：先把扇区强制补到完全展开，别留半透明图标
                reveal(1.0f)
                catcher()
                if (cat != null) {
                    stick = true
                    bindBack()
                }
            } catch (__e_v0: Throwable) {
                return
            }
            return
        }

        @JvmStatic
        fun tap(p0: Float, p1: Float) {
            try {
                sel = Bar.hit(p0, p1)
                buzz()
                commit()
                return
            } catch (__e_v0: Throwable) {
                return
            }
        }

        @JvmStatic
        fun unstick() {
            val v0 = try {
                val v = cat
                cat = null
                bk = null
                stick = false
                v
            } catch (__e_v0: Throwable) {
                return
            }
            if (v0 != null) {
                val v1_2 = wm
                if (v1_2 != null) {
                    v1_2.removeView(v0)
                }
            }
            return
        }

        @JvmStatic
        fun zoomOpen(p10: android.content.Intent, p11: Int): Boolean {
            var v0_1: Class<*>? = null
            var v1_0: Any? = null
            try {
                v0_1 = Class.forName("com.oplus.zoomwindow.OplusZoomWindowManager")
                v1_0 = Rt.invoke(Rt.methodByName(v0_1, "getInstance", 0), null, null)
            } catch (__e_v0_2: Throwable) {
                SLog.e("Fly: zoomOpen 失败", __e_v0_2)
                return false
            }
            if (v1_0 != null) {
                val v2_1 = Rt.methodByName(v0_1, "startZoomWindow", 4)
                if (v2_1 != null) {
                    val v3_1 = android.app.ActivityOptions.makeBasic()
                    v3_1.setLaunchDisplayId(0)
                    val v3_2 = v3_1.toBundle()
                    v3_2.putInt("extra_window_mode", 100)
                    v3_2.putInt("android.activity.splashScreenStyle", 1)
                    val v4_4 = arrayOf<Any?>(p10, v3_2, java.lang.Integer.valueOf(p11), "com.coloros.smartsidebar")
                    try {
                        val v1_2 = Rt.invoke(v2_1, v1_0, v4_4)
                        // 3414：ret 2/3 也算成功（TASK_TO_FRONT / DELIVERED_TO_TOP），见 ZoomGate.zoomRetOk。
                        //   以前 `!= 0` 当失败 → 分身体的调用方会再走一遍全屏/PendingIntent 兜底。
                        if (ZoomGate.zoomRetOk(v1_2)) {
                            SLog.i("Fly: zoomOpen ret ok=" + java.lang.String.valueOf(v1_2))
                            return true
                        }
                        SLog.i("Fly: zoomOpen ret=" + java.lang.String.valueOf(v1_2) + " (负数 → 当失败)")
                    } catch (tz: Throwable) {
                        SLog.e("Fly: zoomOpen 调用失败 user=$p11", tz)
                    }
                }
            }
            return false
        }
    }

    /** 3844：原 FlyIh —— WMS 指针监听的 Proxy 回调，合并进 FlyH，少一个文件 */
    class PointerProxy : java.lang.reflect.InvocationHandler {
        companion object {
            @JvmStatic
            fun def(p2: Class<*>?): Any? {
                try {
                    if (p2 == null) {
                        return null
                    }
                    if (p2 == java.lang.Boolean.TYPE) {
                        return java.lang.Boolean.FALSE
                    }
                    if (p2 == java.lang.Integer.TYPE) {
                        return java.lang.Integer.valueOf(0)
                    }
                    if (p2 == java.lang.Long.TYPE) {
                        return java.lang.Long.valueOf(0)
                    }
                    if (p2 == java.lang.Float.TYPE) {
                        return java.lang.Float.valueOf(0f)
                    }
                    if (p2 == java.lang.Double.TYPE) {
                        return java.lang.Double.valueOf(0.0)
                    }
                } catch (ignore: Throwable) {
                }
                return null
            }
        }

        override fun invoke(p5: Any?, p6: java.lang.reflect.Method, p7: Array<Any?>?): Any? {
            val name: String
            val ret: Class<*>
            try {
                name = p6.name
                ret = p6.returnType
            } catch (t: Throwable) {
                return null
            }
            if ("onPointerEvent" == name && p7 != null && p7.isNotEmpty() && p7[0] != null) {
                FlyH.onEvent(p7[0] as android.view.MotionEvent)
                return def(ret)
            }
            if ("hashCode" == name) {
                return java.lang.Integer.valueOf(System.identityHashCode(p5))
            }
            if ("toString" == name) {
                return "oupao-fly-pointer"
            }
            if ("equals" == name && p7 != null && p7.isNotEmpty() && p7[0] === p5) {
                return java.lang.Boolean.TRUE
            }
            return def(ret)
        }
    }

    /** 3844：原 FlyR —— 指针监听注册的重试（1.2s 起、400ms 一次，最多约 20s） */
    class RegRetry : Runnable {
        companion object {
            private var tries: Int = 0
        }

        override fun run() {
            try {
                if (FlyH.reg) {
                    return
                }
                FlyH.reg()
                if (FlyH.reg) {
                    SLog.i("Fly: 指针监听就绪（第 ${tries + 1} 次尝试）")
                    return
                }
                if (tries++ < 50) {
                    val h = Hooks.main()
                    if (h != null) {
                        h.postDelayed(RegRetry(), 400L)
                    }
                }
            } catch (ignore: Throwable) {
            }
        }
    }
}
