package com.oupao.wiz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.LinkedHashMap
import kotlin.math.max

/**
 * 名称：小窗底部联系人头像带（也可切成支付入口条）
 *
 * 进程/调用方：system_server（模块在小窗侧调用 [install] 安装，之后由 Choreographer 逐帧驱动）
 * 关键点：独立于 HandBar —— 自己建一条 FlexibleTaskExtraViewManager 容器层，贴在窗口下沿外侧；
 *         只在「正常小窗 + QQ/微信/TIM + 有最近会话」时显示，迷你/贴边/全屏/键盘一律收起；
 *         几何来自 HandBar 的 leash 矩阵与系统矩形，任一不可信就不显示（宁可不出也不错位）。
 *
 * 数据来自 NotifContacts（NMS 通知），视图只做展示，点击交给 NotifContacts.Rec.pi。
 */
object ContactBar {

    private const val FLAGS = 0x01000128 // NOT_FOCUSABLE|NOT_TOUCH_MODAL|LAYOUT_IN_SCREEN|HARDWARE_ACCELERATED
    private const val LAYER_Z = 2147483646
    private const val CARD_W_DP = 240
    private const val CARD_H_DP = 66
    private const val AVATAR_DP = 40
    private const val ITEM_W_DP = 58
    private const val ITEM_GAP_DP = 4
    private const val PAD_DP = 3
    private const val BOTTOM_GAP_DP = 8
    /** sysRect 超过这个时长没刷新就当它不可信（拖动/缩放里是逐帧刷的） */
    private const val SYS_RECT_FRESH_MS = 200L
    private const val SHOW_DELAY_MS = 120L

    private val ui = Handler(Looper.getMainLooper())
    private val strips = LinkedHashMap<Any, Strip>()
    private var ticking = false

    /** 刚关过的 task：退场动画期间别让 1s 扫描/attach 把卡片又挂回来 */
    private val closedAt = HashMap<Int, Long>()
    private const val CLOSE_HIDE_MS = 1500L

    /**
     * 4671：在头像上下滑 = 暂时去掉这一位，直到它下次来通知。
     * key = pkg#user#chat；value = 抹掉时该会话的通知时间戳。
     * 之后 rec.at 变新（新通知）→ 自动恢复。
     */
    private val mutedAt = HashMap<String, Long>()

    private fun muteKey(r: NotifContacts.Rec): String = r.pkg + "#" + r.user + "#" + r.chat

    private fun isMuted(r: NotifContacts.Rec): Boolean {
        val at = mutedAt[muteKey(r)] ?: return false
        if (r.at > at) {          // 有新通知 → 解除屏蔽
            mutedAt.remove(muteKey(r))
            return false
        }
        return true
    }

    private fun mute(r: NotifContacts.Rec) {
        mutedAt[muteKey(r)] = r.at
        if (mutedAt.size > 64) mutedAt.clear()
    }

    private fun closedRecently(tid: Int): Boolean {
        if (tid <= 0) {
            return false
        }
        val now = SystemClock.uptimeMillis()
        synchronized(closedAt) {
            val it = closedAt.entries.iterator()
            while (it.hasNext()) {
                if (now - it.next().value > CLOSE_HIDE_MS) {
                    it.remove()
                }
            }
            val at = closedAt[tid]
            return at != null && (now - at) < CLOSE_HIDE_MS
        }
    }

