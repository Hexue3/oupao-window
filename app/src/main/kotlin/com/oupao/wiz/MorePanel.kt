package com.oupao.wiz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.BitmapShader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 「更多应用」悬浮操作区（完整重写）
 * - 整页滚动：已添加 / 应用-工具切换 / 应用按拼音 A-Z 分组（# 置底）
 * - 管理模式：右上角 管理/完成；每个应用/工具显示 +（绿）/ −（红），点击加入/移出固定
 * - 图标：后台线程渲染（圆形 + 分身角标），主线程零位图计算；缓存 tag@size
 * - 索引条：★ + A-Z + #，垂直居中，整列可拖动，每换一个字母振动一次
 * - 动画：呼出只做中心缩放(0.85→1)，遮罩全程不透明；关闭缩放+淡出后再移除窗口
 */
object MorePanel {

    @JvmField
    var rootView: View? = null

    @JvmField
    var wm: WindowManager? = null

    @JvmField
    var panelRef: FrameLayout? = null

    @JvmField
    var innerRef: LinearLayout? = null

    /** 4142：窗口 LayoutParams（模糊半径淡入淡出要 updateViewLayout） */
    @JvmField
    var layerLp: WindowManager.LayoutParams? = null

    @JvmField
    var blurTargetPx: Int = 0

    @JvmField
    var scrimAnim: android.animation.ValueAnimator? = null

    /** 4137：本次面板从哪一侧呼出（true=左下），供打开/关闭动画对称使用 */
    @JvmField
    var panelFromLeft: Boolean = false

    /** 4146：面板暗角覆盖层（内容之上、不挡触摸、圆角裁剪），refresh 后需重新置顶 */
    @JvmField
    var shadeRef: View? = null

    /** 4145：本次面板的宽度（refresh 重建内容时要用同一个值，否则横屏会串成竖屏尺寸） */
    @JvmField
    var panelW: Int = 0

    /**
     * 面板内容的整体缩放系数（1 = 竖屏原样）。
     *
     * 横屏时面板等比缩小了，**内容也得跟着缩**：原来只改了面板尺寸，
     * 图标还是 30dp、字母条还是每个 13dp → 图标显大、字母条被挤出面板
     * （用户反馈「图标和引索条没等比缩小、引索条显示不完全」）。
     */
    @JvmField
    var panelScale: Float = 1f

    /** 本次面板的高度（字母条按可用高度自适应压缩要用） */
    @JvmField
    var panelH: Int = 0

    @JvmField
    var tab: Int = 0

    @JvmField
    var pinState: ArrayList<String> = ArrayList<String>()

    /** 已添加固定应用的网格（拖拽时就地挪动用） */
    @JvmField
    var pinGrid: GridLayout? = null

    /** 拖拽排序的待处理结果：ACTION_DROP 记录，ACTION_DRAG_ENDED 才执行（避免崩系统） */
    @JvmField
    var pendFrom: String? = null

    @JvmField
    var pendTo: String? = null

    @JvmField
    var pinLoaded: Boolean = false

    @JvmField
    val iconCache: HashMap<String, Bitmap> = HashMap<String, Bitmap>()

    @JvmField
    val iconJobs: ArrayList<Array<Any?>> = ArrayList<Array<Any?>>()

    /** 4.0-4301：搜索关键字（应用/工具共用），空 = 不搜索 */
    private var searchQ: String = ""

    /** 4.0-4302：搜索框是否展开（默认收起，只显示标题栏的 🔍） */
    private var searchShown: Boolean = false

    /** 4.0-4305：搜索框/标题引用（点任意处自动收起时要用） */
    private var searchInputRef: android.widget.EditText? = null
    private var searchTitleRef: TextView? = null

    /** 收起搜索：清空、关键盘、恢复窗口「不触发输入法」 */
    private fun closeSearch() {
        if (!searchShown) return
        searchShown = false
        runCatching {
            val si = searchInputRef
            si?.setText("")
            applyFilter("")
            si?.visibility = View.GONE
            searchTitleRef?.visibility = View.VISIBLE
            val imm = Cfg.sysContext()?.getSystemService("input_method")
                as? android.view.inputmethod.InputMethodManager
            imm?.hideSoftInputFromWindow(si?.windowToken, 0)
        }
        val lp0 = layerLp
        if (lp0 != null && wm != null) {
            lp0.flags = lp0.flags or 0x20000
            lp0.softInputMode = android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
            runCatching { wm!!.updateViewLayout(rootView, lp0) }
        }
    }

    /** 4149：本次 build 时的日夜状态（只在 buildContent 开头算一次，避免 130 次 Binder；
     *  切暗色时 refresh() 会重走 buildContent 重算，图标实时同步不受影响） */
    @JvmField
    var cacheNight: Boolean = false

    /** 当前面板的滚动容器（refresh 时用它保存/恢复滚动位置） */
    @JvmField
    var svRef: ScrollView? = null

    /** 滚动内容层（jumpTo 需要它作为参照） */
    @JvmField
    var contentRef: LinearLayout? = null

    /** 索引条上的字母与对应锚点视图（供边缘滑动驱动跳转） */
    @JvmField
    val idxLetters: java.util.ArrayList<String> = java.util.ArrayList<String>()

    @JvmField
    val idxTargets: java.util.ArrayList<View> = java.util.ArrayList<View>()

    // ---------------- 工具方法 ----------------

    @JvmStatic
    private fun labelOf(pin: String): String {
        try {
            val i = pin.indexOf('\u0001')
            if (i > 0) {
                return pin.substring(0, i)
            }
        } catch (ignore: Throwable) {
        }
        return pin
    }

    @JvmStatic
    private fun tagOf(pin: String): String {
        try {
            val i = pin.lastIndexOf('\u0001')
            if (i >= 0) {
                return pin.substring(i + 1)
            }
        } catch (ignore: Throwable) {
        }
        return pin
    }

    @JvmStatic
    private fun pkgOf(tag: String): String {
        val h = tag.indexOf('#')
        return if (h > 0) tag.substring(0, h) else tag
    }

    @JvmStatic
    private fun uidOf(tag: String): Int {
        try {
            val seg = tag.split("#").toTypedArray()
            if (seg.size >= 3) {
                return Integer.parseInt(seg[2])
            }
        } catch (ignore: Throwable) {
        }
        return 0
    }

    @Suppress("UNCHECKED_CAST")
    @JvmStatic
    private fun parsePins(s: String?): ArrayList<String> {
        return com.oupao.wiz.Pins.parse(s) as ArrayList<String>
    }

    /** 取某个包的桌面启动 Activity（ACTION_MAIN + CATEGORY_LAUNCHER），取不到返回 null */
    @JvmStatic
    private fun launchClsOf(ctx: Context, pkg: String): String? {
        try {
            val pm = ctx.packageManager
            val it = android.content.Intent(android.content.Intent.ACTION_MAIN)
            it.addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            it.setPackage(pkg)
            val list = pm.queryIntentActivities(it, 0)
            if (list != null && list.size > 0) {
                val ri = list[0] as android.content.pm.ResolveInfo
                if (ri != null && ri.activityInfo != null) {
                    return ri.activityInfo.name
                }
            }
        } catch (ignore: Throwable) {
        }
        return null
    }

