package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

/**
 * 全局字母引索（侧边呼出）。
 *
 * 思路：边缘出现一条全局引索条（{@link IdxBar}），划到哪个字母就在旁边显示该字母的 app。
 * 它已经有应用网格、拼音字母分区、右侧索引条、已添加/应用/功能分区。
 *
 * 触发方式：从屏幕左/右边缘**竖着**滑一下（竖滑不会和系统边缘返回手势打架，
 * 横滑留给系统返回）。触发点必须落在屏幕竖直方向的中间 60% 区域内，
 * 避免和上/下拉状态栏、下边缘手势冲突。
 */
object Idx {

    private const val NONE = 0
    private const val CAND = 1
    private const val FIRED = 2

    private var st: Int = NONE
    private var lastDownAt: Long = 0L
    private var lastEventAt: Long = 0L
    private var lastDownX: Float = 0f
    private var lastDownY: Float = 0f
    private var started: Boolean = false
    private var masterAt: Long = 0L
    private var masterVal: Boolean = false
    private var cw: Int = 0
    private var ch: Int = 0
    private var rightVal: Boolean = false
    private var leftVal: Boolean = false
    private var side: Int = 1
    private var x0: Float = 0f
    private var y0: Float = 0f
    /**
     * 本次手势有没有真的呼出过引索条。
     *
     * 感应条（{@link IdxBand}）和全局旁听（{@link CornerInput}）**两路都会喂** {link #feed}，
     * 而 UP 一到就把 st 清成 NONE，所以感应条那边必须在 feed(1) 之前就知道
     * 「这次手势算不算引索手势」——用这个标记，不能用 st。
     */
    @Volatile
    private var firedThisGestureField: Boolean = false
    /** MOVE 去重：两路喂进来的同一条事件只处理一次 */
    private var lastMoveX: Float = Float.NaN
    private var lastMoveY: Float = Float.NaN
    private var lastMoveAt: Long = 0L
    // ---- dp 缓存：以前每个事件都要 Ui.dp() 六七次（每次过一遍 Resources），
    //      拖动时这些全是热路径开销。屏幕尺寸变了才重算。 ----
    private var dpBand: Int = 0     // 18dp：边缘判定宽度
    private var dpTol: Int = 0      // 4dp：条的上下容差
    private var dpBarW: Int = 0     // 16dp：条宽
    private var dpBarW2: Int = 0    // 14dp：条内额外容差
    private var dpAct: Int = 0      // 8dp：竖滑触发阈值
    private var dpHoriz: Int = 0    // 12dp：横滑判定
    /** 横屏标记（1s 刷新一次，避免每个事件都去问 Display.getRotation） */
    private var landscape: Boolean = false
    /** 配置变化监听是否已注册（旋转时立刻撤掉感应条，不用等定时 sync） */
    private var ccReg: Boolean = false

    private const val HEAVY_STUCK_MS = 15000L

    private val EX = java.util.concurrent.Executors.newSingleThreadExecutor()

    /**
     * 当前是不是横屏。
     *
     * 先看 `Display.getRotation()`（1/3 = 横屏）—— 这是最可靠的；
     * 系统上下文的 `DisplayMetrics` 在某些版本里**不随旋转变化**（一直报竖屏尺寸），
     * 只靠 `width>height` 会漏判。两条都查一遍。
     */
    @JvmStatic
    fun isLandscape(c: android.content.Context?): Boolean {
        try {
            if (c == null) return false
            val wm = c.getSystemService("window") as android.view.WindowManager?
            if (wm != null) {
                val d = wm.defaultDisplay
                if (d != null) {
                    val r = d.rotation
                    if (r == 1 || r == 3) return true
                    val m = android.util.DisplayMetrics()
                    d.getRealMetrics(m)
                    if (m.widthPixels > m.heightPixels) return true
                    if (r == 0 || r == 2) return false
                }
            }
        } catch (_: Throwable) {
        }
        return false
    }

    /** 本次手势是否已经呼出过引索条（供 {@link IdxBand} 判断要不要透传点击） */
    @JvmStatic
    fun firedThisGesture(): Boolean = firedThisGestureField

