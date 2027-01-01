package com.oupao.wiz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView

/**
 * 全局字母引索浮层（性能版）。
 *
 * 贴边透明字母条 + 条正上方大气泡 + 旁边自绘的应用网格（无容器背景、全局模糊）。
 * 性能要点：
 *   1. 网格是**一个自绘 View**，换字母只 setData + invalidate，不再逐格换 ImageView；
 *   2. 图标一次性转成小 Bitmap 缓存（AdaptiveIconDrawable 直接画很贵）；
 *   3. 字母条预渲染成 Bitmap；
 *   4. 窗口/视图/数据预建复用，手势里只切可见性；
 *   5. 命中测试纯几何计算，不碰视图树。
 */
class IdxBar private constructor() {

    companion object {

        private const val BAR_W_DP = 16
        private const val ICON_DP = 52
        private const val COLS = 4
        private const val ROWS = 4
        /** ★ 分组可能有「固定应用/最近应用」两个标题 + 两段内容，最多允许这么多行 */
        private const val MAX_ROWS = 12
        private const val BAR_PERCENT = 42   // 原 38：间距增大，顶边不变、底边下延
        private const val BAR_OFFSET = 12

        @JvmField
        var wm: WindowManager? = null

        @JvmField
        var rootView: FrameLayout? = null

        @JvmField
        var layer: FrameLayout? = null

        @JvmField
        var barView: BarView? = null

        @JvmField
        var bubble: TextView? = null

        @JvmField
        var letterTitle: TextView? = null

        @JvmField
        var grid: GridView? = null

        @JvmField
        var side = 1

        @JvmField
        var sw = 0

        @JvmField
        var sh = 0

        @JvmField
        var barW = 0

        @JvmField
        var barH = 0

        @JvmField
        var barTop = 0

        @JvmField
        var gridBaseTop = 0

        @JvmField
        var bubbleH = 0

        /** 字母字号（按旧 barH 38% 算，不跟随间距变大） */
        @JvmField
        var letterTextPx = 0f

        @JvmField
        var builtSide = 0

        @JvmField
        var builtW = 0

        @JvmField
        var builtH = 0

        @JvmField
        var curIdx = -1

        @JvmField
        var hoveredIdx = -1

        @JvmField
        var lastBuzzAt = 0L

        @JvmField
        var lastMoveAt = 0L

        /** 振动等级缓存（2s），避免每换一个字母都读一次配置 */
        @JvmField
        var vibCfgAt = 0L

        @JvmField
        var vibCfgVal = -1

        private data class IndexData(
            val letters: ArrayList<String>,
            val groups: HashMap<String, ArrayList<Array<Any?>>>,
            val generation: Long
        )

        @Volatile
        private var indexData = IndexData(ArrayList(), HashMap(), 0L)

        private val dataLock = Any()
        private val dataEpoch = java.util.concurrent.atomic.AtomicLong()
        private val dataBuildId = java.util.concurrent.atomic.AtomicLong()
        private val dataGeneration = java.util.concurrent.atomic.AtomicLong()
        private val iconEpoch = java.util.concurrent.atomic.AtomicLong()

        @Volatile
        private var iconNightMode = -1

        private val iconLock = Any()
        private val iconCache = java.util.LinkedHashMap<String, Bitmap>(128, 0.75f, true)
        private val prefetchLock = Any()
        private var pendingPrefetch: PrefetchRequest? = null
        private var prefetchRunning = false
        private var lastPrefetchGeneration = -1L
        private var lastPrefetchIconEpoch = -1L

        private data class PrefetchRequest(
            val ctx: Context,
            val size: Int,
            val generation: Long,
            val iconEpoch: Long,
            val tags: List<String>
        )

        private var pageStripLetters: List<String> = emptyList()

        @JvmField
        @Volatile
        var dataAt = 0L

        @JvmField
        @Volatile
        var lastApps: ArrayList<String>? = null

        /** 最近应用文件的最后修改时间（变了就提前重建 ★ 分组） */
        @JvmField
        var recMt = 0L

        /** 3291：recents 文件 mtime 检查节流（每 5s 才 stat 一次） */
        @JvmField
        var recMtAt = 0L

        @JvmField
        var appCtx: Context? = null

        @JvmStatic
        private fun L(m: String) {
            try {
                com.oupao.wiz.SLog.i(m)
            } catch (ignore: Throwable) {
            }
        }

        /** oupao_idxbar 的窗口参数（用于动态开关背景模糊） */
        @JvmField
        var barLp: WindowManager.LayoutParams? = null

        /** 4150：模糊渐入渐出的动画（只动窗口模糊半径，不动内容 alpha —— 2849 老坑） */
        @JvmField
        var blurAnim: android.animation.ValueAnimator? = null

        @JvmField
        var blurProgress = 1f   // 当前模糊比例 0..1

        /** 把模糊半径设到指定比例（0..1），flag 也随之开关；0 时摘掉 FLAG_BLUR_BEHIND */
        @JvmStatic
        private fun applyBlurProgress(p: Float) {
            try {
                if ((rootView == null) || (wm == null) || (barLp == null)) {
                    return
                }
                blurProgress = p
                if (p > 0.001f) {
                    barLp!!.flags = barLp!!.flags or 0x4
                } else {
                    barLp!!.flags = barLp!!.flags and 0x4.inv()
                }
                val r = (com.oupao.wiz.Ui.dp(rootView!!.context, 26) * p).toInt()
                try {
                    barLp!!.javaClass.getMethod("setBlurBehindRadius", Int::class.javaPrimitiveType)
                        .invoke(barLp, r)
                } catch (ignore: Throwable) {
                }
                wm!!.updateViewLayout(rootView, barLp)
            } catch (ignore: Throwable) {
            }
        }

        /** 模糊渐入/渐出到 target；可能被 show/hide 反复打断，从当前进度接着走 */
        @JvmStatic
        private fun animateBlur(target: Float, dur: Long, endAction: Runnable?) {
            try {
                if (blurAnim != null) {
                    blurAnim!!.removeAllUpdateListeners()
                    blurAnim!!.removeAllListeners()
                    blurAnim!!.cancel()
                    blurAnim = null
                }
                if ((rootView == null) || (wm == null) || (barLp == null)) {
                    if (endAction != null) {
                        endAction.run()
                    }
                    return
                }
                val from = blurProgress
                blurAnim = android.animation.ValueAnimator.ofFloat(from, target)
                blurAnim!!.duration = dur
                blurAnim!!.interpolator = android.view.animation.DecelerateInterpolator()
                blurAnim!!.addUpdateListener { a ->
                    applyBlurProgress(a.animatedValue as Float)
                }
                blurAnim!!.addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: android.animation.Animator) {
                        applyBlurProgress(target)
                        if (endAction != null) {
                            endAction.run()
                        }
                    }
                })
                blurAnim!!.start()
            } catch (t: Throwable) {
                if (endAction != null) {
                    endAction.run()
                }
            }
        }

        /** 把索引条窗口挂回 WindowManager（主线程） */
        @JvmStatic
        private fun attachBar() {
            try {
                if ((wm == null) || (rootView == null) || (barLp == null)) {
                    return
                }
                if (rootView!!.parent == null) {
                    wm!!.addView(rootView, barLp)
                }
            } catch (ignore: Throwable) {
            }
        }

        /**
         * 把索引条窗口从 WindowManager 摘掉。
         *
         * 背景模糊是窗口级的：只改标志位的话系统还要重算/淡出图层，
         * 总会比内容慢一拍。直接摘掉窗口，内容和模糊同一帧消失。
         */
        @JvmStatic
        private fun detachBar() {
            try {
                if ((wm == null) || (rootView == null)) {
                    return
                }
                if (rootView!!.parent != null) {
                    wm!!.removeViewImmediate(rootView)
                }
            } catch (ignore: Throwable) {
            }
        }

        /**
         * 开/关背景模糊。FLAG_BLUR_BEHIND = 0x4。
         *
         * 必须跟着 show/hide 同步开关：applyBlur 只在 build 时设了一次，
         * 之后 hide() 只把 view 设成 GONE，窗口的模糊标志还在，
         * 表现就是「模糊和 app 不是一起消失」。
         */
        @JvmStatic
        private fun setBlur(on: Boolean) {
            try {
                if ((rootView == null) || (wm == null) || (barLp == null)) {
                    return
                }
                if (on) {
                    barLp!!.flags = barLp!!.flags or 0x4
                } else {
                    barLp!!.flags = barLp!!.flags and 0x4.inv()
                }
                try {
                    val r = if (on) com.oupao.wiz.Ui.dp(rootView!!.context, 26) else 0
                    barLp!!.javaClass.getMethod("setBlurBehindRadius", Int::class.javaPrimitiveType)
                        .invoke(barLp, r)
                } catch (ignore: Throwable) {
                }
                wm!!.updateViewLayout(rootView, barLp)
            } catch (ignore: Throwable) {
            }
        }

        @JvmStatic
        private fun applyBlur(ctx: Context, lp: WindowManager.LayoutParams) {
            try {
                if (android.os.Build.VERSION.SDK_INT < 31) {
                    return
                }
                lp.flags = lp.flags or 0x4
                val r = com.oupao.wiz.Ui.dp(ctx, 26)
                try {
                    val m = lp.javaClass.getMethod("setBlurBehindRadius", Int::class.javaPrimitiveType)
                    m.invoke(lp, r)
                    return
                } catch (ignore: Throwable) {
                }
                try {
                    val f = lp.javaClass.getField("blurBehindRadius")
                    f.setInt(lp, r)
                } catch (ignore: Throwable) {
                }
            } catch (ignore: Throwable) {
            }
        }

        // ---------------- 预建 / 显示 / 隐藏 ----------------

        @JvmStatic
        fun prewarm(ctx: Context?) {
            try {
                if ((layer == null) && (ctx != null) && com.oupao.wiz.Cfg.idxMaster()) {
                    build(ctx, 1)
                    if (!indexData.letters.isEmpty()) {
                        showGroup(0)
                    }
                    hide()
                    L("IdxBar: prewarm done")
                }
            } catch (t: Throwable) {
            }
        }

        /** 2836：是否被要求显示（build 可能被投递到主线程异步执行，回来时要按这个决定显不显示） */
        @JvmField
        @Volatile
        var wantShown = false

        @JvmStatic
        fun show(ctx: Context?, triggerSide: Int) {
            try {
                wantShown = true
                // 事件驱动（2918 审计第 5 项）：用户要看引索条了 → 让后台 tick 立刻刷一次「最近应用」，
                // 不再靠后台每 5s 无脑轮询 getRecentTasks。
                com.oupao.wiz.Tools.wantRecents()
                if ((rootView == null) || (builtSide != triggerSide)) {
                    drop()
                    build(ctx, triggerSide)
                }
                if (rootView == null) {
                    return
                }
                // 手势里尽量不重建数据（枚举包 + 取图标会卡 100ms+）；真空才建一次。
                // 4383：dataAt == 0 表示枚举缓存刚被失效（隐藏/卸载了应用），此时必须重建。
                if (indexData.letters.isEmpty() || dataAt == 0L) {
                    if (!buildData(ctx)) {
                        hide()
                        return
                    }
                    appCtx = ctx
                    prefetchIcons()
                }
                val data = indexData
                if (data.letters.size < 10) {
                    dataAt = 0L   // 不完整：让下一次空闲刷新尽快补齐
                }
                side = triggerSide
                curIdx = -1
                hoveredIdx = -1
                starArmed = false
                starDueAt = 0L
                panelOpened = false
                attachBar()            // 同步挂回窗口（带模糊）
                // 4150：模糊渐入（不碰内容 alpha，避开 2849 的 alpha 卡中间老坑）
                if (blurProgress < 0.999f) {
                    animateBlur(1f, 200L, null)
                }
                rootView!!.visibility = 0
                // 抢下触摸流：否则在 app 里滑索引条时，app 会同时收到这串手势（跟着滚动/点击）
                // 2849：**不要再做淡入动画**。
                //   show() 短时间内可能连跑好几次（日志里 22 次 shown），
                //   上一次的 90ms 渐变常被下一次的 setAlpha(0f) / hide() 打断，
                //   alpha 停在 0.2~0.6 → 用户看到就是「字母显示不完全」。
                try {
                    rootView!!.animate().cancel()
                } catch (ignore: Throwable) {
                }
                rootView!!.alpha = 1f
                L("IdxBar: shown side=$side letters=${data.letters.size}")
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("IdxBar: show fail", t)
                hide()
            }
        }

        @JvmStatic
        fun isShown(): Boolean = (rootView != null) && (rootView!!.visibility == 0)

        @JvmStatic
        fun hide() {
            wantShown = false
            try {
                if (rootView != null) {
                    // 2849：把 alpha 归位，免得下次 attach 时带着半透明过来
                    try {
                        rootView!!.animate().cancel()
                    } catch (ignore: Throwable) {
                    }
                    rootView!!.alpha = 1f
                    rootView!!.visibility = 8
                }
            } catch (t: Throwable) {
            }
            // 内容先消失（不淡出，保持 2849 行为），模糊渐出；渐出完成后才摘窗口——
            // 4150：这样模糊和内容都有一小段渐隐，而不是硬切。
            // 回调里判断 wantShown：若期间又 show 了（连跑），就不要摘掉新挂的窗口。
            animateBlur(0f, 160L, Runnable {
                if (!wantShown) {
                    detachBar()
                    setBlur(false)
                }
            })
            curIdx = -1
            hoveredIdx = -1
        }

        @JvmStatic
        private fun drop() {
            // 2834：**兜底多卸一次**。以前只卸 rootView，一旦这次 removeView 失败
            // （窗口已被系统摘掉 / 非主线程 / VRI abandoned），旧窗口就留在屏上，
            // 下一次 build() 再挂一个新的 → 用户看到「两条引索条重叠」。
            // 所以这里把「上一次建出来的 layer」也一并尝试摘掉，并且按 parent 判断而不是只认 rootView。
            try {
                if ((wm != null) && (rootView != null) && (rootView!!.parent != null)) {
                    wm!!.removeViewImmediate(rootView)
                }
            } catch (ignore: Throwable) {
            }
            try {
                if ((wm != null) && (lastLayer != null) && (lastLayer !== rootView)
                    && (lastLayer!!.parent != null)
                ) {
                    wm!!.removeViewImmediate(lastLayer)
                }
            } catch (ignore: Throwable) {
            }
            rootView = null
            layer = null
        }

        /** 上一次 build() 建出来的容器（用于 drop() 兜底卸载） */
        @JvmField
        var lastLayer: View? = null

        /**
         * 固定应用变了：让数据立刻失效，下一个 tick（≤1.5s）就重建 ★ 分组与字母分区。
         *
         * 原来只能等 refreshIfIdle 的 60s 过期阈值，表现就是「加了固定应用要等好一会」。
         */
        @JvmStatic
        fun invalidate() {
            synchronized(dataLock) {
                dataEpoch.incrementAndGet()
                dataAt = 0L
            }
        }

        /** 系统日夜模式变化：只失效位图并重填当前分组，不重建应用数据。 */
        @JvmStatic
        fun onConfigurationChanged() {
            try {
                val night = if (com.oupao.wiz.Dark.isNight()) 1 else 0
                if (night == iconNightMode) {
                    return
                }
                iconNightMode = night
                synchronized(iconLock) {
                    iconEpoch.incrementAndGet()
                    iconCache.clear()
                }
                synchronized(prefetchLock) {
                    pendingPrefetch = null
                    lastPrefetchGeneration = -1L
                    lastPrefetchIconEpoch = -1L
                }
                val r = rootView
                val g = grid
                val data = indexData
                val idx = curIdx
                if ((r == null) || (g == null) || (r.visibility != 0)
                    || (idx !in data.letters.indices)
                ) {
                    return
                }
                val refresh = Runnable {
                    try {
                        if ((rootView != null) && (rootView!!.visibility == 0)) {
                            showGroup(idx)
                            barView?.invalidate()
                            prefetchIcons()
                        }
                    } catch (_: Throwable) {
                    }
                }
                if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
                    refresh.run()
                } else {
                    android.os.Handler(android.os.Looper.getMainLooper()).post(refresh)
                }
            } catch (_: Throwable) {
            }
        }

        /** 仅在浮层隐藏时调用：后台把数据和图标都准备好 */
        @JvmStatic
        fun refreshIfIdle(ctx: Context?) {
            try {
                if ((ctx == null) || (rootView == null) || (rootView!!.visibility == 0)) {
                    return
                }
                val now = android.os.SystemClock.uptimeMillis()
                // 「最近应用」变了就立刻重建，不用等 60s 的 idle 间隔
                // 3291：mtime 每 5s 才 stat 一次（原来 refreshIfIdle 每个 tick 都 stat）
                if ((now - recMtAt) >= 5000L) {
                    recMtAt = now
                    try {
                        val mt = java.io.File("/data/system/oupao_cfg/recents").lastModified()
                        if (mt != recMt) {
                            recMt = mt
                            dataAt = 0L
                        }
                    } catch (ignore: Throwable) {
                    }
                }
                val data = indexData
                // 字母太少说明应用列表还没就绪（开机时常见），10s 就重试
                val gap = if (data.letters.size < 10) 10000L else 60000L
                if (data.letters.isEmpty() || dataAt == 0L || ((now - dataAt) > gap)) {
                    if (!buildData(ctx)) {
                        return
                    }
                    appCtx = ctx
                    val updated = indexData
                    if (updated.letters.size < 10) {
                        dataAt = 0L
                    }
                    prefetchIcons()
                    if (updated.letters.isNotEmpty()) {
                        showGroup(0)
                    }
                    hide()
                    L("IdxBar: idle refresh letters=${updated.letters.size}")
                }
            } catch (t: Throwable) {
            }
        }

        @JvmStatic
        private fun build(ctx: Context?, triggerSide: Int) {
            try {
                if (ctx == null) {
                    return
                }
                // 2834：**必须在主线程建窗口**。
                //   实测日志：`IdxBar: build fail : Can't create handler inside thread
                //   Thread[Oupao-IdxHeavy,…] that has not called Looper.prepare()` ——
                //   heavyTick 里的 prewarm()/refreshIfIdle() 跑在 Oupao-IdxHeavy 后台线程，
                //   那边建窗口必然抛异常；更糟的是窗口/视图状态被打断后，
                //   下一次 show() 可能留下上一份窗口 → 看到「两条引索条重叠」。
                if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
                    com.oupao.wiz.SLog.i("IdxBar: build 不在主线程 → 转投主线程")
                    val c2 = ctx
                    val s2 = triggerSide
                    android.os.Handler(android.os.Looper.getMainLooper()).post(Runnable {
                        build(c2, s2)
                        // 2836：**建完立刻按调用方的意图收拾**。
                        //   开机时 prewarm() 是先 hide() 再让这次 build() 落到主线程执行的，
                        //   build() 里 wm.addView() 默认 VISIBLE → 引索条会自己挂在屏幕上，
                        //   一直到用户第一次触摸屏幕才被 hide() 掉（用户实测的「开机自动显示」）。
                        if (!wantShown) {
                            hide()
                        }
                    })
                    return
                }
                side = triggerSide
                wm = ctx.getSystemService("window") as WindowManager?
                if (wm == null) {
                    return
                }
                val dm = ctx.resources.displayMetrics
                sw = dm.widthPixels
                sh = dm.heightPixels
                builtSide = triggerSide
                builtW = sw
                builtH = sh
                barW = com.oupao.wiz.Ui.dp(ctx, BAR_W_DP)
                barH = (sh * BAR_PERCENT) / 100
                // 字号锁定在旧间距（38%）下的大小，间距变大了字不变大
                val oldBarH = (sh * 38) / 100
                val oldCell = Math.max(1, oldBarH / Math.max(1, indexData.letters.size))
                letterTextPx = Math.min(oldCell * 0.95f, barW * 0.74f)
                barTop = ((sh - barH) / 2) + ((sh * BAR_OFFSET) / 100)
                bubbleH = (sh * 0.085f).toInt()

                layer = FrameLayout(ctx)
                layer!!.setBackgroundColor(0x44000000)

                barView = BarView(ctx)
                val blp = FrameLayout.LayoutParams(barW, barH)
                blp.gravity = Gravity.TOP or (if (side > 0) Gravity.RIGHT else Gravity.LEFT)
                blp.topMargin = barTop
                layer!!.addView(barView, blp)

                bubble = TextView(ctx)
                bubble!!.setTextSize(TypedValue.COMPLEX_UNIT_PX, bubbleH * 0.5f)
                bubble!!.typeface = Typeface.DEFAULT_BOLD
                bubble!!.setTextColor(Color.WHITE)
                bubble!!.gravity = Gravity.CENTER
                val bg = android.graphics.drawable.GradientDrawable()
                bg.shape = android.graphics.drawable.GradientDrawable.OVAL
                bg.setColor(0xE63478F6.toInt())
                bubble!!.background = bg
                val blp2 = FrameLayout.LayoutParams(bubbleH, bubbleH)
                blp2.gravity = Gravity.TOP or (if (side > 0) Gravity.RIGHT else Gravity.LEFT)
                blp2.topMargin = Math.max(
                    barTop - bubbleH - com.oupao.wiz.Ui.dp(ctx, 12),
                    com.oupao.wiz.Ui.dp(ctx, 10)
                )
                layer!!.addView(bubble, blp2)
                bubble!!.visibility = 8

                val box = android.widget.LinearLayout(ctx)
                box.orientation = android.widget.LinearLayout.VERTICAL
                letterTitle = TextView(ctx)
                letterTitle!!.setTextSize(13.0f)
                letterTitle!!.setTextColor(0xFFE8EAED.toInt())
                letterTitle!!.setShadowLayer(5f, 0f, 1f, 0xE6000000.toInt())
                box.addView(letterTitle, android.widget.LinearLayout.LayoutParams(-1, -2))

                grid = GridView(ctx)
                val gw = grid!!.getWantedW()
                val gh = grid!!.getWantedH()
                box.addView(grid, android.widget.LinearLayout.LayoutParams(gw, gh))

                gridBaseTop = barTop + ((barH - gh) / 2)
                val clp = FrameLayout.LayoutParams(gw, -2)
                clp.gravity = Gravity.TOP or (if (side > 0) Gravity.RIGHT else Gravity.LEFT)
                clp.topMargin = gridBaseTop
                if (side > 0) {
                    clp.rightMargin = barW + com.oupao.wiz.Ui.dp(ctx, 12)
                } else {
                    clp.leftMargin = barW + com.oupao.wiz.Ui.dp(ctx, 12)
                }
                layer!!.addView(box, clp)
                box.visibility = 8

                val lp = WindowManager.LayoutParams()
                lp.type = 2003
                lp.format = -3
                lp.width = -1
                lp.height = -1
                lp.flags = 0x100 or 0x8 or 0x400
                lp.gravity = Gravity.TOP or Gravity.LEFT
                barLp = lp
                applyBlur(ctx, lp)
                try {
                    lp.setTitle("oupao_idxbar")
                } catch (ignore: Throwable) {
                }
                layer!!.setOnTouchListener(View.OnTouchListener { _, e ->
                    try {
                        com.oupao.wiz.Idx.feed(e.actionMasked, e.rawX, e.rawY, side)
                    } catch (ignore: Throwable) {
                    }
                    true
                })
                wm!!.addView(layer, lp)
                rootView = layer
                lastLayer = layer   // 2834：留一份引用，drop() 兜底卸载用
                L("IdxBar: built ${sw}x$sh")
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("IdxBar: build fail", t)
                hide()
            }
        }

        // ---------------- 数据 ----------------

        /**
         * 取某个分身用户下某包的启动器条目（拿到 getLabel() 和**系统 badged icon**）。
         *
         * ⚠️ 不能用 {@code LauncherApps.getApplicationInfo(...)}：它返回的是
         * {@link android.content.pm.ApplicationInfo}（没有 getLabel()/getBadgedIcon(int)），
         * 编译期就报「找不到符号」。要 LauncherActivityInfo 必须走 getActivityList(pkg, user)。
         */
        @JvmStatic
        private fun laiOf(ctx: Context?, pkg: String?, user: Int): android.content.pm.LauncherActivityInfo? {
            try {
                val la = ctx?.getSystemService("launcherapps") as android.content.pm.LauncherApps?
                val uh = com.oupao.wiz.FrameworkExt.userHandleOf(user)
                if ((la == null) || (uh == null)) {
                    return null
                }
                val acts = la.getActivityList(pkg, uh as android.os.UserHandle)
                if ((acts != null) && (acts.size > 0)) {
                    return acts[0]
                }
            } catch (ignore: Throwable) {
            }
            return null
        }

        @JvmStatic
        private fun labelOfTag(ctx: Context?, tag: String?): String {
            // ★ 工具（tool#xxx）：包名那套解不出来，以前会显示成字面量 "tool"。
            //   名字要走 Tools.label(tag)（工具名），和「更多应用」面板一致。
            if (tag != null && tag.startsWith("tool#")) {
                try {
                    val l = com.oupao.wiz.Tools.label(tag)
                    if ((l != null) && (l.length > 0)) {
                        return l
                    }
                } catch (ignore: Throwable) {
                }
                return tag.substring(5)
            }
            val pkg = com.oupao.wiz.Pins.pkg(tag!!)
            // 分身条目（pkg#cls#userId）：标签要问那个用户，否则拿到的是主用户的名字
            val user = userOfTag(tag)
            if (user > 0) {
                try {
                    val info = laiOf(ctx, pkg!!, user)
                    if (info != null) {
                        return java.lang.String.valueOf(info.label)
                    }
                } catch (ignore: Throwable) {
                }
            }
            try {
                val ctx2 = ctx ?: return pkg!!
                val pm = ctx2.packageManager
                return java.lang.String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)))
            } catch (t: Throwable) {
                return pkg!!
            }
        }

        /** 取某个包的桌面启动 Activity（最近应用那边只给了包名，cls 得自己解析） */
        @JvmStatic
        private fun launchClsOf(ctx: Context, pkg: String, expectedEpoch: Long): String? {
            // 最近应用最多 8 条，每次 buildData 都问一遍 PM 太浪费；同一个包极少变 → 直接缓存
            val hit = clsCache[pkg]
            if (hit != null) {
                return hit
            }
            try {
                val pm = ctx.packageManager
                val it = android.content.Intent(android.content.Intent.ACTION_MAIN)
                it.addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                it.setPackage(pkg)
                val list = pm.queryIntentActivities(it, 0)
                if ((list != null) && (list.size > 0)) {
                    val ri = list[0] as android.content.pm.ResolveInfo
                    val name = ri.activityInfo?.name
                    if (name != null) {
                        synchronized(dataLock) {
                            if (expectedEpoch == dataEpoch.get()) {
                                clsCache[pkg] = name
                            }
                        }
                        return name
                    }
                }
            } catch (ignore: Throwable) {
            }
            return null
        }

        /** 从 tag（`pkg#cls` 或 `pkg#cls#userId`）取分身用户号，主用户返回 0。 */
        @JvmStatic
        private fun userOfTag(tag: String?): Int {
            try {
                val parts = tag!!.split("#".toRegex()).toTypedArray()
                if (parts.size >= 3) {
                    return parts[2].toInt()
                }
            } catch (ignore: Throwable) {
            }
            return 0
        }

        /**
         * 自己枚举可启动应用。
         *
         * 为什么不用 Pins.apps()：它有 60s 缓存，开机时枚举到不完整的列表后会一直返回那份残缺数据，
         * 重试也无效。这里直接问 PackageManager + LauncherApps（两路合并去重），
         * 并且**保留历史最多的一份**，避免某次返回少量时把已有数据变小。
         */
        /** loadApps() 的结果缓存（2918 审计第 5 项：buildData 增量）。
         *  以前每次 buildData 都全量枚举：queryIntentActivities + LauncherApps(当前用户) +
         *  LauncherApps(每个分身用户)，上百次 PM/LauncherApps IPC；而 buildData 在空闲时
         *  每 60s 就为「最近应用变了」跑一遍。现在枚举只做一次，包变化（PACKAGE_*）时失效。 */
        @JvmField
        @Volatile
        var appsCache: ArrayList<String>? = null

        @JvmField
        @Volatile
        var appsCacheAt = 0L

        /** 包变化（安装/卸载/更新）→ 丢掉应用枚举缓存，下一次 buildData 重新枚举。
         *  调用方：Sug.onHookPkg（system_server 里 hook 了 sendPackageBroadcast）。 */
        @JvmStatic
        fun invalidateApps() {
            try {
                synchronized(dataLock) {
                    appsCache = null
                    appsCacheAt = 0L
                    // 4379：应用可能刚被隐藏/卸载，旧的那份不能再靠规模更大盖回来
                    lastApps = null
                    dataAt = 0L
                    dataEpoch.incrementAndGet()
                }
                clsCache.clear()
                synchronized(iconLock) {
                    iconEpoch.incrementAndGet()
                    iconCache.clear()
                }
                synchronized(prefetchLock) {
                    pendingPrefetch = null
                    lastPrefetchGeneration = -1L
                    lastPrefetchIconEpoch = -1L
                }
                com.oupao.wiz.SLog.r("IdxApps", "IdxBar: 应用缓存已失效(包变化)", 3000L)
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("IdxBar: invalidateApps 失败", t)
            }
        }

        /** launchClsOf 的小缓存：最近应用最多 8 条，每 60s 重建一次也会重复问 PM。
         *  ★ 必须并发安全：buildData 既在 Oupao-IdxHeavy 后台线程跑（refreshIfIdle），
         *    也在主线程跑（show），普通 HashMap 并发读写会损坏（甚至自旋）。 */
        @JvmField
        val clsCache = java.util.concurrent.ConcurrentHashMap<String, String>()

        @JvmStatic
        private fun loadApps(ctx: Context, expectedEpoch: Long): ArrayList<String> {
            val cached = appsCache
            if ((cached != null) && ((android.os.SystemClock.elapsedRealtime() - appsCacheAt) < 600000L)) {
                return cached   // 10 分钟内且没有包变化事件 → 直接复用
            }
            val out = ArrayList<String>()
            // 4382：统一走 AppList（PM 权威源 + LauncherApps 补漏 + 系统隐藏/隐私模式过滤 + 分身）。
            // 原来这里手写了三份枚举，跟「更多应用」「消息提醒」「旧 AppPick」各写各的，规则一改就漏。
            try {
                for (e in com.oupao.wiz.AppList.all(ctx)) {
                    // 分身条目的标签带「（分身）」（面板那边要用），引索条格子只有 4 个字宽，
                    // 这里去掉后缀，靠系统角标区分 —— 与改造前一致。
                    val label = if (e.user > 0) e.label.replace("（分身）", "") else e.label
                    out.add(label + "\u0001" + e.tag())
                }
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("IdxBar: AppList 枚举失败", t)
            }
            if ((lastApps != null) && (lastApps!!.size > out.size)) {
                // 4379：旧列表可能还带着刚被隐藏（隐私模式）/卸载的应用。
                // 先按各自用户状态把旧条目滤一遍再比大小，否则隐藏掉的应用会被
                // 「保留更大的那份」一直盖回来（PackageManagerService.sendPackageBroadcast
                // 在本 ROM 已挪走，缓存只能靠 TTL + 这个入口失效）。
                val prev = lastApps!!
                val kept = ArrayList<String>(prev.size)
                for (t in prev) {
                    val sep = t.indexOf('\u0001')
                    val tag = if (sep >= 0) t.substring(sep + 1) else t
                    if (!tag.contains('#')) {
                        kept.add(t)
                        continue
                    }
                    val pkg = tag.substring(0, tag.indexOf('#'))
                    val u = userOfTag(tag)
                    if (com.oupao.wiz.AppVis.avail(pkg, if (u > 0) u else com.oupao.wiz.FrameworkExt.myUserId())) {
                        kept.add(t)
                    }
                }
                if (kept.size > out.size) {
                    synchronized(dataLock) {
                        if (expectedEpoch != dataEpoch.get()) {
                            return out
                        }
                        com.oupao.wiz.SLog.i("IdxBar: keep bigger list ${kept.size} > ${out.size}")
                        lastApps = kept
                        appsCache = kept
                        appsCacheAt = android.os.SystemClock.elapsedRealtime()
                    }
                    return kept
                }
            }
            synchronized(dataLock) {
                if (expectedEpoch != dataEpoch.get()) {
                    return out
                }
                lastApps = out
                // 缓存这次枚举结果：之后 buildData 只做分组（不再枚举包），直到包变化或 10 分钟过期
                appsCache = out
                appsCacheAt = android.os.SystemClock.elapsedRealtime()
            }
            com.oupao.wiz.SLog.i("IdxBar: loadApps n=${out.size}")
            return out
        }

        @JvmStatic
        private fun buildData(ctx: Context?): Boolean {
            if (ctx == null) {
                return false
            }
            val epoch = dataEpoch.get()
            val buildId = dataBuildId.incrementAndGet()
            try {
                val letters = ArrayList<String>()
                val groups = HashMap<String, ArrayList<Array<Any?>>>()
                // 按当前「更多应用方式」取对应那一套固定应用
                // 索引条自己的固定应用（与「更多应用」面板那套独立）
                val pinned = com.oupao.wiz.Pins.parse(com.oupao.wiz.Cfg.idxPins()) as ArrayList<String>?
                // ★ 常驻：它既是「已固定」分组，也是长按 2 秒呼出索引条面板的唯一入口。
                // 一旦固定应用全部清空就把 ★ 也去掉的话，就再也进不去面板了。
                val list = ArrayList<Array<Any?>>()
                if (pinned != null) {
                    for (i in pinned.indices) {
                        val tag = pinned[i] as String
                        list.add(arrayOf<Any?>(tag, labelOfTag(ctx, tag)))
                    }
                }
                // 最近应用（数据来自系统侧边栏，见 SideDock.dumpRecents → Cfg "recents"）
                // ★ 用户要求：放到 **#** 分组里（不再挂在 ★ 下）。
                val recItems = ArrayList<Array<Any?>>()
                try {
                    val rec = com.oupao.wiz.Cfg.getStrFresh("recents", "")
                    if ((rec != null) && (rec.trim { it <= ' ' }.length > 0)) {
                        val seenR = java.util.HashSet<String>()
                        if (pinned != null) {
                            for (i in pinned.indices) {
                                seenR.add(java.lang.String.valueOf(pinned[i]))
                            }
                        }
                        val lines = rec.split("\n".toRegex()).toTypedArray()
                        var i = 0
                        while ((i < lines.size) && (recItems.size < 8)) {
                            val line = lines[i]
                            val c = line.indexOf('\u0001')
                            if (c <= 0) {
                                i++
                                continue
                            }
                            val label = line.substring(0, c).trim { it <= ' ' }
                            val pkg = line.substring(c + 1).trim { it <= ' ' }
                            if ((pkg.length == 0) || (label.length == 0)) {
                                i++
                                continue
                            }
                            val cls = launchClsOf(ctx, pkg, epoch)
                            if (cls == null) {
                                i++
                                continue
                            }
                            val tag = "$pkg#$cls"
                            if (!seenR.add(tag)) {
                                i++
                                continue
                            }
                            recItems.add(arrayOf<Any?>(tag, label))
                            i++
                        }
                        L("IdxBar: 最近应用 n=${recItems.size}")
                    }
                } catch (ignore: Throwable) {
                }
                letters.add("★")
                groups["★"] = list
                val apps = loadApps(ctx, epoch)
                val tmp = HashMap<String, ArrayList<Array<Any?>>>()
                if (apps != null) {
                    for (i in apps.indices) {
                        val pin = apps[i]
                        val c = pin.indexOf('\u0001')
                        val label = if (c > 0) pin.substring(0, c) else pin
                        val tag = if (c > 0) pin.substring(c + 1) else pin
                        // ★ 不再因为「已固定」就把应用从字母分组里剔除：
                        //   否则某个字母下的应用全被固定时，那个字母会整块消失
                        //   （用户反馈「全局引索条字母 A 没有了」就是这么来的）。
                        //   现在 ★ 只是一个快捷分组，应用同时保留在它自己的字母下。
                        val lt = com.oupao.wiz.PinUI.firstLetter(label)
                        var l = tmp[lt]
                        if (l == null) {
                            l = ArrayList()
                            tmp[lt] = l
                        }
                        l.add(arrayOf<Any?>(tag, label))
                    }
                }
                val alpha = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#"
                for (i in alpha.indices) {
                    val ch = java.lang.String.valueOf(alpha[i])
                    val l = tmp[ch]
                    if ((l != null) && (l.size > 0)) {
                        letters.add(ch)
                        groups[ch] = l
                    }
                }
                val sb = StringBuilder()
                for (i in letters.indices) {
                    val g = groups[letters[i]]
                    sb.append(letters[i]).append(if (g == null) 0 else g.size).append(' ')
                }
                // ★ 最近应用挂到 # 分组末尾（用户要求），带一个分区标题
                if (recItems.size > 0) {
                    var g = groups["#"]
                    if (g == null) {
                        g = ArrayList()
                        groups["#"] = g
                        letters.add("#")
                    }
                    g.add(arrayOf<Any?>("@h:\u6700\u8fd1\u5e94\u7528", "\u6700\u8fd1\u5e94\u7528"))
                    g.addAll(recItems)
                    sb.append("#+最近").append(recItems.size)
                }
                synchronized(dataLock) {
                    if ((epoch != dataEpoch.get()) || (buildId != dataBuildId.get())) {
                        return false
                    }
                    val snapshot = IndexData(letters, groups, dataGeneration.incrementAndGet())
                    indexData = snapshot
                    dataAt = android.os.SystemClock.uptimeMillis()
                }
                com.oupao.wiz.SLog.i("IdxBar: groups $sb")
                return true
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("IdxBar: buildData fail", t)
                return false
            }
        }

        // ---------------- 手势 ----------------

        // ---------------- ★ 长按 2 秒 → 呼出索引条自己的固定应用面板 ----------------

        private const val STAR_HOLD_MS = 2000L

        @JvmField
        var starArmed = false

        @JvmField
        var panelOpened = false

        /** 期望触发时刻（uptimeMillis）；重新计时会推后，旧定时器因此作废 */
        @JvmField
        var starDueAt = 0L

        @JvmField
        val STAR_OPEN = object : Runnable {
            override fun run() {
                try {
                    if (!starArmed) {
                        return
                    }
                    val now = android.os.SystemClock.uptimeMillis()
                    if ((now + 40L) < starDueAt) {
                        // 旧定时器提前醒了（手指重新进入过 ★）→ 按剩余时间重挂
                        if (rootView != null) {
                            rootView!!.postDelayed(this, starDueAt - now)
                        }
                        return
                    }
                    starArmed = false
                    starDueAt = 0L
                    panelOpened = true
                    hide()
                    L("IdxBar: ★ 长按 2s 呼出索引条固定应用面板")
                    com.oupao.wiz.MorePanel.showIdx()
                } catch (t: Throwable) {
                }
            }
        }

        /** 手指停在 ★ 上开始计时；离开 ★ 立刻作废 */
        @JvmStatic
        private fun armStar(on: Boolean) {
            try {
                if (on) {
                    if (starArmed) {
                        return
                    }
                    starArmed = true
                    starDueAt = android.os.SystemClock.uptimeMillis() + STAR_HOLD_MS
                    if (rootView != null) {
                        rootView!!.postDelayed(STAR_OPEN, STAR_HOLD_MS)
                    }
                } else {
                    starArmed = false
                    starDueAt = 0L
                }
            } catch (t: Throwable) {
            }
        }

        @JvmStatic
        fun setByY(y: Int): Boolean {
            try {
                val t = android.os.SystemClock.uptimeMillis()
                if ((t - lastMoveAt) < 6L) {
                    return false
                }
                lastMoveAt = t
                val data = indexData
                val n = data.letters.size
                if ((n <= 0) || (rootView == null) || (rootView!!.visibility != 0)) {
                    return false
                }
                var i = (((y - barTop).toLong() * n) / Math.max(1, barH)).toInt()
                if (i < 0) {
                    i = 0
                }
                if (i >= n) {
                    i = n - 1
                }
                if (i == curIdx) {
                    return false
                }
                // 迟滞（死区）：刚进入新格子时不立刻切换，手指要越过格子中线附近一段才算数。
                // 不然指尖一抖就会跳到下一个字母。
                if (curIdx >= 0) {
                    val cell = Math.max(1, barH / Math.max(1, n))
                    val slop = (cell * 0.30f).toInt()
                    if (i > curIdx) {
                        // 向下跨：需越过新格子上边界 + slop
                        val boundary = barTop + i * cell
                        if (y < boundary + slop) {
                            return false
                        }
                    } else {
                        // 向上跨：需越过新格子下边界 - slop
                        val boundary = barTop + (i + 1) * cell
                        if (y > boundary - slop) {
                            return false
                        }
                    }
                }
                curIdx = i
                armStar("\u2605" == data.letters[i])
                if (barView != null) {
                    barView!!.invalidate()
                }
                showGroup(i)
                if ((t - lastBuzzAt) > 60L) {
                    lastBuzzAt = t
                    try {
                        // 振动等级 2s 内复用：以前每换一个字母都去读一次配置（走文件），
                        // 快速拖动时这就是实打实的抖动来源。
                        if ((t - vibCfgAt) > 2000L) {
                            vibCfgAt = t
                            vibCfgVal = com.oupao.wiz.Cfg.pinVibLevel()
                        }
                        val lv = vibCfgVal
                        if (lv > 0) {
                            com.oupao.wiz.Idx.buzzAsync(lv)
                        }
                    } catch (ignore: Throwable) {
                    }
                }
                return true
            } catch (t: Throwable) {
                return false
            }
        }

        // ---------------- 停留 1.5s → 全屏打开 ----------------

        /** 停留多久算「选中」→ 全屏打开（松手 = 小窗，见 Idx.launch） */
        private const val HOLD_MS = 1500L

        @JvmField
        var holdH: android.os.Handler? = null

        @JvmField
        var holdRun: Runnable? = null

        @JvmField
        var holdIdx = -1

        @JvmStatic
        private fun armHold(app: Array<Any?>?, idx: Int) {
            cancelHold()
            if ((app == null) || (idx < 0)) {
                return
            }
            val tag = java.lang.String.valueOf(app[0])
            holdIdx = idx
            if (holdH == null) {
                holdH = android.os.Handler(android.os.Looper.getMainLooper())
            }
            holdRun = Runnable {
                holdRun = null
                try {
                    if ((hoveredIdx != holdIdx) || (rootView == null)
                        || (rootView!!.visibility != 0)
                    ) {
                        return@Runnable
                    }
                    L("IdxBar: 停留 1.5s → 全屏打开 $tag")
                    try {
                        com.oupao.wiz.Idx.buzzAsync(2)
                    } catch (ignore: Throwable) {
                    }
                    hide()
                    launchFull(tag)
                } catch (t: Throwable) {
                    com.oupao.wiz.SLog.e("IdxBar: 停留启动失败", t)
                }
            }
            holdH!!.postDelayed(holdRun!!, HOLD_MS)
        }

        @JvmStatic
        private fun cancelHold() {
            try {
                if ((holdRun != null) && (holdH != null)) {
                    holdH!!.removeCallbacks(holdRun!!)
                }
            } catch (ignore: Throwable) {
            }
            holdRun = null
            holdIdx = -1
        }

        /**
         * 以**全屏**打开（不在小窗里）。
         *
         * 走 `Cfg.sysContext().startActivity(...)`：调用方是 system uid，
         * `CrossZoom` 的 SKIP_CALLERS 会放行，不会把小窗规则套上去。
         * 分身条目用 `LauncherApps.startMainActivity`（带 userId），同样不带窗口模式 = 全屏。
         */
        /** 4135：桌面场景全屏打开（Idx.launch 桌面分流用） */
        @JvmStatic
        fun launchFullPub(tag: String) {
            launchFull(tag)
        }

        @JvmStatic
        private fun launchFull(tag: String) {
            try {
                val ctx = if (appCtx != null) appCtx else com.oupao.wiz.Cfg.sysContext()
                if (ctx == null) {
                    return
                }
                if (tag.startsWith("tool#")) {
                    com.oupao.wiz.Tools.fireFromSide(ctx, tag.substring(5), side <= 0)
                    return
                }
                val parts = tag.split("#".toRegex()).toTypedArray()
                if (parts.size < 2) {
                    return
                }
                val pkg = parts[0]
                val cls = parts[1]
                var user = 0
                if (parts.size >= 3) {
                    try {
                        user = parts[2].toInt()
                    } catch (ignore: Throwable) {
                    }
                }
                val cn = android.content.ComponentName(pkg, cls)
                if (user > 0) {
                    val la = ctx.getSystemService("launcherapps") as android.content.pm.LauncherApps?
                    val uh = com.oupao.wiz.FrameworkExt.userHandleOf(user)
                    if ((la != null) && (uh != null)) {
                        val opts = android.app.ActivityOptions.makeBasic()
                        opts.setLaunchDisplayId(0)
                        la.startMainActivity(cn, uh as android.os.UserHandle, null, opts.toBundle())
                        L("IdxBar: 全屏(分身)启动 $tag")
                        return
                    }
                }
                val it = android.content.Intent(android.content.Intent.ACTION_MAIN)
                it.addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                it.setComponent(cn)
                it.setPackage(pkg)
                it.addFlags(268435456)
                ctx.startActivity(it)
                L("IdxBar: 全屏启动 $tag")
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("IdxBar: 全屏启动失败", t)
            }
        }

        @JvmStatic
        fun hover(x: Int, y: Int) {
            try {
                if ((grid == null) || (rootView == null) || (rootView!!.visibility != 0)) {
                    return
                }
                val loc = IntArray(2)
                grid!!.getLocationOnScreen(loc)
                val h = grid!!.hitTest(x - loc[0], y - loc[1])
                if (h == hoveredIdx) {
                    return
                }
                hoveredIdx = h
                grid!!.setHover(h)
                // ★ 选中（悬停到）一个应用时给一次振动（用户要求）。
                //   强度沿用「索引滑动」的振动设置（Cfg.pinVibLevel），和换字母一致。
                if (h >= 0) {
                    try {
                        val now = android.os.SystemClock.uptimeMillis()
                        if ((now - lastBuzzAt) > 40L) {
                            lastBuzzAt = now
                            if ((now - vibCfgAt) > 2000L) {
                                vibCfgAt = now
                                vibCfgVal = com.oupao.wiz.Cfg.pinVibLevel()
                            }
                            val lv = vibCfgVal
                            if (lv > 0) {
                                com.oupao.wiz.Idx.buzzAsync(lv)
                            }
                        }
                    } catch (ignore: Throwable) {
                    }
                }
                // ★ 停在某个 app 上 1.5s → 直接全屏打开（松手仍然是原来的小窗打开）
                try {
                    val data = indexData
                    val list2 = if ((curIdx >= 0) && (curIdx < data.letters.size))
                        data.groups[data.letters[curIdx]] else null
                    val app = if ((list2 != null) && (h >= 0) && (h < list2.size)) list2[h] else null
                    armHold(app, h)
                } catch (ignore: Throwable) {
                }
            } catch (t: Throwable) {
            }
        }

        @JvmStatic
        fun release() {
            try {
                armStar(false)
                if (panelOpened) {
                    panelOpened = false
                    hoveredIdx = -1
                    return
                }
                val h = hoveredIdx
                val data = indexData
                val list = if ((curIdx >= 0) && (curIdx < data.letters.size))
                    data.groups[data.letters[curIdx]] else null
                var app: Array<Any?>? = null
                if ((list != null) && (h >= 0) && (h < list.size)) {
                    app = list[h]
                }
                hoveredIdx = -1
                hide()
                if (app != null) {
                    // 只有真的选中了才打日志：release() 会被感应条区域内任何一次抬手触发，
                    // 无条件打印会把 oupao.log 刷爆（实测半小时 458 条全是没有悬停的）。
                    L("IdxBar: release hovered=${app[1]}")
                    com.oupao.wiz.Idx.launch(app)
                }
            } catch (t: Throwable) {
                hide()
            }
        }

        @JvmStatic
        private fun showGroup(i: Int) {
            try {
                val data = indexData
                if ((grid == null) || (i < 0) || (i >= data.letters.size)) {
                    return
                }
                cancelHold()
                val lt = data.letters[i]
                val list = data.groups[lt]
                hoveredIdx = -1
                val box = grid!!.parent as? View ?: return
                box.visibility = 0
                letterTitle!!.text = if (lt == "\u2605") "\u56fa\u5b9a\u5e94\u7528" else lt
                if (bubble != null) {
                    bubble!!.text = lt
                    bubble!!.visibility = if (lt == "\u2605") 8 else 0
                }
                grid!!.setData(list, lt)
                // 卡片按选中字母定位（居中在该字母旁边）
                try {
                    val cell = barH / Math.max(1, data.letters.size)
                    val cy = barTop + i * cell + cell / 2
                    // box = 标题 + 网格；要让「app 网格」与所选字母同高，
                    // 原来对齐的是 box 顶部（标题占了约 20dp），所以 app 整体偏下
                    var titleH = 0
                    try {
                        if (letterTitle != null) {
                            titleH = letterTitle!!.height
                        }
                    } catch (ignore: Throwable) {
                    }
                    if (titleH <= 0) {
                        titleH = com.oupao.wiz.Ui.dp(box.context, 22)
                    }
                    // ★ 高度必须用**当前这组数据**的实际高度（grid.setData 刚按内容算过）。
                    //   原来用的是 build 时那个空网格的 LayoutParams 高度，
                    //   内容多的字母（比如 ★ 有固定应用+最近应用）会被判断成"放得下"，
                    //   结果往下溢出屏幕、底部被切掉。
                    val gridH = grid!!.getWantedH()
                    val boxH = titleH + gridH
                    // ★ box 的高度必须**显式**改成当前内容的实际高度：
                    //   以前 box 是 wrap_content，只改 grid 的 LayoutParams 时布局不一定及时重跑，
                    //   结果 ★ 这种行数多的分组被按 4 行高度裁剪 —— 最底下的文字被切掉
                    //   （用户反馈「星号页最底下文字被遮挡」）。
                    try {
                        val blp = box.layoutParams as FrameLayout.LayoutParams
                        if ((blp.height != boxH)) {
                            blp.height = boxH
                            box.layoutParams = blp
                        }
                        box.requestLayout()
                    } catch (ignore: Throwable) {
                    }
                    // ★ 让「分区字母」的中心对准引索条上该字母的中心（以前是网格顶对齐字母，
                    //   看着总是偏上；后半段还会因为下面这步被压得更上）。
                    var target = cy - titleH / 2
                    val top = com.oupao.wiz.Ui.dp(box.context, 30)
                    val margin = com.oupao.wiz.Ui.dp(box.context, 24)
                    if (target < top) {
                        target = top
                    }
                    // ★ 用户要求：内容太多放不下时**自动往上顶**（而不是硬停在某个 max 上），
                    //   保证这一组整体始终在屏幕内，同时尽量贴着当前字母。
                    val bottomLimit = sh - boxH - margin
                    if ((bottomLimit > top) && (target > bottomLimit)) {
                        target = bottomLimit
                    }
                    box.translationY = (target - gridBaseTop).toFloat()
                } catch (ignore: Throwable) {
                }
            } catch (t: Throwable) {
                com.oupao.wiz.SLog.e("IdxBar: showGroup fail", t)
            }
        }

        /** 后台预取图标，只填缓存空位；请求合并为单个 worker。 */
        @JvmStatic
        private fun prefetchIcons() {
            try {
                val ctx = appCtx ?: return
                val data = indexData
                val iconSize = com.oupao.wiz.Ui.dp(ctx, ICON_DP)
                val epoch = iconEpoch.get()
                val tags = java.util.LinkedHashSet<String>()
                for (letter in data.letters) {
                    val list = data.groups[letter] ?: continue
                    for (item in list) {
                        val tag = java.lang.String.valueOf(item[0])
                        if (!tag.startsWith("@h:")) {
                            tags.add(tag)
                        }
                    }
                }
                val request = PrefetchRequest(
                    ctx,
                    iconSize,
                    data.generation,
                    epoch,
                    ArrayList(tags)
                )
                var startWorker = false
                synchronized(prefetchLock) {
                    if ((lastPrefetchGeneration == request.generation)
                        && (lastPrefetchIconEpoch == request.iconEpoch)
                    ) {
                        return
                    }
                    lastPrefetchGeneration = request.generation
                    lastPrefetchIconEpoch = request.iconEpoch
                    pendingPrefetch = request
                    if (!prefetchRunning) {
                        prefetchRunning = true
                        startWorker = true
                    }
                }
                if (!startWorker) {
                    return
                }
                try {
                    Thread({
                        while (true) {
                            val next = synchronized(prefetchLock) {
                                val pending = pendingPrefetch
                                pendingPrefetch = null
                                if (pending == null) {
                                    prefetchRunning = false
                                }
                                pending
                            } ?: return@Thread
                            try {
                                var loaded = 0
                                for (tag in next.tags) {
                                    if ((iconEpoch.get() != next.iconEpoch)
                                        || (dataGeneration.get() != next.generation)
                                    ) {
                                        break
                                    }
                                    val key = iconKey(tag, next.size) ?: continue
                                    val state = synchronized(iconLock) {
                                        Pair(iconCache.containsKey(key), iconCache.size >= ICON_CACHE_MAX)
                                    }
                                    if (state.first) {
                                        continue
                                    }
                                    if (state.second) {
                                        break
                                    }
                                    if (iconOf(next.ctx, tag, next.size, true, next.iconEpoch) != null) {
                                        loaded++
                                    }
                                }
                                if (loaded > 0) {
                                    L("IdxBar: prefetch icons n=$loaded")
                                }
                            } catch (t: Throwable) {
                                com.oupao.wiz.SLog.e("IdxBar: prefetch fail", t)
                            }
                        }
                    }, "oupao-idx-prefetch").apply { isDaemon = true }.start()
                } catch (t: Throwable) {
                    synchronized(prefetchLock) {
                        prefetchRunning = false
                        pendingPrefetch = null
                        lastPrefetchGeneration = -1L
                        lastPrefetchIconEpoch = -1L
                    }
                    com.oupao.wiz.SLog.e("IdxBar: prefetch start fail", t)
                }
            } catch (t: Throwable) {
            }
        }

        // ---------------- 图标位图缓存 ----------------

        private const val ICON_CACHE_MAX = 96

        private fun iconNightKey(): Int {
            val cached = iconNightMode
            if (cached >= 0) {
                return cached
            }
            val current = try {
                if (com.oupao.wiz.Dark.isNight()) 1 else 0
            } catch (_: Throwable) {
                0
            }
            iconNightMode = current
            return current
        }

        @JvmStatic
        private fun iconKey(tag: String?, size: Int): String? {
            if ((tag == null) || tag.startsWith("@h:")) {
                return null
            }
            return try {
                val isTool = tag.startsWith("tool#")
                val pkg = if (isTool) tag else com.oupao.wiz.Pins.pkg(tag)
                "$pkg@${userOfTag(tag)}@$size@${if (iconNightKey() != 0) "D" else "L"}"
            } catch (ignore: Throwable) {
                null
            }
        }

        @JvmStatic
        private fun iconOf(
            ctx: Context,
            tag: String?,
            size: Int,
            prefetchOnly: Boolean = false,
            expectedEpoch: Long = iconEpoch.get()
        ): Bitmap? {
            val appTag = tag ?: return null
            val key = iconKey(appTag, size) ?: return null
            synchronized(iconLock) {
                val cached = iconCache[key]
                if (cached != null) {
                    return cached
                }
                if (prefetchOnly && (iconCache.size >= ICON_CACHE_MAX)) {
                    return null
                }
            }
            if (iconEpoch.get() != expectedEpoch) {
                return null
            }
            var bitmap: Bitmap? = null
            try {
                val isTool = appTag.startsWith("tool#")
                val pkg = if (isTool) appTag else com.oupao.wiz.Pins.pkg(appTag)
                val user = userOfTag(appTag)
                var drawable: Drawable? = null
                if (isTool) {
                    // ★ 工具（tool#xxx）：图标来自侧边栏的资源，走 Tools.drawable（和面板一致）。
                    //   以前按包名取 → "tool" 不是包名 → 图标为空，只剩一行字。
                    try {
                        drawable = com.oupao.wiz.Tools.drawable(ctx, appTag)
                    } catch (ignore: Throwable) {
                    }
                } else if (user > 0) {
                    // 分身：用该用户下的系统 badged icon —— 里面自带系统画的分身角标
                    // （与桌面、扇形菜单、消息气泡同一套做法，不自己画「分」字）
                    try {
                        val info = laiOf(ctx, pkg, user)
                        if (info != null) {
                            drawable = info.getBadgedIcon(ctx.resources.displayMetrics.densityDpi)
                        }
                    } catch (ignore: Throwable) {
                    }
                }
                if ((drawable == null) && !isTool) {
                    drawable = ctx.packageManager.getApplicationIcon(pkg!!)
                }
                val iconDrawable = drawable ?: return null
                val renderedBitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
                bitmap = renderedBitmap
                val canvas = Canvas(renderedBitmap)
                if (isTool) {
                    // ★ 工具图标要「和 app 图标一样的观感」：app 图标（自适应图标）本身
                    //   自带留白 + 圆角，而侧边栏的工具图标是**满幅方块**（直接画会又大又是直角，
                    //   和旁边的 app 图标完全不搭）。这里按同一比例缩进去 + 圆角裁剪。
                    val inset = size * 0.06f
                    val r = (size - inset * 2f) * 0.24f
                    val rect = android.graphics.RectF(inset, inset, size - inset, size - inset)
                    val path = android.graphics.Path()
                    path.addRoundRect(rect, r, r, android.graphics.Path.Direction.CW)
                    val save = canvas.save()
                    canvas.clipPath(path)
                    iconDrawable.setBounds(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())
                    iconDrawable.draw(canvas)
                    canvas.restoreToCount(save)
                } else {
                    iconDrawable.setBounds(0, 0, size, size)
                    iconDrawable.draw(canvas)
                }
            } catch (t: Throwable) {
                bitmap?.recycle()
                return null
            }

            val rendered = bitmap
            synchronized(iconLock) {
                if (iconEpoch.get() != expectedEpoch) {
                    rendered.recycle()
                    return null
                }
                val cached = iconCache[key]
                if (cached != null) {
                    rendered.recycle()
                    return cached
                }
                if (prefetchOnly) {
                    if (iconCache.size >= ICON_CACHE_MAX) {
                        rendered.recycle()
                        return null
                    }
                } else {
                    while (iconCache.size >= ICON_CACHE_MAX) {
                        val eldest = iconCache.entries.iterator()
                        if (!eldest.hasNext()) {
                            break
                        }
                        eldest.next()
                        eldest.remove()
                    }
                }
                iconCache[key] = rendered
                return rendered
            }
        }

        // ---------------- 设置页复用（4064） ----------------

        /** 「消息提醒→按应用设置」复用同一个 BarView 的绘制，不启动桌面 overlay。 */
        @JvmStatic
        fun newPageStrip(c: Context): View = BarView(c, true)

        /** 设置页字母列表（A-Z + #）；textPx 为字号，BarView 会按格子高度再收敛。 */
        @JvmStatic
        fun initPageStrip(list: ArrayList<String>?, textPx: Float) {
            pageStripLetters = if (list == null) ArrayList() else ArrayList(list)
            letterTextPx = textPx
            curIdx = -1
        }

        /** 设置页当前高亮字母（-1 = 无）。 */
        @JvmStatic
        fun setPageStripCur(idx: Int) {
            curIdx = idx
        }
    }

    // ---------------- 自绘网格 ----------------

    class GridView internal constructor(c: Context) : View(c) {
        private val apps = ArrayList<Array<Any?>>()
        private val bmps = ArrayList<Bitmap?>()
        private val pText = Paint(Paint.ANTI_ALIAS_FLAG)
        private val pBitmap = Paint(Paint.FILTER_BITMAP_FLAG)
        private val rTmp = Rect()
        private var icon = 0
        private var cellW = 0
        private var cellH = 0
        private var labelH = 0
        /** 分区标题行的高度：比图标行矮，这样「标题→下面图标」的间距和其它分区一致 */
        private var headH = 0
        /** 标题字号：和「固定应用」（外层 letterTitle 13sp）保持一致 */
        private var headTextSize = 0f
        private var labelTextSize = 0f
        private var hover = -1
        private var appPos = IntArray(0)
        private var posApp = IntArray(COLS * MAX_ROWS)
        private var rowHead = IntArray(MAX_ROWS)
        private var rowTop = IntArray(MAX_ROWS)
        private var rowHeight = IntArray(MAX_ROWS)
        private var rowsTotal = ROWS
        private var totalH = 0

        init {
            icon = com.oupao.wiz.Ui.dp(c, ICON_DP)
            cellW = icon + com.oupao.wiz.Ui.dp(c, 10)
            labelH = com.oupao.wiz.Ui.dp(c, 18)
            cellH = icon + labelH
            headH = com.oupao.wiz.Ui.dp(c, 30)
            headTextSize = TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP, 13f,
                c.resources.displayMetrics
            )
            labelTextSize = com.oupao.wiz.Ui.dp(c, 10).toFloat()
            pText.color = Color.WHITE
            pText.textAlign = Paint.Align.CENTER
            pText.textSize = labelTextSize
            pText.setShadowLayer(4f, 0f, 1f, 0xE6000000.toInt())
            java.util.Arrays.fill(rowHeight, cellH)
            totalH = cellH * ROWS
        }

        fun getWantedW(): Int = cellW * COLS

        fun getWantedH(): Int = if (totalH > 0) totalH else cellH * ROWS

        fun setData(list: ArrayList<Array<Any?>>?, lt: String?) {
            apps.clear()
            bmps.clear()
            if (list != null) {
                apps.addAll(list)
            }
            for (i in apps.indices) {
                val t = java.lang.String.valueOf(apps[i][0])
                if (t.startsWith("@h:")) {
                    bmps.add(null)          // 标题行不取图标
                } else {
                    bmps.add(iconOf(context, t, icon))
                }
            }
            layoutGrid()
            hover = -1
            // 行数变了要把自身高度也改掉（分区标题/内容多少都会影响）
            try {
                val lp = layoutParams
                val want = getWantedH()
                if ((lp != null) && (lp.height != want)) {
                    lp.height = want
                    setLayoutParams(lp)
                    requestLayout()
                }
            } catch (ignore: Throwable) {
            }
            invalidate()
        }

        /**
         * 计算每个条目落在第几行、以及**每行的 y 与行高**。
         *
         * 标题行用较矮的 `headH`（不是整格 cellH），这样「分区标题 → 下面图标」
         * 的间距和「固定应用」那种外层标题一致，不会显得空一大截。
         */
        private fun layoutGrid() {
            appPos = IntArray(apps.size)
            java.util.Arrays.fill(appPos, -1)
            posApp = IntArray(COLS * MAX_ROWS)
            java.util.Arrays.fill(posApp, -1)
            rowHead = IntArray(MAX_ROWS)
            java.util.Arrays.fill(rowHead, -1)
            rowTop = IntArray(MAX_ROWS)
            rowHeight = IntArray(MAX_ROWS)
            java.util.Arrays.fill(rowHeight, cellH)
            var row = 0
            var col = 0
            var y = 0
            for (i in apps.indices) {
                val t = java.lang.String.valueOf(apps[i][0])
                if (t.startsWith("@h:")) {
                    if (col != 0) {
                        col = 0
                        y += cellH
                        row++
                    }
                    if (row < MAX_ROWS) {
                        rowHead[row] = i
                        rowTop[row] = y
                        rowHeight[row] = headH
                        y += headH
                    }
                    row++
                } else {
                    if (row >= MAX_ROWS) {
                        continue
                    }
                    if (col == 0) {
                        rowTop[row] = y
                        rowHeight[row] = cellH
                    }
                    val pos = row * COLS + col
                    appPos[i] = pos
                    posApp[pos] = i
                    col++
                    if (col >= COLS) {
                        col = 0
                        y += cellH
                        row++
                    }
                }
            }
            if (col > 0) {
                y += cellH
                row++
            }
            rowsTotal = Math.max(1, row)
            totalH = Math.max(cellH, y)
        }

        fun setHover(h: Int) {
            hover = h
            invalidate()
        }

        fun hitTest(lx: Int, ly: Int): Int {
            if ((lx < 0) || (ly < 0)) {
                return -1
            }
            val col = lx / cellW
            if ((col < 0) || (col >= COLS)) {
                return -1
            }
            var row = -1
            for (r in 0 until rowsTotal) {
                if ((ly >= rowTop[r]) && (ly < rowTop[r] + rowHeight[r])) {
                    row = r
                    break
                }
            }
            if ((row < 0) || (row >= rowHead.size)) {
                return -1
            }
            if (rowHead[row] >= 0) {
                return -1          // 标题行不可点
            }
            val pos = row * COLS + col
            if ((pos < 0) || (pos >= posApp.size)) {
                return -1
            }
            return posApp[pos]
        }

        override fun onDraw(cv: Canvas) {
            for (r in 0 until rowsTotal) {
                val ry = rowTop[r]
                if ((r < rowHead.size) && (rowHead[r] >= 0)) {
                    // 分区标题：整行、左对齐；字号/颜色与外层「固定应用」标题一致
                    val hi = rowHead[r]
                    val label = java.lang.String.valueOf(apps[hi][1])
                    pText.textAlign = Paint.Align.LEFT
                    pText.setColor(0xFFE8EAED.toInt())
                    pText.textSize = headTextSize
                    cv.drawText(label, com.oupao.wiz.Ui.dp(context, 2).toFloat(),
                        ry + rowHeight[r] * 0.78f, pText)
                    pText.textSize = labelTextSize
                    pText.textAlign = Paint.Align.CENTER
                    continue
                }
                for (col in 0 until COLS) {
                    val pos = r * COLS + col
                    val i = if ((pos >= 0) && (pos < posApp.size)) posApp[pos] else -1
                    if (i < 0) {
                        continue
                    }
                    val on = i == hover
                    val cx = col * cellW
                    val bmp = if (i < bmps.size) bmps[i] else null
                    if (bmp != null) {
                        val px = cx + (cellW - icon) / 2
                        val py = ry + if (on) -com.oupao.wiz.Ui.dp(context, 3) else 0
                        rTmp.set(px, py, px + icon, py + icon)
                        cv.drawBitmap(bmp, null, rTmp, pBitmap)
                    }
                    var label = java.lang.String.valueOf(apps[i][1])
                    if (label.length > 4) {
                        label = label.substring(0, 4)
                    }
                    pText.setColor(if (on) 0xFF7FB2FF.toInt() else Color.WHITE)
                    cv.drawText(label, cx + cellW / 2f, ry + icon + labelH * 0.72f, pText)
                }
            }
        }
    }

    // ---------------- 字母条（预渲染） ----------------

    class BarView internal constructor(c: Context, private val pageStrip: Boolean = false) : View(c) {
        private var cache: Bitmap? = null
        private var cacheLetters: List<String>? = null
        /** 选中字母用的画笔（字段化：以前每次 onDraw 都 new 一个，拖动时会掉帧） */
        private val sel = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            sel.typeface = Typeface.DEFAULT_BOLD
            sel.textAlign = Paint.Align.CENTER
            // 选中字母：**只把字母本身染成蓝色，不画圆**
            sel.setColor(0xFF7FB2FF.toInt())
        }

        override fun onDraw(cv: Canvas) {
            val data = indexData
            val letters = if (pageStrip) pageStripLetters else data.letters
            val n = letters.size
            if (n <= 0) {
                return
            }
            val w = width
            val h = height
            if ((w <= 0) || (h <= 0)) {
                return
            }
            if ((cache == null) || (cache!!.width != w) || (cache!!.height != h)
                || (cacheLetters !== letters)
            ) {
                cache = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                cacheLetters = letters
                val c2 = Canvas(cache!!)
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.typeface = Typeface.DEFAULT_BOLD
                p.textAlign = Paint.Align.CENTER
                p.setColor(0xFFDADCE0.toInt())
                p.setShadowLayer(4f, 0f, 1f, 0xF2000000.toInt())
                val cell = h.toFloat() / n
                // 2849：字号按**当前格子高度**现算。
                //   letterTextPx 是 build() 时算的，而 letters 之后可能变化（idle refresh），
                //   格子变矮而字号不变 → 字母互相重叠、或最后几个被边界裁掉。
                var ts = Math.min(letterTextPx, cell * 0.86f)
                if (ts < 8f) {
                    ts = Math.min(8f, cell)
                }
                p.textSize = ts
                for (i in 0 until n) {
                    val cy = i * cell + cell / 2f
                    val base = cy - (p.descent() + p.ascent()) / 2f
                    c2.drawText(letters[i], w / 2f, base, p)
                }
            }
            cv.drawBitmap(cache!!, 0f, 0f, null)
            if ((curIdx >= 0) && (curIdx < n)) {
                val cell = h.toFloat() / n
                val cy = curIdx * cell + cell / 2f
                // 只重画选中的那个字母（蓝色），不画圆形背景
                sel.textSize = Math.min(letterTextPx, cell * 0.86f)
                val base = cy - (sel.descent() + sel.ascent()) / 2f
                cv.drawText(letters[curIdx], w / 2f, base, sel)
            }
        }
    }
}
