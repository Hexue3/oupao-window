package com.oupao.wiz

/**
 * 自绘扇形菜单的控制器（跑在 system_server）。
 *
 * 职责：建一个全屏、**不可触摸**的窗口（只负责画），把进度/选中/生命周期管好。
 * 触摸事件仍由角落那个消费型热区窗口（[FlyZone]）提供 —— 它拿得到 MOVE，天然跟手。
 */
class FlyFanH private constructor() {

    companion object {

        @JvmField
        var wm: android.view.WindowManager? = null

        @JvmField
        var fan: FlyFan? = null

        /** 4231：菜单窗口建立时刻（uptimeMillis）。抢流要用它做「show 之后再等一会儿」的门槛，
         *  否则快速滑动时抢流会发生在 show() 之前，把这条手势直接切断（振动+遮罩闪一下）。 */
        @JvmField
        @Volatile
        var showAt: Long = 0L

        @JvmField
        var lp: android.view.WindowManager.LayoutParams? = null

        /** 「背景效果=模糊」时：窗口模糊渐入渐出用（跟 dim 同一个进度） */
        private var fanBlurOn: Boolean = false
        private var fanBlurMaxPx: Int = 0
        private var fanBlurLastPx: Int = -1

        @JvmField
        var ctx: android.content.Context? = null

        @JvmField
        var cornerX: Float = 0.0f

        @JvmField
        var cornerY: Float = 0.0f

        @JvmField
        var rMin: Float = 0.0f

        @JvmField
        var rMax: Float = 0.0f

        @JvmField
        var staying: Boolean = false

        /**
         * 2026-12-02：停留态的**返回手势**回调。
         *
         * 扇区窗口平时是 NOT_FOCUSABLE，系统不把返回事件分发给它（侧滑返回会落到下层 App），
         * 所以「松手不收起」停住之后侧滑返回关不掉菜单。停留期间临时去掉 NOT_FOCUSABLE
         * 并在这个窗口上挂 OnBackInvokedCallback（旧 `FlyH.catcher` 用的就是这套）。
         */
        private var backDis: android.window.OnBackInvokedDispatcher? = null
        private var backCb: android.window.OnBackInvokedCallback? = null

        /** 聚合支付二级扇形：手指在聚合支付图标上停留 0.2s 进入 */
        @JvmField
        var subFan: Boolean = false

        /** 二级菜单刚出现时手指还没动：先不判命中，避免原地松手直接启动最右侧那一项 */
        @JvmField
        var subArmed: Boolean = false

        @JvmField
        var subArmX: Float = 0.0f

        @JvmField
        var subArmY: Float = 0.0f

        @JvmField
        val SUB_ARM_SLOP_DP: Float = 12.0f

        /** 手指正停在聚合支付上等 0.2s：这段时间 HANG_WD 不能把主菜单收掉 */
        @JvmField
        var subHover: Boolean = false

        @JvmField
        var subHoldQueued: Boolean = false

        /** 手指正在往角落回收（p 在减小）→ 不允许选中/触发 */
        @JvmField
        var retracting: Boolean = false

        @JvmField
        val SUB_HOLD_MS: Long = 300L

        @JvmField
        val SUB_AGG: String = "tool#aggregate_payment"

        /**
         * 4125：SUB_HOLD 计时「排一次、不重排」。
         * 以前每次 MOVE 都 removeCallbacks+postDelayed，手指悬在聚合支付上只要有
         * 微动计时就被不断重置 —— 实际要停远超 0.2s 才触发。现在：划进聚合支付
         * 排一次 300ms；期间 MOVE 不重置；划离聚合支付才撤掉。
         */
        @JvmStatic
        private fun holdAgg(onAgg: Boolean) {
            if (subFan) {
                return
            }
            if (onAgg) {
                subHover = true
                if (!subHoldQueued) {
                    subHoldQueued = true
                    AH.postDelayed(SUB_HOLD, SUB_HOLD_MS)
                }
            } else if (subHoldQueued) {
                subHoldQueued = false
                subHover = false
                AH.removeCallbacks(SUB_HOLD)
            }
        }

        // ===== 主环「更多应用」长按 0.7s → 展开内/外环的「更多应用」入口 =====
        @JvmField
        var moreHoldQueued: Boolean = false
        @JvmField
        val MORE_HOLD_MS: Long = 700L

        @JvmStatic
        private fun holdMore(onMore: Boolean) {
            if (subFan) return
            if (onMore) {
                if (!moreHoldQueued) {
                    moreHoldQueued = true
                    AH.postDelayed(MORE_HOLD, MORE_HOLD_MS)
                }
            } else if (moreHoldQueued) {
                moreHoldQueued = false
                AH.removeCallbacks(MORE_HOLD)
            }
        }

        private var moreFadeRun: Runnable? = null
        /** 底层菜单渐隐动画：0~1，约 300ms 平滑过渡（不是瞬间掉下去） */
        private fun animateMoreFade(v: FlyFan, target: Float) {
            moreFadeRun?.let { AH.removeCallbacks(it) }
            val start = v.moreFade
            val t0 = android.os.SystemClock.uptimeMillis()
            val dur = 300L
            val r = object : Runnable {
                override fun run() {
                    if (fan !== v) {
                        moreFadeRun = null
                        return
                    }
                    val t = (((android.os.SystemClock.uptimeMillis() - t0).toFloat()) / dur).coerceIn(0f, 1f)
                    val e = 1.0f - (1.0f - t) * (1.0f - t)
                    v.moreFade = start + (target - start) * e
                    v.invalidate()
                    if (t < 1f) AH.postDelayed(this, 16L) else moreFadeRun = null
                }
            }
            moreFadeRun = r
            AH.post(r)
        }

        @JvmField
        val MORE_HOLD: Runnable = Runnable {
            val v = fan
            moreHoldQueued = false
            if (v == null || subFan || v.pkgs == null) {
                return@Runnable
            }
            val hit = v.hitHover(aLastX, aLastY)
            if (hit < 0 || hit >= v.pkgs!!.size ||
                "@more" != com.oupao.wiz.FlyFan.pkgOf(v.pkgs!![hit])
            ) {
                return@Runnable
            }
            // 向内弹出内环「更多应用」，向外弹出外环「更多应用」
            v.innerPkgs = arrayOf("@more#in")
            v.outerPkgs = arrayOf("@more#out")
            if (v.innerR <= 0f) v.innerR = v.rMax * 0.58f
            if (v.outerR <= 0f) v.outerR = v.rMax * 1.32f
            // 展开后锁定：只能选这两个「更多」气泡，其它图标不可选
            v.overlayOnly = true
            v.sel = -1
            v.invalidate()
            animateMoreFade(v, 1.0f)
            com.oupao.wiz.SLog.i("FlyFanH: 长按更多 → 展开内/外环更多入口")
        }

        @JvmField
        val SUB_HOLD: Runnable = Runnable {
            val v = fan
            if ((v == null) || subFan || (v.pkgs == null)) {
                return@Runnable
            }
            val hit = v.hitHover(aLastX, aLastY)
            if ((hit < 0) || (hit >= v.pkgs!!.size) || SUB_AGG != v.pkgs!![hit]) {
                subHover = false
                subHoldQueued = false
                return@Runnable
            }
            // 不再等主菜单完全展开：用户要的是停留就进二级。
            // 图标位置/透明度由 enterSubFan 重新初始化，和主菜单展开到哪一帧无关。
            subHoldQueued = false
            v.sel = hit
            enterSubFan(v)
            // 0.2s 计时到的时候手指可能已经抬起（side 已复位）：这时没有 UP 再来处理
            // 「未选松手」了，二级菜单会停在不可触摸状态 → 点不到、还能滑到底下的 app。
            // 按开关决定：开 → 直接收；关 → 转停留（可触摸）。
            if (com.oupao.wiz.CornerGesture.side == 0) {
                var stayOff = false
                try {
                    stayOff = com.oupao.wiz.Cfg.flyStayOff()
                } catch (_: Throwable) {
                }
                if (stayOff) {
                    hide()
                } else {
                    stay()
                }
            }
        }

        /** 3445：进入"停留"的时刻 —— 桌面写的 `oupao_away_at` 比它旧就不算（防止刚呼出就被旧手势收掉） */
        @JvmField
        var aStayAt: Long = 0L

        /** 3455：进入停留那一刻是否**已经**在多任务界面（是的话标志位不算数） */
        @JvmField
        var aRecAtStay: Boolean = false

        /**
         * 3248：菜单最后一次收起的时刻。
         *
         * 选中应用的那一下 UP 会同时落进小窗的"扩展可触区"，
         * `Hooks.onOutsideTap` 把它当成"窗外单击"→ 刚开的小窗立刻被关掉。
         * 实测日志：`FlyFanBr: UP … sel=N` → `startZoomWindow` → 同一秒
         * `FlyClose: 窗外单击 -> 关闭小窗`，于是每开一个应用就"开→关"演一遍。
         */
        @JvmField
        @Volatile
        var hideAt: Long = 0L

        // ===== 3418：动效状态（全部只影响绘制，不影响命中） =====
        /** 每图标的选中缩放（选中 1.28 / 未选中 0.96，帧率无关指数逼近） */
        @JvmField
        var aScale: FloatArray? = null

        /** 每图标「焦点不透明度」：选中=1.0，未选中=0.92（轻微后退，突出选中项） */
        @JvmField
        var aFade: FloatArray? = null

        /**
         * 3419：每图标的**出现度**（0 = 还没冒出来，1 = 完全到位）。
         *
         * 由**手指进度 p** 驱动（不是时间）：刚呼出 p≈0.12 时只有 `@more`（三个点），
         * 往外滑越过各自阈值才依次冒出来，滑到最外刚好全部到齐。
         * 另有一层**时间上下限**做保护：即使 p 瞬间跳到 1，也按 i 错峰依次放开，
         * 不会"六个一起糊出来"。
         */
        @JvmField
        var aAppear: FloatArray? = null

        /** 3447：每颗**自己的出场行程**（0..1，与手指位置解耦，保证"从角上飞出来"） */
        @JvmField
        var aTravel: FloatArray? = null

        /** 背景压暗的实际值（跟 p 走 + 指数平滑，不再一呼出就暗） */
        @JvmField
        var aDim: Float = 0.0f

        /** 背景模糊的实际值（跟随菜单展开进度 tS，和 dim 同一平滑系数） */
        @JvmField
        var aBlur: Float = 0.0f

        /** 速度耦合：拖动越快整体略微鼓一下 */
        @JvmField
        var aLean: Float = 0.0f

        @JvmField
        var aLeanTarget: Float = 0.0f

        @JvmField
        var aLastFrame: Long = 0L

        @JvmField
        var aLastX: Float = 0.0f

        @JvmField
        var aLastY: Float = 0.0f

        @JvmField
        var aLastMove: Long = 0L

        @JvmField
        var aTicking: Boolean = false

        /**
         * 3426：**呼出瞬间的手指进度作为基准**（-1 = 还没取）。
         *
         * 手势要先划过 slop 才会建菜单，所以 `show()` 那一刻手指已经离开角落一段距离
         * （实测 p≈0.3~0.4）。如果直接用 p 算位置，图标一露面就在半路 ——
         * 用户："一呼出就是在这个位置，我想的是刚呼出时在角落"。
         * 以这一刻为 0 点：呼出时图标都在角落，继续外划才展开。
         */
        @JvmField
        var aBaseP: Float = 0.0f

        /** 3450：第一帧时刻（时间兜底用） */
        @JvmField
        var aShowAt: Long = 0L

        /**
         * 3429：触顶回弹的弹簧状态。
         * `aBounceX` = 半径偏移（0.05 = 多鼓 5%），`aBounceV` = 它的速度。
         * 触发只在 tS 首次到顶那一下，且**每手势一次**（aBounceDone）。
         */
        @JvmField
        var aBounceX: Float = 0.0f

        @JvmField
        var aBounceV: Float = 0.0f

        @JvmField
        var aBounceDone: Boolean = false

        /**
         * 3428：**「松手收起」模式**（`Cfg.flyStayOff()`=1）。
         *
         * 那个模式下必须一口气划到底、松手菜单就没了（不会停住等你选），
         * 所以出现节奏慢就等于"必须多按住一会儿"，用户说累手。
         * 开启时把展开进度**中段**加速（见 `FAST_MID_BOOST`，3431 起两端不改）。
         */
        @JvmField
        var aFastOpen: Boolean = false

        /** 3436：平滑后的手指速度（px/s），由 move() 更新，供「松手收起」模式做速度跟随 */
        @JvmField
        var aSpeed: Float = 0.0f

        /** 正在播收起动画的那扇菜单（已经从 fan 摘下来，但窗口还没 remove） */
        @JvmField
        var aClosing: FlyFan? = null

        @JvmField
        var aCloseAt: Long = 0L

        @JvmField
        var aCloseAlpha: FloatArray? = null

        /** 收起开始时 dim / 模糊的当前值：从当前值淡出（避免回收一半松手→瞬间闪回满值） */
        @JvmField
        var aCloseDim0: Float = 1.0f

        @JvmField
        var aCloseBlur0: Float = 1.0f

        /** 系统「动画时长缩放」是否为 0（无障碍/开发者选项关动画）→ 全部直出 */
        @JvmField
        var aNoAnim: Boolean = false

        /**
         * 3424：每颗的**出现进度**独立平滑（指数逼近，时间常数 ≈ 1/k）。
         *
         * 为什么不是"整体进度 s 平滑跟随 p"：那样快滑到底时 s 还在追，最后几颗被落在后面
         * （用户实测：滑到最右那颗了，底下几颗还没显示完）。改成每颗各自逼近自己的目标值，
         * 各颗互不拖累，且天然是柔和淡入（不是二值跳变）。
         */
        @JvmField
        val APPEAR_K: Float = 11.0f

        /**
         * 3443：**往外划时的出现系数**（≈24 → τ≈42ms，三帧左右跟上手指）。
         * 3444：34 → 24（用户："整体速度有点过于快了，稍微慢一点"；34 时几乎瞬时）。
         *
         * 为什么要和 APPEAR_K 分开：半径是出现度的三次方，
         * 往外划若还用 11，会出现"趴角落 → 猛冲"的滞后感（用户："呼出没跟随，只有收回跟随"）；
         * 往回划则希望保持柔和淡出，所以只把**上升方向**加速。
         */
        @JvmField
        val APPEAR_K_OUT: Float = 24.0f

        /**
         * 每颗的起跑线间隔在 tick 里按 n 动态算：`(1-APPEAR_SPAN)/(n-1)`。
         * n=6 时是 0.10（与旧版一致）；用户把「聚合支付」也固定进菜单时 n=7，自动收窄。
         */
        /**
         * 每颗淡入所占的**行程宽度**（手指行程，不是时间）。
         * 0.30 → 0.45 → 0.50：用户要「淡入更柔」—— 每颗要走掉一半的滑动行程才算完全显形，
         * 所以手指停在半路时看到的一定是**半透明**的中间态。
         * 3433：配合 STEP 0.10 保持 `5×0.10 + 0.50 = 1.0`（划到底刚好全部展开）。
         */
        @JvmField
        val APPEAR_SPAN: Float = 0.50f

        /**
         * 3425：**起点贴角程度**。出现度 0 时半径 = rMin × 0.25（≈17px），
         * 基本就是压在屏幕那个角上。用户："第一个显示的位置还是太远了，应该更接近角落"。
         */
        @JvmField
        val APPEAR_R_FROM: Float = 0.25f

        /**
         * 3429：**触顶回弹**（气球撞顶）。
         *
         * 用**弹簧**而不是"到点后播正弦"：
         *  - 触发时刻 = 手指划到最外（tS 到 1）的那一帧，此时半径还在长 →
         *    给一个**向外的初速度**，位移从 0 连续地冲到 +7% 再被阻尼拉回。
         *  - 因此没有"停住再弹"的断点（旧实现要等所有图标淡完才起弹，那一段就是停顿）。
         *  - `aBounceDone` 保证**每个手势只弹一次**：以前衰减结束就把标志清掉、
         *    而 tS 还是 1.0 → 下一帧又判定"刚触顶" → 划选应用时整菜单反复弹。
         */
        @JvmField
        val BOUNCE_K: Float = 220.0f

        @JvmField
        val BOUNCE_C: Float = 13.0f

        @JvmField
        val BOUNCE_V0: Float = 2.0f

        /**
         * 3431：「松手收起」模式下的**中段加速系数**（B）。
         * 钟形偏置 `t + B·4t²(1-t)²`：两端位置与速度都不变，中段最多快 ≈1+0.77B。
         */
        @JvmField
        val FAST_MID_BOOST: Float = 0.45f

        /**
         * 3434：**尾段额外增益**（用户追加："把尾段速度也加快一点"）。
         *
         * 上一版尾段刻意保持原样（h(1)=1、h'(1)=1），结果手指要划到最末端才完全展开，
         * 那个模式下（松手就收起）最后一段显得拖。
         * 现在再乘一个 `1 + G·smoothstep(0.25, 0.80, t)` 的增益：
         *  - 起点 w=0 且 w'=0 → **起步手感完全不变**（用户只放开了尾段）
         *  - 越靠后增益越大 → 进展提前到 ~84% 行程就吃满（之后 clamp 在 1）
         */
        @JvmField
        val FAST_TAIL_GAIN: Float = 0.25f

        /**
         * 3436：**速度跟随**（用户："整体速度要跟随手滑动的速度，滑动速度越快呼出越快"）。
         *
         * 「松手收起」模式下，中段/尾段的加速量和每颗的淡入速度都乘以
         * `vf = 手指速度 / SPEED_REF`（限幅 0.55~2.0）：
         *   · 慢划 → vf<1 → 加速量变小，几乎退回线性（看得清一颗颗冒出来）
         *   · 快划 → vf>1 → 加速量变大 + 淡入更快（一口气到位，不拖手）
         * 参考速度取 1600px/s（≈一次利落的中等速度划动），此时各项系数与 3435 完全一致。
         */
        @JvmField
        val SPEED_REF: Float = 1600.0f

        /** 冒出时的起始缩放（3424：0.78 → 0.62 → 3433：0.34，出生时是角上一个小点） */
        @JvmField
        val BLOOM_FROM: Float = 0.34f

        /**
         * 3433：**半径的「起步驻留」**——出现度 ≤ 这个值之前半径不动（就贴在角落）。
         *
         * 用户："刚呼出菜单右边第一个图标冒出来的位置还是太靠外了"。
         * 原因是半径用 `appear³`：出现度 0.5 时已经走了 12.5% 的行程（≈90px），
         * 而这时候图标已经半透明了 —— 眼睛看到的"出生点"就在半路。
         * 现在前 30% 的出现度完全驻留在 `fromR`（≈角上 17px），**先把淡入走完，再往外滑**。
         */
        @JvmField
        val RADIUS_DWELL: Float = 0.15f

        /** dim 跟随 p 的逼近系数（让它比图标稍慢一点，压暗感更"沉"） */
        @JvmField
        val DIM_K: Float = 14.0f

        @JvmField
        val CLOSE_MS: Float = 150.0f

        @JvmField
        val CLOSE_TO: Float = 0.94f

        /** 选中缩放 / 失焦压暗的逼近系数（越大越快；55 ≈ 70ms 到位，45 ≈ 90ms） */
        @JvmField
        val SEL_K: Float = 55.0f

        @JvmField
        val FOCUS_K: Float = 45.0f

        @JvmField
        val AH: android.os.Handler = android.os.Handler(android.os.Looper.getMainLooper())

        @JvmField
        val TICK: Runnable = Runnable {
            tick()
        }

        /**
         * 3444：vsync 对齐的下一帧（拿不到 Choreographer 就退回 16ms 定时）。
         * 每次只挂一个帧回调（`aTicking` 保证重入安全）。
         */
        @JvmField
        val FRAME: android.view.Choreographer.FrameCallback = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(nanos: Long) {
                tick()
            }
        }