    /** 由 CornerInput 的全局触摸流驱动：action 0=DOWN 1=UP 2=MOVE 3=CANCEL */
    @JvmStatic
    fun feed(action: Int, x: Float, y: Float) {
        feed(action, x, y, 0)
    }

    /** sideHint：感应条传入自己的侧（1=右 -1=左 0=未知） */
    @JvmStatic
    fun feed(action: Int, x: Float, y: Float, sideHint: Int) {
        val t0 = android.os.SystemClock.uptimeMillis()
        lastEventAt = t0
        try {
            // 感应条和全局旁听两路都会喂 MOVE，同一条事件只处理一次
            if (action == 2) {
                if (x == lastMoveX && y == lastMoveY && t0 - lastMoveAt < 8L) {
                    return
                }
                lastMoveX = x
                lastMoveY = y
                lastMoveAt = t0
            }
            val nowMs = android.os.SystemClock.uptimeMillis()
            // 配置/尺寸缓存 1s：拖拽时每个事件都读文件会很卡
            if (nowMs - masterAt > 1000L) {
                masterAt = nowMs
                masterVal = Cfg.idxMaster()
                rightVal = Cfg.idxRight()
                leftVal = Cfg.idxLeft()
                val c0 = Cfg.sysContext()
                if (c0 != null) {
                    val d0 = c0.resources.displayMetrics
                    cw = d0.widthPixels
                    ch = d0.heightPixels
                    dpBand = Ui.dp(c0, 18)
                    dpTol = Ui.dp(c0, 4)
                    dpBarW = Ui.dp(c0, 16)
                    dpBarW2 = Ui.dp(c0, 14)
                    dpAct = Ui.dp(c0, 8)
                    dpHoriz = Ui.dp(c0, 12)
                    landscape = isLandscape(c0)
                }
            }
            if (!masterVal) {
                if (st != NONE) reset()
                st = NONE
                return
            }
            val ctx = Cfg.sysContext()
            if (ctx == null) {
                st = NONE
                return
            }
            val w = cw
            val h = ch
            if (w <= 0 || h <= 0) {
                st = NONE
                return
            }
            // 横屏不启用（感应条那边也会被移除；这里再兜一道，
            // 防止旋转瞬间还有残留事件把引索条拉出来）
            if (landscape || w > h) {
                st = NONE
                return
            }
            val band = dpBand
            if (action == 0) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastDownAt < 60L && Math.abs(x - lastDownX) < 4f && Math.abs(y - lastDownY) < 4f) {
                    return   // 同一个 DOWN 被两路喂进来了
                }
                lastDownAt = now
                lastDownX = x
                lastDownY = y
                st = NONE
                firedThisGestureField = false
                // 扇形菜单正在用时不要抢手势
                if (FlyH.st != 0) return
                val r = rightVal && x >= w - band
                val l = leftVal && x <= band
                if (!r && !l) return
                // 只认引索条自己的矩形（高 34%、下移 12%），手指出去就不算
                val bh = h * 42 / 100   // 与 IdxBar.BAR_PERCENT 保持一致
                val bt = (h - bh) / 2 + h * 12 / 100
                val tol = h * 3 / 100 + dpTol
                if (y < bt - tol || y > bt + bh + tol) return
                st = CAND
                side = if (sideHint != 0) sideHint else if (r) 1 else -1
                x0 = x
                y0 = y
                return
            }
            if (action == 1) {
                st = NONE
                IdxBar.release()
                return
            }
            if (action == 3) {
                st = NONE
                IdxBar.hide()
                return
            }
            // 已经呼出：贴边上下滑选字母；往内滑进入网格选 app
            if (st == FIRED) {
                val barW = dpBarW
                val inward = if (side > 0) w - x else x
                // 手指还在条内（宽 16dp + 6dp 容差）才跟字母；
                // 离开条只认「真的在图标上」的悬停，不再改字母
                if (inward <= barW + dpBarW2) {
                    IdxBar.setByY(y.toInt())
                } else {
                    IdxBar.hover(x.toInt(), y.toInt())
                }
                return
            }
            if (st != CAND) return
            val dy = y - y0
            val dx = (x - x0) * side
            val act = dpAct
            // 一旦判为横滑（返回手势），本次手势就永远不再参与
            // 否则用户在返回手势中把手指往上/下带一点，就会误触发引索条
            val adx = Math.abs(dx)
            val ady = Math.abs(dy)
            val horiz = dpHoriz
            if (adx > horiz && adx >= ady) {
                st = NONE
                return
            }
            // MOVE：竖滑超过阈值、且明显比横移更"竖"才算触发
            if (Math.abs(dy) >= act && Math.abs(dy) > Math.abs(dx) * 1.5f) {
                st = FIRED
                firedThisGestureField = true
                if (!IdxBar.isShown()) {
                    open(ctx)
                }
                // 刚呼出就先选中手指当前位置对应的字母
                IdxBar.setByY(y.toInt())
            }
        } catch (t: Throwable) {
            st = NONE
        }
        val dt = android.os.SystemClock.uptimeMillis() - t0
        // 阈值放大到 40ms：以前 6ms 就记一条，而 write 是**写文件**——
        // 拖动时每条 MOVE 都写一次盘，本身就是卡顿的来源。
        if (dt >= 40L) {
            SLog.i("Idx: feed slow ${dt}ms a=$action st=$st")
        }
    }

    private fun open(ctx: android.content.Context) {
        try {
            if (isLandscape(ctx)) {
                // 横屏不启用（第三道保险）
                return
            }
            if (Cfg.idxGameBlock() && Sug.gameOn) {
                SLog.i("Idx: 游戏模式 不呼出")
                return
            }
            // ★ 2817：最近任务（多任务）界面不呼出
            if (Hooks.inRecentsWindow()) {
                SLog.i("Idx: 最近任务界面 不呼出")
                return
            }
            if (!Cfg.idxGlobal() && !isLauncher()) {
                SLog.i("Idx: 仅桌面生效 跳过")
                return
            }
            if (Cfg.idxVib()) {
                FlyH.buzz()
            }
            SLog.i("Idx: 呼出字母引索")
            IdxBar.show(ctx, side)
        } catch (t: Throwable) {
            SLog.e("Idx: 呼出失败", t)
        }
    }

    /** 彻底复位：状态清零 + 收起浮层（开关被关、感应条被删、手势中断都走这里） */
    @JvmStatic
    fun reset() {
        try {
            st = NONE
            firedThisGestureField = false
            // 只有在浮层真的显示（或正等主线程建窗口）时才去 hide：IdxBand.sync 在
            // 「仅在桌面」模式下每次 tick（0.7~1.5s）都会在非桌面进程调到这里，
            // 无条件 hide 会反复建模糊动画/更新窗口，纯属给 system_server 加活。
            if (IdxBar.isShown() || IdxBar.wantShown) {
                IdxBar.hide()
            }
        } catch (_: Throwable) {
        }
    }

    /** 2822：后台线程跑的重活（应用列表预热 / 最近应用 / 分身扫描），忙则跳过 */
    @Volatile
    private var heavyBusy: Boolean = false
    /** 本次 heavyTick 开始的时间（uptimeMillis）：用来发现 heavyBusy 被卡住 */
    @Volatile
    private var heavyAt: Long = 0L
    private var heavyThread: Thread? = null

    /** 重活超过这么久还「忙」就认为卡住了（正常一轮 <200ms，慢的也就 1~2s） */

    @JvmStatic
    fun heavyTick(c: android.content.Context) {
        // 2975：灭屏/锁屏期间不做重活（预热/扫描/刷新最近应用）
        if (Cfg.sleepingNow()) {
            return
        }
        // ★ 2949：heavyBusy 一旦被卡住（线程异常结束/某一步阻塞后没走到复位），
        //   预热、空闲刷新、分身扫描、「最近应用」刷新就**永久停摆**且一声不响
        //   —— 2949 装完实测就撞上过：开机后只有分身扫描（它自己有 25s 自转链）还在跑，
        //   IDxBar 的 idle refresh / 最近应用刷新一次都没有。
        //   这里加「超时复位」：卡住 >15s 就强制放开下一拍，并留一条限流日志。
        if (heavyBusy && android.os.SystemClock.uptimeMillis() - heavyAt > HEAVY_STUCK_MS) {
            SLog.r("IdxHeavyStuck", "Idx: heavyTick 卡住>15s→复位", 5000L)
            heavyBusy = false
        }
        if (heavyBusy) {
            return
        }
        heavyBusy = true
        heavyAt = android.os.SystemClock.uptimeMillis()
        try {
            if (heavyThread == null || !heavyThread!!.isAlive) {
                heavyThread = Thread({
                    try {
                        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                    } catch (_: Throwable) {
                    }
                    // 四件事各自 try：哪一步坏了要能看出来，且不连累后面的步骤
                    try {
                        IdxBar.prewarm(c)
                    } catch (t: Throwable) {
                        SLog.x("IdxHeavyPrewarm", t)
                    }
                    try {
                        IdxBar.refreshIfIdle(c)
                    } catch (t: Throwable) {
                        SLog.x("IdxHeavyIdle", t)
                    }
                    try {
                        FlyH.cloneTick()
                    } catch (t: Throwable) {
                        SLog.x("IdxHeavyClone", t)
                    }
                    try {
                        Tools.refreshRecents(c)
                    } catch (t: Throwable) {
                        SLog.x("IdxHeavyRecents", t)
                    }
                    heavyBusy = false
                }, "Oupao-IdxHeavy")
                heavyThread!!.isDaemon = true
                heavyThread!!.start()
            } else {
                heavyBusy = false
            }
        } catch (t: Throwable) {
            heavyBusy = false
        }
    }

    /** 模块装载时调用：按配置同步边缘感应条 */
    @JvmStatic
    fun start() {
        if (started) {
            return
        }
        started = true
        try {
            // 旋转/分辨率变化：立刻同步感应条（竖屏→横屏要马上撤掉，
            // 否则那 1.5s 的定时同步期间它还挂在那儿吃触摸）
            val cNow = Cfg.sysContext()
            if (cNow != null && !ccReg) {
                ccReg = true
                try {
                    cNow.registerComponentCallbacks(object : android.content.ComponentCallbacks {
                        override fun onConfigurationChanged(cfg: android.content.res.Configuration) {
                            try {
                                IdxBand.sync(Cfg.sysContext())
                                IdxBar.onConfigurationChanged()
                            } catch (_: Throwable) {
                            }
                        }

                        override fun onLowMemory() {
                        }
                    })
                } catch (_: Throwable) {
                }
            }
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            val tick = object : Runnable {
                override fun run() {
                    val c = Cfg.sysContext()
                    // ★ 2949：每一步各自 try —— 以前三件事包在一个大 try 里，
                    //   IdxBand.sync 一抛异常就把后面的 heavyTick（预热/空闲刷新/分身扫描/最近应用）
                    //   全部连带跳过，而且静默；实测开机后出现过「一次都不再刷新」。
                    try {
                        IdxBand.sync(c)
                    } catch (t: Throwable) {
                        SLog.x("IdxBandSync", t)
                    }
                    try {
                        // ★ 2822：预热/刷新要加载上百个应用 + 分组，实测在主线程上造成
                        //   `Slow dispatch took 122ms`（用户反馈卡顿），全部丢到后台线程。
                        if (c != null) heavyTick(c)
                    } catch (t: Throwable) {
                        SLog.x("IdxHeavyTick", t)
                    }
                    try {
                        // 看门狗：手势进行中却已 1.2s 没事件（感应条被删/开关被关/中断）→ 收起
                        if (st != NONE && android.os.SystemClock.uptimeMillis() - lastEventAt > 1200L) {
                            SLog.i("Idx: watchdog reset")
                            reset()
                        }
                        // 顺带驱动分身扫描（内部有 60s 节流，很便宜）。
                        // cloneTick 以前因为 cloneAt 初始为 0 的写法成了死代码，
                        // 没人调用就永远不扫 → 「更多应用」里没有分身应用。
                        // 2822：分身扫描 / 最近应用刷新同样走后台（见 heavyTick）
                    } catch (t: Throwable) {
                        SLog.x("IdxWatchdog", t)
                    }
                    // 「仅在桌面」时要更快地切换感应条，否则切到 app 会残留死区。
                    // 这一句以前在 try 外面：Cfg 读失败（开机早期很常见）就 postDelayed 落空，
                    // 整个定时循环就此永久停摆 → 这里也包进 try，默认 1.5s 继续跑。
                    var next = 1500L
                    try {
                        next = if (!Cfg.idxGlobal()) 700L else 1500L
                    } catch (t: Throwable) {
                        SLog.x("IdxNext", t)
                    }
                    h.postDelayed(this, next)
                }
            }
            h.postDelayed(tick, 2500L)
            SLog.i("Idx: start build=" + BuildConfig.VERSION_NAME + " 感应条同步已启动")
        } catch (t: Throwable) {
            SLog.e("Idx: start 失败", t)
        }
    }

    /** 震动丢到后台线程：避免 VibratorService 的 IPC 阻塞手势处理 */
    @JvmStatic
    fun buzzAsync(level: Int) {
        try {
            EX.execute {
                try {
                    val c = Cfg.sysContext() ?: return@execute
                    val v = c.getSystemService("vibrator") as android.os.Vibrator? ?: return@execute
                    // 换字母的反馈很轻：14ms 一下，不占主线程、不拖慢手势
                    // 3275：振幅跟随系统触感强度
                    val amp = Cfg.sysHapticAmp()
                    v.vibrate(android.os.VibrationEffect.createOneShot(14L, amp))
                } catch (_: Throwable) {
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** 启动应用（app = {tag, label}） */
    @JvmStatic
    fun launch(app: Array<Any?>) {
        try {
            if (app.isEmpty() || app[0] == null) {
                return
            }
            val tag = java.lang.String.valueOf(app[0])
            SLog.i("Idx: 启动 $tag")
            // 4135：桌面呼出全局引索条选应用 = 用户就在桌面上，全屏打开更自然
            // （小窗是"从应用里快速切一个"的语义，桌面场景不需要）。
            if (isLauncher()) {
                IdxBar.launchFullPub(tag!!)
                return
            }
            FlyH.launch(tag!!)
        } catch (t: Throwable) {
            SLog.e("Idx: 启动失败", t)
        }
    }

    /**
     * 前台是不是桌面（取不到就当作不在桌面 —— 宁可不生效，不能误生效）。
     *
     * ⚠️ 这个方法由 {@link IdxBand#sync} 每 700ms（「仅桌面」开启时）调一次，
     * 所以**绝不能在这里打日志**：非桌面时每秒 1.4 条，半小时就把
     * /data/system/oupao.log 刷掉上千行，还会盖掉真正有用的日志。
     * 需要诊断时，临时在这里加一条 {@code SLog.v}（记得用完删）。
     */
    @JvmStatic
    fun isLauncher(): Boolean {
        try {
            // 有焦点的普通窗口就是当前前台：直接判定，不必再走 fgPkg 的
            // ATMS 焦点查询 + taskInfos 全任务枚举（“仅在桌面”模式下每秒都要问一次）。
            val win = Sug.fgPkgWin()
            if (win != null && win.isNotEmpty() && win != "android" &&
                win != BuildConfig.APPLICATION_ID && win != "com.android.systemui"
            ) {
                return isLauncherPkg(win)
            }
            // 桌面上焦点窗口常是 systemui/壁纸，退回到「焦点 root task 的 topActivity」。
            // 这里不再调 fgPkg 的 fgFullAppPkg（那是为了分屏里找全屏 app，每秒一次太贵）；
            // root task 就是焦点任务，它上面是桌面就说明用户确实在桌面。
            val root = Sug.fgPkgRoot()
            if (root != null) {
                return isLauncherPkg(root) || Sug.isHomePkg(root)
            }
            val pkg = Sug.fgPkg() ?: return false
            return isLauncherPkg(pkg)
        } catch (_: Throwable) {
            return false
        }
    }

    private fun isLauncherPkg(pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        return pkg.lowercase().contains("launcher") || pkg.contains("com.android.internal.app")
    }
}