    /** 逐帧驱动：让每个卡片跟随窗口几何；没有卡片时停掉回调（不再占 Choreographer） */
    private val frame = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            try {
                if (strips.isNotEmpty()) {
                    val now = SystemClock.uptimeMillis()
                    for (s in strips.values) {
                        s.tick(now)
                    }
                }
            } catch (t: Throwable) {
                SLog.r("OupaoContacts", "tick " + t.javaClass.simpleName, 2000L)
            } finally {
                if (strips.isNotEmpty()) {
                    scheduleFrame()
                } else {
                    ticking = false
                }
            }
        }
    }

    /** 联系人数据变化回调（NotifContacts.setListener）：只重绘内容，不动几何 */
    private val refresh = Runnable {
        for (s in strips.values) {
            s.refresh()
        }
    }

    /**
     * 1s 一次的兜底扫描：开关关掉就全量回收；发现新的小窗 caption 就补挂卡片。
     * 卡片真正的显隐由 [Strip.tick] 每帧判断，这里只负责「有没有漏掉的窗口」。
     */
    private val scan = object : Runnable {
        override fun run() {
            try {
                if (!Cfg.contactBar()) {
                    releaseAll()
                } else {
                    val cap = Hooks.sCaption
                    val task = if (cap != null) (CapR.task(cap) ?: Rt.get(cap, "mTask")) else null
                    if (cap != null && task != null && !strips.containsKey(cap)) {
                        attach(cap, task)
                    }
                }
            } catch (t: Throwable) {
                SLog.r("OupaoContacts", "scan " + t.javaClass.simpleName, 5000L)
            } finally {
                ui.postDelayed(this, 1000L)
            }
        }
    }

    /** 模块启动时调用一次：加载联系人缓存、注册数据回调、启动扫描 */
    @JvmStatic
    fun install() {
        NotifContacts.load()
        NotifContacts.seedAllUsers()
        NotifContacts.setListener(refresh)
        ui.removeCallbacks(scan)
        ui.post(scan)
        SLog.i("OupaoContacts: installed")
    }

    /** 给某个 caption 建/复用卡片；刚关过的窗口在退场动画期间拒绝重挂 */
    @JvmStatic
    fun attach(caption: Any?, task: Any?) {
        if (caption == null || task == null) {
            return
        }
        if (closedRecently(Win.taskId(task))) {
            return
        }
        ui.post {
            try {
                if (!Cfg.contactBar()) {
                    strips.remove(caption)?.release()
                    return@post
                }
                var s = strips[caption]
                if (s == null) {
                    s = Strip(caption)
                    strips[caption] = s
                }
                s.task = task
                s.ensure()
                s.refresh()
                startTicking()
            } catch (t: Throwable) {
                SLog.e("OupaoContacts: attach 失败", t)
            }
        }
    }

    /** 窗口释放回调：先同步压 layer，再把完整 release 交给主线程 */
    @JvmStatic
    fun detach(caption: Any?) {
        if (caption == null) {
            return
        }
        // caption 释放回调刚到就先把 layer 压掉：完整 release 要主线程，关窗动画期间
        // 主线程很忙，post 会晚 1s+，卡片就会比窗口多留一段时间。
        strips[caption]?.hideLayerNow()
        ui.post {
            strips.remove(caption)?.release()
            if (strips.isEmpty()) {
                ticking = false
            }
        }
    }

    /** 独立小白条的下移量：联系人卡片显示时，白条要排到卡片下面 */
    @JvmStatic
    fun bottomOffset(task: Any?): Int {
        if (task == null) {
            return 0
        }
        val tid = Win.taskId(task)
        if (tid <= 0) {
            return 0
        }
        for (s in strips.values) {
            if (s.shown && Win.taskId(s.task) == tid) {
                return s.offsetPx()
            }
        }
        return 0
    }

    /** 小窗关闭：先记时间戳挡住 1s 扫描，再同步压 layer、异步回收卡片 */
    @JvmStatic
    fun onZoomClosed(taskId: Int) {
        if (taskId <= 0) {
            return
        }
        synchronized(closedAt) {
            closedAt[taskId] = SystemClock.uptimeMillis()
        }
        // 关窗动作已开始：先把这一任务的卡layer同步压掉，release 再慢慢走主线程
        for (s in strips.values) {
            if (Win.taskId(s.task) == taskId) {
                s.hideLayerNow()
            }
        }
        ui.post {
            val it = strips.entries.iterator()
            while (it.hasNext()) {
                val e = it.next()
                if (Win.taskId(e.value.task) == taskId) {
                    e.value.release()
                    it.remove()
                }
            }
            if (strips.isEmpty()) {
                ticking = false
            }
        }
    }

    /** 开关关闭时全量回收所有卡片 */
    private fun releaseAll() {
        if (strips.isEmpty()) {
            return
        }
        ui.post {
            for (s in strips.values) {
                s.release()
            }
            strips.clear()
            ticking = false
        }
    }

    /** 启动逐帧回调（幂等：已经在跑就不重复注册） */
    private fun startTicking() {
        if (ticking) {
            return
        }
        ticking = true
        scheduleFrame()
    }

    /** 注册下一帧回调；Choreographer 不可用时退化成 16ms Handler 轮询 */
    private fun scheduleFrame() {
        try {
            android.view.Choreographer.getInstance().postFrameCallback(frame)
        } catch (t: Throwable) {
            ui.postDelayed({ if (strips.isNotEmpty()) scheduleFrame() }, 16L)
        }
    }

    /**
     * 单个小窗的卡片：自己持有一条 SurfaceControl 容器层 + FlexibleTaskExtraViewManager，
     * View 树只在 [ensure] 时建一次，之后靠矩阵/位置事务跟随窗口。
     */
    private class Strip(val caption: Any) {
        var task: Any? = null
        private var ctx: Context? = null
        private var sc: Any? = null
        private var vm: Any? = null
        private var root: FrameLayout? = null
        private var row: LinearLayout? = null
        /** 4786：不限数量 → 竖屏 HorizontalScrollView（左右滚）/ 横屏 ScrollView（上下滚） */
        private var scrollHost: android.view.View? = null
        private var built = false
        private var visible = false
        private var layerVis = false
        private var eligibleAt = 0L
        private var lastSig = ""
        /** 3967：最近一次可用的缩放比（分轴），拖动早期 leash 还没抄到时靠它兜 */
        private var lastSx = 0f
        private var lastSy = 0f
        private var lastSxAt = 0L
        private var lastPayGen = 0
        private var lastX = Int.MIN_VALUE
        private var lastY = Int.MIN_VALUE
        private var lastM00 = 1f
        private var lastM01 = 0f
        private var lastM10 = 0f
        private var lastM11 = 1f
        private var cardW = 0
        private var cardH = 0
        /** 3988：建层时的屏幕方向，用来在横竖屏切换时重建卡片 */
        private var landCard = false
        /** 4017：等可信几何的起点（白条那边有 600ms 兜底，这里之前漏了，会永久不显示） */
        private var geomWaitAt = 0L
        /** 4001：建层时是否暗色模式，切换时重建卡片 */
        private var nightCard = false
        private var density = 3f
        private var scale = 1f

        val shown: Boolean get() = visible

        fun offsetPx(): Int {
            val g = HandBar.liveGeom(task)
            val m = if (g != null) g[5] else scale
            return Math.round(cardH * m) + dp(BOTTOM_GAP_DP)
        }

        /**
         * 建层 + 建 View（幂等）。卡片挂在窗口 displayArea 的 SurfaceControl 下，
         * 视图按「布局坐标」建一次，显示时只改 layer 矩阵，所以窗口缩放不需要重建。
         */
        fun ensure() {
            if (built) {
                return
            }
            val t = task ?: return
            val c = runCatching { Rt.callNoArg(caption, "getContext") as? Context }.getOrNull()
                    ?: Cfg.sysContext() ?: return
            ctx = c
            density = c.resources.displayMetrics.density
            // 卡片按「窗口布局宽 × 当前缩放」跟小窗一起缩放：
            // 视图用布局坐标系建一次，layer 用同比例矩阵缩放，窗口缩放时只改矩阵不重建。
            val s0 = Hooks.scaleOf(t).coerceIn(0.2f, 1.2f)
            val b = Rt.callNoArg(t, "getBounds") as? android.graphics.Rect
            val baseW = b?.width() ?: (HandBar.visibleRect(t)?.width() ?: dp(CARD_W_DP))
            // ★ 3984：横屏改成竖着一列贴在小窗侧边（和小白条同侧逻辑），不再横在窗口下面挡内容。
            //   竖排时宽度只有 66dp、高度约 190dp（三个头像 + 名字）。
            landCard = screenW() > screenH()
            // 3986：横屏收窄，让窗口靠左时也能塞进左边空隙；4528 维持 32dp 窄条，
            //   圆角改为 8dp（宽条方案用户不要）
            cardW = if (landCard) dp(32).coerceAtLeast(dp(28)) else baseW
                    .coerceAtLeast(dp(200))
                    .coerceAtMost(screenW())
            // 3985：横屏时卡片高度按窗口高取 86%，视觉上跟小窗上下对齐（原来固定 190dp 显得短一截）
            // 3986：cardH 是**布局坐标**，显示时还要再乘 m11；之前误乘了 s0，卡片只有窗口四成高。
            cardH = if (landCard) {
                // 3994：不再是"对齐窗口高度"，就按内容高度；4786：不限数量后内部竖向滚动，高度保持 196dp
                dp(196)
            } else dp(CARD_H_DP)
            scale = s0

            val parent = Rt.callNoArg(Rt.callNoArg(t, "getDisplayArea"), "getSurfaceControl")
                    ?: return
            val scObj = newLayer(parent) ?: return
            val vmObj = newViewManager(c) ?: run {
                runCatching { R.scRelease?.invoke(scObj) }
                return
            }

            val fl = FrameLayout(c)
            fl.isClickable = true
            val cardView = LinearLayout(c)
            cardView.orientation = LinearLayout.HORIZONTAL
            cardView.gravity = Gravity.CENTER
            cardView.setPadding(dp(PAD_DP), dp(4), dp(PAD_DP), dp(4))
            // 4001：跟随系统暗色模式（原来固定白底，暗色下和窗口不搭）
            nightCard = isNight()
            cardView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                // 4528：横屏 32dp 窄条用 8dp 小圆角（18dp 在窄条上会被裁成胶囊），竖屏保持 18dp
                cornerRadius = (if (screenW() > screenH()) dp(8) else dp(18)).toFloat()
                // 4012：暗色底按 COS 暗色样式档位（DarkMode_style_key）取，不再写死
                setColor(if (nightCard) Dark.cardColor() else 0xFFFFFFFF.toInt())
            }
            // 4791：横向滚动到边缘时子 View 会越过圆角背景 → 裁到圆角轮廓内
            cardView.clipToOutline = true
            val rowView = LinearLayout(c)
            // 3984：横屏竖排
            rowView.orientation = if (landCard) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            rowView.gravity = Gravity.CENTER
            // 4786：不再限定 3 个 → 竖屏用 HorizontalScrollView 左右滚动；横屏竖排用 ScrollView 上下滚动
            val sv: android.view.ViewGroup = if (landCard) {
                android.widget.ScrollView(c).apply {
                    isVerticalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isFillViewport = true
                }
            } else {
                android.widget.HorizontalScrollView(c).apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    isFillViewport = true
                }
            }
            sv.addView(rowView, android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
            cardView.addView(sv, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT))
            scrollHost = sv
            fl.alpha = 0f
            fl.scaleX = 0.96f
            fl.scaleY = 0.96f
            fl.addView(cardView, FrameLayout.LayoutParams(cardW, cardH, Gravity.CENTER))

            sc = scObj
            vm = vmObj
            root = fl
            row = rowView
            applyView(vmObj, scObj, fl)
            HandBar.watchLeash(t)
            built = true
            runCatching {
                val tx = R.newTx() ?: return@runCatching
                R.txLayer?.invoke(tx, scObj, LAYER_Z)
                R.txVis?.invoke(tx, scObj, false)
                R.txApply?.invoke(tx)
                R.txClose?.invoke(tx)
            }.onFailure { SLog.e("OupaoContacts: 初始层级失败", it) }
        }

        fun refresh() {
            if (!built) {
                return
            }
            val t = task ?: return
            val pkg = Win.taskPkg(t)
            if (Pay.mode(t)) {
                val tags = Pay.tags()
                if (tags.isEmpty()) {
                    eligibleAt = 0L
                    hide()
                    return
                }
                val pg = Pay.gen()
                val sig = "pay:" + Pay.current() + ":" + tags.joinToString(",")
                if (sig != lastSig || pg != lastPayGen) {
                    lastSig = sig
                    lastPayGen = pg
                    renderPay(tags, t)
                }
                return
            }
            if (pkg == null || !wanted(pkg)) {
                eligibleAt = 0L
                hide()
                return
            }
            val u = taskUser(t)
            val list = NotifContacts.recent(pkg, u, Int.MAX_VALUE)
            if (list.isEmpty()) {
                eligibleAt = 0L
                hide()
                return
            }
            val sig = NotifContacts.signature(pkg, u, Int.MAX_VALUE)
            if (sig != lastSig) {
                lastSig = sig
                render(list, t)
            }
        }

        /**
         * 支付功能条切换。
         * 同应用（微信→微信 / 支付宝→支付宝）：直接用当前小窗 task 换 Activity，不关窗重开。
         * 跨应用（微信 ↔ 支付宝）：不同 task，只能关当前支付小窗再拉起目标。
         */
        /**
         * 同应用切支付：先 finish 当前支付 Activity，再起目标。
         * 否则目标只是压在旧支付页上面，返回会回到旧付款码而不是微信/支付宝主页。
         */
        private fun finishTopActivity(t: Any) {
            val ar = runCatching { Win.taskAct(t) }.getOrNull() ?: return
            val token = runCatching { Rt.get(ar, "token") }.getOrNull() ?: return
            val atms = runCatching {
                Class.forName("android.app.ActivityTaskManager")
                        .getMethod("getService").invoke(null)
            }.getOrNull() ?: return
            runCatching {
                Rt.callLoose(atms, "finishActivity", arrayOf<Any?>(token, 0, null, 0))
            }
        }

        private fun switchPay(alias: String, t: Any) {
            if (Pay.isCurrent(alias)) {
                return
            }
            val c = ctx ?: return
            val cur = Pay.current()
            if (cur != null && Pay.sameApp(alias, cur)) {
                val intent = Pay.intentFor(alias) ?: return
                // 同一小窗内换页：告诉 XZoom 放行，否则会被 FlyH.go 当成"已有小窗"只聚焦
                intent.putExtra(CrossZoom.EXTRA_INPLACE, true)
                intent.addFlags(0x10000000 or 0x04000000 or 0x20000000)
                val opts = android.app.ActivityOptions.makeBasic()
                val ok = runCatching {
                    R.setLaunchTaskId?.invoke(opts, Win.taskId(t))
                    true
                }.getOrDefault(false)
                if (!ok) {
                    return
                }
                Pay.activate(alias)
                if (alias.startsWith("wechat_")) {
                    // 微信：finish 当前支付页，返回时回微信主页而不是旧付款码
                    finishTopActivity(t)
                }
                runCatching { c.startActivity(intent, opts.toBundle()) }
                        .onFailure { SLog.r("OupaoPay", "switch " + it.javaClass.simpleName, 2000L) }
                return
            }
            runCatching { Hooks.closeFlexibleFor(caption) }
            ui.postDelayed({ Tools.fire(c, alias) }, 350L)
        }

        private fun renderPay(tags: Array<String>, t: Any) {
            val rv = row ?: return
            val c = ctx ?: return
            rv.removeAllViews()
            scrollHost?.scrollTo(0, 0)
            for (alias in tags) {
                val item = LinearLayout(c)
                item.orientation = LinearLayout.VERTICAL
                item.gravity = Gravity.CENTER_HORIZONTAL
                item.isClickable = true
                item.setOnClickListener { switchPay(alias, t) }
                val iv = ImageView(c)
                iv.scaleType = ImageView.ScaleType.FIT_CENTER
                runCatching {
                    val d = Tools.drawable(c, "tool#" + alias)
                    if (d != null) {
                        val bmp = Sug.circleFitIcon(d, dp(36))
                        if (bmp != null) {
                            iv.setImageBitmap(bmp)
                        } else {
                            iv.setImageDrawable(d)
                        }
                    }
                }
                // 4526：横屏按卡片可用宽度收（同 render()），否则内容会横向溢出 32dp 的卡片
                val landA = screenW() > screenH()
                val itemW = if (landA) (cardW - 2 * dp(PAD_DP)).coerceAtLeast(dp(16))
                        else dp(62)
                val ivS = if (landA) Math.min(dp(36), itemW) else dp(36)
                item.addView(iv, LinearLayout.LayoutParams(ivS, ivS))
                val tv = TextView(c)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                tv.setTextColor(if (isNight()) 0xE6FFFFFF.toInt() else 0xE6000000.toInt())
                tv.maxLines = 1
                tv.ellipsize = android.text.TextUtils.TruncateAt.END
                tv.gravity = Gravity.CENTER
                tv.text = Pay.label(alias)
                val tlp = LinearLayout.LayoutParams(itemW, LinearLayout.LayoutParams.WRAP_CONTENT)
                tlp.topMargin = dp(2)
                item.addView(tv, tlp)
                val ilp = LinearLayout.LayoutParams(itemW, LinearLayout.LayoutParams.WRAP_CONTENT)
                if (rv.childCount > 0) {
                    if (landA) ilp.topMargin = dp(ITEM_GAP_DP)
                    else ilp.marginStart = dp(ITEM_GAP_DP)
                }
                rv.addView(item, ilp)
            }
        }

        /** 4671：签名里带 at —— 新通知到达时即使列表没变也能触发重绘（解除下滑屏蔽） */
        private fun sigOf(list: List<NotifContacts.Rec>): String {
            val sb = StringBuilder()
            for (r in list) {
                val a = r.avatar
                sb.append(r.user).append('\u0001').append(r.chat).append('\u0001').append(r.name)
                    .append('\u0001').append(if (a == null) 0 else System.identityHashCode(a))
                    .append('\u0001').append(if (r.placeholder) 1 else 0)
                    .append('\u0001').append(r.at)
                    .append('\n')
            }
            return sb.toString()
        }

        private fun render(list: List<NotifContacts.Rec>, t: Any) {
            val rv = row ?: return
            val c = ctx ?: return
            rv.removeAllViews()
            scrollHost?.scrollTo(0, 0)
            for (rec in list) {
                val item = LinearLayout(c)
                item.orientation = LinearLayout.VERTICAL
                item.gravity = Gravity.CENTER_HORIZONTAL
                item.isClickable = true
                item.setOnClickListener { open(rec, t) }
                // 4671：在头像上往下一滑 → 暂时去掉这一位（直到它下次来通知）
                // 4673：滑到一半又滑回去（没松手）= 撤销，松手时不移除
                var consuming = false
                var armed = false
                item.setOnTouchListener { v, e ->
                    when (e.actionMasked) {
                        android.view.MotionEvent.ACTION_DOWN -> {
                            v.tag = e.rawY
                            consuming = false
                            armed = false
                            false
                        }
                        android.view.MotionEvent.ACTION_MOVE -> {
                            val y0 = (v.tag as? Float) ?: e.rawY
                            val dy = e.rawY - y0
                            if (!consuming && dy > dp(18)) {
                                consuming = true
                                // 4786：已接管为「下滑抹掉」→ 不让外层 ScrollView 抢走
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                            if (consuming) {
                                armed = dy > dp(10)
                                v.alpha = if (armed) 0.35f else 1f
                                true
                            } else {
                                false
                            }
                        }
                        android.view.MotionEvent.ACTION_UP -> {
                            v.alpha = 1f
                            if (armed) mute(rec)
                            // 滑动过程中已接管事件：松手也别再触发点击
                            consuming
                        }
                        android.view.MotionEvent.ACTION_CANCEL -> {
                            v.alpha = 1f
                            consuming = false
                            armed = false
                            true
                        }
                        else -> false
                    }
                }
                val iv = ImageView(c)
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                val bmp: Bitmap? = rec.avatar
                if (bmp != null) {
                    iv.setImageBitmap(bmp)
                } else {
                    iv.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(0x22000000)
                    }
                }
                // 3992：横屏卡片窄了，头像/文字都跟着收，避免被裁
                val landA = screenW() > screenH()
                val av = if (landA) Math.min(dp(AVATAR_DP), cardW - dp(8)).coerceAtLeast(dp(16)) else dp(AVATAR_DP)
                item.addView(iv, LinearLayout.LayoutParams(av, av))
                val tv = TextView(c)
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (screenW() > screenH()) 9f else 12f)
                tv.setTextColor(if (isNight()) 0xE6FFFFFF.toInt() else 0xE6000000.toInt())
                tv.maxLines = 1
                tv.ellipsize = android.text.TextUtils.TruncateAt.END
                tv.gravity = Gravity.CENTER
                tv.text = rec.name ?: ""
                // 4526：横屏卡片只有 32dp 宽，文字也必须按卡片可用宽度给，否则 58dp 宽会溢出卡片外
                val itemW = if (landA) (cardW - 2 * dp(PAD_DP)).coerceAtLeast(dp(16))
                        else dp(ITEM_W_DP)
                val tlp = LinearLayout.LayoutParams(itemW, LinearLayout.LayoutParams.WRAP_CONTENT)
                tlp.topMargin = dp(2)
                item.addView(tv, tlp)
                val ilp = LinearLayout.LayoutParams(itemW, LinearLayout.LayoutParams.WRAP_CONTENT)
                if (rv.childCount > 0) {
                    // 4526：竖排时用 topMargin；原来一律 marginStart，会横向把头像顶偏出卡片
                    if (landA) ilp.topMargin = dp(ITEM_GAP_DP)
                    else ilp.marginStart = dp(ITEM_GAP_DP)
                }
                rv.addView(item, ilp)
            }
        }

        /**
         * 每帧主逻辑：先做一串「不该显示」的判定（caption 消失 / 面板让位 / 开关 / 全屏 / 迷你 /
         * 贴边 / 键盘 / 非目标 App / 上方被遮挡），再算位置与缩放，最后 [show]。
         * 任一条件不满足都走 [hide] 并把 eligibleAt 归零，下次重新计时。
         */
        fun tick(now: Long) {
            if (!built) {
                ensure()
                return
            }
            val t = task ?: run { eligibleAt = 0L; hide(); return }
            // ★ 2026-12-02：锁屏 / 灭屏不显示。卡片是 FlexibleTaskExtraViewManager 的独立层，
            //   z 序很高，不会跟着 keyguard 一起隐掉 —— 用户实测锁屏壁纸上还挂着这条头像带。
            if (Cfg.sleepingNow()) {
                eligibleAt = 0L
                hide()
                return
            }
            if (captionGone()) {
                eligibleAt = 0L
                hide()
                return
            }
            // 扇形菜单/聚合支付面板打开时，让出底部：否则卡片会压住 4 个支付选项
            if (FlyState.open() || PayPanel.isShown()) {
                eligibleAt = 0L
                hide()
                return
            }
            if (!Cfg.contactBar()) {
                eligibleAt = 0L
                hide()
                return
            }
            // 4673：只有「按窗口顶部拖动」时才收起；拖底部小白条要照常显示。
            //   ROM 的 caption.mActionFlag：1=顶部拖动 8=底部条（见 Hooks.onCornerFlag 注释）。
            val ctrl = runCatching { Rt.get(caption, "mFlexibleTaskController") }.getOrNull()
            val flag = (runCatching { Rt.get(caption, "mActionFlag") }.getOrNull() as? Number)
                ?.toInt() ?: 0
            if (flag == 1 && ctrl != null && runCatching {
                    Rt.callLoose(ctrl, "isInDragingOrScaling", arrayOf<Any?>(t)) == true
                }.getOrDefault(false)
            ) {
                eligibleAt = 0L
                hide()
                return
            }
            // 拖动过程中 getFlexibleTaskVisibleBounds 只在松手/布局后更新，会慢一拍；
            // ★ 3959f：缩放矩阵从 liveGeom（leash 事务，缩放时逐帧更新）取，
            //   位置从 sysRect（notifyFlexibleTaskChanged，移动时逐帧更新）取 —— 各取所长。
            //   顶部拖动时 leash 位置不更新 → 只靠 liveGeom 位置不跟手；
            //   缩放时 sysRect 不带矩阵 → 只靠 sysRect 缩放不跟手。
            // ★ 3988：横竖屏切换后布局方向/尺寸都不同，必须重建（原来只在建层时判一次方向，
            //   横屏转回桌面再打开小窗时卡片还是竖排）。
            if (built && (((screenW() > screenH()) != landCard) || (isNight() != nightCard))) {
                SLog.i("OupaoContacts: 方向变化 → 重建卡片")
                release()
                return
            }
            val b = Rt.callNoArg(t, "getBounds") as? android.graphics.Rect
            // ★ 3961：sysRect 只在拖动/缩放期间由 notifyFlexibleTaskChanged 逐帧刷新；
            //   开窗动画、换尺寸、贴边回小窗这些路径它不回调，会留下一个中间态矩形。
            //   直接拿它定位，卡片就会按旧底边落到窗口下方很远的地方（实测错位约一张卡片高）。
            //   过期就判为不可信，退回 liveGeom（leash 事务，每帧都新）。
            val srAll = HandBar.sysRect(t)
            val srAge = HandBar.sysRectAge(t)
            // 4016：窗口从全屏切小窗的过渡里，系统矩形可能还是全屏 → 拿它算底边，卡片会先出现在屏幕底部
            val sr = if (srAll != null && !srAll.isEmpty && srAge in 0L..SYS_RECT_FRESH_MS
                    && srAll.width() < screenW() - dp(40) && srAll.height() < screenH() - dp(40)) srAll else null
            val g = HandBar.liveGeom(t)
            // ★ 3967：开窗后第一次拖角缩放时 leash 矩阵还没抄到（g 为 null），原来直接退回
            //   Hooks.scaleOf —— 那是松手才更新的旧值，卡片于是一整段不跟着缩。
            //   改为：leash 矩阵优先，其次用新鲜系统矩形的宽高比（分轴，非等比也对），
            //   再次用 300ms 内的缓存，都没有才退回 scaleOf。
            var sxNow = 0f
            var syNow = 0f
            if (g != null && b != null && b.width() > 0 && b.height() > 0) {
                sxNow = g[2]
                syNow = g[5]
            } else if (sr != null && b != null && b.width() > 0 && b.height() > 0) {
                sxNow = sr.width().toFloat() / b.width()
                syNow = sr.height().toFloat() / b.height()
            }
            if (sxNow > 0.05f && syNow > 0.05f) {
                lastSx = sxNow
                lastSy = syNow
                lastSxAt = now
            } else if (now - lastSxAt < 300L && lastSx > 0.05f) {
                sxNow = lastSx
                syNow = lastSy
            }
            var winW: Int
            var winH: Int
            var winLeft: Int
            var winBottom: Int
            var m00: Float
            var m01: Float
            var m10: Float
            var m11: Float
            if (g != null && b != null && b.width() > 0 && b.height() > 0) {
                // 矩阵从 liveGeom 取（缩放跟手），位置优先 sysRect（移动跟手）
                m00 = g[2]; m01 = g[3]; m10 = g[4]; m11 = g[5]
                winW = Math.round(b.width() * m00)
                winH = Math.round(b.height() * m11)
                if (sr != null && !sr.isEmpty) {
                    winLeft = sr.left
                    winBottom = sr.bottom
                } else {
                    winLeft = (g!![0] + m01 * b.height()).toInt()
                    winBottom = (g!![1] + m11 * b.height()).toInt()
                }
            } else if (sr != null && b != null && b.width() > 0 && b.height() > 0) {
                m00 = sxNow.coerceIn(0.2f, 1.2f)
                m01 = 0f
                m10 = 0f
                m11 = syNow.coerceIn(0.2f, 1.2f)
                winW = sr.width()
                winH = sr.height()
                winLeft = sr.left
                winBottom = sr.bottom
            } else {
                val r = HandBar.visibleRect(t) ?: run { eligibleAt = 0L; hide(); return }
                val sxFallback = if (sxNow > 0.05f) sxNow else Hooks.scaleOf(t)
                m00 = sxFallback.coerceIn(0.2f, 1.2f)
                m01 = 0f
                m10 = 0f
                m11 = (if (syNow > 0.05f) syNow else sxFallback).coerceIn(0.2f, 1.2f)
                winW = r.width()
                winH = r.height()
                winLeft = r.left
                winBottom = r.bottom
            }
            if (winW <= 0 || winH <= 0) {
                eligibleAt = 0L
                hide()
                return
            }
            if (g != null && g.size > 6 && g[6] < 0.98f) {
                // 窗口正在淡出/切换：卡片没有自己的淡出动画，必须同帧收掉
                eligibleAt = 0L
                hide()
                return
            }
            val sw = screenW()
            val sh = screenH()
            if (winW >= sw - dp(40) || winH >= sh - dp(40)) {
                eligibleAt = 0L
                hide()
                return
            }
            // 4671：窗口只要有一部分在屏幕外（拖到边缘/屏幕外）就不显示 —— 卡片会悬空/压边
            if (winLeft < 0 || winBottom - winH < 0 ||
                winLeft + winW > sw || winBottom > sh
            ) {
                eligibleAt = 0L
                hide()
                return
            }
            if (m11 < 0.35f || Hooks.isDockedZoom(t)) {
                eligibleAt = 0L
                hide()
                return
            }
            if (Hooks.imeShown()) {
                eligibleAt = 0L
                hide()
                return
            }
            val pkg = Win.taskPkg(t)
            if (Pay.mode(t)) {
                val tags = Pay.tags()
                if (tags.isEmpty()) {
                    eligibleAt = 0L
                    hide()
                    return
                }
                val pg = Pay.gen()
                val sig = "pay:" + Pay.current() + ":" + tags.joinToString(",")
                if (sig != lastSig || pg != lastPayGen) {
                    lastSig = sig
                    lastPayGen = pg
                    renderPay(tags, t)
                }
            } else {
                if (pkg == null || !wanted(pkg)) {
                    eligibleAt = 0L
                    hide()
                    return
                }
                val u = taskUser(t)
                // 4671：下滑抹掉的头像先过滤掉；有新通知（rec.at 变新）会自动回来
                val list = NotifContacts.recent(pkg, u, Int.MAX_VALUE).filter { !isMuted(it) }
                if (list.isEmpty()) {
                    eligibleAt = 0L
                    hide()
                    return
                }
                val sig = sigOf(list)
                if (sig != lastSig) {
                    lastSig = sig
                    render(list, t)
                }
            }
            if (eligibleAt == 0L) {
                // 4018：几何已经可信就不用再压 120ms（原来不管三七二十一都等，
                //   和小窗一起出来还是慢半拍就取决于这一下）。
                eligibleAt = now + (if (g != null || sr != null) 50L else SHOW_DELAY_MS)
            }
            if (now < eligibleAt) {
                hide()
                return
            }

            // 4016：几何还没可信（leash 没抄到、系统矩形又全是全屏态）就先别显示 ——
            //   否则会用屏幕底边当窗口底边，卡片从屏幕底部闪一下才跳上来。
            if (!visible && g == null && sr == null) {
                if (geomWaitAt == 0L) {
                    geomWaitAt = now
                }
                if (now - geomWaitAt < 300L) {
                    hide()
                    return
                }
                // 超过 300ms 还没等到：放行，用下面的 visibleRect/scaleOf 兜底，
                //   宁可位置差一点，也不要一直不出现（白条那边就是 600ms 兜底）。
            } else {
                geomWaitAt = 0L
            }
            // ★ 3994：横屏高度固定为内容高度（有几个头像就多高），不再动态对齐窗口
            val landNow = sw > sh
            val vrNow = HandBar.visibleRect(t)
            val cardWScreen = if (landNow) cardW else Math.round(cardW * m00)
            val cardHScreen = if (landNow) cardH else Math.round(cardH * m11)
            val xx: Int
            val yy: Int
            if (landNow) {
                // ★ 3995：横屏也要逐帧跟随 —— 优先用新鲜的系统矩形 sr（拖动/缩放里每帧刷新），
                //   visibleRect 只在松手后更新，之前拿它定位就变成"松手才动"。
                val gapPx = dp(2)
                val rL = sr?.left ?: vrNow?.left ?: winLeft
                val rR = sr?.right ?: vrNow?.right ?: (winLeft + winW)
                val rT = sr?.top ?: vrNow?.top ?: (winBottom - winH)
                val rB = sr?.bottom ?: vrNow?.bottom ?: winBottom
                // ★ 3998：按窗口落在屏幕哪一半决定贴哪边 —— 左半边贴窗口左外侧，
                //   右半边贴窗口右外侧（之前一律优先左边，窗口在右半时卡片就压到屏幕中间）。
                val winCenterX = (rL + rR) / 2
                xx = if (winCenterX < sw / 2) {
                    (rL - cardWScreen - gapPx).coerceAtLeast(0)
                } else {
                    (rR + gapPx).coerceAtMost(max(0, sw - cardWScreen))
                }
                yy = (rT + (rB - rT - cardHScreen) / 2).coerceIn(0, max(0, sh - cardHScreen))
            } else {
                xx = winLeft.coerceIn(0, max(0, sw - cardWScreen))
                yy = (winBottom + dp(BOTTOM_GAP_DP))
                        .coerceAtMost(max(0, sh - cardHScreen))
            }
            val x = xx
            val y = yy
            // ★ 4052：第二扇小窗叠在本窗上方时，卡片 layer 的 z 是最大值，会画在别人窗口上面。
            //   卡片挂在 displayArea 上，没法插到别的 task 下面，只能在上方窗口压到卡片区域时收起。
            if (coveredAbove(t, android.graphics.Rect(x, y, x + cardWScreen, y + cardHScreen))) {
                eligibleAt = 0L
                hide()
                return
            }
            scale = m11
            if (landNow) applyPos(x, y, 1f, 0f, 0f, 1f)
            else applyPos(x, y, m00, m01, m10, m11)
            show()
        }

        /**
         * 4052：本窗之上是否还有可见窗口压住 [card]（屏幕坐标）。
         *
         * 柔性小窗都在同一个 root task 里，子节点按 z 序排列（索引越大越靠上）；
         * 只比较本窗之后的子节点。拿不到结构时返回 false（宁可显示，也不误收）。
         */
        private fun coveredAbove(t: Any, card: android.graphics.Rect): Boolean {
            val parent = runCatching { Rt.callNoArg(t, "getParent") }.getOrNull() ?: return false
            val n = (runCatching { Rt.callNoArg(parent, "getChildCount") }.getOrNull() as? Number)
                    ?.toInt() ?: return false
            if (n <= 1) {
                return false
            }
            var idx = -1
            val kids = arrayOfNulls<Any>(n)
            for (i in 0 until n) {
                val c = runCatching { Rt.callLoose(parent, "getChildAt", arrayOf<Any?>(i)) }
                        .getOrNull()
                kids[i] = c
                if (c === t) {
                    idx = i
                }
            }
            if (idx < 0) {
                return false
            }
            for (i in idx + 1 until n) {
                val c = kids[i] ?: continue
                val vis = runCatching { Rt.callNoArgQ(c, "isVisibleRequested") }.getOrNull()
                if (vis is Boolean && !vis) {
                    continue
                }
                val vb = HandBar.visibleRect(c)
                        ?: (runCatching {
                            Rt.callNoArg(c, "getBounds") as? android.graphics.Rect
                        }.getOrNull())
                        ?: continue
                if (!vb.isEmpty && android.graphics.Rect.intersects(vb, card)) {
                    return true
                }
            }
            return false
        }

        private fun captionGone(): Boolean {
            val c = caption
            val att = runCatching { Rt.callNoArgQ(c, "isAttachedToWindow") }.getOrNull()
            if (att is Boolean && !att) {
                return true
            }
            val vis = runCatching { Rt.callNoArgQ(c, "getVisibility") }.getOrNull()
            if (vis is Number && vis.toInt() != 0) {
                return true
            }
            val ta = runCatching { Rt.callNoArgQ(c, "getTransitionAlpha") }.getOrNull()
            if (ta is Number && ta.toFloat() < 0.98f) {
                return true
            }
            val a = runCatching { Rt.callNoArgQ(c, "getAlpha") }.getOrNull()
            if (a is Number && a.toFloat() < 0.98f) {
                return true
            }
            return false
        }

        private fun show() {
            if (visible) {
                return
            }
            visible = true
            val v = root ?: return
            v.animate().cancel()
            // 先把内容做成完全透明，再让 layer 可见，避免首帧露出一张没缩放好的白卡
            v.alpha = 0f
            v.scaleX = 0.96f
            v.scaleY = 0.96f
            setLayerVis(true)
            v.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(120L).start()
        }

        /** 关窗开始/释放时同步压掉 layer（不依赖主线程 handler），避免比窗口多留 1s+ */
        fun hideLayerNow() {
            visible = false
            val scObj = sc ?: return
            if (!isValid(scObj)) {
                return
            }
            runCatching {
                val tx = R.newTx() ?: return@runCatching
                R.txVis?.invoke(tx, scObj, false)
                R.txApply?.invoke(tx)
                R.txClose?.invoke(tx)
            }
        }

        fun hide() {
            visible = false
            val v = root
            v?.animate()?.cancel()
            if (v != null) {
                v.alpha = 0f
            }
            setLayerVis(false)
        }

        /**
         * 点联系人：有通知 PendingIntent 就直接发（PI 里带的就是那条通知的会话 Intent）；
         * PendingIntent 失效（重启后）则退回用通知里存的 intent URI 重建 Intent，
         * 并用 setLaunchTaskId 把它开回当前小窗 task。
         */
        private fun open(rec: NotifContacts.Rec, t: Any) {
            val c = ctx ?: return
            val tid = Win.taskId(t)
            // 4735：PI 启动**不能**带 launchTaskId —— PendingIntent 的 realCallingUid 是微信/QQ，
            //   ROM 的 SafeActivityOptions.checkPermissions 要求它有 START_TASKS_FROM_RECENTS，
            //   否则整次启动被丢弃（用户日志：with launchTaskId=4536 / 点头像没反应）。
            //   通知 PI 里的会话页本来就属于 App 自己的 task（就是当前小窗 task），不去指定也会落在这里。
            val sent = if (rec.pi != null) {
                FrameworkExt.pendingIntentSendFull(rec.pi, c, 0, null, null, null, null, null)
            } else {
                val opts = android.app.ActivityOptions.makeBasic()
                val ok = runCatching {
                    R.setLaunchTaskId?.invoke(opts, tid)
                    R.setLaunchTaskId != null
                }.getOrDefault(false)
                if (!ok) {
                    SLog.i("OupaoContacts: setLaunchTaskId 不可用")
                    false
                } else {
                    startPersisted(rec, c, opts)
                }
            }
            SLog.r("OupaoContacts", "click tid=" + tid + " sent=" + sent, 500L)
        }

        /** 开机后 PendingIntent 已失效：用 contentIntent URI 或包名/会话重建 Intent */
        private fun startPersisted(rec: NotifContacts.Rec, c: Context,
                                   opts: android.app.ActivityOptions): Boolean {
            val intent = intentFor(rec) ?: return false
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            return runCatching {
                c.startActivity(intent, opts.toBundle())
                true
            }.onFailure {
                SLog.r("OupaoContacts", "startPersisted " + it.javaClass.simpleName, 2000L)
            }.getOrDefault(false)
        }

        private fun intentFor(rec: NotifContacts.Rec): android.content.Intent? {
            val uri = rec.intentUri ?: return null
            return runCatching {
                android.content.Intent.parseUri(uri, android.content.Intent.URI_INTENT_SCHEME)
            }.getOrNull()
        }

        /** 只在位置/矩阵真的变化时才提交事务（逐帧调用，避免每帧刷 SurfaceControl） */
        private fun applyPos(x: Int, y: Int, m00: Float, m01: Float, m10: Float, m11: Float) {
            if (x == lastX && y == lastY
                    && Math.abs(m00 - lastM00) < 0.001f
                    && Math.abs(m01 - lastM01) < 0.001f
                    && Math.abs(m10 - lastM10) < 0.001f
                    && Math.abs(m11 - lastM11) < 0.001f) {
                return
            }
            lastX = x
            lastY = y
            lastM00 = m00
            lastM01 = m01
            lastM10 = m10
            lastM11 = m11
            val scObj = sc ?: return
            if (!isValid(scObj)) {
                return
            }
            runCatching {
                val tx = R.newTx() ?: return@runCatching
                R.txMatrix?.invoke(tx, scObj, m00, m01, m10, m11)
                R.txPos?.invoke(tx, scObj, x.toFloat(), y.toFloat())
                R.txApply?.invoke(tx)
                R.txClose?.invoke(tx)
            }.onFailure { SLog.e("OupaoContacts: 定位失败", it) }
        }

        /** layer 可见性单独提交（与矩阵/位置事务分开），状态没变就不提交 */
        private fun setLayerVis(on: Boolean) {
            if (on == layerVis) {
                return
            }
            layerVis = on
            val scObj = sc ?: return
            if (!isValid(scObj)) {
                return
            }
            runCatching {
                val tx = R.newTx() ?: return@runCatching
                R.txVis?.invoke(tx, scObj, on)
                R.txApply?.invoke(tx)
                R.txClose?.invoke(tx)
            }
        }

        /**
         * 把 View 挂到 ExtraViewManager 的 layer 上：type=2038、透明格式、不参与 insets，
         * 并带 `flexible_set_excluding_layer` 标记（让小窗的层树把它排除在外）。
         */
        private fun applyView(vmObj: Any, scObj: Any, view: View) {
            val l = WindowManager.LayoutParams(cardW, cardH, 2038, FLAGS, -3)
            l.gravity = Gravity.LEFT or Gravity.TOP
            runCatching { l.setFitInsetsTypes(0) }
            l.title = "OupaoContactBar"
            val bundle = Bundle().apply { putBoolean("flexible_set_excluding_layer", true) }
            runCatching {
                R.vmSetView?.invoke(vmObj, scObj, view, l, Region(0, 0, cardW, cardH), bundle)
            }.onFailure { SLog.e("OupaoContacts: setView 失败", it) }
        }

        /** 释放 layer / manager / 所有引用并把状态复位，允许下次 [ensure] 重建 */
        fun release() {
            visible = false
            layerVis = false
            eligibleAt = 0L
            lastSig = ""
            lastPayGen = 0
            lastX = Int.MIN_VALUE
            lastY = Int.MIN_VALUE
            lastM00 = 1f
            lastM01 = 0f
            lastM10 = 0f
            lastM11 = 1f
            scale = 1f
            HandBar.unwatchLeash(task)
            val vmObj = vm
            val scObj = sc
            sc = null
            vm = null
            root = null
            row = null
            scrollHost = null
            built = false
            runCatching { R.vmRelease?.invoke(vmObj) }
            if (scObj != null && isValid(scObj)) {
                runCatching { R.scRelease?.invoke(scObj) }
            }
        }

        private fun dp(v: Int): Int = max(1, Math.round(v * density))

        private fun screenW(): Int = screen()[0]

        private fun screenH(): Int = screen()[1]

        /** 屏幕尺寸：优先 Display#getRealMetrics（含导航栏），取不到再用 displayMetrics */
        private fun screen(): IntArray {
            val c = ctx ?: Cfg.sysContext()
            val dm = c?.resources?.displayMetrics
            var w = dm?.widthPixels ?: 1080
            var h = dm?.heightPixels ?: 2400
            try {
                val wm = c?.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                val d = wm?.defaultDisplay
                if (d != null) {
                    val real = android.util.DisplayMetrics()
                    d.getRealMetrics(real)
                    if (real.widthPixels > 0 && real.heightPixels > 0) {
                        w = real.widthPixels
                        h = real.heightPixels
                    }
                }
            } catch (ignore: Throwable) {
            }
            return intArrayOf(w, h)
        }
    }

    private fun wanted(pkg: String): Boolean =
            pkg == "com.tencent.mm" || pkg == "com.tencent.mobileqq" || pkg == "com.tencent.tim"

    /** 窗口所属用户；主应用 0，分身 998/999。联系人必须按这个用户隔离 */
    private fun taskUser(t: Any?): Int {
        if (t == null) {
            return 0
        }
        // Task.mUserId 在 ColorOS 小窗上是可靠的（主 0 / 分身 998/999）；
        // ActivityRecord.getUid 只在拿得到 top Activity 时才准，放后面兜底。
        val v = runCatching { Rt.get(t, "mUserId") }.getOrNull()
        if (v is Number) {
            return v.toInt()
        }
        val uid = runCatching { Win.taskUid(t) }.getOrDefault(0)
        if (uid > 0) {
            return uid / 100000
        }
        val m = runCatching { Rt.callNoArgQ(t, "getUserId") }.getOrNull()
        return (m as? Number)?.toInt() ?: 0
    }

    // ==================== 反射 ====================

    /**
     * 反射句柄集合：SurfaceControl / Transaction / FlexibleTaskExtraViewManager 的方法与构造器。
     * 全部用 runCatching 取，取不到就是 null（调用点自己判空），以便跨版本缺失时不崩。
     */
    private object R {
        private val scCls: Class<*> = Class.forName("android.view.SurfaceControl")
        private val bCls: Class<*> = Class.forName("android.view.SurfaceControl\$Builder")
        private val txCls: Class<*> = Class.forName("android.view.SurfaceControl\$Transaction")
        private val vmCls: Class<*> = Class.forName("android.view.FlexibleTaskExtraViewManager")
        private val ssCls: Class<*> = Class.forName("android.view.SurfaceSession")

        private val f = Float::class.javaPrimitiveType
        private val i = Int::class.javaPrimitiveType
        private val b = Boolean::class.javaPrimitiveType

        val bCtor = runCatching { bCls.getConstructor() }.getOrNull()
        val bName = runCatching { bCls.getMethod("setName", String::class.java) }.getOrNull()
        val bParent = runCatching { bCls.getMethod("setParent", scCls) }.getOrNull()
        val bHidden = runCatching { bCls.getMethod("setHidden", b) }.getOrNull()
        val bContainer = runCatching { bCls.getMethod("setContainerLayer") }.getOrNull()
        val bBuild = runCatching { bCls.getMethod("build") }.getOrNull()

        private val txCtor = runCatching {
            txCls.getDeclaredConstructor().apply { isAccessible = true }
        }.getOrNull()

        val txPos = runCatching { txCls.getMethod("setPosition", scCls, f, f) }.getOrNull()
        val txMatrix = runCatching { txCls.getMethod("setMatrix", scCls, f, f, f, f) }.getOrNull()
        val txVis = runCatching { txCls.getMethod("setVisibility", scCls, b) }.getOrNull()
        val txLayer = runCatching { txCls.getMethod("setLayer", scCls, i) }.getOrNull()
        val txApply = runCatching { txCls.getMethod("apply") }.getOrNull()
        val txClose = runCatching { txCls.getMethod("close") }.getOrNull()
        val scRelease = runCatching { scCls.getMethod("release") }.getOrNull()
        private val scValid = runCatching { scCls.getMethod("isValid") }.getOrNull()

        fun valid(sc: Any?): Boolean {
            if (sc == null) {
                return false
            }
            val m = scValid ?: return true
            return runCatching { m.invoke(sc) as? Boolean ?: false }.getOrDefault(false)
        }

        val ssCtor = runCatching { ssCls.getConstructor() }.getOrNull()
        val vmCtor = runCatching {
            vmCls.getConstructor(Context::class.java, android.content.res.Configuration::class.java, ssCls)
        }.getOrNull()
        val vmSetView = runCatching {
            vmCls.getMethod("setView", scCls, View::class.java,
                    WindowManager.LayoutParams::class.java, Region::class.java, Bundle::class.java)
        }.getOrNull()
        val vmRelease = runCatching { vmCls.getMethod("release") }.getOrNull()

        val setLaunchTaskId = runCatching {
            android.app.ActivityOptions::class.java.getMethod("setLaunchTaskId", Int::class.javaPrimitiveType)
        }.getOrNull()

        fun newTx(): Any? {
            val ctor = txCtor ?: return null
            return runCatching { ctor.newInstance() }.getOrNull()
        }
    }

    /** 建一个初始隐藏的容器 layer，挂到窗口 displayArea 的 SurfaceControl 下 */
    private fun newLayer(parent: Any): Any? = runCatching {
        val builder = R.bCtor?.newInstance() ?: return null
        R.bName?.invoke(builder, "OupaoContactBar")
        R.bParent?.invoke(builder, parent)
        R.bHidden?.invoke(builder, true)
        R.bContainer?.invoke(builder)
        R.bBuild?.invoke(builder)
    }.onFailure { SLog.e("OupaoContacts: 建 layer 失败", it) }.getOrNull()

    /** 建 FlexibleTaskExtraViewManager（承载普通 View 的容器），构造参数为 Context + Configuration + SurfaceSession */
    private fun newViewManager(ctx: Context): Any? = runCatching {
        val ss = R.ssCtor?.newInstance() ?: return null
        R.vmCtor?.newInstance(ctx, ctx.resources.configuration, ss)
    }.onFailure { SLog.e("OupaoContacts: 建 ExtraViewManager 失败", it) }.getOrNull()

    private fun isValid(sc: Any?): Boolean = R.valid(sc)

    /** 4012：统一走 Dark（判断源 + 按 COS 暗色样式档位取色） */
    private fun isNight(): Boolean = Dark.isNight()
}