        @JvmStatic
        private fun scheduleNextFrame() {
            try {
                android.view.Choreographer.getInstance().postFrameCallback(FRAME)
            } catch (t: Throwable) {
                AH.postDelayed(TICK, 16L)
            }
        }

        @JvmStatic
        private fun animInit(v: FlyFan) {
            val n = if (v == null || v.pkgs == null) 0 else v.pkgs!!.size
            aScale = FloatArray(n)
            aFade = FloatArray(n)
            aAppear = FloatArray(n)
            aTravel = FloatArray(n)
            for (i in 0 until n) {
                aScale!![i] = 1.0f
                aFade!![i] = 1.0f
                aAppear!![i] = 0.0f      // 3419：全部从"还没冒出来"开始
            }
            aLean = 0.0f
            aLeanTarget = 0.0f
            aSpeed = 0.0f                  // 3436：速度跟随从 0 起（第一帧 move 就抬起来）
            aLastFrame = 0L
            aLastMove = 0L
            // 3450：0 点一律由**第一帧**的手指进度决定（见 tick 里的 aBaseP 捕获）。
            //   这里只把它清成 -1：不管 DOWN 点还是 show 时刻都比第一帧更早，
            //   建窗那 100~300ms 里手指已经走出去了，拿它们当 0 点会让第一颗出生在半路。
            aBaseP = -1.0f
            aShowAt = 0L
            aBounceX = 0.0f                // 3429：触顶回弹状态重置
            aBounceV = 0.0f
            aBounceDone = false
            // 3428：「松手收起」模式 → 整体呼出加速（那个模式下必须一口气划到底）
            try {
                aFastOpen = com.oupao.wiz.Cfg.flyStayOff()
            } catch (_: Throwable) {
                aFastOpen = false
            }
            aNoAnim = animDisabled()
            v.iconScale = aScale
            // 3419：首帧 alpha 必须显式给 0（null 会被 drawFan 当成"全不透明"）
            v.iconAlpha = FloatArray(n)
            // 3419：每颗自己的半径 —— 全部从"贴角落"出发，再按各自的出现度往外长
            v.iconR = FloatArray(n)
            for (i in 0 until n) {
                v.iconR!![i] = v.rMin
            }
            aDim = 0.0f
            aBlur = 0.0f
            v.dim = if (aNoAnim) 1.0f else 0.0f
            v.rMul = 1.0f
            v.gscale = 1.0f
        }

        /** 系统是否关掉了窗口动画（设置 → 无障碍 / 开发者选项「动画时长缩放」= 关） */
        @JvmStatic
        private fun animDisabled(): Boolean {
            try {
                val c = com.oupao.wiz.Cfg.sysContext()
                if (c == null) {
                    return false
                }
                return android.provider.Settings.Global.getFloat(
                    c.contentResolver,
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1.0f
                ) <= 0.01f
            } catch (t: Throwable) {
                return false
            }
        }

        @JvmStatic
        private fun kick() {
            if (aTicking) {
                return
            }
            aTicking = true
            aLastFrame = 0L
            AH.post(TICK)
        }

        /** 二级菜单：只更新选中缩放，位置/透明度保持在 enterSubFan 设好的 ring 上 */
        @JvmStatic
        private fun tickSubFan(v: FlyFan) {
            val n = if (v.pkgs == null) 0 else v.pkgs!!.size
            if (n <= 0) {
                return
            }
            if (v.iconScale == null || v.iconScale!!.size != n) {
                v.iconScale = FloatArray(n)
            }
            if (v.iconAlpha == null || v.iconAlpha!!.size != n) {
                v.iconAlpha = FloatArray(n)
            }
            val sel = v.sel
            for (i in 0 until n) {
                v.iconScale!![i] = if (sel < 0) 1.0f else (if (i == sel) 1.28f else 0.96f)
                v.iconAlpha!![i] = 1.0f
            }
            v.dim = 1.0f
            aBlur = 1.0f
            applyFanBlur(v, 1.0f)
            v.gscale = 1.0f
            v.invalidate()
        }