    @JvmStatic
    private fun appLabel(ctx: Context, pkg: String): String {
        try {
            val pm = ctx.packageManager
            return java.lang.String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)))
        } catch (ignore: Throwable) {
        }
        return pkg
    }

    @JvmStatic
    private fun letterOf(label: String): String {
        try {
            val fl = PinUI.firstLetter(label)
            if (fl != null && fl.length > 0) {
                return fl.uppercase()
            }
        } catch (ignore: Throwable) {
        }
        return "#"
    }

    @JvmStatic
    private fun circleOf(d: Drawable?, size: Int): Bitmap? {
        try {
            if (d == null || size <= 0) {
                return null
            }
            val src = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c0 = Canvas(src)
            d.setBounds(0, 0, size, size)
            d.draw(c0)
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val r = size.toFloat() / 2.0f
            c.drawCircle(r, r, r, p)
            return out
        } catch (t: Throwable) {
            return null
        }
    }

    // ---------------- 显示 / 关闭 ----------------

    /** true = 本次面板操作的是「索引条自己的固定应用」(oupao_idx_pins)，false = 面板那套 */
    @JvmField
    var forIdx: Boolean = false

    @JvmField
    var pendingIdx: Boolean = false

    /** 本次要打开的面板编辑哪一环：0=主 1=内 2=外（由扇形菜单的内/外环更多入口设置） */
    @JvmField
    var pendingRing: Int = 0

    /** 本次要打开的面板来自哪一侧：0=未指定（按角区手势最近一次方向判断）1=左 2=右 */
    @JvmField
    var pendingSide: Int = 0

    /** 供 IdxBar ★ 长按调用：打开「索引条版」面板（外观/交互与更多应用面板一致） */
    @JvmStatic
    fun showIdx() {
        pendingIdx = true
        show()
    }

    /** 当前面板要读写的固定应用原始串 */
    @JvmStatic
    private fun curPins(): String {
        return if (forIdx) com.oupao.wiz.Cfg.idxPins()
        else com.oupao.wiz.Cfg.ringPins(com.oupao.wiz.Pins.curRing, com.oupao.wiz.Pins.curSide)
    }

    /** 当前面板对应的持久化键（用于判断 pinOverride 是否属于本面板：换环/换侧/换面板后不串数据） */
    private fun curPinKey(): String =
        if (forIdx) com.oupao.wiz.Cfg.K_IDX_PINS
        else com.oupao.wiz.Cfg.pinsKeyFor(com.oupao.wiz.Pins.curRing, com.oupao.wiz.Pins.curSide)

    /** 持久化到对应的那套（索引条 → oupao_idx_pins；面板 → oupao_fly_pins） */
    @JvmStatic
    private fun persist(next: String) {
        // 固定应用一变，索引条的 ★ 分组和字母排除都要立刻重建，别等 60s 过期
        try {
            com.oupao.wiz.IdxBar.invalidate()
        } catch (ignore: Throwable) {
        }
        if (forIdx) {
            com.oupao.wiz.Cfg.setIdxPins(next)
            try {
                // 空列表要带哨兵值，否则接收端的空串保护会把它丢掉
                val send = if (next.isEmpty()) com.oupao.wiz.Cfg.PINS_EMPTY else next
                com.oupao.wiz.Ev.send(
                    com.oupao.wiz.Ev.it("io.github.hexue3.oupao.CFG")
                        .putExtra("oupao_idx_pins", send)
                )
            } catch (ignore: Throwable) {
            }
            return
        }
        try {
            // 3151：面板模式**直接**写 fly_pins，不再经过 gset + Pins.save()。
            // Pins.save() 会看 Pins.deskMode 决定写 desk 还是 panel —— 在面板里那个标志
            // 可能是上一个模式留下的 true，于是面板的增删被写进「小窗模式」那套
            // （用户现象：小窗/引索条都好，只有面板 +/- 不生效）。
            // 按「环 × 侧」写入对应那套（主环=fly_pins / 独立两侧=_l/_r / 内环/外环各自 key）
            com.oupao.wiz.Cfg.writeRingPins(
                com.oupao.wiz.Pins.curRing, com.oupao.wiz.Pins.curSide, next
            )
        } catch (t: Throwable) {
            SLog.e("MorePanel: 写 fly_pins 失败", t)
        }
    }

    /**
     * 面板尺寸 + 是否横屏。
     *
     * 竖屏：沿用 78%宽 × 58%高。
     * 横屏：**等比缩小** —— 按竖屏那版的宽高比（78%短边 : 58%长边）取值，
     * 高度占横屏高度的 88%，宽度跟着比例缩，不再把整个横屏铺满
     * （用户反馈：横屏时面板横跨整屏，很难看）。
     *
     * ⚠️ 尺寸用 `getRealMetrics` 拿：系统上下文里的 `DisplayMetrics`
     * 在某些版本不随旋转变化（和 `Idx.isLandscape` 是同一个坑）。
     */
    @JvmStatic
    private fun calcSize(ctx: android.content.Context): IntArray {
        val dm = ctx.resources.displayMetrics
        var sw = dm.widthPixels
        var sh = dm.heightPixels
        try {
            val w2 = ctx.getSystemService("window") as WindowManager?
            val d = if (w2 == null) null else w2.defaultDisplay
            if (d != null) {
                val real = android.util.DisplayMetrics()
                d.getRealMetrics(real)
                if (real.widthPixels > 0 && real.heightPixels > 0) {
                    sw = real.widthPixels
                    sh = real.heightPixels
                }
            }
        } catch (ignore: Throwable) {
        }
        val pw: Int
        val ph: Int
        val scale100: Int
        val land = sw > sh
        var pwFinal: Int = 0
        if (land) {
            val portW = sh * 78 / 100     // 横屏的短边 = 竖屏的宽
            val portH = sw * 58 / 100     // 横屏的长边 = 竖屏的高
            ph = sh * 88 / 100
            pw = (ph.toFloat() * portW / Math.max(1, portH)).toInt()
            val cap = sh * 92 / 100       // 别超过短边的 92%
            pwFinal = pw
            if (pwFinal > cap) {
                pwFinal = cap
            }
            // 内容缩放：与竖屏那版的面板宽度（78% × 短边）之比
            scale100 = Math.max(40, pwFinal * 100 / Math.max(1, portW))
        } else {
            pw = sw * 78 / 100
            ph = sh * 58 / 100
            scale100 = 100
            pwFinal = pw
        }
        return intArrayOf(pwFinal, ph, if (land) 1 else 0, scale100, sw, sh)
    }

    /**
     * 造一个「密度被缩放」的 Context：之后所有 `Ui.dp()` / `setTextSize()` 都自动等比缩放。
     *
     * 为什么用这个而不是在调用点乘系数：面板里的 dp/sp 有几十处（标题、管理按钮、
     * 分区标题、Tab、应用名、间距、圆角…），逐个乘既容易漏又容易重复缩放
     * （2627 就只缩了图标和字母条，标题/按钮/文字全是原尺寸）。
     * 改密度是一处改动、全内容生效。
     */
    @JvmStatic
    private fun scaleCtx(ctx: android.content.Context, scale: Float): android.content.Context {
        try {
            if (ctx == null || scale <= 0.01f || Math.abs(scale - 1.0f) < 0.01f) {
                return ctx
            }
            val cfg = android.content.res.Configuration(ctx.resources.configuration)
            var dpi = cfg.densityDpi
            if (dpi <= 0) {
                dpi = ctx.resources.displayMetrics.densityDpi
            }
            cfg.densityDpi = Math.max(72, (dpi * scale).toInt())
            val c2 = ctx.createConfigurationContext(cfg)
            if (c2 != null) {
                SLog.i("MorePanel: 内容缩放 dpi " + dpi + " -> " + cfg.densityDpi)
                return c2
            }
        } catch (t: Throwable) {
            SLog.e("MorePanel: 缩放 Context 失败", t)
        }
        return ctx
    }

    /**
     * 4142：遮罩（暗化背景 + 窗口模糊）淡入淡出。
     * @param from 0=无遮罩 1=全遮罩；to 同理。用 ValueAnimator 驱动暗化 alpha 与 blur 半径同步变化。
     */
    @JvmStatic
    private fun animateScrim(layer: View?, from: Float, to: Float, dur: Long) {
        try {
            if (scrimAnim != null) {
                scrimAnim!!.removeAllUpdateListeners()
                scrimAnim!!.cancel()
                scrimAnim = null
            }
            if (layer == null || wm == null) {
                return
            }
            val anim = android.animation.ValueAnimator.ofFloat(from, to)
            scrimAnim = anim
            anim.duration = dur
            anim.interpolator = android.view.animation.DecelerateInterpolator()
            anim.addUpdateListener(object : android.animation.ValueAnimator.AnimatorUpdateListener {
                private var lastR = -1
                override fun onAnimationUpdate(a: android.animation.ValueAnimator) {
                    try {
                        val p = a.animatedValue as Float
                        // 暗化：0 → 0x66
                        val alpha = (0x66 * p).toInt()
                        layer.setBackgroundColor((alpha shl 24) or 0x000000)
                        // 4145：模糊半径逐帧更新（用户要求档位改回逐帧，视觉更顺滑）
                        if (blurTargetPx > 0 && layerLp != null) {
                            val r = (blurTargetPx * p).toInt()
                            if (r != lastR) {
                                lastR = r
                                layerLp!!.setBlurBehindRadius(r)
                                wm!!.updateViewLayout(layer, layerLp)
                            }
                        }
                    } catch (ignore: Throwable) {
                    }
                }
            })
            anim.start()
        } catch (ignore: Throwable) {
        }
    }

    @JvmStatic
    fun show() {
        forIdx = pendingIdx
        pendingIdx = false
        // 本次面板编辑哪一环（主/内/外）；由扇形菜单的内/外环「更多应用」入口设置
        com.oupao.wiz.Pins.curRing = pendingRing
        pendingRing = 0
        try {
            if (rootView != null) {
                hide()
            }
            val ctx = Cfg.sysContext() ?: return
            val w = ctx.getSystemService("window") as WindowManager? ?: return
            wm = w
            val dm = ctx.resources.displayMetrics
            val sz = calcSize(ctx)
            val pw = sz[0]
            val ph = sz[1]
            val land = sz[2] == 1
            val realW = sz[4]   // 4137：getRealMetrics 的真实屏幕宽高（dm 可能不随旋转刷新）
            val realH = sz[5]
            panelW = pw
            panelH = ph
            panelScale = Math.max(0.4f, sz[3] / 100f)
            // 4137/4564：侧别优先取扇形菜单带来的 side；没有才用「最近一次角落呼出」。
            //   独立两侧时这里错一侧，面板就会读/写另一侧的固定应用（数据看着互相串）。
            val fromLeft = if (pendingSide == 1 || pendingSide == 2) pendingSide == 1
                           else com.oupao.wiz.CornerGesture.lastCornerSide == 1
            pendingSide = 0
            panelFromLeft = fromLeft
            // 独立两侧：记录本次面板来自哪一侧（1=左 2=右），供 Pins.list/save 按侧读写
            com.oupao.wiz.Pins.curSide = if (fromLeft) 1 else 2

            try {
                Cfg.inv()          // 切到面板：清缓存，重新读最新配置
            } catch (ignore: Throwable) {
            }
            // 顺手刷新一次「最近应用」；用缓存策略，避免每次打开都同步扫最近任务卡一下。
            try {
                com.oupao.wiz.Tools.refreshRecents(ctx, false)
            } catch (ignore: Throwable) {
            }
            try {
                // 3152：`Pins.deskMode` 是个**静态**标志，小窗页 build 过之后就一直是 true，
                // 面板里再调 Pins.save() 就会把增删写进「小窗模式」那套（面板看起来没反应）。
                // 这里进面板时显式复位，避免同一进程内串数据。
                // 4.0-4309：小窗模式已移除，Pins.deskMode 不再存在
                pinState = if (pinOverride != null &&
                    pinOverrideKey == curPinKey() &&
                    android.os.SystemClock.uptimeMillis() - pinOverrideAt < 5000L
                ) {
                    ArrayList<String>(pinOverride!!)
                } else {
                    pinOverride = null
                    ArrayList<String>(parsePins(curPins()))
                }
                // 3149 诊断：面板 +/- 没反应时看这一行
                SLog.i(
                    "MorePanel: build appMgr=" + com.oupao.wiz.Pins.appMgr +
                        " forIdx=" + forIdx +
                        " mode=" + com.oupao.wiz.Cfg.moreMode() +
                        " pins=" + pinState.size +
                        " rawLen=" + if (curPins() == null) -1 else curPins().length
                )
            } catch (ignore: Throwable) {
            }
            val shownAt = android.os.SystemClock.uptimeMillis()
            val layer = FrameLayout(ctx)
            // 4142：暗化背景从透明开始，随出场淡入（原来一上来就是 0x66000000 硬跳）
            layer.setBackgroundColor(0x00000000)
            layer.alpha = 1.0f
            layer.setOnTouchListener(object : View.OnTouchListener {
                override fun onTouch(v: View, e: MotionEvent): Boolean {
                    if (android.os.SystemClock.uptimeMillis() - shownAt < 500) {
                        return true
                    }
                    if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                        hide()   // 点空白关闭
                    }
                    return true
                }
            })

            val panel = FrameLayout(ctx)
            val pbg = GradientDrawable()
            pbg.shape = GradientDrawable.RECTANGLE
            pbg.setColor(Ui.cardBg())
            pbg.cornerRadius = Ui.dp(ctx, 18).toFloat()
            panel.background = pbg
            panel.isClickable = true
            // 关键：初始缩放必须在 addView 之前，否则首帧是全尺寸 → 亮度跳变
            // 4137：打开动画从「呼出角」展开——初始更小(0.8)，配合下方 pivot 设在对应下角，
            // 视觉上像从手指呼出的那个角长出来。
            // 4140：呼出淡入——初始透明，展开动画里 alpha 0→1（面板边展开边浮现）。
            panel.alpha = 0f
            panel.scaleX = 0.80f
            panel.scaleY = 0.80f
            // 从对应下角滑入一点：左下呼出→初始偏左下，右下→偏右下。
            panel.translationX = (if (fromLeft) -1 else 1) * Ui.dp(ctx, 24).toFloat()
            panel.translationY = Ui.dp(ctx, 24).toFloat()
            panelRef = panel

            val inner = LinearLayout(ctx)
            inner.orientation = LinearLayout.VERTICAL
            innerRef = inner
            // 4146：删掉 4145 设在 inner 上的矩形渐变（它超出面板圆角 → 四角直角阴影）。
            panel.addView(inner, FrameLayout.LayoutParams(-1, -1))
            // 4148：去掉压暗层（用户："显得面板很脏"）。改为液态玻璃的**内侧高光边**：
            //   一圈半透明白描边贴在圆角内沿，模拟玻璃折射的亮边，不压暗内容、不显脏。
            //   仍用 clipToOutline 圆角裁剪、不接收触摸；refresh 后置顶（shadeRef 机制沿用）。
            try {
                val rad = Ui.dp(ctx, 18).toFloat()
                val glassEdge = GradientDrawable()
                glassEdge.shape = GradientDrawable.RECTANGLE
                glassEdge.cornerRadius = rad
                glassEdge.setStroke(Ui.dp(ctx, 2), 0x33FFFFFF)   // 内侧亮边：半透明白 20%
                val shade = View(ctx)
                shade.background = glassEdge
                shade.isClickable = false
                shade.isFocusable = false
                shade.outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) {
                        o.setRoundRect(0, 0, v.width, v.height, rad)
                    }
                }
                shade.clipToOutline = true
                panel.addView(shade, FrameLayout.LayoutParams(-1, -1))
                shadeRef = shade
            } catch (ignore: Throwable) {
                shadeRef = null
            }

            val plp = FrameLayout.LayoutParams(pw, ph)
            if (land) {
                // 横屏：贴着呼出那一侧（左边呼出→贴左，右边呼出→贴右），垂直居中
                plp.gravity = (if (fromLeft) Gravity.START else Gravity.END) or Gravity.CENTER_VERTICAL
                val m = Ui.dp(ctx, 16)
                if (fromLeft) {
                    plp.leftMargin = m
                } else {
                    plp.rightMargin = m
                }
            } else {
                // 4137：竖屏靠下 + 跟随呼出角（左下贴左、右下贴右），但不贴死——
                // 各方向只贴紧「原来空白的一半」：面板宽 78%→左右各留 11%，取一半=6%屏宽；
                // 原底部空白约 25% 屏高，取一半=12%。比原来明显靠下/靠角，又不顶到屏幕边。
                val sw = realW
                val sh = realH
                val sideM = sw * 6 / 100
                val bottomM = sh * 12 / 100
                plp.gravity = (if (fromLeft) Gravity.START else Gravity.END) or Gravity.BOTTOM
                if (fromLeft) {
                    plp.leftMargin = sideM
                } else {
                    plp.rightMargin = sideM
                }
                plp.bottomMargin = bottomM
            }
            layer.addView(panel, plp)

            val lp = WindowManager.LayoutParams()
            lp.type = 2003
            lp.format = -3
            lp.width = -1
            lp.height = -1
            lp.flags = 0x20 or 0x20000   // NOT_TOUCH_MODAL | ALT_FOCUSABLE_IM（不触发输入法）
            // 3224：玻璃质感 —— 窗口背后做模糊（实测系统的磨砂卡片），
            //   配合下面把卡片颜色调成半透明，就是"毛玻璃"而不是死板的白块。
            var blurOk = false
            try {
                lp.flags = lp.flags or 0x4         // FLAG_BLUR_BEHIND
                blurTargetPx = Ui.dp(ctx, 28)
                lp.setBlurBehindRadius(0)   // 4142：从 0 淡入到 blurTargetPx
                blurOk = true
            } catch (ignore: Throwable) {
                blurOk = false
            }
            layerLp = lp   // 4142：供淡入淡出动画 updateViewLayout 用
            lp.gravity = Gravity.CENTER
            lp.setTitle("oupao-more")
            try {
                lp.setFitInsetsTypes(0)
            } catch (ignore: Throwable) {
            }
            layer.isFocusableInTouchMode = true
            layer.setOnKeyListener(object : View.OnKeyListener {
                override fun onKey(v: View, keyCode: Int, e: android.view.KeyEvent): Boolean {
                    if (keyCode == android.view.KeyEvent.KEYCODE_BACK &&
                        e.action == android.view.KeyEvent.ACTION_UP
                    ) {
                        hide()
                        return true
                    }
                    return false
                }
            })
            w.addView(layer, lp)
            // 3224：模糊生效时把卡片改成半透明，让磨砂效果透出来（不生效就保持原样）
            if (blurOk) {
                try {
                    val cb0 = Ui.cardBg()
                    var a = cb0 ushr 24 and 0xFF
                    if (a > 0xB4) {
                        a = 0xB4        // **压到**约 70%：透出模糊，同时保证文字可读
                    }
                    if (a < 0x9A) {
                        a = 0x9A
                    }
                    pbg.setColor((a shl 24) or (cb0 and 0x00FFFFFF))
                    panel.invalidate()
                    SLog.i("MorePanel: 已启用背景模糊（玻璃质感）")
                } catch (ignore: Throwable) {
                }
            }
            rootView = layer
            layer.requestFocus()

            // 4738：空面板窗口先挂上（alpha=0 / 0.8 缩放，见上），**下一帧构内容，
            //   内容构完再起出场动画**。
            //   原来出场动画和 buildContent 同时跑：冷启动（很久没开过）时 buildContent
            //   要占住主线程一两百毫秒，等第一帧画出来，420ms 动画的墙钟已经走掉大半
            //   → 用户看到"卡一下、动效丢失"。现在动画从内容就绪那一刻才开始，一定完整。
            panel.postDelayed(object : Runnable {
                override fun run() {
                    if (rootView !== layer) return
                    try {
                        buildContent(scaleCtx(ctx, panelScale), pw)
                        startIconThread()
                    } catch (t: Throwable) {
                        SLog.e("MorePanel: 延迟构建异常", t)
                    }
                    startEnterAnim(layer)
                }
            }, 16L)
            SLog.i(
                "MorePanel: 已显示 " + pw + "x" + ph + " land=" + land +
                    " side=" + com.oupao.wiz.CornerGesture.lastCornerSide +
                    " mgr=" + Pins.appMgr + " tab=" + tab
            )
        } catch (t: Throwable) {
            SLog.e("MorePanel: show 异常", t)
            rootView = null
        }
    }

    /**
     * 4738：面板出场动画（内容就绪后才调用）。
     * 遮罩淡入 + 从呼出角展开（pivot 在下角，缩放/位移归位，420ms 过冲回弹）。
     */
    private fun startEnterAnim(layer: android.widget.FrameLayout) {
        try {
            if (rootView !== layer) return
            val v = panelRef ?: return
            animateScrim(layer, 0f, 1f, 420L)
            v.pivotX = if (panelFromLeft) 0.0f else v.width.toFloat()
            v.pivotY = v.height.toFloat()
            v.animate()
                .alpha(1.0f)
                .scaleX(1.0f)
                .scaleY(1.0f)
                .translationX(0.0f)
                .translationY(0.0f)
                .setDuration(420)
                // 4143：末端轻微过冲再弹回（像扇形菜单触顶回弹）；
                //   张力 1.5 ≈ 3% 过冲，克制不浮夸。alpha 过冲会被 clamp 到 1，无副作用。
                .setInterpolator(android.view.animation.OvershootInterpolator(1.5f))
                .start()
        } catch (ignore: Throwable) {
        }
    }

    @JvmStatic
    fun hide() {
        try {
            val layer = rootView
            val w = wm
            val panel = panelRef
            rootView = null
            panelRef = null
            innerRef = null
            shadeRef = null   // 4146：暗角层随面板一起释放
            if (layer == null || w == null) {
                return
            }
            // 4142：遮罩（暗化+模糊）随面板一起淡出
            animateScrim(layer, 1f, 0f, 300L)
            try {
                val imm = layer.context.getSystemService("input_method") as android.view.inputmethod.InputMethodManager?
                if (imm != null) {
                    imm.hideSoftInputFromWindow(layer.windowToken, 0)
                }
            } catch (ignore: Throwable) {
            }
            if (panel != null) {
                // 4137：对称收回到呼出角（pivot 打开时已设好，这里沿用），位移也回去
                panel.animate().scaleX(0.80f).scaleY(0.80f)
                    .translationX((if (panelFromLeft) -1 else 1) * Ui.dp(layer.context, 24).toFloat())
                    .translationY(Ui.dp(layer.context, 24).toFloat())
                    .alpha(0.0f)
                    .setDuration(300)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
                val fl = layer
                val fw = w
                layer.animate().alpha(0.0f).setDuration(300).withEndAction(object : Runnable {
                    override fun run() {
                        try {
                            fw.removeViewImmediate(fl)
                        } catch (ignore: Throwable) {
                        }
                    }
                }).start()
            } else {
                w.removeViewImmediate(layer)
            }
        } catch (t: Throwable) {
            SLog.e("MorePanel: hide 异常", t)
            rootView = null
            panelRef = null
            innerRef = null
        }
    }

    /** 延迟刷新：主线程 Handler（下一帧） */
    @JvmField
    val UI: android.os.Handler = android.os.Handler(android.os.Looper.getMainLooper())

    /**
     * 延迟刷新面板。
     *
     * 为什么不能在 DROP 回调里同步重建：
     * MorePanel 跑在 system_server，而 system_server 的 drag 流程是：
     *   分发 DROP 事件 → （我们的 onDrag 回调里重建视图，拖拽源 View 被销毁，
     *     拖拽阴影的 Surface 被 release）→ 事件分发返回
     *   → reportDropResult → endDragLocked → closeLocked → reparent(drag surface)
     *     → surface 已 release → NPE → system_server 挂掉 → 手机重启
     *
     * 延迟到下一帧刷新，让 system_server 先把这次 drag 收尾完，再重建面板。
     */
    @JvmStatic
    fun refreshDelayed() {
        try {
            UI.removeCallbacks(REFRESH_RUN)
            UI.postDelayed(REFRESH_RUN, 800L)
        } catch (ignore: Throwable) {
        }
    }

    @JvmField
    val REFRESH_RUN: Runnable = object : Runnable {
        override fun run() {
            refresh()
        }
    }

    @JvmStatic
    private fun refresh() {
        try {
            if (innerRef == null || panelRef == null) {
                return
            }
            val ctx = Cfg.sysContext() ?: return
            // 保存当前滚动位置：加/删固定应用后不要跳回顶部
            var keepY = 0
            try {
                if (svRef != null) {
                    keepY = svRef!!.scrollY
                }
            } catch (ignore: Throwable) {
            }
            val keepTab = tab
            innerRef!!.removeAllViews()
            for (i in panelRef!!.childCount - 1 downTo 0) {
                if (panelRef!!.getChildAt(i) !== innerRef) {
                    panelRef!!.removeViewAt(i)
                }
            }
            // 重建内容必须用**同一个宽度**（横屏时是按短边等比缩小的值）
            val pwNow = if (panelW > 0) panelW else calcSize(ctx)[0]
            buildContent(scaleCtx(ctx, panelScale), pwNow)
            // 4146：上面的清理把暗角覆盖层也删了，重建后重新置顶
            try {
                if (shadeRef != null && shadeRef!!.parent == null) {
                    panelRef!!.addView(shadeRef, android.widget.FrameLayout.LayoutParams(-1, -1))
                }
            } catch (ignore: Throwable) {
            }
            startIconThread()
            // 恢复滚动位置（buildContent 会新建 ScrollView，所以要 post 到下一帧）
            try {
                val nsv = svRef
                val y = keepY
                if (nsv != null) {
                    nsv.post(object : Runnable {
                        override fun run() {
                            try {
                                nsv.scrollTo(0, y)
                                SLog.i("MorePanel: 恢复滚动 y=" + y + " tab=" + keepTab)
                            } catch (ignore: Throwable) {
                            }
                        }
                    })
                }
            } catch (ignore: Throwable) {
            }
        } catch (t: Throwable) {
            SLog.e("MorePanel: refresh 异常", t)
        }
    }

    // ---------------- 内容 ----------------

    /** 平滑滚动到指定的 view（字母轴点击后定位到对应字母） */
    @JvmStatic
    private fun jumpTo(p1: android.widget.ScrollView, p2: android.view.View, p3: android.view.View) {
        try {
            // ★ 这里原来调的是 FlyH.buzz()，它用的是「菜单划选应用」的开关和强度，
            //   跟「索引滑动时的触感强弱」滑条无关 → 索引滑条调到 0% 面板还在震。
            //   面板引索条属于「索引滑动」，改用 pinVib() + pinVibLevel()。
            if (com.oupao.wiz.Cfg.pinVib()) {
                val lv = com.oupao.wiz.Cfg.pinVibLevel()
                if (lv > 0) {
                    com.oupao.wiz.Idx.buzzAsync(lv)
                    com.oupao.wiz.SLog.r("PVib", "MorePanel: \u5f15\u7d22\u632f\u52a8 lv=" + lv, 500L)
                }
            }
            try {
                p1.post(`MorePanel$C18`(p3, p2, p1))
            } catch (ignore: Throwable) {
            }
        } catch (ignore: Throwable) {
        }
    }

    @JvmStatic
    private fun buildContent(ctx: Context, pw: Int) {
        // 4.0-4306：每次重建都从「搜索收起 + 无关键字」开始。
        //   否则关面板后 searchShown 还是 true → 下次进来点 🔍 的第一下走的是"收起"分支，
        //   看起来就是"第一次点没反应，要再点一次"。
        searchShown = false
        searchQ = ""
        // 4149：日夜状态算一次，供图标缓存键使用（切暗色时 refresh 会重算）
        cacheNight = com.oupao.wiz.Dark.isNight()

        val fg = Ui.textMain()
        val fg2 = Ui.textSub()
        val accent = -13335809
        // ctx 已经过 scaleCtx()：这里的 dp/sp 会自动等比缩放，不用再手动乘系数
        val size = FlyH.spxIcon(ctx, 34)   // 4145：图标 30→34，更醒目
        val pad = Ui.dp(ctx, 10)
        val railW = Ui.dp(ctx, 22)
        val sidePad = pad + railW / 2      // 左右等距
        val cellW = (pw - sidePad * 2) / 4
        val cellH = size + Ui.dp(ctx, 34)

        val inner = innerRef

        // 顶部：标题 + 管理/完成
        val topRow = LinearLayout(ctx)
        topRow.orientation = LinearLayout.HORIZONTAL
        topRow.gravity = Gravity.CENTER_VERTICAL
        topRow.setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 12), Ui.dp(ctx, 12), Ui.dp(ctx, 2))
        val title = TextView(ctx)
        title.text = "更多应用"
        title.textSize = 17.0f
        title.setTextColor(fg)
        topRow.addView(title, LinearLayout.LayoutParams(0, -2, 1.0f))
        // 4.0-4303：搜索框**原地展开**在标题行里（COUI 的做法）：点图标 → 标题隐藏、输入框撑开并弹键盘
        val searchInput = android.widget.EditText(ctx)
        run {
            searchInput.hint = "搜索应用 / 工具"
            searchInput.textSize = 15.0f
            searchInput.isSingleLine = true
            searchInput.setTextColor(fg)
            searchInput.setHintTextColor((fg and 0x00FFFFFF) or 0x55000000)
            searchInput.setBackgroundColor(0)
            searchInput.setPadding(0, Ui.dp(ctx, 2), Ui.dp(ctx, 8), Ui.dp(ctx, 2))
            searchInput.visibility = View.GONE
            searchInputRef = searchInput
            searchTitleRef = title
            searchInput.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    applyFilter(s?.toString() ?: "")
                }
            })
            topRow.addView(searchInput, LinearLayout.LayoutParams(0, -2, 1.0f))
        }
        // 搜索按钮（自绘放大镜，尺寸对齐标题文字）
        val searchBtn = ImageView(ctx)
        run {
            val sz = Ui.dp(ctx, 19)
            searchBtn.setImageDrawable(com.oupao.wiz.Glyphs.search())
            searchBtn.setPadding(Ui.dp(ctx, 2), Ui.dp(ctx, 2), Ui.dp(ctx, 2), Ui.dp(ctx, 2))
            val lpT = LinearLayout.LayoutParams(sz + Ui.dp(ctx, 10), sz + Ui.dp(ctx, 10))
            lpT.rightMargin = Ui.dp(ctx, 6)
            searchBtn.isClickable = true
            com.oupao.wiz.Ui.ripple(searchBtn)
            searchBtn.setOnClickListener(object : View.OnClickListener {
                override fun onClick(v: View) {
                    val imm = ctx.getSystemService("input_method") as? android.view.inputmethod.InputMethodManager
                    if (searchShown) {
                        closeSearch()
                    } else {
                        // 原地展开：标题隐藏 → 输入框占位 → 立刻弹键盘
                        searchShown = true
                        title.visibility = View.GONE
                        searchInput.visibility = View.VISIBLE
                        // ★ 面板窗口默认带 FLAG_ALT_FOCUSABLE_IM（不触发输入法）。
                        //   不摘掉这个 flag，系统根本不会把 IME 连到这个窗口 → 键盘弹不出来。
                        val lp0 = layerLp
                        if (lp0 != null && wm != null) {
                            lp0.flags = lp0.flags and 0x20000.inv()
                            lp0.softInputMode =
                                android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE or
                                    android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                            runCatching { wm!!.updateViewLayout(rootView, lp0) }
                        }
                        searchInput.requestFocus()
                        searchInput.post(object : Runnable {
                            override fun run() {
                                runCatching {
                                    imm?.showSoftInput(searchInput, android.view.inputmethod.InputMethodManager.SHOW_FORCED)
                                }
                            }
                        })
                    }
                }
            })
            topRow.addView(searchBtn, lpT)
        }
        val mgrBtn = TextView(ctx)
        mgrBtn.text = if (Pins.appMgr) "完成" else "管理"
        mgrBtn.textSize = 15.0f
        mgrBtn.setTextColor(-13669377)
        // 触摸范围要够大（原来只有 10/4/2/4 的 padding，很难点中）
        mgrBtn.gravity = android.view.Gravity.CENTER
        mgrBtn.setPadding(Ui.dp(ctx, 18), Ui.dp(ctx, 10), Ui.dp(ctx, 18), Ui.dp(ctx, 10))
        mgrBtn.minWidth = Ui.dp(ctx, 72)
        mgrBtn.minHeight = Ui.dp(ctx, 44)
        mgrBtn.isClickable = true
        com.oupao.wiz.Ui.ripple(mgrBtn)
        mgrBtn.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                Pins.appMgr = !Pins.appMgr
                SLog.i("MorePanel: 管理模式=" + Pins.appMgr)
                refresh()
            }
        })
        // 4.0-4307：小窗模式已彻底移除，标题长按切换呼出方式一并删除
        title.isHapticFeedbackEnabled = false
        topRow.addView(mgrBtn, LinearLayout.LayoutParams(-2, -2))
        val tDown = floatArrayOf(0f, 0f)
        topRow.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    tDown[0] = e.x
                    tDown[1] = e.y
                    return false
                }
                if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                    val dx = Math.abs(e.x - tDown[0])
                    val dy = e.y - tDown[1]
                    if (Math.abs(dy) > Ui.dp(v.context, 80) || dx > Ui.dp(v.context, 130)) {
                        hide()      // 标题栏上滑/下滑/横滑 = 关闭
                        return true
                    }
                }
                return false
            }
        })
        inner!!.addView(topRow, LinearLayout.LayoutParams(-1, -2))

        // 滚动区
        // 尽量复用上一次的 ScrollView（refresh 时它已经被从父容器上拆下来），
        // 避免每次都新建一个滚动容器导致界面闪一下。
        val sv: ScrollView
        if (svRef != null && svRef!!.parent == null) {
            sv = svRef!!
            sv.removeAllViews()
        } else {
            sv = ScrollView(ctx)
        }
        sv.isVerticalScrollBarEnabled = false
        svRef = sv
        val content = LinearLayout(ctx)
        contentRef = content
        content.orientation = LinearLayout.VERTICAL
        content.setPadding(sidePad, 0, sidePad, pad)
        sv.addView(content, FrameLayout.LayoutParams(-1, -2))
        // 4.0-4305：搜索展开时，点面板任意处自动收起搜索框（点输入框本身除外）
        content.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                if (searchShown && e.actionMasked == MotionEvent.ACTION_DOWN) {
                    val si = searchInputRef
                    var inside = false
                    if (si != null) {
                        val loc = IntArray(2)
                        si.getLocationOnScreen(loc)
                        val x = e.rawX.toInt()
                        val y = e.rawY.toInt()
                        inside = x >= loc[0] && x <= loc[0] + si.width &&
                            y >= loc[1] && y <= loc[1] + si.height
                    }
                    if (!inside) closeSearch()
                }
                return false
            }
        })

        // 已添加（在滚动区内）
        val pinnedHead = arrayOfNulls<View>(1)
        val pinned = pinState
        if (pinned != null && pinned.size > 0) {
            val ph0 = section(ctx, "已添加", fg2)
            pinnedHead[0] = ph0
            content.addView(ph0)
            val g0 = GridLayout(ctx)
            g0.columnCount = 4
            com.oupao.wiz.MorePanel.pinGrid = g0
            content.addView(g0, LinearLayout.LayoutParams(-1, -2))
            for (i in pinned.indices) {
                val pin = java.lang.String.valueOf(pinned[i])
                if (!com.oupao.wiz.Cfg.payOn() && "tool#aggregate_payment" == pin) {
                    continue
                }
                val cellV = addCell(ctx, g0, pin, true, cellW, cellH, size, fg2)
                if (cellV != null) {
                    // 长按拖动排序（只在"管理"模式下可用）。
                    // ★ 用自绘拖动（PinDrag），不用系统 startDragAndDrop：
                    //   面板在 system_server 里，系统拖拽阴影的 Surface 由 WindowManager 管，
                    //   拖拽过程中一搬动源 View 就会 reparent 已释放的 surface → NPE → 系统重启。
                    cellV.tag = pin
                    com.oupao.wiz.PinDrag.attach(
                        g0, cellV,
                        object : com.oupao.wiz.PinDrag.Commit {
                            override fun onMove(from: String, to: String) {
                                reorderPins(from, to)
                            }
                        }
                    )
                }
            }
        }

        // 4.0-4303：搜索输入框已移到标题行「原地展开」，这里不再放整条搜索框

        // 应用 / 工具 两个圆角长条按钮
        val tabs = LinearLayout(ctx)
        tabs.orientation = LinearLayout.HORIZONTAL
        tabs.setPadding(sidePad, Ui.dp(ctx, 8), sidePad, Ui.dp(ctx, 4))
        val tabApp = TextView(ctx)
        val tabTool = TextView(ctx)
        tabApp.text = "应用"
        tabTool.text = "工具"
        tabApp.textSize = 13.0f
        tabTool.textSize = 13.0f
        tabApp.gravity = Gravity.CENTER
        tabTool.gravity = Gravity.CENTER
        val lpA = LinearLayout.LayoutParams(0, -2, 1.0f)
        lpA.rightMargin = Ui.dp(ctx, 6)
        val lpB = LinearLayout.LayoutParams(0, -2, 1.0f)
        lpB.leftMargin = Ui.dp(ctx, 6)
        tabs.addView(tabApp, lpA)
        tabs.addView(tabTool, lpB)
        content.addView(tabs, LinearLayout.LayoutParams(-1, -2))

        val appsWrap = LinearLayout(ctx)
        appsWrap.orientation = LinearLayout.VERTICAL
        val toolsWrap = LinearLayout(ctx)
        toolsWrap.orientation = LinearLayout.VERTICAL
        content.addView(appsWrap, LinearLayout.LayoutParams(-1, -2))
        content.addView(toolsWrap, LinearLayout.LayoutParams(-1, -2))

        val gApps = GridLayout(ctx)
        gApps.columnCount = 4
        // ★「最近应用」：数据来自系统侧边栏（SideDock.dumpRecents → Cfg "recents"），
        //   位置按用户要求放在**字母分区的上方**。
        try {
            val rec = com.oupao.wiz.Cfg.getStrFresh("recents", "")
            if (rec != null && rec.trim().length > 0) {
                val lines = rec.split("\n").toTypedArray()
                val rTags = ArrayList<String>()
                val seenR = java.util.HashSet<String>()
                var i = 0
                while (i < lines.size && rTags.size < 8) {
                    val line = lines[i]
                    val c = line.indexOf('\u0001')
                    if (c <= 0) {
                        i++
                        continue
                    }
                    val label = line.substring(0, c).trim()
                    val pkg = line.substring(c + 1).trim()
                    if (pkg.length == 0 || label.length == 0) {
                        i++
                        continue
                    }
                    val cls = launchClsOf(ctx, pkg)
                    if (cls == null) {
                        i++
                        continue
                    }
                    val tag = pkg + "#" + cls
                    if (!seenR.add(tag)) {
                        i++
                        continue
                    }
                    if (isPinned(tag)) {
                        i++
                        continue
                    }
                    rTags.add(tag)
                    i++
                }
                if (rTags.size > 0 && searchQ.isEmpty()) {
                    appsWrap.addView(section(ctx, "最近应用", fg2))
                    val gRec = GridLayout(ctx)
                    gRec.columnCount = 4
                    appsWrap.addView(gRec, LinearLayout.LayoutParams(-1, -2))
                    for (i in rTags.indices) {
                        addCell(ctx, gRec, rTags[i], true, cellW, cellH, size, fg2)
                    }
                    SLog.i("MorePanel: \u6700\u8fd1\u5e94\u7528\u6e32\u67d3 n=" + rTags.size)
                }
            }
        } catch (t: Throwable) {
            SLog.e("MorePanel: \u6700\u8fd1\u5e94\u7528\u6e32\u67d3\u5931\u8d25", t)
        }
        appsWrap.addView(gApps, LinearLayout.LayoutParams(-1, -2))
        val gTools = GridLayout(ctx)
        gTools.columnCount = 4
        toolsWrap.addView(gTools, LinearLayout.LayoutParams(-1, -2))

        // 应用数据（拼音首字母 + 名称排序，# 置底）
        val raw = Pins.apps(ctx)
        val pins = ArrayList<String>()
        val labels = ArrayList<String>()
        val letters = ArrayList<String>()
        val keys = ArrayList<String>()
        if (raw != null) {
            for (i in raw.indices) {
                val pin = raw[i]
                val tg = tagOf(pin)
                if (isPinned(tg)) {
                    continue                       // 已固定的不出现在全部应用
                }
                val lb = labelOf(pin)
                if (searchQ.isNotEmpty() && !lb.contains(searchQ, ignoreCase = true)) {
                    continue
                }
                val lt = letterOf(lb)
                pins.add(pin)
                labels.add(lb)
                letters.add(lt)
                keys.add((if (lt == "#") "ZZZ#" else lt) + "\u0002" + lb)
            }
        }
        for (i in 1 until pins.size) {
            var j = i
            while (j > 0) {
                if (keys[j].compareTo(keys[j - 1], ignoreCase = true) < 0) {
                    val a = keys[j]; keys[j] = keys[j - 1]; keys[j - 1] = a
                    val b = pins[j]; pins[j] = pins[j - 1]; pins[j - 1] = b
                    val c = labels[j]; labels[j] = labels[j - 1]; labels[j - 1] = c
                    val e2 = letters[j]; letters[j] = letters[j - 1]; letters[j - 1] = e2
                } else {
                    break
                }
                j--
            }
        }

        val firstOfLetter = HashMap<String, View>()
        var lastLetter = ""
        for (i in pins.indices) {
            val letter = letters[i]
            if (letter != lastLetter) {
                lastLetter = letter
                val head = TextView(ctx)
                head.text = letter
                head.textSize = 12.0f
                head.setTextColor(fg2)
                head.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 12), 0, Ui.dp(ctx, 2))
                val hlp = GridLayout.LayoutParams()
                hlp.columnSpec = GridLayout.spec(0, 4)
                hlp.width = cellW * 4
                hlp.height = -2
                gApps.addView(head, hlp)
                if (!firstOfLetter.containsKey(letter)) {
                    firstOfLetter[letter] = head
                }
            }
            addCell(ctx, gApps, pins[i], true, cellW, cellH, size, fg2)
        }

        // 工具（4.0-4298：按应用同样的「字母分组 + 引索」形式排列）
        var tools: Array<String>? = null
        try {
            tools = Tools.tags()
        } catch (ignore: Throwable) {
        }
        val firstOfToolLetter = HashMap<String, View>()
        if (tools != null) {
            val tTags = ArrayList<String>()
            val tLabels = ArrayList<String>()
            val tLetters = ArrayList<String>()
            val tKeys = ArrayList<String>()
            for (i in tools.indices) {
                val tg = tools[i]
                // 聚合支付总开关关掉后，工具列表里也不显示这个入口
                if (!com.oupao.wiz.Cfg.payOn() && "tool#aggregate_payment" == tg) continue
                // 3156：已固定的工具不再出现在「待添加」里（和应用一致）。
                if (isPinned(tg)) continue
                val lb = runCatching { Tools.label(tg) }.getOrDefault(tg)
                if (searchQ.isNotEmpty() && !lb.contains(searchQ, ignoreCase = true)) {
                    continue
                }
                val lt = letterOf(lb)
                tTags.add(tg)
                tLabels.add(lb)
                tLetters.add(lt)
                tKeys.add((if (lt == "#") "ZZZ#" else lt) + "\u0002" + lb)
            }
            for (i in 1 until tTags.size) {
                var j = i
                while (j > 0) {
                    if (tKeys[j].compareTo(tKeys[j - 1], ignoreCase = true) < 0) {
                        val a = tKeys[j]; tKeys[j] = tKeys[j - 1]; tKeys[j - 1] = a
                        val b = tTags[j]; tTags[j] = tTags[j - 1]; tTags[j - 1] = b
                        val c = tLabels[j]; tLabels[j] = tLabels[j - 1]; tLabels[j - 1] = c
                        val e2 = tLetters[j]; tLetters[j] = tLetters[j - 1]; tLetters[j - 1] = e2
                    } else {
                        break
                    }
                    j--
                }
            }
            var lastToolLetter = ""
            for (i in tTags.indices) {
                val letter = tLetters[i]
                if (letter != lastToolLetter) {
                    lastToolLetter = letter
                    val head = TextView(ctx)
                    head.text = letter
                    head.textSize = 12.0f
                    head.setTextColor(fg2)
                    head.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 12), 0, Ui.dp(ctx, 2))
                    val hlp = GridLayout.LayoutParams()
                    hlp.columnSpec = GridLayout.spec(0, 4)
                    hlp.width = cellW * 4
                    hlp.height = -2
                    gTools.addView(head, hlp)
                    if (!firstOfToolLetter.containsKey(letter)) {
                        firstOfToolLetter[letter] = head
                    }
                }
                addCell(ctx, gTools, tTags[i], false, cellW, cellH, size, fg2)
            }
        }

        val fApps = appsWrap
        val fTools = toolsWrap
        val cOn = accent
        val cOff = fg2
        // 引索条随当前页重建（应用页/工具页各自一套字母）
        var railApply: ((Int) -> Unit)? = null
        val selApp = object : Runnable {
            override fun run() {
                tab = 0
                fApps.visibility = View.VISIBLE
                fTools.visibility = View.GONE
                styleTab(tabApp, true)
                styleTab(tabTool, false)
                railApply?.invoke(0)
            }
        }
        val selTool = object : Runnable {
            override fun run() {
                tab = 1
                fApps.visibility = View.GONE
                fTools.visibility = View.VISIBLE
                styleTab(tabApp, false)
                styleTab(tabTool, true)
                railApply?.invoke(1)
            }
        }
        tabApp.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                selApp.run()
            }
        })
        tabTool.setOnClickListener(object : View.OnClickListener {
            override fun onClick(v: View) {
                selTool.run()
            }
        })
        if (tab == 1) {
            selTool.run()
        } else {
            selApp.run()
        }

        inner!!.addView(sv, LinearLayout.LayoutParams(-1, 0, 1.0f))

        // 字母索引：★ + A-Z + #，垂直居中，整列可拖动
        val railLetters = ArrayList<String>()
        val railTargets = ArrayList<View>()
        idxLetters.clear()
        idxTargets.clear()
        val rail = LinearLayout(ctx)
        rail.orientation = LinearLayout.VERTICAL
        rail.gravity = Gravity.CENTER
        val railAvail = if (panelH > 0) panelH - Ui.dp(ctx, 118) else 0
        val baseItemH = Ui.dp(ctx, 13)
        // 4.0-4298：引索条按当前页（应用 / 工具）重建，两页各自一套字母
        var railItemH = baseItemH
        fun fillRail(tabNow: Int) {
            rail.removeAllViews()
            railLetters.clear()
            railTargets.clear()
            idxLetters.clear()
            idxTargets.clear()
            val src = if (tabNow == 1) firstOfToolLetter else firstOfLetter
            var railN = 0
            if (pinnedHead[0] != null) railN++
            val alpha0 = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#"
            for (i in alpha0.indices) {
                if (src[alpha0[i].toString()] != null) railN++
            }
            railItemH = if (railAvail > 0 && railN > 0 && railN * baseItemH > railAvail) {
                Math.max(Ui.dp(ctx, 7), railAvail / railN)
            } else {
                baseItemH
            }
            if (pinnedHead[0] != null) {
                railLetters.add("\u2605")
                railTargets.add(pinnedHead[0]!!)
                idxLetters.add("\u2605")
                idxTargets.add(pinnedHead[0]!!)
                rail.addView(
                    railLetter(ctx, "\u2605", railW, fg2),
                    LinearLayout.LayoutParams(railW, railItemH)
                )
            }
            for (i in alpha0.indices) {
                val ch = alpha0[i].toString()
                val target = src[ch] ?: continue
                railLetters.add(ch)
                railTargets.add(target)
                idxLetters.add(ch)
                idxTargets.add(target)
                rail.addView(
                    railLetter(ctx, ch, railW, fg2),
                    LinearLayout.LayoutParams(railW, railItemH)
                )
            }
        }
        fillRail(tab)
        railApply = { t -> fillRail(t) }
        val railWrap = FrameLayout(ctx)
        railWrap.addView(rail, FrameLayout.LayoutParams(railW, -2, Gravity.CENTER_VERTICAL))
        val fsv = sv
        val fc = content
        val lastIdx = intArrayOf(-1)
        railWrap.setOnTouchListener(object : View.OnTouchListener {
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                val n = railLetters.size
                if (n <= 0) {
                    return true
                }
                val itemH = railItemH
                val top = (v.height - n * itemH) / 2
                var idx = (e.y.toInt() - top) / Math.max(1, itemH)
                if (idx < 0) {
                    idx = 0
                }
                if (idx >= n) {
                    idx = n - 1
                }
                if (e.actionMasked == MotionEvent.ACTION_DOWN || e.actionMasked == MotionEvent.ACTION_MOVE) {
                    if (idx != lastIdx[0]) {
                        lastIdx[0] = idx
                        // 振动统一由 jumpTo 负责（避免重复震两下）
                        jumpTo(fsv, fc, railTargets[idx])
                    }
                }
                return true
            }
        })
        val rwLp = FrameLayout.LayoutParams(railW, -1)
        rwLp.gravity = Gravity.END
        panelRef!!.addView(railWrap, rwLp)
    }

    /**
     * 4.0-4303：原地搜索的过滤（不重建面板，保证输入框焦点和键盘不丢）。
     * 网格里：带 contentDescription 的是应用/工具格子，按名字过滤；
     * 没有的是字母分组标题，搜索时隐藏。
     */
    private fun applyFilter(q: String) {
        searchQ = q
        val root = contentRef ?: return
        walk(root, q)
    }

    private fun walk(v: View, q: String) {
        if (v is GridLayout) {
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i)
                val label = c.contentDescription?.toString()
                if (label == null) {
                    c.visibility = if (q.isEmpty()) View.VISIBLE else View.GONE
                } else {
                    val ok = q.isEmpty() || label.contains(q, ignoreCase = true)
                    c.visibility = if (ok) View.VISIBLE else View.GONE
                }
            }
        } else if (v is android.view.ViewGroup) {
            for (i in 0 until v.childCount) {
                walk(v.getChildAt(i), q)
            }
        }
    }

    private fun section(ctx: Context, text: String, color: Int): TextView {
        val tv = TextView(ctx)
        tv.text = text
        tv.textSize = 13.0f
        tv.setTextColor(color)
        tv.setPadding(Ui.dp(ctx, 6), Ui.dp(ctx, 10), 0, Ui.dp(ctx, 4))
        return tv
    }

    private fun railLetter(ctx: Context, ch: String, w: Int, color: Int): TextView {
        val lt = TextView(ctx)
        lt.text = ch
        // 字号不用手动缩：ctx 是 scaleCtx() 出来的，sp 会跟着密度一起缩
        lt.textSize = 9.0f
        lt.setTextColor(color)
        lt.gravity = Gravity.CENTER
        lt.setIncludeFontPadding(false)
        return lt
    }

    private fun styleTab(tv: TextView, on: Boolean) {
        try {
            val ctx = tv.context
            val bg = GradientDrawable()
            bg.shape = GradientDrawable.RECTANGLE
            bg.cornerRadius = Ui.dp(ctx, 16).toFloat()
            if (on) {
                bg.setColor(-13335809)
                tv.setTextColor(-1)
                tv.typeface = android.graphics.Typeface.DEFAULT_BOLD
            } else {
                bg.setColor(if (Ui.night()) 0xFF2A2A2A.toInt() else 0xFFEDEDF0.toInt())
                tv.setTextColor(if (Ui.night()) -1 else -14935012)
                tv.typeface = android.graphics.Typeface.DEFAULT
            }
            tv.background = bg
            tv.setPadding(Ui.dp(ctx, 10), Ui.dp(ctx, 7), Ui.dp(ctx, 10), Ui.dp(ctx, 7))
        } catch (ignore: Throwable) {
        }
    }

    private fun isPinned(tag: String): Boolean {
        try {
            // 3155：刚点过 +/- 的 5 秒内以内存里的结果为准。
            // 落地是「写文件 + 广播」，build() 立刻回读时可能还是旧值，
            // 于是刚添加的应用又出现在"待添加"里（用户报的现象）。
            if (pinOverride != null &&
                pinOverrideKey == curPinKey() &&
                android.os.SystemClock.uptimeMillis() - pinOverrideAt < 5000L
            ) {
                return pinOverride!!.contains(tag)
            }
            return pinState.contains(tag)
        } catch (ignore: Throwable) {
        }
        return false
    }

    /** 最近一次 +/- 之后的内存结果（短时权威，避免回读延迟导致列表回跳） */
    @JvmField
    var pinOverride: ArrayList<String>? = null

    @JvmField
    var pinOverrideAt: Long = 0L

    /** pinOverride 归属的数据键；换环/换侧/换面板后不再采用（避免首次打开串到别的面板数据） */
    @JvmField
    var pinOverrideKey: String = ""

    private fun pinState(): ArrayList<String> {
        try {
            @Suppress("UNCHECKED_CAST")
            return ArrayList<String>(Pins.list() as java.util.ArrayList<String>)
        } catch (ignore: Throwable) {
        }
        return ArrayList<String>()
    }

    // ---------------- 单个格子 ----------------

    /**
     * 判断这个条目是「应用」还是「工具」。
     *
     * 应用条目 = "显示名\u0001pkg#activity"（带 \u0001 分隔）
     * 工具条目 = "tool#xxx"（裸 tag）
     *
     * 原来「已添加」区写死传 isApp=true，工具被当成应用 → 显示原始 tag、图标取不到、点击无效。
     */
    private fun looksLikeApp(pin: String?): Boolean {
        try {
            if (pin == null) {
                return false
            }
            if (pin.indexOf('\u0001') > 0) {
                return true
            }
            if (pin.startsWith("tool#")) {
                return false
            }
            // 没有分隔符时：带 "#" 且前半段像包名 → 应用；否则当工具
            val h = pin.indexOf('#')
            if (h > 0) {
                val p = pin.substring(0, h)
                return p.indexOf('.') > 0
            }
            return false
        } catch (t: Throwable) {
            return false
        }
    }

    private fun addCell(
        ctx: Context, grid: GridLayout, pin: String?, isApp: Boolean,
        cellW: Int, cellH: Int, size: Int, fg2: Int
    ): View? {
        try {
            // 优先按内容判断（工具不能被当成应用）
            var appFlag = isApp
            if (looksLikeApp(pin)) {
                appFlag = true
            } else if (pin != null && pin.startsWith("tool#")) {
                appFlag = false
            }
            // 匿名内部类要捕获，必须是 final（不能与参数同名）
            val isAppF = appFlag
            // 原实现的 `final tag` 判空后再捕获：这里显式非null化，避免匿名内部类中反复 !!
            val tag: String = if (isAppF) tagOf(pin!!) else pin!!
            val label: String
            if (isAppF) {
                var l = labelOf(pin!!)
                if (l == tag || l.contains("#") || l.contains(".")) {
                    l = appLabel(ctx, pkgOf(tag))
                }
                label = l
            } else {
                var l: String = tag
                try {
                    val tl = Tools.label(tag)
                    if (tl != null && tl.length > 0) {
                        l = tl
                    }
                } catch (ignore: Throwable) {
                }
                label = l
            }

            val box = FrameLayout(ctx)
            box.contentDescription = label
            val cell = LinearLayout(ctx)
            cell.orientation = LinearLayout.VERTICAL
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 2))
            val iv = ImageView(ctx)
            cell.addView(iv, LinearLayout.LayoutParams(size, size))
            val tv = TextView(ctx)
            tv.text = label
            tv.textSize = 10.0f
            tv.setTextColor(fg2)
            tv.gravity = Gravity.CENTER
            tv.isSingleLine = true
            tv.setIncludeFontPadding(false)
            tv.setPadding(Ui.dp(ctx, 2), Ui.dp(ctx, 3), Ui.dp(ctx, 2), Ui.dp(ctx, 1))
            cell.addView(tv, LinearLayout.LayoutParams(-1, -2))
            box.addView(cell, FrameLayout.LayoutParams(-1, -1))

            // 图标：缓存命中直接贴，否则交给后台线程
            // 4149：缓存键必须和后台存键一致（后台用 tag@size@D/L），原来漏了日夜后缀
            //   导致缓存永远不命中 → 每次呼出全量重画图标 → 开机冷启动掉帧。
            val ck = tag + "@" + size + if (cacheNight) "@D" else "@L"
            val cached = iconCache[ck]
            if (cached != null) {
                iv.setImageBitmap(cached)
            } else {
                iconJobs.add(arrayOf<Any?>(iv, tag, java.lang.Integer.valueOf(size), java.lang.Boolean.valueOf(isAppF)))
            }

            // 3157：管理模式下**一律**画 +/-。
            // 以前还要求 `"panel".equals(Cfg.moreMode())`，但 more_mode 是跨进程镜像，
            // 读到 "window"（或旧的 "window" 比新写入更"新"）时面板里的加减号就整体消失
            // ——用户报的「面板模式的 +- 没了」。既然 MorePanel 已经显示出来了，就跟模式无关。
            if (Pins.appMgr) {
                addBadge(ctx, box, isPinned(tag))
            }
            box.isClickable = true
            box.setOnClickListener(object : View.OnClickListener {
                override fun onClick(v: View) {
                    if (Pins.appMgr) {
                        togglePin(tag)
                        return
                    }
                    if (!isAppF) {
                        SLog.i("MorePanel: 工具 " + tag)
                        hide()
                        // 直接在 system_server 里执行，不再走 com.oupao.wiz.TOOL 广播：
                        // 那条广播的接收器（Rx/RxInit）在 system_server 里注册经常失败
                        // （日志：Rx: 3参/5参 失败 → IActivityManager 为 null），
                        // 结果就是「点了工具没反应」。广播只作兜底。
                        val tid = tag.substring(5)
                        try {
                            val c = Cfg.sysContext()
                            val ok = c != null && Tools.fireFromSide(c, tid, panelFromLeft)
                            if (!ok && c != null) {
                                c.sendBroadcast(
                                    android.content.Intent("io.github.hexue3.oupao.TOOL")
                                        .putExtra("id", tid)
                                )
                            }
                            SLog.i("MorePanel: 工具 " + tid + " 直调=" + ok)
                        } catch (t: Throwable) {
                            SLog.e("MorePanel: 工具执行失败", t)
                        }
                        return
                    }
                    SLog.i("MorePanel: 点击 " + tag)
                    hide()
                    fireApp(tag)
                }
            })
            val lp = GridLayout.LayoutParams()
            lp.width = cellW
            lp.height = cellH
            grid.addView(box, lp)
            return box
        } catch (t: Throwable) {
            SLog.e("MorePanel: addCell 异常", t)
        }
        return null
    }

    private fun addBadge(ctx: Context, box: FrameLayout, pinned: Boolean) {
        val badge = TextView(ctx)
        badge.text = if (pinned) "\u2212" else "+"
        badge.textSize = 11.0f
        badge.setTextColor(-1)
        badge.gravity = Gravity.CENTER
        badge.setIncludeFontPadding(false)
        val bd = GradientDrawable()
        bd.shape = GradientDrawable.OVAL
        bd.setColor(if (pinned) 0xFFFF3B30.toInt() else 0xFF34C759.toInt())   // − 红 / + 绿
        badge.background = bd
        val blp = FrameLayout.LayoutParams(Ui.dp(ctx, 15), Ui.dp(ctx, 15))
        blp.gravity = Gravity.TOP or Gravity.END
        blp.topMargin = Ui.dp(ctx, 2)
        blp.rightMargin = Ui.dp(ctx, 4)
        box.addView(badge, blp)
    }

    // ---------------- 后台图标渲染 ----------------

    private fun startIconThread() {
        try {
            if (iconJobs.isEmpty()) {
                return
            }
            val jobs = ArrayList<Array<Any?>>(iconJobs)
            iconJobs.clear()
            val th = Thread(object : Runnable {
                override fun run() {
                    for (i in jobs.indices) {
                        try {
                            val job = jobs[i]
                            val iv = job[0] as ImageView
                            val tag = java.lang.String.valueOf(job[1])
                            val size = (job[2] as Integer).toInt()
                            val isApp = (job[3] as java.lang.Boolean).booleanValue()
                            val ctx = Cfg.sysContext() ?: continue
                            // 4149：用 buildContent 缓存的日夜状态，和 addCell 查键保持一致；
                            //   切暗色时 PINS_CHANGED → refresh() 重走 buildContent 会重算，实时同步不受影响。
                            val ck = tag + "@" + size + if (cacheNight) "@D" else "@L"
                            var bm = iconCache[ck]
                            if (bm == null) {
                                val d = if (isApp) Ico.d(ctx, pkgOf(tag)) else Tools.drawable(ctx, tag)
                                val uid = if (isApp) uidOf(tag) else 0
                                if (uid > 0) {
                                    // 3416：分身角标直接取系统原生 drawable（不再裁切合成图标）。
                                    val cuser = if (uid >= 100000) uid / 100000 else uid
                                    try {
                                        bm = Sug.cloneIconCircle(pkgOf(tag), cuser, size, false, cacheNight)
                                    } catch (t: Throwable) {
                                        com.oupao.wiz.SLog.e("MorePanel: 分身图标合成失败", t)
                                    }
                                }
                                if (bm == null) {
                                    bm = Sug.circleFitIcon(d, size)   // 圆形（后台线程，慢也无妨）
                                }
                                if (bm == null) {
                                    bm = circleOf(d, size)
                                }
                                if (bm != null) {
                                    iconCache[ck] = bm
                                    // 4149：上限 128→256 —— 面板约 130 项，原来每次呼出都越过 128
                                    //   触发全清，缓存永远热不起来（开机冷启动掉帧）。
                                    if (iconCache.size > 256) {
                                        iconCache.clear()
                                    }
                                }
                            }
                            val fbm = bm
                            if (fbm != null) {
                                iv.post(object : Runnable {
                                    override fun run() {
                                        iv.setImageBitmap(fbm)
                                    }
                                })
                            }
                        } catch (ignore: Throwable) {
                        }
                    }
                }
            })
            th.priority = Thread.MIN_PRIORITY
            th.start()
        } catch (t: Throwable) {
            SLog.e("MorePanel: 图标线程异常", t)
        }
    }

    // ---------------- 动作 ----------------

    /** 管理模式下长按拖动排序：把 from 挪到 to 的位置，写回固定应用并重建面板 */
    private fun reorderPins(from: String?, to: String?) {
        try {
            if (from == null || to == null || from == to) {
                return
            }
            val i = pinState.indexOf(from)
            val j = pinState.indexOf(to)
            if (i < 0 || j < 0) {
                SLog.i("MorePanel: 排序忽略 from=" + from + " to=" + to)
                return
            }
            // 互换（不是插入挤位）
            pinState[i] = to
            pinState[j] = from
            val next = Pins.join(pinState)
            persist(next)
            pinState = ArrayList<String>(parsePins(next))
            SLog.i("MorePanel: 拖动排序 " + i + "->" + j + " 共 " + pinState.size + " 个")
            // 只把被拖的那一格就地挪到新位置，**不重建视图**。
            // 重建会销毁拖拽源 View，拖拽阴影的 Surface 随之被 release，
            // system_server 收尾时 reparent 已 release 的 surface → NPE → 手机重启；
            // 同时重建还会带来 800ms 的替换延迟。
            swapCell(from, to)
        } catch (t: Throwable) {
            SLog.e("MorePanel: reorderPins 异常", t)
        }
    }

    /**
     * 把被拖的那一格就地挪到新位置（不重建视图）。
     *
     * @param from 被拖的 tag
     * @param to   目标 tag
     */
    private fun swapCell(from: String?, to: String?) {
        try {
            val grid = com.oupao.wiz.MorePanel.pinGrid
            if (grid == null || from == null || to == null) {
                return
            }
            var src: View? = null
            var dst: View? = null
            for (i in 0 until grid.childCount) {
                val c = grid.getChildAt(i)
                val t = c.tag
                if (t !is String) {
                    continue
                }
                if (from == t) {
                    src = c
                } else if (to == t) {
                    dst = c
                }
            }
            if (src == null || dst == null) {
                return
            }
            // 两格直接对调位置：收集子 view，交换两者，再按新顺序放回（不销毁任何 view）
            val ci = grid.childCount
            val kids = java.util.ArrayList<View>()
            val lps = java.util.ArrayList<android.view.ViewGroup.LayoutParams>()
            for (i in 0 until ci) {
                val c = grid.getChildAt(i)
                kids.add(c)
                lps.add(c.layoutParams)
            }
            val a1 = grid.indexOfChild(src)
            val b1 = grid.indexOfChild(dst)
            if (a1 < 0 || b1 < 0) {
                return
            }
            java.util.Collections.swap(kids, a1, b1)
            grid.removeAllViews()
            for (i in kids.indices) {
                val c = kids[i]
                if (lps[i] != null) {
                    grid.addView(c, lps[i])
                } else {
                    grid.addView(c)
                }
            }
            src.alpha = 1.0f
        } catch (t: Throwable) {
            SLog.e("MorePanel: moveCell 异常", t)
        }
    }

    private fun togglePin(tag: String) {
        try {
            val cur = curPins()
            val has = parsePins(cur).contains(tag)
            val next = if (has) Pins.del(cur, tag) else Pins.withAdd(cur, tag)
            persist(next)
            pinState = ArrayList<String>(parsePins(next))
            // 3155：刚点完的 5 秒内用内存结果做 isPinned 判据，
            // 否则 build() 立刻回读到旧值 → 刚加的应用又出现在"待添加"里
            pinOverride = ArrayList<String>(pinState)
            pinOverrideAt = android.os.SystemClock.uptimeMillis()
            pinOverrideKey = curPinKey()
            SLog.i(
                "MorePanel: " + (if (has) "\u79fb\u51fa" else "\u52a0\u5165") +
                    " \u56fa\u5b9a\u5e94\u7528 " + tag + " \u5171 " + pinState.size + " \u4e2a"
            )
            refresh()
        } catch (t: Throwable) {
            SLog.e("MorePanel: togglePin \u5f02\u5e38", t)
        }
    }

    private fun fireApp(tag: String) {
        try {
            val c = Cfg.sysContext()
            val seg = tag.split("#").toTypedArray()
            if (seg.size >= 2) {
                c!!.sendBroadcast(
                    android.content.Intent("io.github.hexue3.oupao.CLONE")
                        .putExtra("pkg", seg[0]).putExtra("cls", seg[1])
                        .putExtra("user", uidOf(tag))
                )
            } else {
                val li = c!!.packageManager.getLaunchIntentForPackage(seg[0])
                if (li != null) {
                    li.addFlags(268435456)
                    c.startActivity(li)
                }
            }
        } catch (t: Throwable) {
            SLog.e("MorePanel: \u542f\u52a8\u5931\u8d25", t)
        }
    }

    @JvmStatic
    fun updateSubtitle(root: android.view.ViewGroup, text: String) {
        try {
            for (i in 0 until root.childCount) {
                val ch = root.getChildAt(i)
                if (ch is android.widget.TextView) {
                    val tv = ch
                    val cur = tv.text
                    if (cur != null && cur.toString().startsWith("\u5f53\u524d\uff1a")) {
                        tv.text = text
                        return
                    }
                } else if (ch is android.view.ViewGroup) {
                    updateSubtitle(ch, text)
                }
            }
        } catch (t: Throwable) {
        }
    }
}