        /** 窗口模糊渐入渐出：用和 dim 相同的进度设 blurBehindRadius（0 时摘掉 FLAG_BLUR_BEHIND）。 */
        @JvmStatic
        private fun applyFanBlur(v: FlyFan?, p: Float) {
            if (!fanBlurOn) return
            val w = wm ?: return
            val l = lp ?: return
            val win = v ?: return
            val k = p.coerceIn(0f, 1f)
            val r = Math.round(fanBlurMaxPx * k)
            if (r == fanBlurLastPx) return
            fanBlurLastPx = r
            try {
                if (k > 0.001f) l.flags = l.flags or 0x4 else l.flags = l.flags and 0x4.inv()
                l.setBlurBehindRadius(r)
                w.updateViewLayout(win, l)
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        private fun tick() {
            val now = android.os.SystemClock.uptimeMillis()
            var dt = if (aLastFrame == 0L) 0.016f else ((now - aLastFrame).toFloat() / 1000.0f)
            if (dt > 0.033f) {
                dt = 0.033f
            }
            aLastFrame = now
            var busy = false

            // ───── ① 打开中的那扇：bloom + 选中焦点 + 速度耦合 ─────
            val v = fan
            if (subFan && v != null) {
                // 二级菜单的图标位置/大小/透明度由 enterSubFan 固定（ring=父图标半径）。
                // 不能继续走主菜单的 bloom/travel：那里按 tS=(p-baseP) 重算，
                // 而 enterSubFan 设的是 p=1/baseP=1 → tS=0，会把 4 颗图标全部缩回角落、
                // 只剩一层 dim 遮罩（用户看到的就是“菜单立刻收回去了，遮罩还在”）。
                tickSubFan(v)
            } else if (v != null && v.pkgs != null) {
                val n = v.pkgs!!.size
                if (aScale == null || aScale!!.size != n) {
                    animInit(v)
                }
                if (v.iconAlpha == null || v.iconAlpha!!.size != n) {
                    v.iconAlpha = FloatArray(n)
                }
                // 3423：dim 也跟着手指 p 走（刚呼出只一点点暗，随展开加深），再做指数平滑
                val dimTarget = if (aNoAnim) 1.0f else Math.min(1.0f, v.p * 1.15f)
                aDim += (dimTarget - aDim) * (if (aNoAnim) 1.0f else (1.0f - Math.exp(-DIM_K.toDouble() * dt.toDouble()).toFloat()))
                v.dim = aDim
                val kSel = if (aNoAnim) 1.0f else (1.0f - Math.exp(-SEL_K.toDouble() * dt.toDouble()).toFloat())
                val kFoc = if (aNoAnim) 1.0f else (1.0f - Math.exp(-FOCUS_K.toDouble() * dt.toDouble()).toFloat())
                // 3450：0 点取**第一帧**的手指进度（不是 DOWN、也不是 show 时刻）。
                //   show() 到第一帧之间要建窗（100~300ms），这期间手指一直在走；
                //   拿 show 时刻当 0 点时，快划会得到 tS≈1 → 第一颗一露面就在弧最外端。
                if (aBaseP < 0.0f && v.p > 0.0f) {
                    aBaseP = Math.min(v.p, 0.75f)
                    aShowAt = now
                }
                var span = 1.0f - Math.max(aBaseP, 0.0f)
                if (span < 0.02f) {
                    span = 0.02f
                }
                var tS = if (aBaseP < 0.0f) 0.0f else (v.p - aBaseP) / span
                if (tS < 0.0f) {
                    tS = 0.0f
                } else if (tS > 1.0f) {
                    tS = 1.0f
                }
                // 3450：时间兜底 —— 手指停在原地时也要让第一颗冒出来（否则菜单只是"压暗"）。
                //   150ms 内把 tS 顶到 0.15，之后完全由手指位置决定。
                if (aShowAt > 0L) {
                    var tTime = (now - aShowAt).toFloat() * 0.001f
                    if (tTime > 0.15f) {
                        tTime = 0.15f
                    }
                    if (tS < tTime) {
                        tS = tTime
                    }
                }
                // 3434：「松手收起」模式 → **中段 + 尾段**加速，只有**起点**保持原样。
                //
                //   中段：钟形偏置 `t + B·4t²(1-t)²`（两端位置/斜率都不变）
                //   尾段：再乘 `1 + G·smoothstep(0.25, 0.80, t)`
                //         · 起点 w=0 且 w'=0 → 起步斜率依旧是 1（用户只要加快尾段）
                //         · 后段增益最大 → 行程到 ~84% 就吃满 1.0，剩下 16% 不用再划
                //
                //   为什么不是"提高末端斜率"：曲线要始终在 t 之上（整体更快）又必须落在 (1,1)，
                //   数学上末端斜率只能 ≤1；所以"尾段更快"只能表现为**提前到顶**。
                // 3439：速度跟随系数 **两种模式都生效**（用户："你只改了收回那边的速度跟随，
                //   没改呼出时的" —— 上一版只在 aFastOpen 里算，停留模式完全没跟随）。
                // vf=1 ≈ 参考速度 1600px/s；慢划 <1、快划 >1。
                var vf = aSpeed / SPEED_REF
                if (vf < 0.55f) {
                    vf = 0.55f
                } else if (vf > 2.0f) {
                    vf = 2.0f
                }
                // 3442：**呼出时的速度跟随**（两种模式都生效）。
                //   之前只把"淡入速度"跟手速绑了，行程本身还是纯位置驱动，
                //   于是手划得再快也感觉不到"呼出更快"（用户连着两次提这条）。
                //   vf=1 不动；vf=2 → 行程 ×1.3（77% 行程就完全展开）。
                // 3444：手速对**行程**的加成 0.30 → 0.20（用户："整体速度有点过于快了，稍微慢一点"）
                if ((tS > 0.0f) && (tS < 1.0f) && (vf > 1.05f)) {
                    tS = Math.min(1.0f, tS * (1.0f + (0.20f * (vf - 1.0f))))
                }
                if (aFastOpen && (tS > 0.0f) && (tS < 1.0f)) {
                    var t = tS
                    val u = 1.0f - t
                    val mid = (FAST_MID_BOOST * vf) * 4.0f * t * t * u * u
                    var w = (t - 0.25f) / 0.55f
                    if (w < 0.0f) {
                        w = 0.0f
                    } else if (w > 1.0f) {
                        w = 1.0f
                    }
                    w = w * w * (3.0f - (2.0f * w))                 // smoothstep
                    t = (t + mid) * (1.0f + ((FAST_TAIL_GAIN * vf) * w))
                    if (t > 1.0f) {
                        t = 1.0f
                    }
                    tS = t
                }
                // 模糊跟随菜单展开进度 tS（和图标/压暗同一条进度）：展开到哪、模糊到哪；
                // 往回拖/回过也随 tS 退（不再用独立的时间常数自己慢慢涨）。
                val blurTarget = Math.min(1.0f, tS * 1.15f)
                aBlur += (blurTarget - aBlur) * (if (aNoAnim) 1.0f else (1.0f - Math.exp(-DIM_K.toDouble() * dt.toDouble()).toFloat()))
                applyFanBlur(v, aBlur)
                if (Math.abs(blurTarget - aBlur) > 0.003f) busy = true
                // 3431：**触顶回弹**。
                //   两个必要条件，缺一个就会"看起来不会回弹"：
                //     ① tS ≥ 0.99 —— 原来要 0.999，而 progressOf 只有在手指离角
                //        ≥ rMax·0.5 时才正好等于 1.0，差一点就永远不触发；
                //     ② **所有图标都到位**（minAppear ≥ 0.95）—— 否则手指划满那一刻
                //        图标还在淡入/半径还在长，回弹被生长掩盖（用户在拖动中就"用完"了
                //        这一次弹的机会，松手停留时反而没得弹）。
                //   aBounceDone 只在 tS<0.90（手指退回）时复位 → 每手势绝对只弹一次。
                var minAppear = 1.0f
                for (i in 0 until n) {
                    if (aAppear!![i] < minAppear) {
                        minAppear = aAppear!![i]
                    }
                }
                // 3455：**快划保持现在的幅度，慢划更小**
                //   （用户："保留现在的快速滑动回弹幅度，然后改滑的慢时回弹的幅度就更小"）。
                //   梯度因此和 3452~3454 相反：慢划最小、快划保持 3453 的 ×0.40（等效 V0≈0.80）。
                //     ≤600px/s（慢划）→ ×0.28（等效 0.56，峰值 ≈2%）
                //     ≥1500px/s（快划）→ ×0.40（等效 0.80，与现在一致）
                val sp0 = aSpeed
                var bw = (sp0 - 600.0f) / 900.0f
                if (bw < 0.0f) {
                    bw = 0.0f
                } else if (bw > 1.0f) {
                    bw = 1.0f
                }
                val bScale = 0.28f + (0.12f * bw)
                if (tS >= 0.99f) {
                    if (!aBounceDone && (minAppear >= 0.95f)) {
                        aBounceDone = true
                        aBounceV = BOUNCE_V0 * bScale
                        com.oupao.wiz.SLog.i(
                            "FlyFanH: 触顶回弹 tS=" + Math.round(tS * 1000) / 1000.0f +
                                " minAppear=" + Math.round(minAppear * 100) / 100.0f +
                                " sp=" + aSpeed.toInt() + " b=" + (Math.round(bScale * 100) / 100.0f)
                        )
                    }
                } else if ((tS >= 0.94f) && (minAppear >= 0.95f) &&
                    ((now - aLastMove) > 180L) && !aBounceDone
                ) {
                    // 3431b：手指没划到 100% 就停住了（大多数人不会正好划满）——
                    //   只要"图标已全出现 + 位置已到 94% 以上 + 手指停住 180ms"，
                    //   也认作触顶。否则"完全展开"永远等不到那一下回弹。
                    aBounceDone = true
                    aBounceV = BOUNCE_V0 * bScale
                    com.oupao.wiz.SLog.i(
                        "FlyFanH: 触顶回弹(停住) tS=" + Math.round(tS * 1000) / 1000.0f +
                            " minAppear=" + Math.round(minAppear * 100) / 100.0f +
                            " sp=" + aSpeed.toInt() + " b=" + (Math.round(bScale * 100) / 100.0f)
                    )
                } else if (tS < 0.90f) {
                    aBounceDone = false
                    aBounceX = 0.0f
                    aBounceV = 0.0f
                }
                if ((aBounceX != 0.0f) || (aBounceV != 0.0f)) {
                    if (aNoAnim) {
                        aBounceX = 0.0f
                        aBounceV = 0.0f
                    } else {
                        // 半隐式欧拉（dt 已限幅 33ms，稳定）
                        val pv = aBounceV
                        aBounceV += ((-BOUNCE_K * aBounceX) - (BOUNCE_C * aBounceV)) * dt
                        aBounceX += aBounceV * dt
                        if ((pv > 0.0f) && (aBounceV <= 0.0f)) {
                            // 3432：峰值诊断（每次回弹只一行）—— 用来核对"到底鼓了多少"
                            com.oupao.wiz.SLog.i("FlyFanH: 回弹峰值 x=" + (Math.round(aBounceX * 1000) / 1000.0f))
                        }
                        if ((Math.abs(aBounceX) < 0.0008f) && (Math.abs(aBounceV) < 0.01f)) {
                            aBounceX = 0.0f
                            aBounceV = 0.0f
                        } else {
                            busy = true
                        }
                    }
                }
                val bounce = 1.0f + aBounceX
                // 3424：每颗**各自**指数逼近（不再整体平滑跟随）——
                //   快滑到底时各颗互不拖累，不会"滑到最右那颗了、底下几颗还没显示完"。
                // 3439：淡入速度也跟手速走（两种模式都生效）：滑得快 → 每颗更快追上目标出现度，
                //   整片扇形一口气展开；滑得慢 → 更慢更细。
                // 3443：**快出慢回**（非对称平滑）。
                //   原来"出现"和"收回"用同一个系数：往外划时 aAppear 慢半拍，而半径是它的三次方
                //   → 观感是"先趴角落、后猛冲"，看着完全不跟手；往回划时三次方塌得很快 → 反而跟手。
                //   用户实测："只有往角落里收回菜单的速度跟随，呼出没跟随"。
                //   现在：raw>appear（往外划）用 APPEAR_K_OUT（τ≈30ms，≈2 帧），
                //        raw<appear（往回划）保持 APPEAR_K（τ≈90ms，柔和淡出）。
                val kApp = if (aNoAnim) 1.0f else (1.0f - Math.exp(-(APPEAR_K * (0.70f + (0.30f * vf))).toDouble() * dt.toDouble()).toFloat())
                val kAppOut = if (aNoAnim) 1.0f else (1.0f - Math.exp(-(APPEAR_K_OUT * (0.80f + (0.20f * vf))).toDouble() * dt.toDouble()).toFloat())
                val sel = v.sel
                val step = if (n > 1) ((1.0f - APPEAR_SPAN) / (n - 1).toFloat()) else 0.0f
                for (i in 0 until n) {
                    // ── 出现 = f(手指归一化进度 s)，不是时间轴。
                    //   **顺序：从靠近屏幕外缘的那颗开始**（右侧呼出 = 弧上角度最大、
                    //   离右边缘最近的那颗），依次往里。
                    //   每颗在 APPEAR_SPAN(0.45) 的行程里连续 0→1，且相邻重叠很大 →
                    //   淡入柔和；手指停半路 → 半透明；往回划 → 已出来的淡回去。
                    var raw = (tS - (((n - 1) - i).toFloat() * step)) / APPEAR_SPAN
                    if (raw < 0.0f) {
                        raw = 0.0f
                    } else if (raw > 1.0f) {
                        raw = 1.0f
                    }
                    aAppear!![i] += (raw - aAppear!![i]) * (if (raw > aAppear!![i]) kAppOut else kApp)
                    if (Math.abs(raw - aAppear!![i]) > 0.003f) {
                        busy = true
                    } else {
                        aAppear!![i] = raw
                    }
                    val on = (i == sel)
                    val boost = if (com.oupao.wiz.FanAdv.enabled()) (com.oupao.wiz.FanAdv.loadSnapshot().selBoostPct / 100f) else 1.28f
                    val tScale = if (sel < 0) 1.0f else (if (on) boost else 0.96f)
                    aScale!![i] += (tScale - aScale!![i]) * kSel
                    if (Math.abs(tScale - aScale!![i]) > 0.003f) {
                        busy = true
                    } else {
                        aScale!![i] = tScale
                    }
                    val tFade = if (sel < 0) 1.0f else (if (on) 1.0f else 0.92f)
                    aFade!![i] += (tFade - aFade!![i]) * kFoc
                    if (Math.abs(tFade - aFade!![i]) > 0.003f) {
                        busy = true
                    } else {
                        aFade!![i] = tFade
                    }
                    v.iconScale!![i] = aScale!![i] * (BLOOM_FROM + ((1.0f - BLOOM_FROM) * aAppear!![i]))
                    // 3424：**起点更贴角** —— 出现度 0 时半径只有 rMin 的 45%（≈31px，
                    // 3426：**目标半径也用归一化后的 tS**（不是原始 p）。
                    //   原来用 p：而 p 起步就是 0.12、手指一动就 0.5+，所以第一颗一露头目标
                    //   就已经在半路（用户："一呼出就是在这个位置，我想的是刚呼出时在角落"）。
                    //   现在 p=0.12（刚呼出）→ tS=0 → targetR = rMin（角落），
                    //   手指划到底才长到 rMax。
                    if (v.iconR == null || v.iconR!!.size != n) {
                        v.iconR = FloatArray(n)
                    }
                    val ringR = if (v.targetR != null && i < v.targetR!!.size) v.targetR!![i] else v.rMax
                    val targetR = v.rMin + ((ringR - v.rMin) * tS)
                    val fromR = v.rMin * APPEAR_R_FROM
                    // 3433：**先淡入、后位移**（前 RADIUS_DWELL 完全不动 → 出生在角上）。
                    // 3443：**驻留之后的行程改成线性**（原来是三次方）——
                    //   三次方让图标前 2/3 的行程里几乎不动，最后猛冲，看起来"不跟手"。
                    //   现在手划多少，图标就走多少。
                    var tr = (aAppear!![i] - RADIUS_DWELL) / (1.0f - RADIUS_DWELL)
                    if (tr < 0.0f) {
                        tr = 0.0f
                    } else if (tr > 1.0f) {
                        tr = 1.0f
                    }
                    val er = tr
                    // 3448：**只限速、不做指数追踪**（3447 用 τ=110ms 追踪 → 慢划也一直拖尾，不跟手）。
                    //   向外每帧最多走 `TRAVEL_STEP`：只在"菜单刚建好、目标一下跳到 1"时生效
                    //   （建窗要 100~300ms，快划时建好那一刻 `tS` 已经≈1，否则第一颗 150ms 就冲到
                    //   600px，眼睛抓到的是"半路出现"）。慢划时单帧变化远小于这个值 → 完全跟手。
                    //   往回缩**不限速** → 保持原来"一收就跟着回"的手感。
                    if (aTravel == null || aTravel!!.size != n) {
                        aTravel = FloatArray(n)
                    }
                    var dTr = er - aTravel!![i]
                    // 3450：速率 4.5 → 10.0/秒（≈100ms 走完全程）。
                    //   4.5 时快划明显"追不上手指"（用户："快速往外划的时候还是不跟手"）。
                    val stepTr = if (aNoAnim) 1.0f else Math.min(0.5f, 10.0f * dt)
                    if (dTr > stepTr) {
                        dTr = stepTr               // 只削"向外冲"的那一下
                    }
                    aTravel!![i] += dTr
                    if (Math.abs(er - aTravel!![i]) > 0.004f) {
                        busy = true
                    }
                    val trav = aTravel!![i]
                    v.iconR!![i] = fromR + ((targetR - fromR) * trav)
                    // 3428：触顶回弹（只乘在半径上，命中位置跟着走，观感一致）
                    v.iconR!![i] *= bounce
                    // 3446：透明度**跟着出场行程走**（用户："要展开三分之二后模糊才完全消失"）。
                    //   0.62 之前保持"发虚"（平方缓入），过了 ≈2/3 才完全实。
                    var soft = trav / 0.62f
                    if (soft > 1.0f) {
                        soft = 1.0f
                    }
                    soft = soft * soft
                    v.iconAlpha!![i] = soft * aFade!![i]
                }
                // 3444：**删掉逐帧的 geo 诊断日志**。
                //   它每帧都拼字符串 + `iconRInt()` 新建 int[] + `Arrays.toString()`
                //   （限流只挡了"写文件"，参数早就造出来了）——
                //   60fps 下就是持续分配/GC，正是"呼出收回掉帧"的一个来源。
                // 速度耦合：拖得越快整体微微鼓一下（手感受限 2%，克制）
                val k = 1.0f - Math.exp(-12.0 * dt.toDouble()).toFloat()
                aLean += (aLeanTarget - aLean) * k
                if (Math.abs(aLeanTarget - aLean) > 0.0015f) {
                    busy = true
                }
                // 3431：回弹同时作用在**半径**（整条弧往外鼓）和**图标尺寸**（略微膨胀）；
                //   只推半径时观感像"散开"，带上尺寸才有"整块撞了一下"的弹性。
                //   3432：尺寸取 0.7 倍幅度（12% 全量会让图标看着"跳大小"）。
                v.gscale = (1.0f + aLean) * (1.0f + (aBounceX * 0.7f))
                v.invalidate()
            }

            // ───── ② 收起中的那扇：150ms ease-in 淡出 + 缩回角落，结束后 removeView ─────
            val cl = aClosing
            if (cl != null) {
                if (aNoAnim) {
                    removeClosing()
                } else {
                    val ct = (now - aCloseAt).toFloat() / CLOSE_MS
                    if (ct >= 1.0f) {
                        removeClosing()
                    } else {
                        val e = ct * ct                     // ease-in：慢起快走
                        if ((cl.iconAlpha != null) && (aCloseAlpha != null)) {
                            val n = Math.min(cl.iconAlpha!!.size, aCloseAlpha!!.size)
                            for (i in 0 until n) {
                                cl.iconAlpha!![i] = aCloseAlpha!![i] * (1.0f - e)
                            }
                        }
                        cl.dim = aCloseDim0 * (1.0f - e)
                        applyFanBlur(cl, aCloseBlur0 * (1.0f - e))
                        cl.rMul = 1.0f - ((1.0f - CLOSE_TO) * e)
                        cl.invalidate()
                        busy = true
                    }
                }
            }

            if (busy || ((android.os.SystemClock.uptimeMillis() - aLastMove) < 400L)) {
                // 3444：**改成 vsync 对齐**（Choreographer）。原来是固定 16ms 的 postDelayed，
                //   在 system_server 主线程上很容易和 WMS/AMS 的事务挤在一起 →
                //   连掉两帧（用户："呼出收回动画有点掉帧"）。拿不到就退回原来的定时。
                scheduleNextFrame()
            } else {
                aTicking = false
                try {
                    android.view.Choreographer.getInstance().removeFrameCallback(FRAME)
                } catch (_: Throwable) {
                }
            }
        }

        /**
         * 3424：扇形是否**已经真正完全展开**（所有图标都显形了）。
         *
         * 命中判定的闸门：不满这个条件时 `sel` 恒为 -1 → 不会振动、松手也不会启动，
         * 避免"快速呼出时手指正好压在还没冒出来的图标上"造成误触。
         */
        @JvmStatic
        fun fullyAppeared(): Boolean {
            val v = fan
            if ((v == null) || (v.pkgs == null)) {
                return false
            }
            if (aAppear == null || aAppear!!.size != v.pkgs!!.size) {
                return false
            }
            if (v.p < 0.995f) {
                return false
            }
            for (i in aAppear!!.indices) {
                if (aAppear!![i] < 0.98f) {
                    return false
                }
            }
            return true
        }

        /**
         * 406x：**短划呼出也要能选中**。
         *
         * `fullyAppeared()` 要求 `v.p >= 0.995`（手指几乎划满整条弧），但用户短划一下把菜单叫出来时
         * p 可能只有 0.4~0.7 → `sel` 恒为 -1，表现就是"菜单出来了、怎么划都选不中，要重新划一次"。
         * 这里放宽：菜单已显示 ≥120ms 且图标基本成形（aAppear≥0.55）就按当前几何命中；
         * 120ms 内仍走严格闸门，避免"快速呼出时手指正好压在还没冒出来的图标上"的误触。
         */
        @JvmStatic
        fun selectableNow(): Boolean {
            if (retracting) return false
            // 已停留：菜单停住，允许显式点选
            if (staying) return true
            val v = fan
            if ((v == null) || (v.pkgs == null)) return false
            // 4268：呼出中也放宽 —— 菜单显示满 120ms、p≥0.95、图标出现度≥0.55 就允许选中。
            //   原来要求"所有图标 aAppear≥0.9"（≈完全长开），短划/快速呼出时迟迟选不中，
            //   用户感受就是"滑着滑着没反应（假死）"。
            if (android.os.SystemClock.uptimeMillis() - showAt < 120L) return false
            if (v.p < 0.95f) return false
            if ((aAppear == null) || (aAppear!!.size != v.pkgs!!.size)) return false
            for (i in aAppear!!.indices) {
                if (aAppear!![i] < 0.55f) return false
            }
            return true
        }

        /** 收起动画结束：真正把窗口摘掉 */
        @JvmStatic
        private fun removeClosing() {
            val cl = aClosing
            aClosing = null
            aCloseAlpha = null
            aCloseAt = 0L
            if ((cl != null) && (wm != null)) {
                try {
                    wm!!.removeView(cl)
                } catch (_: Throwable) {
                }
            }
            try {
                com.oupao.wiz.NavPill.requestShow()
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun alive(): Boolean {
            return fan != null
        }

        /**
         * ★ 2778：扇形半径的**唯一真值来源**（真菜单和设置页的预览都走这里）。
         *
         * 之前两处各写一套：FlyFanH 用 `160dp × 扇区%`，而设置页的紫色预览（FlyPrev）用的是
         * `200dp × 扇区% + 36dp×1.3/2` —— 预览比真菜单大约 1.4 倍，
         * 用户看到的就是"我设的扇区大小和实际的不一致"。
         */
        /**
         * ★ 2800：扇区半径基准 **160dp → 176dp**（= +10%）。
         * 用户："把扇区大小 110% 的值改为 100%，现在 100% 还是有点小" ——
         * 即让滑块 100% 画出来 = 改之前 110% 的大小。仍然是严格线性。
         */
        @JvmField
        val R_BASE_DP: Float = 176.0f

        @JvmField
        val R_MIN_DP: Float = 19.8f

        @JvmStatic
        fun fanRadiusPx(c: android.content.Context, scalePct: Int): Float {
            val dm = c.resources.displayMetrics
            val pct = if (scalePct < 10) 100 else scalePct
            var r = R_BASE_DP * dm.density * (pct.toFloat() / 100.0f)
            val limit = 0.95f * Math.min(dm.widthPixels.toFloat(), dm.heightPixels.toFloat())
            if (r > limit) {
                r = limit
            }
            return r
        }

        /**
         * ★ 2790：图标直径 = **绝对 dp**，和「扇区大小」彻底解绑。
         *
         * 之前它是由"弧上相邻间距"推出来的（`spacing × 0.88 × 0.9`），于是改扇区→间距变→图标跟着变，
         * 用户明确要求"两个滑块不要绑定"。
         * 现在：`直径 = 32.7dp × density × 图标%`，只跟「图标大小」有关。
         *   32.7dp 是让「扇区 100% + 图标 100%」的观感和改之前一致（=114px @density 3.5）。
         */
        @JvmField
        val ICON_BASE_DP: Float = 32.7f * 1.1f

        @JvmStatic
        fun fanIconPx(c: android.content.Context, iconPct: Int): Float {
            val pct = if (iconPct < 10) 100 else iconPct
            val d = c.resources.displayMetrics.density
            return ICON_BASE_DP * d * (pct.toFloat() / 100.0f)
        }

        /** 同上，用当前保存的「扇区大小」 */
        @JvmStatic
        fun fanRadiusPx(c: android.content.Context): Float {
            var pct = 100
            try {
                pct = com.oupao.wiz.Cfg.flyScale()
            } catch (_: Throwable) {
            }
            return fanRadiusPx(c, pct)
        }

        /** 手指到角的距离 → 0~1 进度 */
        @JvmStatic
        fun progressOf(x: Float, y: Float): Float {
            val dx = Math.abs((x - cornerX).toDouble()).toFloat()
            val dy = Math.abs((y - cornerY).toDouble()).toFloat()
            val d = Math.sqrt((dx * dx + dy * dy).toDouble()).toFloat()
            // 2751：菜单**一出来就基本是完整扇形**（起手 0.55），再随手指长到 1.0。
            //   之前 p 从 0 起，用户划不到 rMax*0.8 就一直是"半残"的扇形。
            var k = d / Math.max(1.0f, rMax * 0.5f)
            if (k < 0.0f) {
                k = 0.0f
            }
            if (k > 1.0f) {
                k = 1.0f
            }
            return 0.12f + (0.88f * k)   // 2760：刚呼出时几乎是贴在角落的小弧，随手指长大
        }

        /** 建立（或复用）绘制窗口 */
        @JvmStatic
        fun show(c: android.content.Context, side: Int) {
            show(c, side, Float.NaN, Float.NaN)
        }

        /**
         * @param x,y 呼出这一刻的手指位置（3433）。不知道时传 NaN，退回「DOWN 点」基准。
         */
        @JvmStatic
        fun show(c: android.content.Context, side: Int, x: Float, y: Float) {
            try {
                // 4013：锁屏中（含刚解锁、锁屏还没收起的那段）不呼出菜单 —— 所有入口统一在这里拦
                if (com.oupao.wiz.Guard.keyguardLocked()) {
                    com.oupao.wiz.SLog.r("r-fan-kg", "FlyFanH: 锁屏中 不呼出", 1000L)
                    return
                }
                // 3501：最后一道闸——任何路径在输入法打开时都不许建菜单。
                //   FlyFanBr 已在 DOWN 拦过；这里防止旧路径/停留态/其他调用方绕过。
                if (com.oupao.wiz.Hooks.imeShown()) {
                    com.oupao.wiz.SLog.r("r-fan-ime", "FlyFanH: 输入法打开 不呼出", 1000L)
                    return
                }
                if (fan != null) {
                    // 3430：**菜单还开着（停留等选择）时，不允许重新呼出**。
                    //   以前这里会把 staying 清掉、把窗口改回 NOT_TOUCHABLE，
                    //   于是"再划一次角落"又把这扇菜单拖着走（用户说的"重新呼出"）。
                    //   现在：停留状态直接忽略新手势，别再动它 —— 要关它请点空白处/上滑。
                    if (staying) {
                        return
                    }
                    // 非停留（还在划选手势中）→ 保持原行为：回到普通状态
                    setTouchable(false)
                    return
                }
                // 4739：菜单确实要呼出了 → 后台预热「更多应用」的全部应用列表。
                //   冷启动时 buildContent 里才第一次枚举 PackageManager 会卡几百毫秒，
                //   正好落在面板出场那一下（用户："时间久了呼出一次会卡一下、动效丢失"）。
                runCatching { com.oupao.wiz.Pins.prewarmApps(com.oupao.wiz.Cfg.sysContext() ?: c) }
                // 3418：上一扇还在退场 → 立刻摘掉，别让两扇叠在一起
                if (aClosing != null) {                    removeClosing()
                }
                subFan = false
                subHover = false
                subArmed = false
                subHoldQueued = false
                AH.removeCallbacks(SUB_HOLD)
                moreHoldQueued = false
                AH.removeCallbacks(MORE_HOLD)
                retracting = false
                val base = if (c != null) c else com.oupao.wiz.Cfg.sysContext()
                if (base == null) {
                    return
                }
                ctx = base
                wm = base.getSystemService("window") as android.view.WindowManager
                if (wm == null) {
                    return
                }
                val dm = base.resources.displayMetrics
                val density = dm.density
                // ★ 2776：「扇区大小」滑块（flyScale 80~120%）真正接上 —— 之前这里是写死的 18dp/160dp，
                //   滑块只影响 FlyPrev 的预览，真菜单一点没变（用户报的就是这个）。
                var scalePct = 100
                try {
                    scalePct = com.oupao.wiz.FanAdv.scalePct()
                } catch (_: Throwable) {
                }
                if (scalePct < 10) {
                    scalePct = 100
                }
                val sk = scalePct.toFloat() / 100.0f
                rMin = R_MIN_DP * density * sk      // 起手小弧（贴着角）
                rMax = fanRadiusPx(base, scalePct)  // 满展开半径（与设置页预览同一公式）
                // 张角 / 展开朝向（默认 74°、居中 → 8°~82°，与旧版一致）
                try {
                    val span = com.oupao.wiz.FanAdv.angleDeg().toFloat()
                    val dir = com.oupao.wiz.FanAdv.dirDeg().toFloat()
                    com.oupao.wiz.FlyFan.arcSpanDeg = span
                    com.oupao.wiz.FlyFan.arcStartDeg = 45.0f - span * 0.5f + dir
                } catch (_: Throwable) {
                }

                try {
                    if (com.oupao.wiz.FlyH.win != null) {
                        com.oupao.wiz.FlyH.hide()
                    }
                } catch (_: Throwable) {
                }
                // 独立两侧：主环数据走 Cfg.fanPins() → Pins.curSide，必须按本次呼出侧更新；
                // 内/外环用的是显式 side，只有主环和随后打开的「更多应用」面板会受影响。
                if (side == 1 || side == 2) com.oupao.wiz.Pins.curSide = side
                val v = FlyFan(base)
                v.side = side
                // 3997：横屏时按呼出的角落决定小窗开在左还是右（只影响随后这一次开窗）
                com.oupao.wiz.FlySideLaunch.armSide(side)
                v.rMin = rMin
                v.rMax = rMax
                // ★ 2776：「图标大小」滑块（iconSize 80~120%）真正接上。
                //   原来把百分比当成 dp 用（iconSize=100 → 100dp = 350px），再被下面的 cap 一压，
                //   100% 和 120% 都被压成同一个值 → 滑块看着"完全没反应"。
                //   现在：100% = 弧上相邻间距的 0.88 倍（也就是原来看到的那个大小），
                //         滑块在这个格子上等比缩放，硬上限 1.02×间距（只挡"糊成一坨"）。
                var iconPct = 100
                try {
                    iconPct = com.oupao.wiz.FanAdv.iconPct()
                } catch (_: Throwable) {
                }
                if (iconPct < 10) {
                    iconPct = 100
                }
                // 2778：上限（0.95×短边）已经在 fanRadiusPx() 里做了，这里不再重复封顶。
                // 2779：图标尺寸走 fanIconPx()，和设置页预览同一个公式。
                // 三环列表统一走 menuListsFor（真菜单、屏幕试看、高级设置画布三方同源）
                com.oupao.wiz.FanAdv.invalidate()
                val advOn = com.oupao.wiz.FanAdv.enabled()
                v.iconPx = fanIconPx(base, iconPct)
                if (advOn) {
                    // 高级模式：真菜单、屏幕试看、高级设置画布统一走 FanAdv.buildMenuItems，保证槽位 key/序号/总数完全一致
                    val items = com.oupao.wiz.FanAdv.buildMenuItems(base, side, com.oupao.wiz.FanAdv.loadSnapshot())
                    fillFlyFanFromAdvItems(v, items, rMin, rMax)
                } else {
                    val lists = menuListsFor(base, side)
                    val inList = lists.first
                    val mainListArr = lists.second.toTypedArray()
                    val outList = lists.third
                    val mainN0 = mainListArr.size
                    if (mainN0 > 6) {
                        v.iconPx *= (6.0f / mainN0)
                    }
                    try {
                        val gapIn = rMax * (com.oupao.wiz.FanAdv.gapInPct().toFloat() / 100.0f)
                        val gapOut = rMax * (com.oupao.wiz.FanAdv.gapOutPct().toFloat() / 100.0f)
                        val inR = (rMax - gapIn).coerceAtLeast(rMin)
                        val outR = rMax + gapOut
                        val mainList = mainListArr.toList()
                        val merged = java.util.ArrayList<String>(inList.size + mainList.size + outList.size)
                        merged.addAll(inList)
                        merged.addAll(mainList)
                        merged.addAll(outList)
                        v.pkgs = merged.toTypedArray()
                        val sz = merged.size
                        val rn = IntArray(sz)
                        val ridx = IntArray(sz)
                        val tr = FloatArray(sz)
                        val itemRings = IntArray(sz)
                        var k = 0
                        for (j in inList.indices) {
                            rn[k] = inList.size; ridx[k] = j; tr[k] = inR; itemRings[k] = 1; k++
                        }
                        for (j in mainList.indices) {
                            rn[k] = mainN0; ridx[k] = j; tr[k] = rMax; itemRings[k] = 0; k++
                        }
                        for (j in outList.indices) {
                            rn[k] = outList.size; ridx[k] = j; tr[k] = outR; itemRings[k] = 2; k++
                        }
                        v.ringN = rn
                        v.ringIdx = ridx
                        v.targetR = tr
                        v.itemRings = itemRings
                        v.innerR = inR
                        v.outerR = outR
                        v.innerPkgs = null
                        v.outerPkgs = null
                    } catch (_: Throwable) {
                        v.pkgs = mainListArr
                    }
                }

                com.oupao.wiz.SLog.i(
                    "FlyFanH: iconPx=" + v.iconPx.toInt() + " rMax=" + rMax.toInt() +
                        " rMin=" + rMin.toInt() + " scale=" + scalePct + "% icon=" + iconPct + "%"
                )
                animInit(v)
                // ★ 2783：把"固定应用列表"快照写进 Settings.Global。
                //   设置页的预览跑在 App 进程，读不到 /data/system/oupao_cfg（权限），
                //   所以以前预览里 pins 是空的（只剩一个 @more）→ 预览画不出图标。
                try {
                    val sb = StringBuilder()
                    for (i in v.pkgs!!.indices) {
                        if ("@more" == com.oupao.wiz.FlyFan.pkgOf(v.pkgs!![i])) {
                            continue
                        }
                        if (sb.length > 0) {
                            sb.append(';')
                        }
                        sb.append(v.pkgs!![i])
                    }
                    val snap = sb.toString()
                    // 3792：内容没变就不要每次呼出都写一把 Settings.Global（开机阶段 binder 很贵）
                    if (snap != lastPinsSnap) {
                        lastPinsSnap = snap
                        com.oupao.wiz.Cfg.gset("fan_pins_snapshot", snap)
                    }
                } catch (_: Throwable) {
                }
                v.p = 0.0f
                v.sel = -1

                val p = android.view.WindowManager.LayoutParams()
                p.type = 2003
                p.flags = 0x00000118      // NOT_FOCUSABLE | NOT_TOUCHABLE | LAYOUT_IN_SCREEN
                fanBlurOn = false
                fanBlurMaxPx = 0
                fanBlurLastPx = -1
                if (advOn) {
                    val bs = com.oupao.wiz.FanAdv.loadSnapshot()
                    if (bs.bgEffect == "blur") {
                        fanBlurOn = true
                        fanBlurMaxPx = com.oupao.wiz.Ui.dp(base, bs.dimPct)
                        p.flags = p.flags or 0x4   // FLAG_BLUR_BEHIND：背景模糊（与压暗二选一）
                        p.setBlurBehindRadius(0)   // 从 0 开始，跟 dim 一样渐入
                    }
                }
                p.width = -1
                p.height = -1
                p.format = -3
                // 3418：**不再用 WMS 的 FLAG_DIM_BEHIND** —— 它只能一步到位（没法淡入），
                //   改由 FlyFan.drawFan 自绘 dim（180ms 淡入 / 150ms 淡出）。
                p.setFitInsetsTypes(0)
                com.oupao.wiz.FlyS.trust2(p)
                wm!!.addView(v, p)
                fan = v
                showAt = android.os.SystemClock.uptimeMillis()
                try {
                    com.oupao.wiz.NavPill.requestHide()
                } catch (_: Throwable) {
                }   // 2909：别让底部小白条跟着动
                try {
                    com.oupao.wiz.FlyState.setOpen(true)
                } catch (_: Throwable) {
                }
                lp = p
                staying = false
                cornerX = if (side == 1) 0.0f else dm.widthPixels.toFloat()
                cornerY = dm.heightPixels.toFloat()
                // 3450：这里**不再设 0 点** —— 建窗还要 100~300ms，那一刻的手指位置
                //   早已不是"呼出瞬间"了。0 点统一交给 tick 的第一帧（aBaseP < 0 时捕获）。
                kick()      // 3418：bloom 从这里开始跑（之前要等手指划满 p=1 才动）
                AH.removeCallbacks(HANG_WD)       // 3436：手势断流兜底
                AH.postDelayed(HANG_WD, HANG_MS)
                com.oupao.wiz.SLog.i(
                    "FlyFanH: 自绘菜单已建 side=" + side + " n=" +
                        (if (v.pkgs == null) 0 else v.pkgs!!.size)
                )
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("FlyFanH: 建立失败", t)
                fan = null
            }
        }

        /** 每帧跟手 */
        /**
         * 3977：停留态（staying）下手指滑动也要能改选中项。
         *
         * 原来 FlyFan.onTouchEvent 的 MOVE 只在二级菜单里转给 subMove，主菜单停留时
         * 滑动什么都不做 —— 用户表现就是"菜单停住了、怎么划都没反应，只能重新呼出一次"。
         * 这里只更新 sel（高亮跟随），不改 p、不动窗口位置，不会出现"菜单被拖着走"。
         */
        @JvmStatic
        fun hoverMove(x: Float, y: Float) {
            val v = fan
            if ((v == null) || !staying) {
                return
            }
            try {
                // 4151：4072/4073 给 move()/tap() 换成了短划可用的 selectableNow()，
                //   但停留态这条 hoverMove 漏了，仍用 fullyAppeared()（要求 v.p>=0.995 且
                //   所有 aAppear>=0.98）——短划呼出后 stay() 时图标出现度常只有 0.9x，
                //   于是 sel 恒 -1：停留态划图标不高亮/选不中、松手又被判成"没选"→ 菜单停留。
                //   这里收口到同一个 selectableNow()，防误触由 hit() 的 iconAlpha/半径门挡。
                // 4262：停留态滑动不再受 selectableNow()（显示≥120ms / 图标≥0.55）的门槛限制，
                //   否则刚弹满那一刻滑不动（用户："滑着滑着没反应"）。防误触仍由 hit() 的
                //   iconAlpha / 半径门挡着。
                v.sel = v.hit(x, y)
                v.invalidate()
                // 4124/4125：停留态停聚合支付也要进二级 —— SUB_HOLD 只在 move() 里排，
                // 而 move() 在 staying 时早退，旁听层喂的 hoverMove 又只更新 sel，
                // 结果停留态里停聚合支付永远不计时（"要重新滑一次才进二级"）。
                // 与 move() 同款走 holdAgg：排一次 300ms，微动不重置，划开才撤。
                if (!subFan && (v.pkgs != null)) {
                    val hover = v.hitHover(x, y)
                    val onMain = (hover >= 0) && (hover < v.pkgs!!.size)
                    holdAgg(onMain && SUB_AGG == v.pkgs!![hover])
                    holdMore(onMain && "@more" == com.oupao.wiz.FlyFan.pkgOf(v.pkgs!![hover]))
                }
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        fun move(x: Float, y: Float, selectable: Boolean) {
            val v = fan
            if (v == null) {
                return
            }
            try {
                // 3442：**停留中不再接受驱动**。
                //   以前 `show()` 里挡住了"重新呼出"，但 `move()` 还会照常跟着手指走 ——
                //   于是菜单停住之后再划一次角落，它就被**拖着走**（用户："现在还是可以再次呼出菜单"）。
                if (staying) {
                    return
                }
                AH.removeCallbacks(HANG_WD)       // 3436：有 MOVE 就是心跳，重新计时
                AH.postDelayed(HANG_WD, HANG_MS)
                val np = if (subFan) 1.0f else progressOf(x, y)
                if (np < v.p - 0.002f) retracting = true
                else if (np > v.p + 0.002f) retracting = false
                v.p = np
                // 二级菜单刚出现时手指仍停在聚合支付图标上，而 4 个支付项里最后一个
                // （支付宝扫一扫）就在同一角度 —— 不设门槛的话原地松手会直接启动它。
                // 要求手指先离开进入点 12dp，之后才允许判命中。
                if (subFan && !subArmed) {
                    val dx = x - subArmX
                    val dy = y - subArmY
                    val dens = if (ctx != null) ctx!!.resources.displayMetrics.density else 3.0f
                    val slop = SUB_ARM_SLOP_DP * dens
                    if ((dx * dx) + (dy * dy) >= (slop * slop)) {
                        subArmed = true
                    }
                }
                // 3426：基准点必须在**第一次 move()** 就取（比 tick 更早）——
                //   放到 tick 里会晚一两帧，那时手指已经又走了一段，基准偏大。
                // 3450：0 点不在这里取（这里比第一帧早），交给 tick。
                // 3424：**完全展开前不允许选中**。
                //   以前只看 `p >= 0.999`：快速呼出时 p 一下冲到 1，手指正好压在某个图标上
                //   → 立刻命中 → 振动（用户："每次呼出快一点就会误触到图标导致振动"）。
                //   现在还要所有图标都真正显形（aAppear≈1），才算"展开完成、可以选"。
                v.sel = if ((selectable || subFan) && selectableNow() && (!subFan || subArmed)) v.hit(x, y) else -1
                // 停在聚合支付上：排一次 300ms 计时（holdAgg 保证 MOVE 微动不重置）。
                // 用 hover 而不是 v.sel —— 菜单还没完全展开时 sel 恒为 -1，
                // 只靠 sel 会漏掉"停在图标上等它长完"的那一次。
                if (!subFan && (v.pkgs != null)) {
                    val hover = v.hitHover(x, y)
                    val onMain = (hover >= 0) && (hover < v.pkgs!!.size)
                    holdAgg(onMain && SUB_AGG == v.pkgs!![hover])
                    holdMore(onMain && "@more" == com.oupao.wiz.FlyFan.pkgOf(v.pkgs!![hover]))
                } else if (subFan) {
                    subHover = false
                    holdMore(false)
                }

                // 2791：速度耦合（拖得越快，图标整体略微鼓一点 → 有"被拖着走"的惯性感）
                val now = android.os.SystemClock.uptimeMillis()
                var dt = if (aLastMove == 0L) 0.016f else ((now - aLastMove).toFloat() / 1000.0f)
                if (dt > 0.001f && dt < 0.2f) {
                    val sp = Math.sqrt(((x - aLastX) * (x - aLastX) + (y - aLastY) * (y - aLastY)).toDouble()).toFloat() / dt
                    aLeanTarget = Math.min(0.02f, sp * 0.00002f)   // Flyme 克制：≤2%
                    // 3436：速度跟随 —— 平滑（τ≈100ms）后给 tick 用
                    aSpeed += (sp - aSpeed) * (1.0f - Math.exp(-10.0 * dt.toDouble()).toFloat())
                }
                aLastX = x
                aLastY = y
                aLastMove = now
                // 每个 MOVE 都是心跳：重置断流看门狗，避免“停在聚合支付上等 0.2s”被当成松手
                AH.removeCallbacks(HANG_WD)
                AH.postDelayed(HANG_WD, HANG_MS)

                // 3418：原来的「划满 p>=0.999 才弹一次」已删除 —— bloom 在 show() 就开始跑，
                //   不再有"长出来之后又莫名弹一下"的第二跳。
                v.gscale = 1.0f + aLean
                v.invalidate()
                kick()
            } catch (_: Throwable) {
            }
        }

        /**
         * 2776：「未选应用时松手收起 = 关」时的行为 —— 菜单**停在原地等选择**。
         *
         * 做法：扇形补满到 100%，并把绘制窗口从 NOT_TOUCHABLE 改成可触摸（全屏、带 dim），
         * 这样后面的点击由我们接住：点到图标就启动，点到别处就收起。
         */
        @JvmStatic
        fun stay() {
            val v = fan
            if (v == null) {
                return
            }
            try {
                v.p = 1.0f
                v.sel = -1
                retracting = false
                subHoldQueued = false
                AH.removeCallbacks(SUB_HOLD)
                v.invalidate()
                staying = true
                // 2026-12-02：停留期间让侧滑返回能关掉菜单（窗口临时可聚焦 + 挂返回回调）
                bindStayBack(v)
                aStayAt = android.os.SystemClock.uptimeMillis()   // 3445：只认"停住之后"发生的离开手势
                // 3455：记下"停住这一刻是不是已经在多任务里" —— 已在的话，标志位不能当成"刚打开多任务"
                try {
                    aRecAtStay = com.oupao.wiz.Sug.recentsOpen()
                } catch (_: Throwable) {
                    aRecAtStay = false
                }
                // 4252：**不要立刻把窗口改成可触摸**。
                //   抢流/断流之后手指往往还按在屏幕上，窗口一变可触摸，系统会把这条残留
                //   触摸交给窗口 → 命中空白 = tap → 立刻 hide()（日志里 hide 的 staying 是 true，
                //   而且紧跟 stay 只有几十毫秒）。延迟 260ms 再开触摸，躲过这一下。
                // 4255：停留后尽快开触摸（120ms）。
                //   拦截带手势的流会被系统结束，手指往往还按在屏幕上；
                //   窗口越早可触摸，用户"继续滑动改选中"就越早生效。
                //   误触（残留触摸被当 tap 收起）由 hide() 的 400ms 护栏挡着。
                touchTries = 0
                AH.removeCallbacks(TOUCH_ON)
                touchOnRun = TOUCH_ON
                AH.postDelayed(TOUCH_ON, 120L)
                kick()
                com.oupao.wiz.SLog.i("FlyFanH: 停留等选择")
            } catch (_: Throwable) {
            } finally {
                // 3436：看门狗**必须**挂上 —— 以前这几句在 try 里，前面任何一句抛异常
                //   就会得到"菜单停在屏幕上、但没人盯着多任务/通知中心"的死局
                //   （用户："在桌面上呼出多任务/控制中心根本不会关闭菜单"）。
                AH.removeCallbacks(STAY_WATCH)
                AH.postDelayed(STAY_WATCH, STAY_MS)
            }
        }

        /**
         * 3436：**手势事件断流兜底**（桌面/侧边手势路径实测会丢 UP）。
         *
         * `FlyFanBr` 那条 WMS 旁听有自己的 700ms 看门狗，但它只在"确实收到过事件"时才会挂上；
         * 如果菜单是由 `FlySideHook`（SystemUI 侧手势检测）建起来的、而那条流的 UP 又丢了，
         * 菜单就会永远挂在屏幕上（`staying=false`，也就没有 STAY_WATCH）。
         * 这里以 `move()` 为心跳：900ms 没有新的 MOVE 就当作已松手 ——
         * 「松手收起=开」→ 收起，「关」→ 停留（交给 STAY_WATCH 继续盯）。
         */
        @JvmField
        val HANG_MS: Long = 450L

        @JvmField
        val HANG_WD: Runnable = Runnable {
            try {
                if ((fan == null) || staying) {
                    return@Runnable
                }
                // 手指还按在屏幕上（停在某个图标上找应用）→ 不是 UP 丢了，续命即可。
                // 以前这里只等 900ms 就收起，用户在划选途中一停，菜单就在手指底下消失。
                if (com.oupao.wiz.CornerGesture.fingerStillDown()) {
                    AH.postDelayed(HANG_WD, HANG_MS)
                    return@Runnable
                }
                // 手指正停在聚合支付上等 0.2s：菜单可能还没完全展开，
                // 这时不能被 900ms 断流看门狗收掉，否则二级菜单永远等不到。
                if (subHover) {
                    AH.postDelayed(HANG_WD, HANG_MS)
                    return@Runnable
                }
                // 二级菜单出现后 4s 没有 MOVE：如果手势已经结束（UP 丢失），
                // 按「未选应用时松手收起」开关处理；开 → 收，关 → 转停留。
                if (subFan) {
                    var subOff = false
                    try {
                        subOff = com.oupao.wiz.Cfg.flyStayOff()
                    } catch (_: Throwable) {
                    }
                    com.oupao.wiz.SLog.i("FlyFanH: 二级菜单 4s 无 MOVE → " + if (subOff) "收起" else "停留")
                    if (subOff) {
                        hide()
                    } else {
                        stay()
                    }
                    return@Runnable
                }
                var stayOff = false
                try {
                    stayOff = com.oupao.wiz.Cfg.flyStayOff()
                } catch (_: Throwable) {
                }
                // 4285：断流 / UP 丢失按「松手自动收起」处理。
                //   手指真的还按在屏上的情况，上面 fingerStillDown() 已经续命挡掉；
                //   能走到这里就说明手势确实结束了。旧版一律转停留 → 全屏 App 里
                //   松手后菜单永远挂在屏幕上（用户 2026-11-28 报的第二个问题）。
                com.oupao.wiz.SLog.i("FlyFanH: 手势断流 → " + if (stayOff) "收起" else "停留")
                if (stayOff) hide(true) else stay()
            } catch (_: Throwable) {
            }
        }

        /**
         * 停留状态下点到屏幕：命中图标就启动，否则收起。
         */
        @JvmStatic
        fun tap(x: Float, y: Float) {
            val v = fan
            if (v == null) {
                return
            }
            AH.removeCallbacks(SUB_HOLD)
            subHoldQueued = false
            moreHoldQueued = false
            AH.removeCallbacks(MORE_HOLD)
            try {
                v.p = 1.0f
                // 406x：优先用 move() 已经选中的项；没有再用放宽后的 selectableNow() 重算。
                //   原来全靠 fullyAppeared()，动画没完全结束时点图标会被判成 -1 → 直接收起、应用不启动。
                var i = v.sel
                if ((i < 0) && (subFan || selectableNow())) {
                    // 4161：二级菜单刚出现时有 120ms/arm 时间门，点太快会被判成 -1 → 收起且不启动。
                    //   二级菜单直接用几何命中（hit 内部已过滤 alpha<0.12 的图标）。
                    i = v.hit(x, y)
                }
                if (i < 0) {
                    hide()
                    return
                }
                v.sel = i
                v.invalidate()
                kick()
                try {
                    com.oupao.wiz.FlyH.buzz()
                } catch (_: Throwable) {
                }
                // 停留菜单里点聚合支付：进二级扇形，不要弹 PayPanel。
                // PayPanel 只保留「更多应用」界面里的入口。
                if (!subFan && (v.pkgs != null) && (i < v.pkgs!!.size) && SUB_AGG == v.pkgs!![i]) {
                    enterSubFan(v)
                    return
                }
                // 3438：**把要启动的条目先抓下来**。
                //   3436 只记了 `v.sel`，但同一个 UP 还会走到 FlyFanBr 的 UP 分支 → stay()
                //   → `stay()` 里 `v.sel = -1` → 110ms 后 TAP_GO 看到 sel<0，什么都不启动
                //   （用户实测："菜单展开后点击图标没法打开，划选正常"）。
                aTapFan = v
                aTapPkg = entryAt(v, i)
                AH.removeCallbacks(TAP_GO)
                // 「更多应用」面板不等待按下反馈延迟，点完立刻弹，避免额外的停顿感。
                val moreTap = aTapPkg == "@more" ||
                    aTapPkg?.startsWith("@more#") == true
                AH.postDelayed(TAP_GO, if (moreTap) 0L else TAP_MS)
            } catch (t: Throwable) {
                hide()
            }
        }

        /** 3436：点击图标后延迟启动（先播按下反馈）。hide() 里会把它撤掉。 */
        @JvmField
        val TAP_MS: Long = 110L

        /** 3438：待启动的菜单 + 条目（不依赖 `v.sel`，避免被 stay() 重置） */
        @JvmField
        var aTapFan: FlyFan? = null

        @JvmField
        var aTapPkg: String? = null

        @JvmField
        val TAP_GO: Runnable = Runnable {
            try {
                val v = aTapFan
                val pkg = aTapPkg
                aTapFan = null
                aTapPkg = null
                if ((v == null) || (pkg == null)) {
                    return@Runnable
                }
                // 菜单已经被别的路径收掉了就别补发（用户已经切走了）
                if (fan !== v) {
                    return@Runnable
                }
                com.oupao.wiz.SLog.i("FlyFanH: 点击启动 " + pkg)
                // 4737：选中「更多应用」时**先收菜单、再弹面板**。
                //   原来是 launch()（同步建窗+加窗）之后才 hide()，用户看到的是
                //   "菜单一直停在原地 → 面板出来 → 菜单才收"，把面板首帧前的那一下放大成卡顿。
                //   现在立刻 hide(true) 开始 150ms 收回动画，面板延后 32ms（两帧）再弹，
                //   收回动效先把这段等待盖住。其它图标保持原顺序（先启动，收起只做退场）。
                val isMore = pkg == "@more" || pkg.startsWith("@more#")
                if (isMore) {
                    hide(true)
                    AH.postDelayed(Runnable { launch(v, pkg) }, 32L)
                } else {
                    launch(v, pkg)
                    hide()
                }
            } catch (_: Throwable) {
            }
        }

        /**
         * 3430：**停留中自动收起**的看门狗。
         *
         * 需求：菜单停在原地等选择时，如果用户去呼出多任务 / 通知中心 / 控制中心，
         * 菜单要自己收起（否则它会压在上面，观感像"卡住"）。
         *
         * 判据两条，任一中就收：
         *   · `Sug.recentsOpen()` —— 多任务（FlyGate 在桌面 onStateSetEnd 时写的全局位）；
         *   · `oupao_shade_open` —— 通知中心/控制中心（SystemUI 侧 [ShadeWatch] 写的全局位）。
         * 400ms 一轮：代价很小（两次 Settings 读，已带 300ms 缓存），只在"停留"期间跑。
         */
        @JvmField
        val STAY_WATCH: Runnable = Runnable {
            var keep = false
            try {
                if (!staying || (fan == null)) {
                    return@Runnable
                }
                var why: String? = null
                // ① `toggleRecentApps` 刚被调用过（system_server 自己调的，最及时）
                //    3455：必须**晚于进入停留那一刻**才认 —— 否则用户上一次开过多任务、
                //    2.5 秒内呼出菜单会被立刻收掉（用户："概率呼出的菜单也会自动关闭"）。
                if ((com.oupao.wiz.Hooks.recentsAtMs() >= aStayAt) &&
                    (com.oupao.wiz.Hooks.recentsAgeMs() < 2500L)
                ) {
                    why = "多任务(toggle)"
                }
                // ② 多任务（桌面 FlyGate 写的标志位）
                //    3455：同理 —— 进入停留时**本来就在**多任务里不算（标志位可能是上一轮留下的）。
                if (why == null && !aRecAtStay && com.oupao.wiz.Sug.recentsOpen()) {
                    why = "多任务"
                }
                // ②b 3442：桌面底部上滑（回桌面/多任务）——桌面自己写的时间戳。
                //   这条手势被桌面的 InputConsumer 吃掉，我们的窗口收不到 UP/CANCEL，
                //   只能靠它（用户："桌面呼出菜单后上滑多任务界面不会关闭菜单"）。
                if (why == null) {
                    val c0 = com.oupao.wiz.Cfg.sysContext()
                    if (c0 != null) {
                        val av = com.oupao.wiz.Cfg.ggetC(c0, "oupao_away_at")
                        if ((av != null) && (av.length > 0)) {
                            try {
                                val ts = java.lang.Long.parseLong(av)
                                val age = android.os.SystemClock.uptimeMillis() - ts
                                // 3461：**age 必须是 0..3000**。
                                //   这个值存在 Settings.Global 里、会跨重启保留，而 uptimeMillis
                                //   重启后归零 → 上个开机周期的旧值会比现在还大（实测 age=-66079ms），
                                //   `age < 3000` 恒成立 → 菜单每次停留都被当成"用户刚离开"立刻收掉
                                //   （用户："概率呼出的菜单也会自动关闭"）。
                                if ((ts >= aStayAt) && (age >= 0L) && (age < 3000L)) {
                                    why = "桌面底部手势"
                                }
                            } catch (_: Throwable) {
                            }
                        }
                    }
                }
                // ② **焦点窗口**（一手信号，不依赖任何标志位）：
                //    3436：通知中心/控制中心展开时 mCurrentFocus = Window{… NotificationShade}
                if (why == null) {
                    val t = com.oupao.wiz.Sug.fgWinTitle()
                    if ((t != null) && t.contains("NotificationShade")) {
                        why = "通知中心/控制中心"
                    }
                }
                // ③ 兜底：SystemUI 侧 ShadeWatch 写的标志位
                if (why == null) {
                    val c = com.oupao.wiz.Cfg.sysContext()
                    if ((c != null) && "1" == com.oupao.wiz.Cfg.ggetC(c, "oupao_shade_open")) {
                        why = "通知中心/控制中心(标志位)"
                    }
                }
                // 3444：诊断探针已撤（`看门狗 n=…` 每 2.5s 一次完整反射链，
                //   菜单停留期间白烧 CPU；判据本身已经验证过了）。
                if (why != null) {
                    com.oupao.wiz.SLog.i("FlyFanH: 停留中 → " + why + "打开，收起菜单")
                    hide()
                    return@Runnable
                }
                keep = true
            } catch (_: Throwable) {
                // 3436：**绝不能因为一次异常就停掉看门狗**（否则菜单永远收不起来）
                keep = true
            } finally {
                if (keep) {
                    AH.postDelayed(STAY_WATCH, STAY_MS)
                }
            }
        }

        /** 3436：看门狗轮次（探针用） */ /** 3436：看门狗轮询间隔（400 太慢，用户体感关得慢；250ms 代价仍然很小） */
        @JvmField
        val STAY_MS: Long = 250L

        /**
         * 4252：停留后**等手指真的抬起来**再开触摸。
         *
         * 为什么：抢流/断流那一下，手指往往还按在屏幕上；窗口一变成可触摸，系统会把这条
         * 残留触摸交给窗口 → 命中空白 = tap → 立刻 hide()（日志实证：hide 的 staying=true，
         * 而且紧跟"停留等选择"只有几十毫秒，用户看到的就是"遮罩一闪、菜单不显示"）。
         * 所以这里等 `fingerStillDown()` 为 false 再开，最多等 ~1s 后强制开（菜单必须可点）。
         */
        @Volatile
        private var touchTries = 0

        /** 4252：当前这次"延迟开触摸"的任务（hide 时取消） */
        @Volatile
        private var touchOnRun: Runnable? = null

        @JvmField
        val TOUCH_ON: Runnable = object : Runnable {
            override fun run() {
                try {
                    if (!staying) return
                    touchTries++
                    // 4255：不再等"手指抬起"——拦截带手势的流已被系统结束，
                    //   手指还按着时就要让窗口可触摸，用户继续滑动才能改选中。
                    //   误触（残留触摸被当 tap 收起）由 hide() 的 400ms 护栏兜住。
                    if (fan == null && touchTries < 4) {
                        AH.postDelayed(this, 80L)
                        return
                    }
                    setTouchable(true)
                    com.oupao.wiz.SLog.r("r-fan-touchon", "FlyFanH: 停留 → 已开触摸 tries=" + touchTries, 500L)
                } catch (_: Throwable) {
                }
            }
        }

        /** 停留态：让窗口能收到系统返回分发（临时可聚焦 + 挂返回回调）。 */
        @JvmStatic
        private fun bindStayBack(v: android.view.View) {
            try {
                val p = lp
                if (p != null && wm != null) {
                    p.flags = p.flags and
                        android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
                    wm!!.updateViewLayout(v, p)
                }
            } catch (_: Throwable) {
            }
            try {
                if (backCb != null) return
                if (android.os.Build.VERSION.SDK_INT < 33) return
                val d = v.findOnBackInvokedDispatcher() ?: return
                val cb = android.window.OnBackInvokedCallback {
                    com.oupao.wiz.SLog.i("FlyFanH: 返回手势 → 收起停留菜单")
                    hide(true)
                }
                d.registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb
                )
                backDis = d
                backCb = cb
            } catch (_: Throwable) {
            }
        }

        /** 收起：摘掉返回回调，并恢复 NOT_FOCUSABLE。 */
        @JvmStatic
        private fun unbindStayBack() {
            try {
                val d = backDis
                val cb = backCb
                if (d != null && cb != null) d.unregisterOnBackInvokedCallback(cb)
            } catch (_: Throwable) {
            }
            backDis = null
            backCb = null
            try {
                val p = lp
                val f = fan
                if (p != null && f != null && wm != null) {
                    p.flags = p.flags or android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    wm!!.updateViewLayout(f, p)
                }
            } catch (_: Throwable) {
            }
        }

        @JvmStatic
        private fun setTouchable(on: Boolean) {            val p = lp
            val v = fan
            if ((p == null) || (v == null) || (wm == null)) {
                return
            }
            try {
                if (on) {
                    p.flags = p.flags and android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
                } else {
                    p.flags = p.flags or android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                }
                wm!!.updateViewLayout(v, p)
            } catch (_: Throwable) {
            }
        }

        /** 松手：启动选中的应用，然后关掉 */
        @JvmStatic
        fun release() {
            val v = fan
            moreHoldQueued = false
            AH.removeCallbacks(MORE_HOLD)
            try {
                if (v != null) {
                    // 406x：抬手瞬间可能没有最后一个 MOVE（v.sel 停在上一帧 -1），
                    //   用最后的坐标补一次 hit —— 用户明明松手在图标上却"应用打不开"就是这条。
                    var sel = v.sel
                    if ((sel < 0) && selectableNow()) {
                        sel = v.hit(aLastX, aLastY)
                    }
                    val entry = if (sel >= 0) entryAt(v, sel) else null
                    if (entry != null) {
                        // 扇形里选中聚合支付：只有「未选应用时松手收起」关闭时才进二级；
                        // 开关开启时松手就是收起，不能进二级（用户明确要求隔离）。
                        // PayPanel 只留给「更多应用」入口。
                        if (!subFan && SUB_AGG == entry) {
                            var aggStayOff = false
                            try {
                                aggStayOff = com.oupao.wiz.Cfg.flyStayOff()
                            } catch (_: Throwable) {
                            }
                            if (!aggStayOff) {
                                v.sel = sel
                                enterSubFan(v)
                                stay()
                                return
                            }
                            hide()
                            return
                        }
                        v.sel = sel
                        // 4737：松手选中「更多应用」时也**先收菜单、再弹面板**（与 TAP_GO 同一口径）。
                        //   原来 launch()（同步建窗）之后才 hide()，用户看到的是
                        //   "菜单停在原地 → 面板出来 → 菜单才收"。这里立刻收，面板延后两帧。
                        if (entry == "@more" || entry.startsWith("@more#")) {
                            hide()
                            AH.postDelayed(Runnable { launch(v, entry) }, 32L)
                            return
                        }
                        launch(v, entry)
                    }
                }
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("FlyFanH: 启动失败", t)
            }
            hide()
        }

        /**
         * 2759：**完全复用旧菜单的启动逻辑**（`FlyH.launch`）。
         *
         * 它已经处理了：
         *  - `包名#Activity[#分身id]` → 分身走 `cloneLaunch`，普通走 `go(...)`（= 小窗模式启动）；
         *  - `@more` → 按 `Cfg.moreMode()`：`window` 用小窗打开 MainActivity「更多应用」页，
         *    否则调 `MorePanel.show()` 打开原来的面板；
         *  - `tool#xxx` → 系统工具项。
         * 我们只负责把选中的条目交给它，不再自己写一套。
         */
        /** 聚合支付二级菜单的 4 个动作（按设置过滤，统一走 Pay） */
        @JvmStatic
        private fun subTags(): Array<String> {
            val a = com.oupao.wiz.Pay.tags()
            val out = Array(a.size) { "" }
            for (i in a.indices) {
                out[i] = "tool#" + a[i]
            }
            return out
        }

        /** 手指停在聚合支付上 0.2s：同一个扇形窗口换成 4 个支付动作 */
        @JvmStatic
        private fun enterSubFan(v: FlyFan) {
            val tags = subTags()
            if (tags.size == 0) {
                return
            }
            val parent = v.sel
            // 二级菜单就在手指当前这圈原地展开，不要突然跳到最外圈
            var ring = if ((v.iconR != null) && (parent >= 0) && (parent < v.iconR!!.size)) v.iconR!![parent] else v.rMax
            ring = Math.max(ring, v.rMax * 0.72f)
            subFan = true
            subHover = false
            subArmed = false
            subArmX = aLastX
            subArmY = aLastY
            subHoldQueued = false
            AH.removeCallbacks(SUB_HOLD)
            v.pkgs = tags
            // 二级菜单是单环：必须清掉三环的每项元数据，否则 4 个支付图标会按旧环的角度/半径散开
            v.ringN = null
            v.ringIdx = null
            v.targetR = null
            v.overlayOnly = false
            v.innerPkgs = null
            v.outerPkgs = null
            v.sel = -1
            v.p = 1.0f
            // 二级页只有 4 颗，恢复完整图标大小（主菜单 7 颗时被缩过）
            try {
                var iconPct = com.oupao.wiz.FanAdv.iconPct()
                if (iconPct < 10) {
                    iconPct = 100
                }
                v.iconPx = fanIconPx(ctx!!, iconPct)
            } catch (_: Throwable) {
            }
            val n = tags.size
            aScale = FloatArray(n)
            aFade = FloatArray(n)
            aAppear = FloatArray(n)
            aTravel = FloatArray(n)
            v.iconAlpha = FloatArray(n)
            v.iconR = FloatArray(n)
            for (i in 0 until n) {
                aScale!![i] = 1.0f
                aFade!![i] = 1.0f
                aAppear!![i] = 1.0f
                aTravel!![i] = 1.0f
                v.iconAlpha!![i] = 1.0f
                v.iconR!![i] = ring
            }
            v.iconScale = aScale
            aBaseP = 1.0f
            aShowAt = android.os.SystemClock.uptimeMillis()
            aBounceX = 0.0f
            aBounceV = 0.0f
            aBounceDone = true
            v.dim = 1.0f
            v.rMul = 1.0f
            v.gscale = 1.0f
            aLastMove = android.os.SystemClock.uptimeMillis()
            AH.removeCallbacks(HANG_WD)
            AH.postDelayed(HANG_WD, 4000L)
            v.invalidate()
            kick()
            com.oupao.wiz.SLog.i("FlyFanH: 聚合支付二级菜单 n=" + n + " ring=" + ring.toInt())
        }

        /** 把（可能编码过的）选中下标解析成条目：主环 0.. / 内环 +1000 / 外环 +2000 */
        @JvmStatic
        private fun entryAt(v: FlyFan, idx: Int): String? {
            if (idx < 0) return null
            return when {
                idx >= 2000 -> v.outerPkgs?.getOrNull(idx - 2000)
                idx >= 1000 -> v.innerPkgs?.getOrNull(idx - 1000)
                else -> v.pkgs?.getOrNull(idx)
            }
        }

        @JvmStatic
        private fun launch(v: FlyFan, entry: String?) {
            if (entry == null) {
                return
            }
            // 内环 / 外环的「更多应用」入口：打开对应环的面板（环数据各自独立）
            if (entry == "@more#in" || entry == "@more#out") {
                try {
                    // 独立两侧：把本次扇形呼出侧带给面板，避免面板按过期的角区方向读写另一侧
                    com.oupao.wiz.MorePanel.pendingSide = v.side
                    com.oupao.wiz.MorePanel.pendingRing = if (entry == "@more#out") 2 else 1
                    com.oupao.wiz.MorePanel.show()
                    com.oupao.wiz.SLog.i(
                        "FlyFanH: 打开" + (if (entry == "@more#out") "外环" else "内环") + "更多应用"
                    )
                } catch (t: Throwable) {
                    com.oupao.wiz.SLog.e("FlyFanH: 打开环更多失败", t)
                }
                return
            }
            if (entry.startsWith("tool#")) {
                com.oupao.wiz.Tools.fireFromSide(
                    com.oupao.wiz.Cfg.sysContext(),
                    entry.substring(5),
                    if (v.side == 1 || v.side == 2) v.side == 1 else null
                )
            } else {
                com.oupao.wiz.FlyH.launch(entry)
            }
            com.oupao.wiz.SLog.i("FlyFanH: FlyH.launch " + entry)
        }

        /** 是不是"停留等选择"状态（此时窗口可触摸、由我们接住点击） */
        @JvmStatic
        fun staying(): Boolean {
            return staying && (fan != null)
        }

        /** 聚合支付二级扇形正在等手指划选（此时 FlyFanBr 的 700ms 看门狗不能收菜单） */
        @JvmStatic
        fun subFanActive(): Boolean {
            return subFan && (fan != null)
        }

        /** 停留态二级菜单：手指在菜单窗口上拖动时实时更新选中项 */
        @JvmStatic
        fun subMove(x: Float, y: Float) {
            val v = fan
            if ((v == null) || !subFan || !staying) {
                return
            }
            v.p = 1.0f
            v.sel = v.hit(x, y)
            v.invalidate()
            kick()
        }

        /** 当前选中下标（-1 = 没划到任何图标） */
        @JvmStatic
        fun sel(): Int {
            val v = fan
            return if (v == null) -1 else v.sel
        }

        /**
         * 4136：UP 坐标的兜底命中——不看 selectableNow() 的"显示≥120ms/图标≥0.55"时间门，
         * 直接按**当前画出来的几何**命中（hit 内部挡掉 iconAlpha<0.12 或半径为 0 的图标，
         * 所以没冒出来的图标不会被误选）。命中就把 sel 同步进去，供 release() 启动；
         * 二级菜单里不做兜底（它有 subArmed 门槛，交给正常路径）。
         */
        @JvmStatic
        fun hitUp(x: Float, y: Float): Boolean {
            val v = fan
            if ((v == null) || subFan || (v.pkgs == null)) {
                return false
            }
            // 呼出过半且不在回收时，UP 才允许补命中（一半及以内/往回缩不触发）
            if (!selectableNow()) {
                return false
            }
            try {
                val i = v.hit(x, y)
                if (i >= 0 && entryAt(v, i) != null) {
                    v.sel = i
                    v.invalidate()
                    return true
                }
            } catch (_: Throwable) {
            }
            return false
        }

        /**
         * 3418：收起不再硬切 —— 先播 150ms `ease-in` 收拢（alpha→0、半径缩回 94%、dim 淡出），
         * 播完再 `removeView`。
         *
         * 关键：`fan` 立刻置 null（`alive()` 马上变 false，避免上层逻辑把"正在退场的菜单"
         * 当成还开着 → 误收手势/误判点击）；真正移除交给 `aClosing` + TICK。
         * 重复调用是安全的（`aClosing` 只会有一份，且已在播就不再重启）。
         */
        @JvmStatic
        fun hide() = hide(false)

        /**
         * @param force 明确意图（用户松手、点空白等）→ 越过"停留后 400ms 护栏"。
         *              残留触摸/标志位引起的误收用默认 false。
         */
        @JvmStatic
        fun hide(force: Boolean) {
            // 4272：护栏只对 hide()（未强制）生效，并且只挡 200ms。
            //   4269 之后 UP/CANCEL 都走 hide(true) 显式收起，不需要它了；
            //   保留只是防"残留触摸"在 200ms 内重复收。
            runCatching {
                val sinceStay = android.os.SystemClock.uptimeMillis() - aStayAt
                if (!force && staying && aStayAt > 0L && sinceStay in 0L..200L) {
                    com.oupao.wiz.SLog.i("FlyFanH: hide 被护栏忽略（停留后 " + sinceStay + "ms）")
                    return
                }
            }
            touchOnRun?.let { AH.removeCallbacks(it) }
            touchOnRun = null
            // 2026-12-02：摘掉停留态的返回回调，并恢复窗口的 NOT_FOCUSABLE
            unbindStayBack()
            // 4253 诊断：把调用栈前几帧打出来，定位"谁把菜单收掉的"
            runCatching {
                val st = Throwable().stackTrace
                val sb = StringBuilder()
                var n = 0
                for (f in st) {
                    val cn = f.className
                    if (cn.contains("FlyFanH") && f.methodName == "hide") continue
                    sb.append(cn.substringAfterLast('.')).append('.').append(f.methodName).append(" <- ")
                    n++
                    if (n >= 4) break
                }
                com.oupao.wiz.SLog.i(
                    "FlyFanH: hide staying=" + staying + " alive=" + (fan != null) + " by " + sb
                )
            }
            moreFadeRun?.let { AH.removeCallbacks(it) }
            moreFadeRun = null
            try {
                com.oupao.wiz.FlyState.setOpen(false)
            } catch (_: Throwable) {
            }
            subFan = false
            subHover = false
            subArmed = false
            subHoldQueued = false
            AH.removeCallbacks(SUB_HOLD)
            hideAt = android.os.SystemClock.uptimeMillis()   // 3248：给 onOutsideTap 的宽限窗
            staying = false
            AH.removeCallbacks(TAP_GO)        // 3436：退场就别再补一次启动
            aTapFan = null                    // 3438：待启动的条目也一并清掉
            aTapPkg = null
            AH.removeCallbacks(HANG_WD)       // 3436：手势断流兜底也撤掉
            val v = fan
            // 3418：退场期间窗口要立刻失去触摸能力（它可能刚从"停留等选择"的可触摸态过来，
            //   不收回来的话这 150ms 的淡出层会把用户的点击吃掉）
            setTouchable(false)
            fan = null
            // 清掉"打开中"的动画状态（看清：aClosing 用的是另一套，不受影响）
            aScale = null
            aFade = null
            aAppear = null
            aTravel = null
            aLean = 0.0f
            aLeanTarget = 0.0f
            aLastMove = 0L
            if (v == null) {
                // 没有正在显示的菜单（可能已经在退场）→ 什么都不用做
                return
            }
            // 退场期间不允许再触摸（它本来也该是 NOT_TOUCHABLE）
            aNoAnim = aNoAnim || animDisabled()
            if (aNoAnim) {
                try {
                    if (wm != null) {
                        wm!!.removeView(v)
                    }
                } catch (_: Throwable) {
                }
                try {
                    com.oupao.wiz.NavPill.requestShow()
                } catch (_: Throwable) {
                }
                return
            }
            // 同一时刻只允许一份退场动画：上一份还没结束就直接摘掉
            if (aClosing != null) {
                removeClosing()
            }
            aClosing = v
            aCloseAt = android.os.SystemClock.uptimeMillis()
            aCloseDim0 = aDim
            aCloseBlur0 = aBlur
            // 记住退场起点的不透明度（从当前 bloom 值平滑接着淡出）
            if (v.iconAlpha != null) {
                aCloseAlpha = FloatArray(v.iconAlpha!!.size)
                System.arraycopy(v.iconAlpha, 0, aCloseAlpha, 0, v.iconAlpha!!.size)
            } else {
                aCloseAlpha = null
            }
            // 停掉"打开中"的 TICK，让下一帧只跑退场那支
            aTicking = false
            AH.removeCallbacks(TICK)
            try {
                android.view.Choreographer.getInstance().removeFrameCallback(FRAME)   // 3444
            } catch (_: Throwable) {
            }
            AH.removeCallbacks(STAY_WATCH)     // 3430：退场后不再盯多任务/面板
            kick()
        }

        /** 固定应用列表（复用模块现有配置） */
        /** 3792：上一次写进 Settings.Global 的固定应用快照（内容没变就不重复写） */
        @JvmField
        var lastPinsSnap: String? = null

        /**
         * 3792：开机后预热扇形菜单的图标位图。
         *
         * 第一次呼出菜单要在 system_server 主线程上现做 6 次 getApplicationIcon + circleFitIcon
         * （还要逐像素裁圆），开机阶段 PackageManager/资源缓存都是冷的 → 用户感觉"刚开机呼出很卡"。
         * 这里等 boot_completed 后再空闲 2.5s，按 120ms 一颗把位图填进 FlyFan 的缓存，
         * 真正呼出时只剩一次 HashMap 命中。
         */
        @JvmStatic
        fun prewarmAsync() {
            val t = Thread(
                Runnable {
                    try {
                        for (i in 0 until 120) {
                            if ("1" == com.oupao.wiz.FlyState.raw("sys.boot_completed")) {
                                break
                            }
                            Thread.sleep(500L)
                        }
                        Thread.sleep(2500L)
                        val c = com.oupao.wiz.Cfg.sysContext()
                        if (c == null || !com.oupao.wiz.Cfg.flyMaster()) {
                            return@Runnable
                        }
                        val ps0 = pins(c)
                        val ps = arrayOfNulls<String>(ps0.size + 5)
                        System.arraycopy(ps0, 0, ps, 0, ps0.size)
                        ps[ps0.size] = "tool#aggregate_payment"
                        ps[ps0.size + 1] = "tool#wechat_paycode"
                        ps[ps0.size + 2] = "tool#wechat_scan"
                        ps[ps0.size + 3] = "tool#alipay_paycode"
                        ps[ps0.size + 4] = "tool#alipay_scan"
                        var iconPct = 100
                        try {
                            iconPct = com.oupao.wiz.Cfg.iconSize()
                        } catch (_: Throwable) {
                        }
                        if (iconPct < 10) {
                            iconPct = 100
                        }
                        val px = Math.max(24, ((fanIconPx(c, iconPct).toInt() + 15) / 16) * 16)
                        AH.post(object : Runnable {
                            private var k = 0
                            override fun run() {
                                if (k >= ps.size) {
                                    return
                                }
                                val e = ps[k++]
                                try {
                                    com.oupao.wiz.FlyFan.ensureBmp(c, e!!, 1, px)
                                    com.oupao.wiz.FlyFan.ensureBmp(c, e, 2, px)
                                } catch (_: Throwable) {
                                }
                                AH.postDelayed(this, 120L)
                            }
                        })
                    } catch (_: Throwable) {
                    }
                },
                "Oupao-FanWarm"
            )
            t.isDaemon = true
            t.start()
        }

        /**
         * 扇形菜单三环列表的统一计算（真菜单 show、屏幕试看、高级设置页画布三方共用）。
         * 返回 Triple(内环, 主环, 外环)，已按当前参数截断（含「隐藏此环」与独立两侧）。
         */
        @JvmStatic
        fun menuListsFor(c: android.content.Context, side: Int): Triple<List<String>, List<String>, List<String>> {
            val prevSide = com.oupao.wiz.Pins.curSide
            if (side == 1 || side == 2) com.oupao.wiz.Pins.curSide = side
            try {
                val advOn = com.oupao.wiz.FanAdv.enabled()
                if (advOn) {
                    val items = com.oupao.wiz.FanAdv.buildMenuItems(c, side, com.oupao.wiz.FanAdv.loadSnapshot())
                    return Triple(
                        items.filter { it.ring == 1 }.map { it.entry },
                        items.filter { it.ring == 0 }.map { it.entry },
                        items.filter { it.ring == 2 }.map { it.entry },
                    )
                }
                val spanDyn = com.oupao.wiz.FanAdv.angleDeg()
                var mainCap = com.oupao.wiz.FanAdv.ringCap(0, spanDyn)
                // 非高级模式：pins(c) 内部已按全局 Cfg.payOn() 处理聚合支付
                val mainList0 = pins(c)
                if (spanDyn >= 70 && mainList0.contains("tool#aggregate_payment")) {
                    mainCap = Math.max(mainCap, 7)
                }
                val mainList = mainList0.take(mainCap)
                val gapIn = com.oupao.wiz.FanAdv.gapInPct()
                val gapOut = com.oupao.wiz.FanAdv.gapOutPct()
                val inContent = com.oupao.wiz.FanAdv.ringContentIn()
                val outContent = com.oupao.wiz.FanAdv.ringContentOut()
                val inSrc = if (inContent == "off") emptyList()
                    else if (inContent == "recent") com.oupao.wiz.Pins.recents(c)
                    else com.oupao.wiz.Pins.parse(com.oupao.wiz.Cfg.ringPins(1, side))
                val outSrc = if (outContent == "off") emptyList()
                    else if (outContent == "recent") com.oupao.wiz.Pins.recents(c)
                    else com.oupao.wiz.Pins.parse(com.oupao.wiz.Cfg.ringPins(2, side))
                val inList = inSrc.take(com.oupao.wiz.FanAdv.ringCap(1, spanDyn))
                val outList = outSrc.take(com.oupao.wiz.FanAdv.ringCap(2, spanDyn))
                return Triple(inList, mainList, outList)
            } finally {
                com.oupao.wiz.Pins.curSide = prevSide
            }
        }



        /**
         * 高级设置页「屏幕试看」实时同步预览：打开后一直停留在屏幕上（不拦触摸），
         * 在面板里改任何参数、输入数值或拖气泡，这里每 150ms 检测快照变化并原地重绘，实时生效。
         */
        @JvmStatic
        fun showPreviewOnScreen(c: android.content.Context?, side: Int): Boolean {
            val base = c ?: runCatching { com.oupao.wiz.Cfg.sysContext() }.getOrNull() ?: return false
            previewSide = if (side == 1) 1 else 2
            return runCatching {
                val wmgr = base.getSystemService("window") as android.view.WindowManager
                previewWm = wmgr
                if (previewWin == null) {
                    previewWin = FlyFan(base)
                    FlyFan.forceAdvPreview = true
                    val lp = android.view.WindowManager.LayoutParams()
                    lp.type = 2003
                    lp.flags = 0x00000118
                    lp.width = -1
                    lp.height = -1
                    lp.format = -3
                    lp.setFitInsetsTypes(0)
                    com.oupao.wiz.FlyS.trust2(lp)
                    wmgr.addView(previewWin, lp)
                }
                applyPreviewContent(base, previewWin!!)
                startPreviewLoop()
                true
            }.onFailure {
                SLog.e("FlyFanH: 试看窗失败", it)
            }.getOrDefault(false)
        }

        @JvmStatic
        fun hidePreviewOnScreen() {
            FlyFan.forceAdvPreview = false
            previewTickRun?.let { AH.removeCallbacks(it) }
            previewTickRun = null
            previewLastJson = ""
            previewWin?.let { pv -> runCatching { previewWm?.removeViewImmediate(pv) } }
            previewWin = null
            previewWm = null
        }

        private var previewWin: FlyFan? = null
        private var previewWm: android.view.WindowManager? = null
        private var previewSide: Int = 2
        private var previewTickRun: Runnable? = null
        @Volatile private var previewLastJson: String = ""

        private fun fillFlyFanFromAdvItems(
            v: FlyFan,
            items: List<com.oupao.wiz.FanAdv.MenuItem>,
            rMinPx: Float,
            rMaxPx: Float,
        ) {
            val inCount = items.count { it.ring == 1 }
            val mainCount = items.count { it.ring == 0 }
            val outCount = items.count { it.ring == 2 }
            // 严格按「内环 → 主环 → 外环」顺序排列，与 ringId 编号及画布展示顺序一致
            val ordered = ArrayList<com.oupao.wiz.FanAdv.MenuItem>(items.size)
            ordered.addAll(items.filter { it.ring == 1 })
            ordered.addAll(items.filter { it.ring == 0 })
            ordered.addAll(items.filter { it.ring == 2 })
            v.pkgs = ordered.map { it.entry }.toTypedArray()
            v.ringN = IntArray(items.size) { i -> ordered[i].n }
            v.ringIdx = IntArray(items.size) { i -> ordered[i].idx }
            v.targetR = FloatArray(items.size) { i -> ordered[i].fullR }
            v.itemRings = IntArray(items.size) { i -> ordered[i].ring }
            val inR = if (inCount > 0) ordered.first { it.ring == 1 }.fullR else rMaxPx
            val outR = if (outCount > 0) ordered.first { it.ring == 2 }.fullR else rMaxPx
            v.innerR = inR
            v.outerR = outR
            v.innerPkgs = null
            v.outerPkgs = null
            val sz = items.size
            v.iconScale = FloatArray(sz) { 1f }
            v.iconAlpha = FloatArray(sz) { 1f }
            v.iconR = FloatArray(sz) { i -> v.targetR!![i] }
            v.p = 1f
            v.sel = -1
            v.dim = 1f
            v.gscale = 1f
            v.rMul = 1f
        }

        private fun applyPreviewContent(base: android.content.Context, v: FlyFan) {
            val density = base.resources.displayMetrics.density
            val snap = com.oupao.wiz.FanAdv.loadSnapshot()
            val scalePct = snap.scalePct
            val rMinPx = R_MIN_DP * density * (scalePct / 100f)
            val rMaxPx = fanRadiusPx(base, scalePct)
            val iconPx = fanIconPx(base, snap.iconPct)
            val span = snap.angleDeg
            com.oupao.wiz.FlyFan.arcSpanDeg = span.toFloat()
            com.oupao.wiz.FlyFan.arcStartDeg = 45.0f - span * 0.5f + snap.dirDeg
            v.side = previewSide
            v.rMin = rMinPx
            v.rMax = rMaxPx
            v.iconPx = iconPx
            val items = com.oupao.wiz.FanAdv.buildMenuItems(base, previewSide, snap)
            fillFlyFanFromAdvItems(v, items, rMinPx, rMaxPx)
            v.invalidate()
        }

        private fun startPreviewLoop() {
            previewTickRun?.let { AH.removeCallbacks(it) }
            val r = object : Runnable {
                override fun run() {
                    val v = previewWin ?: return
                    val base = Cfg.sysContext() ?: return
                    // 参数签名：所有高级参数 JSON（含内/外环内容来源与 pins）+ 当前侧别
                    val sig = com.oupao.wiz.FanAdv.loadSnapshot().jsonStr + "|" +
                        com.oupao.wiz.Cfg.ringPins(1, previewSide) + "|" +
                        com.oupao.wiz.Cfg.ringPins(2, previewSide) + "|" +
                        com.oupao.wiz.Cfg.fanPins() + "|" + previewSide
                    if (sig != previewLastJson) {
                        previewLastJson = sig
                        runCatching { applyPreviewContent(base, v) }
                    }
                    AH.postDelayed(this, 150L)
                }
            }
            previewTickRun = r
            AH.postDelayed(r, 150L)
        }

        @JvmStatic
        fun pins(c: android.content.Context): Array<String> {
            try {
                val raw = java.util.ArrayList<String>()
                raw.addAll(com.oupao.wiz.Pins.parse(com.oupao.wiz.Cfg.fanPins()))
                if (!com.oupao.wiz.Cfg.payOn()) {
                    raw.remove("tool#aggregate_payment")
                }
                // 聚合支付算额外一个：固定了它时允许 6 个应用（7 颗图标），否则仍是 5 个
                val hasAgg = raw.contains("tool#aggregate_payment")
                val cap = if (hasAgg) 6 else 5
                val l = java.util.ArrayList<String>()
                var i = 0
                while (i < raw.size && i < cap) {
                    l.add(raw[i])
                    i++
                }
                // 用户把聚合支付加在末尾、超出 cap 时，挤掉最后一个普通应用，保证它一定进菜单
                if (hasAgg && !l.contains("tool#aggregate_payment")) {
                    if (l.size >= cap) {
                        l.removeAt(l.size - 1)
                    }
                    l.add("tool#aggregate_payment")
                }
                // 2755：@more 放在**最前**（角度最小 → 贴近底边），和旧菜单一样在底部
                val out = Array(l.size + 1) { "" }
                out[0] = "@more"
                for (i in l.indices) {
                    out[i + 1] = l[i]
                }
                // 2835 诊断：把扇形菜单**实际拿到的**列表打出来，和「更多应用」页面对比用
                com.oupao.wiz.SLog.r(
                    "r-fanpins", "FlyFanH: side=" + com.oupao.wiz.Pins.curSide +
                        " pins=" + java.util.Arrays.toString(out) +
                        " raw=" + com.oupao.wiz.Cfg.fanPins(), 2000L
                )
                return out
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("FlyFanH: 取固定应用失败", t)
                return arrayOf()
            }
        }
    }
}
