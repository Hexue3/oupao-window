package com.oupao.wiz

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.WeakHashMap

/**
 * 独立小白条 —— 每个小窗一条独立于原生 caption 的手柄条（参考 FreeShift 的
 * WINDOW_HANDLE 方案重写，3521）。
 *
 * 结构：
 *   displayArea.getSurfaceControl()
 *     └─ 自建 container layer（OupaoHandBar）   ← 每帧 setPosition / setMatrix 跟随
 *          └─ FlexibleTaskExtraViewManager 注入的 FrameLayout
 *               └─ ImageView（复制原生底部手柄的 drawable，padding 挤出白条）
 *
 * 关键点（都是上一版翻车的地方）：
 *  1. 开启后把原生 mBottomHandleView / mBottomHandleLongView 用 transitionAlpha=0 藏掉，
 *     并把 caption 的可触区里减掉原生手柄区 —— 视觉和能力都不留。
 *  2. 位置/缩放不靠 caption relayout（缩放时 caption 尺寸根本不变），而是挂
 *     FlexibleTaskController 的 OnFlexibleTaskInfoChangedListener，蹭系统
 *     onFlexibleTaskChanged 传进来的那笔 Transaction，同帧生效。
 *  3. 触摸不自己实现手势：事件坐标换算到原生手柄区中心后直接喂
 *     FlexibleCaptionView.dispatchTouchEvent，拖动/上滑迷你/左右贴边/双击全都沿用系统。
 *  4. 横屏时白条竖过来，贴小窗左/右内侧（按小窗在屏幕哪半边决定）。
 *  5. 迷你窗、贴边、窗口不可见、caption 释放 → 立即隐藏/拆除，不留残影。
 */
object HandBar {

    private const val TAG = "HandBar"

    /** 白条本体长度（dp）——用户要求比原生更长一些 */
    private const val BAR_LEN_DP = 120f

    /** 白条本体厚度（dp）——用户要求更宽一些 */
    private const val BAR_THICK_DP = 4f

    /** 触摸区厚度（dp），远大于白条本体，方便按住 */
    private const val TOUCH_DP = 46f

    /** 白条最大长度（dp） */
    private const val MAX_LEN_DP = 180f

    /** FlexibleTaskExtraViewManager 排除层标记 */
    private const val KEY_EXCLUDING = "flexible_set_excluding_layer"

    private const val COLOR_BAR = 0xCCFFFFFF.toInt()

    /** 双模式配色：轻便=白色条，自由=深色条（SRC_IN 只换颜色，保留原生形状） */
    /** 轻便白条的底色：原生手柄 drawable 自带半透明，SRC_IN 最多只能到它自身的 alpha，
     *  所以白条改成「实色圆角底 + 原生 drawable 叠层」（见 buildWhiteBmp），这里给的是实色。 */
    private const val COLOR_BAR_LIGHT = 0xFFFFFFFF.toInt()
    private const val COLOR_BAR_DARK = 0xE6000000.toInt()

    /** 白条本体离窗口的间距（dp）——4326 由 6dp 调到 9dp（用户要求 +3dp） */
    private const val BAR_GAP_DP = 9f

    /** caption -> Bar */
    private val bars = LinkedHashMap<Any, Bar>()

    /** 原生手柄 view 的 transitionAlpha 原值 */
    private val nativeAlpha = WeakHashMap<View, Float>()

    private var loggedHide = false

    /** 已经隐藏过原生条、且距上次刷新不久的小窗（省掉高频 updateTouchRegion） */
    private val hiddenAt = WeakHashMap<Any, Long>()

    /** caption 关闭后的墓碑：关闭动画期间系统还会 relayout 几次，别把白条又摆出来 */
    private val deadCaps = WeakHashMap<Any, Long>()

    /** caption -> 它被创建的时刻。用来区分"刚开窗时的重建"和"关窗时的重排"。 */
    private val capBornAt = WeakHashMap<Any, Long>()

    /** caption -> 拆掉它时那根白条是否"从未显示过"（开窗阶段被重建的特征） */
    private val deadNeverShown = WeakHashMap<Any, Boolean>()

    /**
     * 按 taskId 的墓碑。贴边（缩成边缘浮标）时系统会释放 caption，
     * 转回小窗再重建 —— 如果只按 caption 记墓碑，重建会被挡住，表现为"回来不显示"。
     * 这里额外按 taskId 记，并在 onLeashVisibilityChanged(true) 时立刻清除。
     */
    private val deadTasks = HashMap<Int, Long>()

    /** 明确关窗的会话不能被 caption 重建、可见性回调或墓碑超时重新启用。 */
    private class TaskSession(task: Any?) {
        val task = java.lang.ref.WeakReference(task)
        @Volatile var closed = false
    }

    private val taskSessions = java.util.concurrent.ConcurrentHashMap<Int, TaskSession>()

    private class ReopenPermit(task: Any, val previous: TaskSession) {
        val task = java.lang.ref.WeakReference(task)
        @Volatile var entered: TaskSession? = null
    }

    private val reopenPermits = java.util.concurrent.ConcurrentHashMap<Int, ReopenPermit>()

    private fun permitReopen(task: Any?, options: Any?): ReopenPermit? {
        if (task == null) return null
        val tid = Win.taskId(task)
        reopenPermits.remove(tid)
        if (options == null) return null
        val previous = taskSessions[tid] ?: return null
        if (!previous.closed && previous.task.get() === task) return null
        return ReopenPermit(task, previous).also { reopenPermits[tid] = it }
    }

    private fun revokeReopen(tid: Int, permit: ReopenPermit?) {
        if (permit == null) return
        reopenPermits.remove(tid, permit)
        val entered = permit.entered ?: return
        entered.closed = true
        val closing = synchronized(bars) { bars.values.filter { it.session === entered } }
        closing.forEach { it.stop() }
        onUi {
            for (bar in closing) {
                synchronized(bars) { if (bars[bar.caption] === bar) bars.remove(bar.caption) }
                bar.release()
            }
        }
    }

    private fun activeSession(task: Any): TaskSession? {
        if (!isLiveFlexibleTask(task)) return null
        val tid = Win.taskId(task)
        if (tid <= 0) return null
        val session = taskSessions.getOrPut(tid) { TaskSession(task) }
        return session.takeIf { !it.closed && it.task.get() === task }
    }

    /** 许可或真实入窗确认后，用新会话替换旧会话，并清掉该 task 的墓碑。 */
    private fun newSession(
        tid: Int, task: Any, previous: TaskSession?, permit: ReopenPermit?
    ): TaskSession? {
        val session = TaskSession(task)
        if (previous == null) {
            if (taskSessions.putIfAbsent(tid, session) != null) return null
        } else if (!taskSessions.replace(tid, previous, session)) return null
        permit?.entered = session
        onUi {
            if (taskSessions[tid] !== session || session.closed) return@onUi
            deadTasks.remove(tid)
            val caps = deadCaps.keys.filter { Rt.get(it, "mTask") === task }
            for (cap in caps) {
                deadCaps.remove(cap)
                deadNeverShown.remove(cap)
            }
            if (previous != null) {
                // 重开按新窗口处理：上一扇窗的模式/基准不能沿用，否则会以"自由"开局。
                // 清掉后和新开窗走同一条路径（落定后再采基准）。
                convMap.remove(tid)
                modeStates.remove(tid)
                synchronized(bases) { bases.remove(tid) }
            }
            SLog.i("HandBar: 建立新会话 task=" + tid)
        }
        return session
    }

    /**
     * 真实启动（setLaunchParams）已经发生、但 ROM 复用任务时没走 enter 回调：
     * 由 caption 挂载/扫描消费这次许可，否则白条永远回不来。
     * 旧 InfoChanged 复活路径没有许可，仍然被挡住。
     */
    private fun adoptPermit(task: Any): TaskSession? {
        val tid = Win.taskId(task)
        if (tid <= 0) return null
        val permit = reopenPermits[tid] ?: return null
        if (permit.task.get() !== task) return null
        val previous = taskSessions[tid]
        if (previous !== permit.previous) return null
        if (previous != null && !previous.closed && previous.task.get() === task) return null
        if (!isLiveFlexibleTask(task)) return null
        return newSession(tid, task, previous, permit)
    }

    private fun onTaskEntered(task: Any) {
        val tid = Win.taskId(task)
        if (tid <= 0) return
        val permit = reopenPermits.remove(tid)
        if (!isLiveFlexibleTask(task)) return
        if (taskSessions.size > 64) {
            taskSessions.entries.removeAll { it.value.task.get() == null }
            reopenPermits.entries.removeAll { it.value.task.get() == null }
        }
        val previous = taskSessions[tid]
        if (previous != null && !previous.closed && previous.task.get() === task) return
        if (previous != null && (permit == null || permit.previous !== previous ||
            permit.task.get() !== task)) return
        newSession(tid, task, previous, permit)
    }

    @Volatile private var controller: Any? = null
    @Volatile private var listener: Any? = null
    @Volatile private var listenerCls: Class<*>? = null
    @Volatile private var listenerReg = false
    @Volatile private var installed = false
    @Volatile private var enterHooked = false
    @Volatile private var launchHooked = false

    private var alphaGet: Method? = null
    private var alphaSet: Method? = null

    /**
     * 系统回调（relayout / notifyFlexibleTaskChanged / 触摸）全部来自 binder 线程，
     * 而 View 只能在"亲手创建它的那个线程"上操作 —— 上一版就是在 binder 线程里
     * new FrameLayout + SurfaceControlViewHost，结果主线程再去改它就直接
     * CalledFromWrongThreadException，白条从此再不更新（表现：拖动后才闪一下）。
     * 所以所有 UI 操作统一收敛到 system_server 主线程。
     */
    private val ui = Handler(Looper.getMainLooper())

    /** 最近创建出来的 caption（窗口一构造就记下来，比等 relayout 早得多） */
    @Volatile
    private var lastCaption: Any? = null

    /**
     * 开窗基准（默认尺寸/位置），按 taskId 持久化。
     *
     * caption 在拖动/重建时会被系统重建，Bar 实例是新的 —— 如果基准只挂在 Bar 上，
     * 重建时会把"当前已缩小"的状态当成默认（实测 0.8618 → 0.6357/0.5222），
     * 复位目标和模式判定都会跟着错。默认尺寸是这扇小窗能到的较大尺寸，
     * 所以同一 task 只接受更大的 scale 覆盖。
     */
    // ★ 3996：加方向戳 —— 竖屏记下的几何不能拿去当横屏的复位目标
    private class Base(val task: java.lang.ref.WeakReference<Any>, val scale: Float,
                       val bounds: Rect, val orient: Int)

    /** 3996：当前屏幕方向（1=竖屏 2=横屏） */
    private fun orientNow(): Int = runCatching {
        android.content.res.Resources.getSystem().configuration.orientation
    }.getOrDefault(1)

    private val bases = HashMap<Int, Base>()

    /**
     * 便捷/自由 模式状态：taskId → 是否便捷。
     * 不依赖独立小白条 —— 原生底部手柄拖动时由系统回调（onFlexibleTaskChanged/leash）驱动评估，
     * 所以关掉「独立小白条」也能用双模式。
     */
    private val convMap = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()

    private class ModeState { var pending = false; var count = 0; var lastAt = 0L }
    private val modeStates = java.util.concurrent.ConcurrentHashMap<Int, ModeState>()

    /** 无白条时的基准采集：等两帧比例一致再采，避开开窗动画中间值 */
    private class PendingBase { var scale = 0f }
    private val pendingBases = java.util.concurrent.ConcurrentHashMap<Int, PendingBase>()

    /** 回弹弹簧进行中：期间 leash 的 scale 会短暂偏小，不能拿来判模式（会来回翻） */
    @Volatile
    private var springUntil = 0L

    /** 3974：贴边/迷你返回后的判定冻结截止。只冻结判定，不改模式、不做补判 */
    @Volatile
    private var modeHoldUntil = 0L

    private fun baseOf(t: Any): Base? = synchronized(bases) {
        val id = runCatching { Win.taskId(t) }.getOrDefault(-1)
        if (id <= 0) {
            null
        } else {
            val b = bases[id]?.takeIf { it.task.get() === t }
            // ★ 3996：方向不一致 → 旧基准作废（返回 null）。回弹弹簧和 resizeTaskByVisibleBounds
            //   两条改写路径都是 baseOf() ?: return@before，这样横屏就不会再被竖屏几何覆盖，
            //   下一次 refreshBase 会按新方向重新采一次。
            if (b != null && b.orient != orientNow()) null else b
        }
    }

    private fun putBase(t: Any, scale: Float, b: Rect): Base? = synchronized(bases) {
        if (scale <= 0.05f || scale >= 0.99f || b.width() <= 0) return null
        val id = runCatching { Win.taskId(t) }.getOrDefault(-1)
        if (id <= 0) return null
        if (bases.size > 48) bases.entries.removeAll { it.value.task.get() == null }
        val cur = bases[id]
        // ★ 3968：同一个 task 的基准只采一次，之后任何 scale 都不再覆盖。
        //   3758 那条"只允许被更大的值覆盖"是单向的：贴边前处于便捷（小）时它能挡住，
        //   但贴边前处于自由（更大）时，回来那个大尺寸正好满足条件 → 基准被改写，
        //   双模式记住的就不是刚开窗的默认尺寸了。
        //   新开窗/任务被复用时 Task 对象不同（cur.task.get() !== t），仍会正常重采。
        val o = orientNow()
        if (cur != null && cur.task.get() === t && cur.orient == o) {
            cur
        } else {
            Base(java.lang.ref.WeakReference(t), scale, Rect(b), o).also { bases[id] = it }
        }
    }

    /** 扫描：caption 一出现就建层，别等 relayout（relayout 常常发生在打开动画之后） */
    private var lastScanTry = 0L

    @Volatile
    private var lastCaptionAt = 0L

    @JvmStatic
    fun noteCaption(caption: Any?) {
        if (caption != null) {
            val n = SystemClock.uptimeMillis()
            lastCaption = caption
            lastCaptionAt = n
            capBornAt[caption] = n
        }
    }

    private fun scanOnce() {
        val cap = lastCaption ?: return
        if (!Cfg.handBar()) return
        val now = SystemClock.uptimeMillis()
        val t = runCatching { Rt.get(cap, "mTask") }.getOrNull() ?: return
        adoptPermit(t)
        val session = activeSession(t) ?: return
        val existing = synchronized(bars) { bars[cap] }
        if (existing != null) {
            if (existing.session !== session || existing.stopped) {
                attachOnUi(cap, t, null)
                return
            }
            // 白条还在表里、但逐帧轮询已经停了（被 release 过、task 重建过都会这样）。
            // 这时它既不会更新也不会自己回来，只能等下一次 caption relayout —— 实测
            // 就是"冷启动开小窗整段没有白条，关窗那一刻才冒出来"。这里主动拉活。
            if (!existing.alive()) {
                if (now - lastScanTry < 400L) return
                lastScanTry = now
                SLog.i("HandBar: 白条已停摆 → 重新拉起 task=" +
                    runCatching { Win.taskId(existing.task) }.getOrDefault(-1))
                runCatching { existing.restart() }
            }
            return
        }
        if (now - lastScanTry < 100L) return
        lastScanTry = now
        val tid = runCatching { Win.taskId(t) }.getOrDefault(0)
        val dt = if (tid > 0) deadTasks[tid] else null
        if (dt != null && now - dt < 900L) {
            SLog.r("HandBarDiag", "S2 task=" + tid + " 墓碑未过期，暂不建", 500L)
            return
        }
        // ★ 3989：墓碑过期了白条却一直没回来 —— caption 被复用、且它"显示过"，
        //   attachOnUi 里的 deadNeverShown 判断会一直拒绝重建，于是整段没有白条。
        //   这里做兜底：caption 还挂在窗口上就清掉墓碑，强制走一次重建。
        if (dt != null) {
            val attached = runCatching { (cap as? View)?.isAttachedToWindow == true }
                .getOrDefault(false)
            if (attached) {
                deadTasks.remove(tid)
                deadCaps.remove(cap)
                deadNeverShown.remove(cap)
                SLog.i("HandBar: 墓碑过期兜底重挂 task=" + tid)
            }
        }
        attachOnUi(cap, t, null)
    }

    /** 当前线程是否正在"把白条上的事件转发给 caption"（用于放行原生手柄动作） */
    private val forwarding = ThreadLocal<Boolean>()

    /**
     * 当前线程是否正在把白条上的手势转发给原生 caption。
     *
     * 双击关窗的判定（Hooks.handleTap → onDoubleTapBar → inStrip）用的是屏幕/窗口坐标，
     * 而我们转发进 caption 的是局部锚点坐标，两边对不上 → 双击被判"不在小白条上"。
     * 只要这次点击是从白条转发进来的，就直接认定它落在条上。
     */
    @JvmStatic
    fun isForwardingNow(): Boolean = forwarding.get() == true

    /**
     * 3884：小窗被「关闭」（closeToBack / removeTask）时立刻收掉它的独立小白条。
     *
     * 之前只在 caption 被 ROM 释放时才收：`closeToBack` 只是把窗口退回后台、
     * caption 不一定马上销毁，于是白条留在屏幕上；点它又把这个 task 拉回来。
     */
    @JvmStatic
    fun onZoomClosed(tid: Int) {
        if (tid <= 0) return
        val session = taskSessions.getOrPut(tid) { TaskSession(FlyH.taskById(tid)) }
        // 缺少启动/入窗挂钩的 ROM 不留下无法解除的关闭标记。
        session.closed = enterHooked && launchHooked
        reopenPermits.remove(tid)
        val closing = synchronized(bars) {
            bars.values.filter { b ->
                runCatching { Win.taskId(b.task) }.getOrDefault(-1) == tid
            }
        }
        // 先同步停用旧会话；主线程清理只能释放本次捕获的旧 Bar。
        closing.forEach { it.stop() }
        onUi {
            if (taskSessions[tid] === session) deadTasks[tid] = SystemClock.uptimeMillis()
            for (b in closing) {
                synchronized(bars) { if (bars[b.caption] === b) bars.remove(b.caption) }
                runCatching { b.release() }
            }
            if (closing.isNotEmpty()) {
                SLog.i("HandBar: 小窗已关 → 收白条 task=" + tid + " n=" + closing.size)
            }
        }
    }

    /**
     * 窗口 leash -> Bar。
     *
     * 父层必须是 displayArea（不裁剪，白条才能放到窗口外），但这样又拿不到窗口动画。
     * 所以 hook Transaction.setMatrix/setPosition，把系统对这条 leash 每帧的缩放/位移
     * 抄下来，再镜像到白条上 —— 既不裁剪，又和小窗同帧。
     */
    private val leashMap = java.util.concurrent.ConcurrentHashMap<Any, Bar>()

    /**
     * 联系人卡片也要跟手：它没有 Bar，但同样需要这条 leash 的每帧位移/缩放。
     * sc -> task 让事务 hook 能找到 task；task -> Live 保存最近一次真实几何。
     */
    private val leashTasks = java.util.concurrent.ConcurrentHashMap<Any, Any>()

    /** 事务钩子的快速放行条件：没有手把/联系人会话时，每帧事务都不必建 XMP。 */
    internal fun hasLeashWork(): Boolean = leashMap.isNotEmpty() || leashTasks.isNotEmpty()
    private val liveGeoms = java.util.concurrent.ConcurrentHashMap<Any, Live>()
    /** ★ 3959e：notifyFlexibleTaskChanged 给的实时矩形（task -> sysRect）。
     *  顶部拖动时 leash 事务不发 → liveGeoms 不更新；sysRect 是系统回调每帧给的，
     *  ContactBar 跟手也用它（和 HandBar.update 同源）。 */
    private val sysRects = java.util.concurrent.ConcurrentHashMap<Any, Rect>()
    /** 3961：sysRect 的写入时刻，供 ContactBar 判断这个矩形还新不新 */
    private val sysRectAt = java.util.concurrent.ConcurrentHashMap<Any, Long>()

    private class Live {
        @Volatile var x = Float.NaN
        @Volatile var y = Float.NaN
        @Volatile var m00 = 1f
        @Volatile var m01 = 0f
        @Volatile var m10 = 0f
        @Volatile var m11 = 1f
        @Volatile var alpha = 1f
        @Volatile var ok = false
    }

    /** ContactBar 建卡片时登记这条 leash（独立于 HandBar 开关） */
    @JvmStatic
    fun watchLeash(task: Any?) {
        val t = task ?: return
        val sc = runCatching { Rt.callNoArg(t, "getSurfaceControl") }.getOrNull() ?: return
        leashTasks[sc] = t
        if (!liveGeoms.containsKey(t)) {
            liveGeoms[t] = Live()
        }
    }

    @JvmStatic
    fun unwatchLeash(task: Any?) {
        val t = task ?: return
        liveGeoms.remove(t)
        val it = leashTasks.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value === t) {
                it.remove()
            }
        }
    }

    /** 返回 [leashX, leashY, m00, m01, m10, m11, alpha]；没有真实事务数据时返回 null */
    @JvmStatic
    /** ★ 3959e：取 notifyFlexibleTaskChanged 最近一次实时矩形（ContactBar 跟手用） */
    fun sysRect(task: Any?): Rect? = sysRects[task]

    /** 距上一次 sysRect 写入的毫秒数；-1 = 从没写过 */
    fun sysRectAge(task: Any?): Long {
        val at = sysRectAt[task] ?: return -1L
        return SystemClock.uptimeMillis() - at
    }

    fun liveGeom(task: Any?): FloatArray? {
        val l = liveGeoms[task] ?: return null
        if (!l.ok || l.x.isNaN() || l.y.isNaN()) {
            return null
        }
        return floatArrayOf(l.x, l.y, l.m00, l.m01, l.m10, l.m11, l.alpha)
    }

    /**
     * 键盘弹出期间，把这条小窗交回原生：
     * 恢复原生小白条（含它的拖动/上滑能力）、停掉我们的独立白条。
     * 键盘收起再重新接管。这样键盘场景不需要我们去算位置（那正是所有错位的来源）。
     */
    private val passthrough = java.util.Collections.newSetFromMap(java.util.WeakHashMap<Any, Boolean>())

    /** 事务 hook 的命中次数（诊断用：证明有没有真的抄到 leash 变换） */
    @Volatile
    private var txHits = 0

    private fun onUi(block: () -> Unit) {
        if (Looper.myLooper() === Looper.getMainLooper()) block() else ui.post { block() }
    }

    // ==================== 安装 ====================

    /** system_server 启动时调用一次 */
    @JvmStatic
    fun install(cl: ClassLoader?) {
        if (installed) return
        installed = true

        runCatching {
            alphaGet = View::class.java.getMethod("getTransitionAlpha")
            alphaSet = View::class.java.getMethod("setTransitionAlpha", Float::class.javaPrimitiveType)
        }.onFailure { SLog.e("HandBar: transitionAlpha 接口缺失", it) }

        // 1. 屏蔽原生底部手柄的触摸能力（视觉由 Bar 逐个隐藏）
        runCatching {
            val capCls = Rt.cls(cl, "com.android.server.wm.FlexibleCaptionView")
            val m = capCls?.let {
                Rt.method(it, "updateTouchableRegion", arrayOf<Class<*>>(Region::class.java))
            }
            if (m != null) {
                m.hook { maskNativeRegion(this) }
                SLog.i("HandBar: updateTouchableRegion 已挂钩")
            } else {
                SLog.i("HandBar: 未找到 FlexibleCaptionView.updateTouchableRegion")
            }
        }.onFailure { SLog.e("HandBar: 挂可触区失败", it) }

        // 1b. 原生"这次点击是不是落在手柄上"的判定，开启时直接否掉
        runCatching {
            val capCls = Rt.cls(cl, "com.android.server.wm.FlexibleCaptionView")
            val m = capCls?.let {
                Rt.method(it, "isInHandleButtonRegion", arrayOf<Class<*>>(Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!))
            }
            if (m != null) {
                m.hook {
                    if (!Cfg.handBar()) return@hook
                    // 3806：白条转发过来的触摸必须放行，否则 caption 不把它当手柄点击，
                    // 我们模块自己的双击关窗（Hooks.handleTap）就只收到一次、双击失效。
                    if (forwarding.get() == true) return@hook
                    val cap = thisObject ?: return@hook
                    val x = (args.getOrNull(0) as? Number)?.toInt() ?: return@hook
                    val y = (args.getOrNull(1) as? Number)?.toInt() ?: return@hook
                    // 只否掉底部原生手柄区域；顶部三点/把手必须放行，
                    // 否则自由态点三点永远弹不出菜单（convenient 的顶部由 blockTop 单独处理）。
                    val bottom = regionOf(cap, "mBottomHandleButtonRegion")
                        ?: regionOf(cap, "mBottomEdgeScaleBoundRegion")
                    if (bottom != null && !bottom.isEmpty && bottom.contains(x, y)) {
                        setResult(false)
                    }
                }
                SLog.i("HandBar: isInHandleButtonRegion 已挂钩")
            }
        }.onFailure { SLog.e("HandBar: 挂手柄命中判定失败", it) }

        // 1c. 直接挂系统的每帧分发点 —— listener 万一没被遍历（或注册到旧实例）也能跟上
        runCatching {
            val ctlCls = Rt.cls(cl, "com.android.server.wm.FlexibleTaskController")
            if (ctlCls == null) {
                SLog.i("HandBar: 未找到 FlexibleTaskController(分发点)")
            } else {
                val mLeash = Rt.methodByName(ctlCls, "notifyFlexibleTaskLeashChanged", 6)
                mLeash?.hook { onFrame(args.getOrNull(0), args.getOrNull(1), args.getOrNull(3) as? Rect) }
                val mChanged = Rt.methodByName(ctlCls, "notifyFlexibleTaskChanged", 6)
                mChanged?.hook { onFrame(args.getOrNull(0), args.getOrNull(1), args.getOrNull(2) as? Rect) }
                SLog.i("HandBar: 分发点 leash=" + (mLeash != null) + " changed=" + (mChanged != null))
            }
        }.onFailure { SLog.e("HandBar: 挂分发点失败", it) }

        // 1d. caption 每次准备显示（updateThreeButtonVisibility）时补一次 attach，
        //     覆盖"caption 已存在但没走 relayout"的情况（FreeShift 就在这个时机建手柄）
        runCatching {
            val capCls = Rt.cls(cl, "com.android.server.wm.FlexibleCaptionView")
            val m = capCls?.let {
                Rt.method(it, "updateThreeButtonVisibility",
                    arrayOf<Class<*>>(Boolean::class.javaPrimitiveType!!))
            }
            if (m != null) {
                // 必须 after：系统在这个方法里才把底部按钮条/手柄设成可见，
                // before 时压下去会被它紧接着覆盖（表现为"刚呼出时原生条漏一下"）
                XBridge.hookMethod(m, XMH.after { p ->
                    if (Cfg.handBar()) {
                        val v = p.thisObject ?: return@after
                        val t = Rt.get(v, "mTask") ?: return@after
                        attach(v, t, null)
                        runCatching { hideNative(v) }
                    }
                })
                SLog.i("HandBar: updateThreeButtonVisibility 已挂钩(after)")
            }
        }.onFailure { SLog.e("HandBar: 挂 caption 显示时机失败", it) }

        // 1e. 屏蔽原生手柄"动作"（不改可触区，避免把窗外的防穿透层挖空）
        runCatching {
            val mgrCls = Rt.cls(cl, "com.android.server.wm.FlexibleCaptionViewTouchRegionMgr")
            if (mgrCls == null) {
                SLog.i("HandBar: 未找到 TouchRegionMgr")
            } else {
                for (name in arrayOf(
                    "getFlexibleTaskActionFlag",
                    "getFlexibleTaskActionFlagBottomTouch"
                )) {
                    val m = Rt.methodByName(mgrCls, name, 3)
                    if (m == null) continue
                    XBridge.hookMethod(m, XMH.before { p ->
                        // 独立小白条开着 → 接管底部手柄；只有双模式时也要能屏蔽顶部（原生条场景）
                        val hb = Cfg.handBar()
                        if ((hb || Cfg.dualMode()) && forwarding.get() != true &&
                            !passthrough.contains(p.args.getOrNull(2))
                        ) {
                            val cap = p.args.getOrNull(2)
                            val x = (p.args.getOrNull(0) as? Number)?.toInt() ?: -1
                            val y = (p.args.getOrNull(1) as? Number)?.toInt() ?: -1
                            if (x >= 0 && y >= 0) {
                                // 顶部只在「双模式开 + 便捷模式」时屏蔽；双模式关/自由模式都不碰顶部。
                                val blockTop = Cfg.dualMode() && isConvenient(cap)
                                val inTop = if (blockTop && !inTopButtonArea(cap, x, y)) {
                                    // mTopHandleMoveRegion = 整个顶部拖动区（左右两侧都算）；
                                    // mHandleButtonRegion = 中间小把手，两者都要盖住。
                                    val move = regionOf(cap, "mTopHandleMoveRegion")
                                    val handle = regionOf(cap, "mHandleButtonRegion")
                                    (move != null && !move.isEmpty && move.contains(x, y)) ||
                                        (handle != null && !handle.isEmpty && handle.contains(x, y))
                                } else false
                                // 底部三区只有在我们自己挂了小白条时才屏蔽；
                                // 原生条场景必须放行，否则没法拖大拖小（双模式就失效了）
                                if (inTop || (hb && inBottomHandleArea(cap, x, y))) {
                                    // 吃掉但不产生手势；事件仍由 caption 消费，不会穿透
                                    p.setResult(0)
                                }
                            }
                        }
                    })
                    SLog.i("HandBar: " + name + " 已挂钩")
                }
            }
        }.onFailure { SLog.e("HandBar: 挂手柄动作判定失败", it) }

        // 1f. 抄窗口 leash 的每帧变换（动画期间白条要跟它一起缩放/移动）
        runCatching {
            val txCls = Rt.cls(cl, "android.view.SurfaceControl\$Transaction")
            val scCls = Rt.cls(cl, "android.view.SurfaceControl")
            if (txCls != null && scCls != null) {
                val f = Float::class.javaPrimitiveType!!
                Rt.method(txCls, "setMatrix", arrayOf<Class<*>>(scCls, f, f, f, f))?.let { m ->
                    XBridge.hookMethod(m, XMH.before { p -> onTxMatrix(p) }, { hasLeashWork() })
                    SLog.i("HandBar: Transaction.setMatrix 已挂钩")
                }
                runCatching {
                    val mtx = Rt.cls(cl, "android.graphics.Matrix")
                    if (mtx != null) {
                        Rt.method(txCls, "setMatrix",
                            arrayOf<Class<*>>(scCls, mtx, FloatArray::class.java))?.let { m ->
                            XBridge.hookMethod(m, XMH.before { p -> onTxMatrixObj(p) }, { hasLeashWork() })
                            SLog.i("HandBar: Transaction.setMatrix(Matrix) 已挂钩")
                        }
                    }
                }
                Rt.method(txCls, "setPosition", arrayOf<Class<*>>(scCls, f, f))?.let { m ->
                    XBridge.hookMethod(m, XMH.before { p -> onTxPos(p) }, { hasLeashWork() })
                    SLog.i("HandBar: Transaction.setPosition 已挂钩")
                }
                Rt.method(txCls, "setAlpha", arrayOf<Class<*>>(scCls, f))?.let { m ->
                    XBridge.hookMethod(m, XMH.before { p -> onTxAlpha(p) }, { hasLeashWork() })
                    SLog.i("HandBar: Transaction.setAlpha 已挂钩")
                }
            }
        }.onFailure { SLog.e("HandBar: 挂事务变换失败", it) }

        // 1g. New flexible window default max: fillFlexibleTaskInfo computes the initial
        //     scale via OplusZoomDisplay.getDefaultFlexibleScale(ratio). Replace it with the
        //     max ratio allowed for the same screen ratio.
        runCatching {
            val cls = Rt.cls(cl, "com.android.server.wm.OplusZoomDisplay")
            val m = cls?.let {
                Rt.method(it, "getDefaultFlexibleScale",
                    arrayOf<Class<*>>(Float::class.javaPrimitiveType!!))
            }
            if (m != null) {
                XBridge.hookMethod(m, XMH.after { p ->
                    if (Cfg.openMax()) {
                        val display = p.thisObject
                        val ratio = (p.args.getOrNull(0) as? Number)?.toFloat() ?: 0f
                        val orig = (p.result as? Number)?.toFloat() ?: Float.NaN
                        if (display != null && ratio > 0f && orig.isFinite()) {
                            val max = (Rt.callLoose(display, "getCurrRatioMaxFlexibleScale",
                                arrayOf<Any?>(ratio)) as? Number)?.toFloat() ?: 0f
                            if (max > orig && max > 0.05f && max <= 2f) {
                                p.setResult(max)
                                SLog.r("OpenMax", "flexDefault " + orig + " -> " + max +
                                    " ratio=" + ratio, 500L)
                            }
                        }
                    }
                })
                SLog.i("OpenMax: getDefaultFlexibleScale hooked")
            } else {
                SLog.i("OpenMax: getDefaultFlexibleScale not found")
            }
        }.onFailure { SLog.e("OpenMax: hook failed", it) }

        // 2. 拿 FlexibleTaskController 并注册小窗信息监听（每帧跟随的关键）
        runCatching { hookController(cl) }.onFailure { SLog.e("HandBar: 挂 controller 失败", it) }

        // 保留「caption 未 relayout 时把停掉的逐帧轮询拉活」的兜底扫描，但：
        // 1) finally 续帧：绝不让单次异常中断回调链（原实现异常时 postFrameCallback 不再执行，回调链断掉）；
        // 2) 3 秒节流 + 仅 handBar 开启时执行，避免空窗期每帧白跑。
        runCatching {
            val ch = android.view.Choreographer.getInstance()
            val cb = object : android.view.Choreographer.FrameCallback {
                private var lastScanAt = 0L
                override fun doFrame(t: Long) {
                    try {
                        val now = android.os.SystemClock.uptimeMillis()
                        if (now - lastScanAt >= 3000L && Cfg.handBar()) {
                            lastScanAt = now
                            runCatching { scanOnce() }
                        }
                    } catch (_: Throwable) {
                    } finally {
                        runCatching { ch.postFrameCallback(this) }
                    }
                }
            }
            ch.postFrameCallback(cb)
        }.onFailure { SLog.i("HandBar: 拉活扫描未启动 " + it.javaClass.simpleName) }

        SLog.i("HandBar: 反射 bCtor=" + (Rf.bCtor != null) + " bContainer=" + (Rf.bContainer != null) +
            " txPos=" + (Rf.txPos != null) + " txMatrix=" + (Rf.txMatrix != null) +
            " txVis=" + (Rf.txVis != null) + " vmSetView=" + (Rf.vmSetView != null) +
            " newTx=" + (Rf.newTx() != null))
    }

    private fun hookController(cl: ClassLoader?) {
        val ctlCls = Rt.cls(cl, "com.android.server.wm.FlexibleTaskController")
        if (ctlCls == null) {
            SLog.i("HandBar: 未找到 FlexibleTaskController")
            return
        }
        val ifCls = Rt.cls(
            cl, "com.android.server.wm.FlexibleTaskController\$OnFlexibleTaskInfoChangedListener"
        )
        if (ifCls == null) {
            SLog.i("HandBar: 未找到 OnFlexibleTaskInfoChangedListener")
            return
        }
        if (!launchHooked) {
            val ext = Rt.cls(cl, "com.android.server.wm.TaskExtImpl")
            val launch = ext?.let { Rt.methodByName(it, "setLaunchParams", 2) }
            if (launch != null) {
                launchHooked = runCatching {
                    XBridge.xp?.hook(launch)?.intercept { chain ->
                        val task = runCatching { Rt.get(chain.thisObject, "mTask") }.getOrNull()
                        val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
                        val permit = runCatching { permitReopen(task, chain.args.getOrNull(0)) }.getOrNull()
                        try {
                            chain.proceed()
                        } catch (t: Throwable) {
                            runCatching { revokeReopen(tid, permit) }
                            throw t
                        }
                    }
                }.onFailure { SLog.e("HandBar: 启动许可挂钩失败", it) }.getOrNull() != null
            }
            SLog.i("HandBar: 小窗启动许可挂钩=" + launchHooked)
        }
        if (!enterHooked) {
            val enter = Rt.methodByName(ctlCls, "enterFlexibleTaskWindow", 2)
            if (enter != null) {
                enterHooked = runCatching {
                    XBridge.xp?.hook(enter)?.intercept { chain ->
                        val task = chain.args.getOrNull(0)
                        val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
                        val permit = reopenPermits[tid]
                        try {
                            val result = chain.proceed()
                            runCatching {
                                if (controller == null) bindController(chain.thisObject)
                                if (task != null) onTaskEntered(task)
                            }.onFailure { SLog.e("HandBar: 入窗会话更新失败", it) }
                            result
                        } catch (t: Throwable) {
                            runCatching { revokeReopen(tid, permit) }
                            throw t
                        }
                    }
                }.onFailure { SLog.e("HandBar: 入窗会话挂钩失败", it) }.getOrNull() != null
            }
            SLog.i("HandBar: 真实入窗会话挂钩=" + enterHooked)
        }
        listenerCls = ifCls
        if (listener == null) {
            listener = runCatching {
                Proxy.newProxyInstance(ifCls.classLoader, arrayOf(ifCls), Callback())
            }.onFailure { SLog.e("HandBar: 建 listener 失败", it) }.getOrNull()
        }
        // 控制器可能在开机早期就被建好；构造器 hook 负责"之后才建"的情况
        runCatching { XBridge.hookAllConstructors(ctlCls, XMH.after { p -> bindController(p.thisObject) }) }
            .onFailure { SLog.e("HandBar: 挂构造器失败", it) }
        // 静态单例先摸一次
        staticField(ctlCls, "sFlexibleTaskController")?.let { bindController(it) }
        SLog.i("HandBar: controller 已就绪=" + (controller != null))
    }

    private fun bindController(c: Any?) {
        if (c == null) return
        if (controller == null) controller = c
        registerListener()
        hookRebound(c)
    }

    /**
     * ROM 侧的窗口状态：1=默认尺寸（便捷），2=已缩放（自由）。
     * 这是"当前是不是开窗默认尺寸"的权威信号，用来决定基准能否重采：
     * 新开窗/刚回默认时 state=1 → 重采；caption 重建但窗口还在自由态时 state=2 → 沿用。
     */
    private fun taskStateOf(t: Any?): Int {
        val c = controller ?: return -1
        val m = Rt.callLoose(c, "getFlexibleInfoManager", arrayOf<Any?>(t)) ?: return -1
        val v = Rt.callNoArgQ(m, "getTaskState")
        return (v as? Number)?.toInt() ?: -1
    }

    /** 小窗可见矩形（屏幕坐标）：ContactBar 定位用，避免用 layout bounds×scale 猜 */
    @JvmStatic
    fun visibleRect(t: Any?): android.graphics.Rect? = runCatching {
        val c = controller ?: return null
        Rt.callLoose(c, "getFlexibleTaskVisibleBounds", arrayOf<Any?>(t)) as? android.graphics.Rect
    }.getOrNull()

    private var reboundHooked = false

    /**
     * 回轻便复位的原生入口。
     *
     * 松手后真正把窗口写回去的是底部手柄回弹弹簧
     * `FlexibleWindowAnimator.startBottomHandleReboundTaskSpringAnim(startBounds, targetBounds, task,
     * targetScale, flag, gestureMode)`：它按"手指缩放锚点"算目标位置，动画结束再
     * `resizeTaskByVisibleBounds` 落地。
     *
     * 双模式下如果这次手势的目标 scale 就是开窗默认尺寸（回便捷），把 targetBounds 换成开窗位置，
     * 弹簧当场就回到默认居中位置；自由态手势（目标更小）不碰。
     */
    private fun hookRebound(c: Any) {
        if (reboundHooked) return
        reboundHooked = true
        runCatching {
            val cls = Rt.cls(Hooks.CL, "com.android.server.wm.FlexibleWindowAnimator")
            val m = cls?.let { Ref.methodByName(it, "startBottomHandleReboundTaskSpringAnim", 6) }
            if (m == null) {
                SLog.i("HandBar: 未找到 startBottomHandleReboundTaskSpringAnim")
                return
            }
            XBridge.hookMethod(m, XMH.before { p ->
                // 只在「双模式 + 新开小窗默认最大」同时开启时，才把回便捷的目标改成开窗位置
                if (!Cfg.dualMode() || !Cfg.openMax()) return@before
                val t = p.argOrNull(2) ?: return@before
                val base = baseOf(t) ?: return@before
                val ts = (p.argOrNull(3) as? Number)?.toFloat() ?: 0f
                val tgt = p.argOrNull(1) as? Rect
                // 幂等：目标已经就是开窗默认（位置+尺寸都对）时什么都别做，
                // 否则每次命中都再触发一次弹簧 → 下一次回调又带新值回来，形成反馈环原地抖动。
                if (tgt != null && Math.abs(ts - base.scale) < 0.002f) {
                    val bb = base.bounds
                    val visW = (bb.width() * base.scale).toInt()
                    val visH = (bb.height() * base.scale).toInt()
                    if (Math.abs(tgt.left - bb.left) <= 2 && Math.abs(tgt.top - bb.top) <= 2 &&
                        Math.abs(tgt.width() - visW) <= 4 && Math.abs(tgt.height() - visH) <= 4
                    ) return@before
                }
                if (ts > 0f && ts >= base.scale * 0.999f) {
                    // 两个 Rect 参数是「可见」矩形（实测宽 = 布局宽 × scale）
                    val bb = base.bounds
                    val vis = Rect(bb.left, bb.top,
                        bb.left + (bb.width() * base.scale).toInt(),
                        bb.top + (bb.height() * base.scale).toInt())
                    p.setArg(1, vis)
                    p.setArg(3, base.scale)
                    // 立即切成便捷：窗外点击关闭等判定依赖 isConvenient()
                    markConvenient(t)
                    // 弹簧播放期间不判模式（视觉 scale 会短暂偏小，会来回翻）
                    springUntil = SystemClock.uptimeMillis() + 500L
                    SLog.i("HandBar: 回弹目标改写 end=" + vis + " s=" + base.scale)
                }
            })
            SLog.i("HandBar: startBottomHandleReboundTaskSpringAnim 已挂钩")
        }.onFailure { SLog.e("HandBar: 挂底部回弹失败", it) }

        // 落地路径：resizeTaskByVisibleBounds(visibleRect, task, scale)。
        // 双模式下把可见矩形换成开窗位置并放行（动画由 ROM 的底部手柄弹簧负责）。
        runCatching {
            val ctlCls = Rt.cls(Hooks.CL, "com.android.server.wm.FlexibleTaskController")
            val m = ctlCls?.let { Ref.methodByName(it, "resizeTaskByVisibleBounds", 3) }
            if (m == null) {
                SLog.i("HandBar: 未找到 resizeTaskByVisibleBounds")
                return
            }
            XBridge.hookMethod(m, XMH.before { p ->
                if (!Cfg.dualMode() || !Cfg.openMax()) return@before
                val t = p.argOrNull(1) ?: return@before
                val base = baseOf(t) ?: return@before
                val sc = (p.argOrNull(2) as? Number)?.toFloat() ?: 0f
                if (sc <= 0f || sc < base.scale * 0.999f) return@before
                val bb = base.bounds
                val want = Rect(bb.left, bb.top,
                    bb.left + (bb.width() * base.scale).toInt(),
                    bb.top + (bb.height() * base.scale).toInt())
                val cur = p.argOrNull(0) as? Rect
                // 幂等：已经就是开窗位置/尺寸 → 不改写（避免和弹簧互相触发形成反馈环）
                if (cur != null && Math.abs(sc - base.scale) < 0.002f &&
                    Math.abs(cur.left - want.left) <= 2 && Math.abs(cur.top - want.top) <= 2 &&
                    Math.abs(cur.width() - want.width()) <= 4 &&
                    Math.abs(cur.height() - want.height()) <= 4
                ) return@before
                p.setArg(0, want)
                p.setArg(2, base.scale)
                markConvenient(t)
                springUntil = SystemClock.uptimeMillis() + 500L
                SLog.i("HandBar: 可见矩形改写 end=" + bb + " s=" + base.scale)
            })
            SLog.i("HandBar: resizeTaskByVisibleBounds 已挂钩")
        }.onFailure { SLog.e("HandBar: 挂可见矩形失败", it) }

        // 双模式（无白条场景）的驱动源：每帧可见矩形。拖动中 scaleOf 还没提交，只有这里是最新的。
        runCatching {
            val cls = Rt.cls(Hooks.CL, "com.android.server.wm.FlexibleTaskController")
            val m = cls?.let { Ref.methodByName(it, "notifyFlexibleTaskChanged", 6) }
            if (m == null) {
                SLog.i("HandBar: 未找到 notifyFlexibleTaskChanged")
                return
            }
            XBridge.hookMethod(m, XMH.before { p ->
                if (!Cfg.dualMode()) return@before
                // 3959d：不再跳过独立小白条场景 —— handBar 守卫会让 evalDualMode 被跳过，
                //   拖动中模式判定根本没跑。系统回调每帧都来，evalModeState 自带冷却防抖。
                val t = p.argOrNull(1) ?: return@before
                runCatching { evalDualMode(t, p.argOrNull(2) as? Rect) }
            })
            SLog.i("HandBar: notifyFlexibleTaskChanged 已挂钩(模式驱动)")
        }.onFailure { SLog.e("HandBar: 挂模式驱动失败", it) }
    }

    /**
     * 把某个 task 对应的白条立即标成便捷。
     * 窗外点击关闭（Hooks.flyCloseFor）走 isConvenient()；如果等 scale 回调再切，
     * 回轻便后的头几百毫秒仍是"自由"的行为（点窗外不关闭）。
     */
    private fun markConvenient(t: Any) {
        synchronized(bars) {
            for (b in bars.values) if (b.task === t) b.applyCompact(true)
        }
    }
    private fun registerListener() {
        if (listenerReg) return
        val ctl = controller ?: return
        val l = listener ?: return
        val ifCls = listenerCls ?: return
        runCatching {
            val m = Rt.method(ctl.javaClass, "addFlexibleTaskInfoChangedListeners", arrayOf(ifCls))
            Rt.invoke(m, ctl, arrayOf(l))
            listenerReg = true
            SLog.i("HandBar: 已注册小窗信息监听")
        }.onFailure { SLog.e("HandBar: 注册监听失败", it) }
    }

    /** 静态字段读取（Ref.get 只认实例目标，这里单独处理） */
    private fun staticField(cls: Class<*>, name: String): Any? = runCatching {
        val f = cls.getDeclaredField(name)
        f.isAccessible = true
        f.get(null)
    }.getOrNull()

    // ==================== 原生条屏蔽 ====================

    /**
     * 可触区**保持原样**。
     *
     * 这里以前把手柄区从 caption 的可触区里 DIFFERENCE 掉，导致"窗外点击关闭"的
     * 防穿透层被挖了一个洞 —— 落在洞里（白条附近）的点击既不属于 caption 也不属于
     * 我的白条窗口（它只有 180×46dp），于是穿透到下层应用。
     * 屏蔽原生手柄改成只把"动作"判成 0（见 hookActionFlag），事件仍被 caption 吃掉。
     */
    private fun maskNativeRegion(p: XMP) {
        // no-op：保留函数便于以后需要时回退
    }

    /** 系统给窗口 leash 设矩阵：把缩放抄下来 */
    private fun onTxMatrix(p: XMP) {
        if (leashMap.isEmpty() && leashTasks.isEmpty()) return
        val sc = p.args.getOrNull(0) ?: return
        val bar = leashMap[sc]
        val task = bar?.task ?: leashTasks[sc] ?: return
        txHits++
        val m00 = (p.args.getOrNull(1) as? Number)?.toFloat() ?: return
        val m01 = (p.args.getOrNull(2) as? Number)?.toFloat() ?: 0f
        val m10 = (p.args.getOrNull(3) as? Number)?.toFloat() ?: 0f
        val m11 = (p.args.getOrNull(4) as? Number)?.toFloat() ?: return
        val l = liveGeoms[task] ?: Live().also { liveGeoms[task] = it }
        l.m00 = m00
        l.m01 = m01
        l.m10 = m10
        l.m11 = m11
        bar?.onLeashMatrix(m00, m01, m10, m11)
    }

    /** setMatrix(SurfaceControl, Matrix, float[]) 重载：animator 更常走这条 */
    private fun onTxMatrixObj(p: XMP) {
        if (leashMap.isEmpty() && leashTasks.isEmpty()) return
        val sc = p.args.getOrNull(0) ?: return
        val bar = leashMap[sc]
        val task = bar?.task ?: leashTasks[sc] ?: return
        val m = p.args.getOrNull(1) as? android.graphics.Matrix ?: return
        val v = FloatArray(9)
        runCatching { m.getValues(v) }.getOrNull() ?: return
        txHits++
        val l = liveGeoms[task] ?: Live().also { liveGeoms[task] = it }
        l.m00 = v[0]
        l.m01 = v[1]
        l.m10 = v[3]
        l.m11 = v[4]
        bar?.onLeashMatrix(v[0], v[1], v[3], v[4])
    }

    /** 系统给窗口 leash 设位置：抄屏幕坐标 */
    private fun onTxPos(p: XMP) {
        if (leashMap.isEmpty() && leashTasks.isEmpty()) return
        val sc = p.args.getOrNull(0) ?: return
        val bar = leashMap[sc]
        val task = bar?.task ?: leashTasks[sc] ?: return
        txHits++
        val x = (p.args.getOrNull(1) as? Number)?.toFloat() ?: return
        val y = (p.args.getOrNull(2) as? Number)?.toFloat() ?: return
        val b = runCatching { Rt.callNoArg(task, "getBounds") as? Rect }.getOrNull()
        val leashDefault = x == 0f && y == 0f && (b == null || b.left != 0 || b.top != 0)
        if (!leashDefault) {
            val l = liveGeoms[task] ?: Live().also { liveGeoms[task] = it }
            l.x = x
            l.y = y
            l.ok = true
        }
        bar?.onLeashPos(x, y)
    }

    /** 窗口 leash 的透明度：关闭/切换动画一开始就会掉，联系人卡片据此同帧收起 */
    private fun onTxAlpha(p: XMP) {
        if (leashMap.isEmpty() && leashTasks.isEmpty()) return
        val sc = p.args.getOrNull(0) ?: return
        val bar = leashMap[sc]
        val task = bar?.task ?: leashTasks[sc] ?: return
        val a = (p.args.getOrNull(1) as? Number)?.toFloat() ?: return
        val l = liveGeoms[task] ?: Live().also { liveGeoms[task] = it }
        l.alpha = a
    }

    /** caption regionMgr 里的某个区域（caption view 坐标系） */
    private fun regionOf(caption: Any?, name: String): Rect? {
        val mgr = Rt.get(caption, "mFlexibleCaptionViewRegionMgr") ?: return null
        return Rt.get(mgr, name) as? Rect
    }

    /**
     * 系统权威的小窗状态：TaskExtImpl.getFlexibleZoomState()
     * 1=default zoom、2=mini、4=float（已脱离小窗）、8=ready、9=tiling；-1=读不到。
     */
private fun zoomState(t: Any?): Int {
    val w = Rt.callNoArg(t, "getWrapper") ?: return -1
    val ext = Rt.callNoArg(w, "getExtImpl") ?: return -1
    val v = Rt.callNoArgQ(ext, "getFlexibleZoomState")
    return (v as? Number)?.toInt() ?: -1
}

    /** 顶部手柄区（原生 action flag 1；顶部不再屏蔽，始终系统默认拖动） */
    private fun handleRegion(caption: Any?): Rect? = regionOf(caption, "mHandleButtonRegion")

    /**
     * 藏掉原生底部小白条。
     *
     * 必须做成幂等的：caption 的 view 在 init 之后才创建，系统还会在 focus/动画里
     * 反复 setAlpha、setVisibility —— 所以这里每次都逐个 view 校验，状态不对就再压一遍，
     * 只有真的改动过才让系统重算可触区。
     */
    private fun hideNative(caption: Any?) {
        if (caption == null) return
        var changed = false
        val names = ArrayList<String>(2)
        for (name in NATIVE_HANDLE_FIELDS) {
            val v = Rt.get(caption, name) as? View ?: continue
            names.add(name)
            val set = alphaSet ?: continue
            val cur = runCatching { alphaGet?.invoke(v) as? Float ?: 1f }.getOrDefault(1f)
            if (!nativeAlpha.containsKey(v)) nativeAlpha[v] = cur
            if (cur != 0f) {
                runCatching { set.invoke(v, 0f) }
                changed = true
            }
        }
        if (!loggedHide && names.isNotEmpty()) {
            loggedHide = true
            SLog.i("HandBar: 藏原生条 view=" + names + " alphaSet=" + (alphaSet != null))
        }
        if (changed) Rt.callNoArgQ(caption, "updateTouchRegion")
    }

    /**
     * 键盘期间把原生手柄显式设为可见（transitionAlpha=1）。
     * 不能只做一次 restoreNative —— 保存的"原值"可能本身就是 0，
     * 而且系统之后还会再改，所以这里每帧幂等地压成 1。
     */
    private fun showNative(caption: Any?) {
        if (caption == null) return
        var changed = false
        for (name in NATIVE_HANDLE_FIELDS) {
            val v = Rt.get(caption, name) as? View ?: continue
            val set = alphaSet ?: continue
            val cur = runCatching { alphaGet?.invoke(v) as? Float ?: 1f }.getOrDefault(1f)
            if (cur != 1f) {
                runCatching { set.invoke(v, 1f) }
                changed = true
            }
        }
        if (changed) Rt.callNoArgQ(caption, "updateTouchRegion")
    }

    /** 把原生条恢复成用户原来的样子 */
    private fun restoreNative(caption: Any?) {
        if (caption == null) return
        hiddenAt.remove(caption)
        var touched = false
        for (name in NATIVE_HANDLE_FIELDS) {
            val v = Rt.get(caption, name) as? View ?: continue
            nativeAlpha.remove(v)?.let {
                runCatching { alphaSet?.invoke(v, it) }
                touched = true
            }
        }
        if (touched) Rt.callNoArgQ(caption, "updateTouchRegion")
    }

    // ==================== 对外入口（Hooks 调用） ====================

    /** caption 的 init/relayout 回调：建立并跟随这条独立白条 */
    @JvmStatic
    fun attach(caption: Any?, task: Any?, rect: Rect?) {
        if (caption == null || task == null) return
        adoptPermit(task)
        val session = activeSession(task) ?: return
        onUi {
            if (activeSession(task) === session) attachOnUi(caption, task, rect)
        }
    }

    /** 缓存 bounds 不代表任务仍在小窗内；只接受控制器成员、场景及真实可见状态。 */
    private fun isLiveFlexibleTask(task: Any?): Boolean {
        if (task == null) return false
        val c = controller
        if (c != null) {
            val live = runCatching {
                Rt.callLoose(c, "containFlexibleTask", arrayOf<Any?>(task)) == true &&
                    Rt.callLoose(c, "isTaskInFlexibleScenario", arrayOf<Any?>(task)) == true &&
                    Rt.callLoose(task, "shouldBeVisible", arrayOf<Any?>(null)) == true
            }.getOrDefault(false)
            if (live) return true
        }
        // 4662：迷你→普通切换之后，ROM 会把任务从 mFlexibleTasks 里摘掉（整个列表变空），
        // 但窗口、caption 都还活着。此时如果继续按"不是灵活任务"拒绝，白条上的触摸会被
        // 直接丢掉、落到 App 里（表现为底部上滑变成滚动，getGestureMode 一次都不调用）。
        // caption 仍挂在窗口上且任务可见，就说明窗口没关，继续转发。
        return runCatching {
            val tid = Win.taskId(task)
            val cv = if (tid > 0) CapR.byTid(tid) as? View else null
            cv != null && cv.isAttachedToWindow && Rt.callNoArg(task, "isVisible") == true
        }.getOrDefault(false)
    }

    private fun attachOnUi(caption: Any, task: Any, rect: Rect?) {
        val session = activeSession(task) ?: return
        val now2 = SystemClock.uptimeMillis()
        val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
        val deadAt = deadCaps[caption]
        val capBlocked = deadAt != null && now2 - deadAt < 900L
        val taskAt = if (tid > 0) deadTasks[tid] else null
        val taskBlocked = taskAt != null && now2 - taskAt < 900L
        if (capBlocked || taskBlocked) {
            // 墓碑的本意是"窗已经关了，别再把白条摆回来"。但实测冷启动时 caption 会
            // 建好之后立刻收到一次释放回调（窗口在重新 init），紧接着几毫秒又有新的
            // relayout 上来 —— 这时 caption 还挂在窗口上，说明是重建而不是关闭。
            // 老逻辑一律挡 900ms，而重建后的窗口在静置时不再 relayout，于是整段没有白条，
            // 直到用户去点它（又一次 relayout）才冒出来。
            val attached = runCatching { (caption as? View)?.isAttachedToWindow == true }
                .getOrDefault(false)
            if (!attached) return
            // 判据不能是"caption 年龄"：开窗后立刻关窗时 caption 也很年轻，会误放行，
            // 于是关闭动画里又挂一根白条（用户实测"开窗后马上关，白条还会再建一次"）。
            // 真正的区别是**上一根白条有没有显示过**：
            //   · 开窗阶段被拆 → 拆的时候还没到 150ms 入场，从没显示过 → 允许重建；
            //   · 关窗时被拆   → 用户已经看见过它了 → 不允许再建。
            if (deadNeverShown[caption] != true) return
            // 明确关闭已由入口的会话校验挡住；这里只处理活会话中的 caption 重建。
            deadCaps.remove(caption)
            if (tid > 0) deadTasks.remove(tid)
            SLog.i("HandBar: caption 重建（墓碑挡路）→ 直接重挂 task=" + tid)
        }
        if (!Cfg.handBar()) {
            detachOnUi(caption, true)
            return
        }
        registerListener()
        if (!listenerReg) hookControllerOnce()
        val previous = synchronized(bars) { bars[caption] }
        if (previous != null && (previous.session !== session || previous.stopped)) {
            synchronized(bars) { if (bars[caption] === previous) bars.remove(caption) }
            previous.stop()
            previous.release()
        }
        val bar = synchronized(bars) {
            bars.getOrPut(caption) { Bar(caption, session) }.also {
                it.task = task
                it.stopped = false
            }
        }
        runCatching { bar.ensure() }.onFailure { SLog.e("HandBar: ensure 失败", it) }
        // relayout 是"窗口尺寸变化"的最早信号，比每帧轮询快，先在这里把白条收掉
        runCatching {
            val cv = caption as? View
            if (cv != null) bar.notifySize(cv.width, cv.height)
        }
        // 建层可能因为 caption 还没 attach / task 的 SurfaceControl 还没好而失败。
        // 无条件启动每帧轮询，让 update 有机会重试；否则只能等下一次 relayout，
        // 表现就是"白条等小窗动画走完才出现"。
        runCatching { bar.startTick() }
        hideNative(caption)
        runCatching { bar.update(null, rect) }.onFailure { SLog.e("HandBar: attach update 失败", it) }
    }

    /** 系统又动了 caption 的可见性/透明度：把原生白条重新压成不可见 */
    @JvmStatic
    fun keepHidden(caption: Any?) {
        if (caption == null) return
        if (!installed) return
        if (!Cfg.handBar()) return
        if (!synchronized(bars) { bars.containsKey(caption) }) return
        onUi { runCatching { hideNative(caption) } }
    }

    /**
     * 输入法状态变了（HookIme 挂的 IMMS.setImeWindowStatusLocked 转进来）：先把白条无条件撤掉。
     *
     * 为什么不能等几何量自己变：收键盘时是**系统侧先把窗口长高**，`caption` 的
     * 高度（cvH）以及 `Task.bounds` 要等 app 重排完才更新，往往晚一两帧甚至更久。
     * 这段时间里白条还按旧窗口底边在画，用户看到的就是"窗口已经往下延伸了，
     * 白条还在原地停一瞬间才消失，然后才复位到窗口底部"。等 cvH 变了再隐藏已经晚了一步，
     * 而"偶尔立即消失"只是那几帧里 app 重排恰好赶上了——本质是同一处竞态。
     *
     * 所以改用键盘状态这个**前置信号**：先撤条，再把入场计时清零，
     * 让原有的"几何量稳定 3 帧 + 150ms 展开"重新走一遍，只在真正落定后出现。
     */
    @JvmStatic
    fun onImeChanged(shown: Boolean) {
        if (!installed) return
        if (!Cfg.handBar()) return
        if (synchronized(bars) { bars.isEmpty() }) return
        onUi {
            val list = synchronized(bars) { bars.values.toList() }
            for (b in list) {
                runCatching { b.holdForIme() }
                    .onFailure { SLog.r("HandBar", "输入法撤条异常 " + it.javaClass.simpleName, 2000L) }
            }
            SLog.i("HandBar: 输入法" + (if (shown) "弹出" else "收起") + " → 撤条，等几何落定")
        }
    }

    /** caption 释放：拆掉 */
    @JvmStatic
    fun detach(caption: Any?) {
        if (caption == null) return
        // 先同步压掉 layer，再排队做完整 release：关窗动画期间主线程忙，
        // 只靠 onUi 会晚 1s+，白条就比窗口多留一段。
        val bar = synchronized(bars) { bars[caption] }
        bar?.stop()
        onUi {
            if (synchronized(bars) { bars[caption] } === bar) detachOnUi(caption, false)
        }
    }

    private fun detachOnUi(caption: Any, giveBackNative: Boolean) {
        SLog.i("HandBar: detach(caption 释放, 恢复原生=" + giveBackNative + ") task=" +
            runCatching { Win.taskId(Rt.get(caption, "mTask")) }.getOrDefault(-1))
        deadCaps[caption] = SystemClock.uptimeMillis()
        val bar = synchronized(bars) { bars.remove(caption) }
        runCatching {
            val t = (bar as? Bar)?.task
            val tid = if (t != null) Win.taskId(t) else 0
            if (tid > 0) deadTasks[tid] = SystemClock.uptimeMillis()
        }
        deadNeverShown[caption] = !(bar?.everShown ?: false)
        runCatching {
            bar?.stop()
            bar?.release()
        }
        // 关键：caption 正在被释放说明窗口在关（或在重建）。这时绝不能把原生条放出来，
        // 否则关闭动画那 300ms 里会看到原生小白条"弹一下"。只有"用户关掉功能"才交回去。
        if (giveBackNative) restoreNative(caption)
    }

    @Volatile private var rehooked = false
    private fun hookControllerOnce() {
        if (rehooked) return
        rehooked = true
        hookController(null)
    }

    // ==================== 系统回调 ====================

    /** FlexibleTaskController 的监听实现（接口里有一堆 default 方法，只挑需要的） */
    private class Callback : InvocationHandler {
        override fun invoke(proxy: Any?, method: Method?, args: Array<Any?>?): Any? {
            try {
                val a = args ?: emptyArray()
                when (method?.name) {
                    "onFlexibleTaskChanged" -> onFrame(
                        a.getOrNull(0), a.getOrNull(1), a.getOrNull(2) as? Rect
                    )
                    "onLeashPositionChanged" -> onFrame(
                        a.getOrNull(0), a.getOrNull(1), a.getOrNull(3) as? Rect
                    )
                    "onFlexibleTaskDestroyed" -> onDestroyed(a.getOrNull(0))
                    "onLeashVisibilityChanged" -> {
                        val task = a.getOrNull(0)
                        val reason = a.getOrNull(2) as? String
                        if (a.getOrNull(1) == true) {
                            // 重新可见（比如贴边浮标恢复成小窗）：墓碑作废，允许立刻重建
                            val session = task?.let { activeSession(it) }
                            if (session != null) {
                                val tid = Win.taskId(task)
                                onUi {
                                    if (taskSessions[tid] === session && !session.closed) {
                                        deadTasks.remove(tid)
                                    }
                                }
                                onFrame(null, task, null)
                            }
                        } else if (reason != null && reason.contains("exit", true)) {
                            // 退出类：直接拆（detach 会留墓碑，挡住关闭动画里剩下的 relayout）
                            destroyByTask(task)
                        } else {
                            hideByTask(task)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
            return null
        }
    }

    private var lastFrameAt = 0L
    private var lastFrameTask: Any? = null

    private fun onFrame(tx: Any?, task: Any?, rect: Rect?) {
        if (!Cfg.handBar()) return
        // 同一帧里 notifyFlexibleTaskLeashChanged / notifyFlexibleTaskChanged 会各来一次，
        // 只处理第一次即可（位置没变，重复应用纯属浪费 system_server 主线程）
        val now = SystemClock.uptimeMillis()
        if (task != null && task === lastFrameTask && now - lastFrameAt < 4L) return
        lastFrameAt = now
        lastFrameTask = task
        val bar = findBar(task) ?: return
        onUi {
            if (synchronized(bars) { bars[bar.caption] } === bar) onFrameOnUi(tx, task, rect)
        }
    }

    private fun onFrameOnUi(tx: Any?, task: Any?, rect: Rect?) {
        val bar = findBar(task)
        if (bar == null) {
            SLog.r("HandBarDiag",
                "F 没有对应 Bar task=" + runCatching { Win.taskId(task) }.getOrDefault(-1) +
                    " bars=" + bars.size, 2000L)
            return
        }
        SLog.r("HandBarDiag", "F tx=" + (tx != null) + " rect=" + rect, 800L)
        runCatching { bar.update(tx, rect) }.onFailure { SLog.e("HandBar: 跟随失败", it) }
    }

    /** 退出类信号：按 task 找到 caption 整体拆掉（detach 里会记墓碑） */
    private fun destroyByTask(task: Any?) {
        val bar = findBar(task) ?: return
        bar.stop()
        onUi {
            if (synchronized(bars) { bars[bar.caption] } === bar) {
                detachOnUi(bar.caption, false)
            }
        }
    }

    private fun hideByTask(task: Any?) {
        val bar = findBar(task) ?: return
        onUi {
            if (synchronized(bars) { bars[bar.caption] } !== bar) return@onUi
            // 只是"暂时不可见"（转迷你/贴边），不能拆 —— 否则回到小窗就没了。
            // 真正的关闭走 onFlexibleTaskDestroyed → detach（带墓碑）。
            runCatching { bar.hideNow("leashHidden") }
        }
    }

    private fun onDestroyed(task: Any?) {
        val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
        val session = taskSessions[tid]
        if (session != null && session.task.get() !== task) return
        val bar = findBar(task)
        bar?.stop()
        onUi {
            if (taskSessions[tid] === session) onDestroyedOnUi(task, bar)
        }
    }

    private fun onDestroyedOnUi(task: Any?, bar: Bar?) {
        // 双模式 / 基准是全局的，窗口销毁时一并清掉（没有 Bar 也要清）
        runCatching {
            val tid = Win.taskId(task)
            if (tid > 0) {
                convMap.remove(tid)
                modeStates.remove(tid)
                synchronized(bases) { bases.remove(tid) }
            }
        }
        if (bar == null || synchronized(bars) { bars[bar.caption] } !== bar) return
        SLog.i("HandBar: detach(task 销毁) task=" +
            runCatching { Win.taskId(task) }.getOrDefault(-1))
        val cap = bar.caption
        val removed = synchronized(bars) { bars.remove(cap) }
        runCatching { removed?.release() }
    }

    private fun findBar(task: Any?): Bar? {
        if (task == null) return null
        return synchronized(bars) { bars.values.firstOrNull { it.task === task } }
    }

    /** 底部手柄相关区（自由模式只屏蔽这些，顶部要恢复系统默认拖动） */
    private val BOTTOM_MASK_FIELDS = arrayOf(
        "mBottomHandleButtonRegion",
        "mBottomEdgeScaleBoundRegion",
        "mBottomHandleExpandRegion"
    )

    private fun inBottomHandleArea(caption: Any?, x: Int, y: Int): Boolean {
        for (name in BOTTOM_MASK_FIELDS) {
            val r = regionOf(caption, name) ?: continue
            if (!r.isEmpty && r.contains(x, y)) return true
        }
        return false
    }

    /** 顶部按钮区：屏蔽顶部拖动时要避开，否则关闭/最小化/全屏按钮会失效 */
    private val TOP_BUTTON_FIELDS = arrayOf(
        "mCloseButtonRegion",
        "mMinimizeButtonRegion",
        "mFullButtonRegion"
    )

    private fun inTopButtonArea(caption: Any?, x: Int, y: Int): Boolean {
        for (name in TOP_BUTTON_FIELDS) {
            val r = regionOf(caption, name) ?: continue
            if (!r.isEmpty && r.contains(x, y)) return true
        }
        return false
    }

    /** 当前 caption 是否处于便捷模式（双模式关 → 不参与判定） */
    @JvmStatic
    fun isConvenient(caption: Any?): Boolean {
        if (caption == null) return true
        // 优先按 task 的全局模式（关闭独立小白条时没有 Bar 实例）
        val t = runCatching { Rt.get(caption, "mTask") }.getOrNull()
        val tid = runCatching { Win.taskId(t) }.getOrDefault(0)
        if (tid > 0) convMap[tid]?.let { return it }
        synchronized(bars) { return bars[caption]?.compact ?: true }
    }

    /**
     * 明确的模式判断：true=便捷、false=自由、null=判断不出来（caption 为空/没有记录）。
     * 菜单屏蔽用这个：判断不出来时不要屏蔽，避免误伤系统默认行为。
     */
    @JvmStatic
    fun isConvenientOrNull(caption: Any?): Boolean? {
        if (caption == null) return null
        val t = runCatching { Rt.get(caption, "mTask") }.getOrNull()
        val tid = runCatching { Win.taskId(t) }.getOrDefault(0)
        if (tid > 0) convMap[tid]?.let { return it }
        synchronized(bars) { return bars[caption]?.compact }
    }

    /**
     * 全局模式评估（不依赖白条）。
     *
     * 驱动源是 `notifyFlexibleTaskChanged(..., Rect visibleBounds, ...)`：拖动中每帧都会来，
     * 而 `Hooks.scaleOf` 要松手才提交 → 只能用「可见宽 / 布局宽」算实时比例。
     * 判定口径和白条版一致：2 帧越界才切、300ms 冷却、跨阈值振动一次。
     */
    private fun evalDualMode(task: Any, vis: Rect?) {
        if (!Cfg.dualMode()) return
        if (SystemClock.uptimeMillis() < modeHoldUntil) return
        if (zoomState(task) != 1) return
        val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
        if (tid <= 0) return
        // ★ 3996：比例要用**当前**布局宽（随方向变），不能用记忆里的旧 bounds
        val layout = (Rt.callNoArg(task, "getBounds") as? Rect)
            ?: baseOf(task)?.bounds ?: return
        if (layout.width() <= 0) return
        val v = vis ?: (Rt.callLoose(controller ?: return,
            "getFlexibleTaskVisibleBounds", arrayOf<Any?>(task)) as? Rect) ?: return
        val scale = v.width().toFloat() / layout.width()
        if (scale <= 0.05f || scale > 2f) return
        var base = baseOf(task)
        if (base == null) {
            // 基准：ROM 说当前是默认尺寸、且连续两帧比例一致（避开开窗动画中间值）
            if (taskStateOf(task) != 1 || scale >= 0.99f) return
            val p = pendingBases.getOrPut(tid) { PendingBase() }
            if (Math.abs(p.scale - scale) > 0.002f) {
                p.scale = scale
                return
            }
            pendingBases.remove(tid)
            base = putBase(task, scale, layout) ?: return
            SLog.i("HandBar: 开窗基准(全局) tid=" + tid + " open=" + base.scale)
        }
        evalModeState(task, scale, base.scale, true)
    }

    /**
     * 唯一一套模式状态机：白条和全局驱动都只往这里喂 (task, 实时ratio, 基准ratio)。
     * 之前两边各有一套"连续 N 帧 + 冷却"，数据源不同（leash vs 可见矩形），
     * 会互相把状态来回翻 → 原地缩放时疯狂跳动。
     */
    private fun evalModeState(task: Any, scale: Float, open: Float, immediate: Boolean = false) {
        if (open <= 0f) return
        // 回弹弹簧进行中：视觉 scale 会短暂偏小，此时判定会来回翻
        if (SystemClock.uptimeMillis() < springUntil) return
        val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
        if (tid <= 0) return
        val now = SystemClock.uptimeMillis()
        val st = modeStates.getOrPut(tid) { ModeState() }
        val compact = convMap[tid] ?: (taskStateOf(task) == 1)
        val next = if (compact) scale >= open * 0.99f else scale >= open * 0.999f
        if (next == compact) {
            st.pending = false
            st.count = 0
            return
        }
        // ★ 3959d：拖动中（immediate=true）跨阈值当帧切换，不等冷却/帧计数。
        //   系统 notifyFlexibleTaskChanged 每帧回调，和原生小白条同步。
        if (immediate) {
            st.pending = false
            st.count = 0
            st.lastAt = now
            applyModeSideEffects(task, next)
            SLog.i("HandBar: 双模式(即时) -> " + (if (next) "便捷" else "自由") +
                " tid=" + tid + " scale=" + scale + " open=" + open)
            runCatching { com.oupao.wiz.MiniUI.buzz() }
            return
        }
        if (now - st.lastAt < 300L) return
        if (!st.pending) {
            st.pending = true
            st.count = 0
        }
        if (++st.count < 3) return
        st.pending = false
        st.count = 0
        st.lastAt = now
        applyModeSideEffects(task, next)
        SLog.i("HandBar: 双模式 -> " + (if (next) "便捷" else "自由") +
            " tid=" + tid + " scale=" + scale + " open=" + open)
        runCatching { com.oupao.wiz.MiniUI.buzz() }
    }

    /**
     * 模式落地的唯一出口（状态 + 白条 + caption 副作用）。
     * 振动/日志由调用方决定：真拖动切模式要振动；迷你/贴边恢复时静默回便捷不能振。
     *
     * 必须带 `caption.relayout` + `Cap.applyTop`：顶部屏蔽、三点显隐、窗外点击关闭
     * 都是 relayout 时才算的，只改 convMap 不改这些，表现就是“模式切了但行为没切”。
     */
    private fun applyModeSideEffects(task: Any, convenient: Boolean) {
        val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
        if (tid > 0) convMap[tid] = convenient
        // 有白条时同步它的状态（顶部屏蔽/窗外关闭都用同一份）
        synchronized(bars) { for (b in bars.values) if (b.task === task) b.applyCompact(convenient) }
        onUi {
            runCatching {
                val w = Rt.callNoArg(task, "getWrapper")
                val ext = w?.let { Rt.callNoArg(it, "getExtImpl") }
                val cap = ext?.let { Rt.callNoArg(it, "getFlexibleCaptionView") }
                if (cap != null) {
                    Rt.callLoose(cap, "relayout", arrayOf<Any?>(task))
                    // 便捷藏三点 / 自由显示三点：切完模式立刻生效
                    com.oupao.wiz.Cap.applyTop(cap)
                }
            }
        }
    }

    private val NATIVE_HANDLE_FIELDS = arrayOf("mBottomHandleView", "mBottomHandleLongView")

    // ==================== 单个白条 ====================

    private class Bar(val caption: Any, val session: TaskSession) {

        var task: Any? = null
        private val deliveryGen = java.util.concurrent.atomic.AtomicLong()

        private fun ownsSession(): Boolean {
            val t = task ?: return false
            return !stopped && !session.closed && session.task.get() === t &&
                taskSessions[Win.taskId(t)] === session
        }

        fun stop() {
            stopped = true
            gOk = false
            deliveryGen.incrementAndGet()
            hideNow()
        }
        private var sc: Any? = null
        private var vm: Any? = null
        private var root: FrameLayout? = null
        private var iv: ImageView? = null
        private var lp: WindowManager.LayoutParams? = null
        @Volatile private var built = false

        private var w = 0
        private var h = 0
        private var cLen = 0
        private var thick = 0
        /** 上一次因"被上层小窗压住"而收起（避免每帧重复提交隐藏事务） */
        private var coveredHide = false
        /** 原生手柄 drawable（复制一份固定用，别每次上色都反射重取） */
        private var nativeDw: Drawable? = null
        /** 轻便白条用：实色圆角底 + 原生 drawable 叠层（见 buildWhiteBmp） */
        private var whiteBmp: Bitmap? = null
        private var whiteBmpLen = 0
        private var whiteBmpThick = 0
        private var land = false
        private var sideRight = true
        @Volatile var stopped = false
        private var parentIsTask = false
        private var parentObj: Any? = null
        private var parentCheckAt = 0L
        private var visible = false

        /** 这根白条是否真的显示过一次（用来区分"开窗时被拆"和"关窗时被拆"） */
        var everShown = false

        /** 便捷/自由双模式：true=便捷（开窗默认尺寸），false=自由（更小） */
        @Volatile var compact = true

        /** 同步写模式：白条和全局表（原生小白条场景）用同一份状态 */
        fun applyCompact(v: Boolean) {
            val changed = (compact != v)
            compact = v
            val tid = runCatching { Win.taskId(task) }.getOrDefault(0)
            if (tid > 0) convMap[tid] = v
            // 轻便=白色条、自由=深色条：模式一变立刻换色
            if (changed) onUi { applyBarColor() }
        }

        /** 按当前模式给白条上色（轻便白 / 自由深）。 */
        private fun applyBarColor() {
            val v = iv ?: return
            runCatching {
                if (compact) {
                    // 轻便：实色圆角底 + 原生 drawable 叠层（原生自带半透明，直接 SRC_IN 太透）
                    val b = whiteBmp
                    if (b != null && !b.isRecycled) {
                        v.setImageBitmap(b)
                        v.setColorFilter(null)
                        return@runCatching
                    }
                    // 还没算出尺寸（刚建层）：先退回原来的染色路径，padBar 之后会再刷一次
                    v.setImageDrawable(nativeDw ?: fallback())
                    v.setColorFilter(COLOR_BAR_LIGHT, android.graphics.PorterDuff.Mode.SRC_IN)
                } else {
                    v.setImageDrawable(nativeDw ?: fallback())
                    v.setColorFilter(COLOR_BAR_DARK, android.graphics.PorterDuff.Mode.SRC_IN)
                }
            }
        }

        /**
         * ★ 4326：轻便白条的位图 = 不透明白色胶囊 + 原生手柄 drawable 叠层。
         *
         * 原生手柄 drawable 自身带半透明（SRC_IN 换色时最终 alpha = 颜色 alpha × drawable alpha），
         * 所以无论颜色给多白，最多也就是它本身那个透明度 —— 用户反馈"白色太透"就是这个原因。
         * 这里先铺一层实色圆角底，再把原生 drawable 叠上去保留高光/渐变，观感和原厂一致但不透。
         */
        private fun buildWhiteBmp(lenPx: Int, thickPx: Int) {
            if (lenPx <= 0 || thickPx <= 0) return
            if (whiteBmp != null && whiteBmpLen == lenPx && whiteBmpThick == thickPx) return
            runCatching {
                val bmp = Bitmap.createBitmap(lenPx, thickPx, Bitmap.Config.ARGB_8888)
                val c = Canvas(bmp)
                val r = thickPx / 2f
                val p = Paint(Paint.ANTI_ALIAS_FLAG)
                p.color = COLOR_BAR_LIGHT
                c.drawRoundRect(RectF(0f, 0f, lenPx.toFloat(), thickPx.toFloat()), r, r, p)
                val nd = nativeDw
                if (nd != null) {
                    nd.setBounds(0, 0, lenPx, thickPx)
                    nd.draw(c)
                }
                whiteBmp = bmp
                whiteBmpLen = lenPx
                whiteBmpThick = thickPx
            }.onFailure { SLog.e("HandBar: 白条位图生成失败", it) }
        }
        /** 开窗时的默认 scale（模式判定基准；开窗默认最大也以它为准） */
        private var openScale = 0f
        /** 开窗时的布局 bounds（回轻便复位的目标：Flyme 的 mode-bound 语义） */
        private var openBounds: Rect? = null
        /** 最近一次 live 矩形算出的实时 scale（live 回调断档时沿用，避免回退旧值） */
        private var lastLiveScale = 0f
        private var lastLiveScaleAt = 0L

        private var lastCheckAt = 0L
        private var supposedVisible = true
        private var tickCount = 0L
        private var lastBeat = 0L
        private var lastLiveAt = 0L

        /**
         * 被 hideNow 隐藏过就要重新走一遍 apply（含 setVisibility(true)）。
         * 否则"迷你→小窗"回来时位置/缩放和迷你之前一模一样，会被下面的无变化
         * 快速通道直接短路，可见性永远打不开 —— 这正是"回来不显示"的原因。
         */
        private var dirty = false

        /** 上一帧算出来的可视矩形：连续两帧基本一致才允许显示 */
        private var lastVis: Rect? = null

        /** 首次拿到几何量的时间：打开动画期间三个数据源给的都还是"起点"，等它跑完再显示 */
        private var firstSeenAt = 0L

        /** 窗口 leash（抄动画用） */
        private var taskLeash: Any? = null
        private var m00 = 1f
        private var m01 = 0f
        private var m10 = 0f
        private var m11 = 1f
        private var minM = 9f
        private var maxM = 0f
        /** 键盘弹出（窗口被压矮）时白条改贴窗口内侧底部，位置对齐原生小白条 */
        private var inner = false
        /** 上一次 caption 高度 + 连续稳定帧数：尺寸还在变时白条不显示 */
        private var lastCvH = 0
        private var lastCvW = 0
        private var cvHStable = 0

        /**
         * 键盘状态刚变、窗口几何还没跟着变的这段时间：一律不显示。
         *
         * 收键盘时系统侧的窗口先长高，caption 高度（cvH）和 bounds 要等重排完才更新。
         * 只靠"撤条 + 150ms 入场"顶不住：150ms 后 cvH 还是旧值，白条就又在旧底边出现了，
         * 看起来和没改一样。所以这里记住撤条那一刻的几何量，**等到它真的变了**才解除，
         * 之后照常走"稳定 3 帧 + 150ms 入场"。
         */
        private var holdGeom = false
        private var holdAt = 0L
        private var holdCvH = 0
        private var holdVis: Rect? = null

        /** 白条本体展开动画（从中间向两端长出来） */
        private var animAt = 0L
        private var animPlayed = false

        /** 窗口缩放是否已经稳定（用来判断"接近完全打开"） */
        private var prevM = -1f
        private var mStable = 0
        private var leashX = Float.NaN
        private var leashY = Float.NaN

        // 每帧兜底轮询（不依赖系统回调，保证"一帧不差"）
        private var frameCb: android.view.Choreographer.FrameCallback? = null

        /** 上一次真正执行到 doFrame 的时刻（判断"轮询是否还活着"的唯一可靠依据） */
        private var lastTickAt = 0L
        private var lastB: Rect? = null
        private var lastS = -1f
        private var lastLand = false
        /** 上一帧给联系人卡片让出的下移量：变了必须重算，不能被无变化快速通道短路 */
        private var lastOff = 0

        // 手势状态
        @Volatile private var gOk = false
        private var gAnchorX = 0f
        private var gAnchorY = 0f
        private var gDownRawX = 0f
        private var gDownRawY = 0f
        private var gDownAt = 0L
        private var gScale = 1f
        /** 白条锚点在**屏幕**上的位置：raw 坐标必须用屏幕空间，不能用 caption 局部 */
        private var gScreenX = 0f
        private var gScreenY = 0f
        /** 横屏手势主轴：0=未定 1=屏幕横向(迷你/全屏) 2=屏幕纵向(贴边) */
        private var gAxis = 0

        fun ensure() {
            if (ownsSession() && !built) build()
        }

        private fun build() {
            val t = task ?: return
            val ctx = Rt.callNoArg(caption, "getContext") as? Context ?: return
            // 父层必须是 displayArea：挂窗口 leash 会被窗口 crop 裁掉，窗口外放不出来；
            // 而放宽 leash 的 crop 又会把窗口底部的圆角/阴影露出来（实测）。
            // 跟随改为"抄"：登记这条 leash，hook 事务把它的每帧缩放/位移镜像到白条。
            taskLeash = Rt.callNoArg(t, "getSurfaceControl")
            taskLeash?.let { leashMap[it] = this }
            parentIsTask = false
            // 窗口静止时系统不会发事务，先用 bounds/scale 给个初值，
            // 之后一旦系统发 setPosition/setMatrix 就会被覆盖成真实值
            // 故意不预填 leash：没有真实动画数据时，宁可先不显示，
            // 也不能拿 scaleOf(=1.0) 把白条按最终尺寸摆在最终位置上（那就是"傻愣愣出现"）。
            val parent = Rt.callNoArg(Rt.callNoArg(t, "getDisplayArea"), "getSurfaceControl")
                ?: return
            parentObj = parent
            val b = Rt.callNoArg(t, "getBounds") as? Rect ?: return
            if (b.isEmpty) return

            val d = ctx.resources.displayMetrics.density
            cLen = minOf(dp(d, MAX_LEN_DP), minOf(b.width(), b.height()).coerceAtLeast(dp(d, 80f)))
            thick = dp(d, TOUCH_DP)

            val scObj = newLayer(parent) ?: return
            val fl = FrameLayout(ctx)
            val image = ImageView(ctx)
            image.scaleType = ImageView.ScaleType.FIT_XY
            nativeDw = nativeDrawable() ?: fallback()
            whiteBmp = null
            whiteBmpLen = 0
            whiteBmpThick = 0
            image.setImageDrawable(nativeDw)
            fl.addView(image, FrameLayout.LayoutParams(cLen, thick, Gravity.CENTER))
            fl.setOnTouchListener { _, e -> forward(e) }

            val vmObj = newViewManager(ctx) ?: run {
                runCatching { Rf.scRelease?.invoke(scObj) }
                return
            }

            sc = scObj
            vm = vmObj
            root = fl
            iv = image
            applyBarColor()
            land = isLandscape()
            applyDims()
            applyView(vmObj, scObj, fl, dp(d, TOUCH_DP))
            built = true
            // 层级：排到 displayArea 子层最上面（原生 caption 的 extra view 用 2147483645）
            runCatching {
                val tx = Rf.newTx() ?: return@runCatching
                Rf.txLayer?.invoke(tx, scObj, 2147483645)
                // 先别显示：层默认在 (0,0)，要等 update 把位置算好再和 setPosition 同一笔事务里
                // 一起打开，否则看到的就是"从别处闪到小窗底部"
                Rf.txVis?.invoke(tx, scObj, false)
                Rf.txApply?.invoke(tx)
                Rf.txClose?.invoke(tx)
            }.onFailure { SLog.e("HandBar: 初始层级设置失败", it) }
            val sinceCap = if (lastCaptionAt > 0) SystemClock.uptimeMillis() - lastCaptionAt else -1L
            SLog.i("HandBar: 已建立 layer w=$cLen thick=$thick 距 caption 创建 " + sinceCap + "ms")
            startTicking()
        }

        /** 每帧轮询：系统回调（onFlexibleTaskChanged / leash）在拖动中不一定每帧都给，
         *  这里自己按帧比对 task bounds + 缩放，变了就立即用自建 Transaction 应用。 */
        /** relayout 一到就检查尺寸：窗口一开一关键盘，先立刻把白条收掉，避免错位露一帧 */
        fun notifySize(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            if (lastCvH != 0 && (lastCvH != h || lastCvW != w)) {
                if (visible) SLog.i("HandBarHide: notifySize " + lastCvW + "x" + lastCvH + " -> " + w + "x" + h)
                visible = false
                animPlayed = false
                animAt = 0L
                firstSeenAt = 0L
                cvHStable = 0
                hideNow("notifySize")
            }
            lastCvH = h
            lastCvW = w
        }

        fun startTick() = startTicking()

        private fun startTicking() {
            if (!ownsSession() || frameCb != null) return
            val ch = runCatching { android.view.Choreographer.getInstance() }.getOrNull()
            if (ch == null) {
                SLog.i("HandBar: 拿不到 Choreographer，只能靠系统回调")
                return
            }
            val cb = object : android.view.Choreographer.FrameCallback {
                override fun doFrame(frameTimeNanos: Long) {
                    if (frameCb !== this) return
                    // 续帧放在 finally：中间任何一步（日志、埋点、update）抛出去，
                    // 回调都不会再被投递 —— 表现就是"白条建立后只跑一帧、之后整段不动"，
                    // 而 frameCb 还非空，外部看守根本看不出来。
                    try {
                        lastTickAt = SystemClock.uptimeMillis()
                        tickCount++
                        runCatching { update(null, null) }
                            .onFailure { SLog.i("HandBarDiag: tick 异常 " + it.javaClass.simpleName) }
                        val n = SystemClock.uptimeMillis()
                        if (n - lastBeat > 2000L) {
                            lastBeat = n
                            SLog.i("HandBarBeat: n=" + tickCount + " b=" + lastB + " vis=" + supposedVisible +
                                " shown=" + visible +
                                " land=" + land + " sideR=" + sideRight + " lastS=" + lastS +
                                " ime=" + runCatching { Hooks.imeShown() }.getOrDefault(false))
                        }
                    } catch (t: Throwable) {
                        runCatching { SLog.i("HandBarDiag: doFrame 异常 " + t.javaClass.simpleName) }
                    } finally {
                        if (frameCb === this && ownsSession()) {
                            runCatching { ch.postFrameCallback(this) }
                        }
                    }
                }
            }
            frameCb = cb
            runCatching { ch.postFrameCallback(cb) }
                .onFailure { SLog.i("HandBarDiag: 首帧投递失败 " + it.javaClass.simpleName) }
            SLog.i("HandBar: 已启动每帧轮询")
        }

        private fun newLayer(parent: Any): Any? = runCatching {
            val builder = Rf.bCtor?.newInstance() ?: return null
            Rf.bName?.invoke(builder, "OupaoHandBar")
            Rf.bParent?.invoke(builder, parent)
            Rf.bHidden?.invoke(builder, true)
            Rf.bContainer?.invoke(builder)
            Rf.bBuild?.invoke(builder)
        }.onFailure { SLog.e("HandBar: 建 layer 失败", it) }.getOrNull()

        private fun newViewManager(ctx: Context): Any? = runCatching {
            val ss = Rf.ssCtor?.newInstance() ?: return null
            Rf.vmCtor?.newInstance(ctx, ctx.resources.configuration, ss)
        }.onFailure { SLog.e("HandBar: 建 ExtraViewManager 失败", it) }.getOrNull()

        private fun applyView(vmObj: Any, scObj: Any, view: View, touchH: Int) {
            val l = WindowManager.LayoutParams(w, h, 2038, FLAGS, -3)
            l.gravity = Gravity.LEFT or Gravity.TOP
            runCatching { l.setFitInsetsTypes(0) }
            l.title = "OupaoHandBar"
            lp = l
            val bundle = Bundle().apply { putBoolean(KEY_EXCLUDING, true) }
            runCatching {
                Rf.vmSetView?.invoke(vmObj, scObj, view, l, Region(0, 0, w, h), bundle)
            }.onFailure { SLog.e("HandBar: setView 失败", it) }
        }

        /** 竖/横两套尺寸：竖屏 C×46dp，横屏 46dp×C */
        private fun applyDims() {
            val d = (root?.resources?.displayMetrics?.density) ?: 3f
            padBar(d)
            val nw = if (land) thick else cLen
            val nh = if (land) cLen else thick
            val changed = (nw != w || nh != h)
            w = nw
            h = nh
            val fl = root ?: return
            val layoutParams = iv?.layoutParams as? FrameLayout.LayoutParams
            if (layoutParams != null) {
                layoutParams.width = cLen
                layoutParams.height = thick
                iv?.rotation = when {
                    !land -> 0f
                    sideRight -> 90f
                    else -> -90f
                }
                runCatching { fl.updateViewLayout(iv, layoutParams) }
            }
            if (!changed) return
            val l = lp ?: return
            l.width = nw
            l.height = nh
            runCatching { Rf.vmRelayout?.invoke(vm, l) }
            runCatching { Rf.vmTouch?.invoke(vm, Region(0, 0, nw, nh)) }
        }

        /** 白条本体 = 96dp × 3dp，靠 padding 从触摸区里挤出来 */
        private fun padBar(d: Float) {
            val image = iv ?: return
            val len = if (land) {
                // 横屏：白条竖直贴在窗口左侧/右侧，长度按窗口高度的一半左右，并限制上下限。
                // 3596：用户要横屏再长 20dp —— 加在最终长度上，但不许超出触摸区长度。
                (minOf(maxOf((cLen * 0.5f).toInt(), dp(d, 110f)), dp(d, 220f)) + dp(d, 20f))
                    .coerceAtMost(cLen)
            } else {
                minOf(dp(d, BAR_LEN_DP), cLen)
            }
            // 3596：横屏再加厚 1dp（竖屏保持原样）
            val barThick = dp(d, BAR_THICK_DP) + (if (land) dp(d, 1f) else 0)
            val px = ((cLen - len) / 2).coerceAtLeast(0)
            val gap = dp(d, BAR_GAP_DP)
            val other = (thick - gap - barThick).coerceAtLeast(0)
            if (inner) {
                // 内侧：view 底边贴窗口底边，白条靠 view 底部 —— 就在原生小白条那一圈
                image.setPadding(px, other, px, gap)
            } else {
                // 外侧：view 顶边贴窗口底边，白条靠 view 顶部（窗口外 BAR_GAP_DP）
                image.setPadding(px, gap, px, other)
            }
            // 轻便白条的实色底要按当前本体尺寸重画，画完立刻按模式重新上色
            buildWhiteBmp(len, barThick)
            if (compact) applyBarColor()
        }

        private var lastDiagAt = 0L
        /** 3963：最近一次系统回调给的实时矩形（缩放时回调稀疏，每帧轮询要靠它定位） */
        private var lastCbRectAt = 0L
        private var lastCbRect: Rect? = null
        private val GEO_FRESH_MS = 200L
        /** 3962：上次用于定位的 leash 几何签名，用来判断"窗口在动" */
        private var lastLeashSig = 0

        fun onLeashMatrix(a: Float, b: Float, c: Float, d: Float) {
            if (Math.abs(a) < 0.001f && Math.abs(d) < 0.001f) return
            m00 = a
            m01 = b
            m10 = c
            m11 = d
            val m = Math.abs(a)
            if (m > 0.001f) {
                if (m < minM) minM = m
                if (m > maxM) maxM = m
            }
        }

        /** leash 的 position + 2x2 矩阵合成一个签名（缩放时只有它在逐帧变） */
        private fun leashSigOf(): Int {
            var h = leashX.toRawBits()
            h = h * 31 + leashY.toRawBits()
            h = h * 31 + m00.toRawBits()
            h = h * 31 + m01.toRawBits()
            h = h * 31 + m10.toRawBits()
            h = h * 31 + m11.toRawBits()
            return h
        }

        private fun leashReady(): Boolean =
            !leashX.isNaN() && !leashY.isNaN() && (Math.abs(m00) > 0.05f || Math.abs(m11) > 0.05f)

        fun onLeashPos(x: Float, y: Float) {
            leashX = x
            leashY = y
        }

        private fun diag(msg: String) {
            val n = SystemClock.uptimeMillis()
            if (n - lastDiagAt < 900L) return
            lastDiagAt = n
            SLog.i("HandBarDiag: $msg")
        }

        /**
         * 跟随一帧。
         *
         * @param sysTx 系统 onFlexibleTaskChanged 给的那笔 Transaction（非 null 时同帧生效）
         * @param sysRect 系统回报的窗口矩形（拿不到 task bounds 时兜底）
         */

        /** 便捷/自由双模式：scale 相对开窗基准缩放；连续 2 帧越界立即切 + 振动。 */
        private fun updateDualMode(scale: Float, known: Boolean) {
            if (!Cfg.dualMode() || !known) return
            if (SystemClock.uptimeMillis() < modeHoldUntil) return
            if (scale <= 0.05f || scale > 2f) return
            // 关闭/迷你/贴边动画也会把 scale 拉得很小，不能在那些状态里判模式
            if (!supposedVisible) return
            if (runCatching { zoomState(task) }.getOrDefault(-1) != 1) return
            if (openScale > 0f && scale < openScale * 0.5f) return
            if (openScale <= 0f) {
                // 等白条真正显示（窗口已稳定）再取开窗基准，避免把开窗动画的 scale 当基准。
                // 开机后第一帧拿到的常常是未缩放的 1.0（布局尺寸），小窗实际最大只有 0.86，
                // 把它当基准会让第一次开窗永远卡在自由、切不回便捷 → 必须等真实比例再采。
                if (!everShown) return
                if (scale >= 0.99f) return
                if (mStable < 2) return
                refreshBase(scale, Rt.callNoArg(task, "getBounds") as? Rect)
                if (openScale <= 0f) return
                applyCompact(true)
                SLog.i("HandBar: 开窗基准 open=" + openScale + " bounds=" + openBounds)
                return
            }
            // 取不到 live 时会退回 task 的 scale=1.0（未缩放布局），不能拿它判模式
            if (scale >= 0.99f && openScale < 0.985f) return
            // 模式状态机只有一套（evalModeState）：白条与全局驱动共用同一份计数/冷却，
            // 否则两个数据源（leash / 可见矩形）会互相翻状态 → 原地缩放时疯狂跳动。
            evalModeState(task ?: return, scale, openScale)
        }

        /**
         * 取/建开窗基准：ratio 可信就按方向登记（同方向同一 task 只采一次），否则沿用已有基准。
         * caption 重建出来的新 Bar 也靠它恢复 openScale/openBounds 和当前模式。
         */
        private fun refreshBase(ratio: Float, b: Rect?) {
            val t = task ?: return
            if (b == null || b.width() <= 0) return
            val base = if (ratio > 0.05f && ratio < 0.99f) putBase(t, ratio, b) else baseOf(t)
            base ?: return
            openScale = base.scale
            openBounds = Rect(base.bounds)
            // ★ 3974：caption 重建/贴边返回时绝不能用「ROM 说默认尺寸」或过期的 scaleOf 改写模式。
            //   贴边返回时 ROM 会先报 state=1、窗口却还是贴边前的自由尺寸（3758 的注释也写了这点），
            //   原来这里直接 applyCompact(true) —— 这就是"窗口一点没变、模式却变成便捷，
            //   要点一下小白条才切回来"的源头。已有记录就沿用，只有该窗口第一次建基准时才初始化。
            val tid0 = runCatching { Win.taskId(t) }.getOrDefault(0)
            val remembered = if (tid0 > 0) convMap[tid0] else null
            if (remembered != null) {
                applyCompact(remembered)
            } else if (taskStateOf(t) == 1) {
                applyCompact(true)
            } else {
                val cur = runCatching { Hooks.scaleOf(t) }.getOrDefault(0f)
                if (cur > 0.05f && cur < 2f) applyCompact(cur >= base.scale * 0.99f)
            }
        }


        fun update(sysTx: Any?, sysRect: Rect?) {
            if (!ownsSession()) { hideNow("ownsSession"); return }
            val t = task
            if (t == null) { diag("R1 没有 task"); return }
            // ★ 3959e：存 sysRect 供 ContactBar 跟手（顶部拖动时 leash 事务不发）
            if (sysRect != null && !sysRect.isEmpty) {
                sysRects[t] = Rect(sysRect)
                sysRectAt[t] = SystemClock.uptimeMillis()
            }
            if (!Cfg.handBar()) { diag("R2 开关关闭"); release(); return }
            if (!built) {
                ensure()
                if (!built) { diag("R3 建层失败"); return }
            }

            val now = SystemClock.uptimeMillis()
            if (now - lastCheckAt > 60L) {
                lastCheckAt = now
                val wasVisible = supposedVisible
                // ★ 2026-12-02：锁屏 / 灭屏时白条不该显示。这条白条是我们自己建的
                //   ExtraViewManager 层（z 很高），不会跟着 keyguard 一起隐掉。
                supposedVisible = !Cfg.sleepingNow() && computeVisible(t)
                // 从迷你/贴边回到小窗：接下来 1.5s 是“恢复窗口”，
                // 这段里回到开窗尺寸要静默回便捷（不是手势，不该振动）。
                if (supposedVisible && !wasVisible) {
                    // 恢复窗口：只在"这根白条曾经显示过"时冻结（即贴边/迷你返回）。
                    //   首次开窗不能冻结 —— 那时窗口还在入场，用户紧接着上滑缩小会判不出模式。
                    if (everShown) modeHoldUntil = now + 1200L
                    // 恢复时第一帧的 bounds/scale/leash 矩阵还是贴边/迷你那一套，
                    // 直接显示会把白条按未缩放尺寸摆到窗口外（实测 y=2680 > 屏高 2640）。
                    // 重新走一遍“几何稳定 + 150ms 入场”，等真实矩阵回来再出现。
                    firstSeenAt = 0L
                    cvHStable = 0
                    mStable = 0
                    lastVis = null
                    animPlayed = false
                    animAt = 0L
                    dirty = true
                }
            }
            // 系统随时会把原生手柄的 transitionAlpha 还原（呼出、贴边回小窗、焦点变化…），
            // hook 时机接不住，这里每帧压一次（幂等：已经是 0 就不写、也不重算触摸区）。
            // 但键盘期间我们把控制权交回原生了（passthrough），这时绝不能再压——
            // 否则刚 restoreNative 出来的原生小白条立刻又被压成不可见。
            if (!passthrough.contains(caption)) runCatching { hideNative(caption) }

            // 状态说"不该有条"就立刻撤，不等下面的几何量。
            // 转迷你时系统会先把 state 翻掉、窗口 shrink 动画随后才走完；这里如果排在
            // 320ms 实时矩形空窗期后面，白条会带着迷你窗的尺寸多停一会儿才消失。
            if (!supposedVisible) {
                if (visible) {
                    val cvv = caption as? View
                    SLog.i("HandBarHide: supposedVisible=false live=" + isLiveFlexibleTask(t) +
                        " zs=" + zoomState(t) + " cv=" + (cvv?.width ?: -1) + "x" + (cvv?.height ?: -1) +
                        " lastB=" + lastB + " sleeping=" + Cfg.sleepingNow())
                }
                hideNow("supposedVisible=false")
                return
            }

            // caption 高度是"窗口几何真的变了"的最早信号，先判它、再谈位置。
            // 这一整段必须排在下面那 320ms 实时矩形空窗期（live == null 就直接 return）
            // 之前：收键盘时窗口先长高、实时矩形回调随后停掉，那 320ms 里原来什么都不做，
            // 白条就带着旧底边留在屏幕上 —— 这才是"小白条收得不及时"的直接原因。
            val cvView = caption as? View
            val cvW = cvView?.width ?: 0
            val cvH = cvView?.height ?: 0

            // 键盘刚变过、窗口还没跟着改尺寸：不显示（kV 见 holdForIme）
            if (holdGeom && cvH != holdCvH) {
                holdGeom = false
                holdVis = null
            }
            // 兜底：这次键盘压根没改窗口尺寸（浮动输入法等），别把白条永久藏掉
            if (holdGeom && now - holdAt > 700L) {
                holdGeom = false
                holdVis = null
            }
            if (holdGeom) {
                if (visible) SLog.i("HandBarHide: holdGeom cvH=" + cvH + " holdCvH=" + holdCvH)
                visible = false
                animPlayed = false
                animAt = 0L
                firstSeenAt = 0L
                hideNow("holdGeom")
                return
            }

            // 尺寸只要还在变（开窗 / 键盘开合 / 拖拽缩放），位置每帧都在动，先不显示；
            // 连续 3 帧稳定后再走入场（150ms 后出现 + 中间向两端展开）。
            if (cvH != lastCvH) {
                lastCvH = cvH
                cvHStable = 0
            } else {
                cvHStable++
            }
            if (cvHStable < 3) {
                if (visible) SLog.i("HandBarHide: cvHStable=" + cvHStable + " cvH=" + cvH + " lastCvH=" + lastCvH)
                visible = false
                animPlayed = false
                animAt = 0L
                firstSeenAt = 0L
                hideNow("cvHStable<3")
                return
            }

            val b = (Rt.callNoArg(t, "getBounds") as? Rect)?.takeIf { !it.isEmpty }
            val liveArg = sysRect?.takeIf { !it.isEmpty }
            if (liveArg != null) {
                lastCbRect = Rect(liveArg)
                lastCbRectAt = now
            }
            val live = liveArg
            // ★ 3963：拖左右下角手柄缩放时系统回调很稀（lxy 常是 0,0），而 bounds/scaleOf
            //   都要松手才落定。每帧轮询传进来的是 null，原来 vis 就退化成 bounds×s ——
            //   整个缩放过程位置一动不动，松手才跳。这里缓存最近 200ms 内收到的实时矩形，
            //   轮询帧用它定位（模式判定仍然只认真回调 live，不受影响）。
            val geo = live ?: lastCbRect?.takeIf { now - lastCbRectAt <= GEO_FRESH_MS }
            if (b == null && live == null) { diag("R4 拿不到 bounds"); return }
            val sRaw = runCatching { Hooks.scaleOf(t) }.getOrDefault(0f)
            val sKnown = sRaw > 0.05f && sRaw <= 2f
            var s = if (sKnown) sRaw else 1f
            var knownNow = sKnown
            // 缩放过程中 scaleOf 不是逐帧的，用"实时矩形宽 / 逻辑宽"更准。
            // 贴边恢复/矩阵还没抄到时，live 矩形可能仍是未缩放的布局宽（比例 1.0），
            // 优先用系统权威的可视矩形算比例，避免白条按 y=bounds.bottom+卡片偏移 摆到屏幕外。
            if (live != null && b != null && b.width() > 0) {
                val vr = visibleRect(t)
                val ratio = if (vr != null && vr.width() > 0) {
                    vr.width().toFloat() / b.width()
                } else {
                    live.width().toFloat() / b.width()
                }
                if (ratio > 0.05f && ratio <= 2f) {
                    s = ratio
                    knownNow = true
                    lastLiveScale = ratio
                    lastLiveScaleAt = now
                }
            } else if (lastLiveScale > 0f && now - lastLiveScaleAt < 500L) {
                // live 回调偶尔断档：沿用上一帧的实时比例，别回退到 scaleOf 的旧值，
                // 否则模式判定会在两个尺寸之间反复切、一直振动。
                s = lastLiveScale
                knownNow = true
            }
            // 每帧在算完 scale 就判定模式：跨阈值当帧切换 + 振动，不等松手/下一次点击。
            // ⚠️ 只在**有实时矩形（真拖动）**时判：迷你↔小窗的恢复/转场动画里 scale 会一路
            // 从迷你尺寸涨回开窗尺寸，中途几帧低于便捷阈值 → 会判成自由再判回便捷，
            // 表现就是“迷你窗转小窗后振动一下”。过渡帧 live 为空，正好整段跳过。
            if (live != null) {
                updateDualMode(s, knownNow)
            }
            // ★ 3973：删掉 3764 引入的「恢复窗口里尺寸回到开窗默认 → 静默回便捷」。
            //   它正是"贴边/迷你转回小窗后自由窗变便捷、要点一下小白条才切回来"的源头：
            //   回小窗时 ROM 会把窗口展开成开窗默认尺寸，这段就按默认尺寸把模式改回便捷。
            //   模式只由拖动（有 live 的帧）决定，恢复过程一律不动。
            // 拖动时改变的是 leash 的 position，Task.mBounds 要松手才提交 ——
            // 所以有系统回调的实时矩形就一定用它（vis），bounds 只在没回调时兜底。
            if (live != null) lastLiveAt = now
            // 拖动/缩放过程中系统每帧给 live 矩形，而 bounds 还是旧值 ——
            // 这时绝对不能用 bounds 去覆盖，否则两路数据交替写，白条就在原位和当前位置之间跳。
            // 入场展开动画（scaleX）也在这一帧的应用步骤里，被这段空窗期 return 掉就会
            // 停在半截、等窗期结束直接跳到 1.0（表现：键盘弹出时"卡一下再弹开"）。
            // 动画期间不放行这条短路，位置照旧按 bounds 算（这时窗口已经落定）。
            val animRunning = animAt != 0L && now - animAt < 320L
            if (live == null && geo == null && now - lastLiveAt < 320L && !animRunning) return
            // 位置用实时矩形的 left/top（拖动/缩放时才准），
            // 尺寸一律用 bounds × 真实缩放：打开动画第一帧系统给的矩形还带着
            // 未缩放的宽高（s=1.0），直接用会把白条摆到屏幕底部去，下一帧再跳回来。
            // ★ 3966：这个 ROM 的缩放不是等比的（实测 m00=0.819、m11=0.614：宽扁窗左右拉宽的同时高度缩了一半）。
            //   3965 用宽度比同时套高度，底边被算到 2028 而真实是 1585，白条被推到屏幕下面 —— 就是"图一那种形状跟不上"。
            //   宽高必须各算各的：rx 管水平、ry 管垂直。
            val geoRx = if (geo != null && b != null && b.width() > 0) geo.width().toFloat() / b.width() else 0f
            val geoRy = if (geo != null && b != null && b.height() > 0) geo.height().toFloat() / b.height() else 0f
            // 首帧/打开动画例外：矩形还带着未缩放的布局尺寸
            val geoTrust = everShown && geoRx > 0.2f && geoRy > 0.2f && !(geoRx >= 0.99f && s < 0.95f)
            val rx = if (geoTrust) geoRx else s
            val ry = if (geoTrust) geoRy else s
            val vis: Rect = when {
                geo != null && b != null && geoTrust -> Rect(geo)
                geo != null && b != null -> Rect(
                    geo.left, geo.top,
                    geo.left + Math.round(b.width() * s),
                    geo.top + Math.round(b.height() * s)
                )
                geo != null -> Rect(geo)
                else -> Rect(
                    b!!.left, b.top,
                    b.left + Math.round(b.width() * s),
                    b.top + Math.round(b.height() * s)
                )
            }

            // 窗口尺寸变了（拉大/缩小）就重算白条长度
            val dens = root?.resources?.displayMetrics?.density ?: 3f
            val refW = b?.width() ?: vis.width()
            val refH = b?.height() ?: vis.height()
            val wantLen = minOf(dp(dens, MAX_LEN_DP),
                minOf(refW, refH).coerceAtLeast(dp(dens, 80f)))
            if (wantLen != cLen) {
                cLen = wantLen
                applyDims()
            }

            // 父 leash 可能被系统换掉（resetAndRemoveLeash），换掉就重新挂上去
            if (parentIsTask && now - parentCheckAt > 500L) {
                parentCheckAt = now
                val live = runCatching { Rt.callNoArg(t, "getSurfaceControl") }.getOrNull()
                if (live != null && live !== parentObj) {
                    runCatching {
                        val tx = Rf.newTx()
                        if (tx != null && Rf.vmReparent?.invoke(vm, tx, live) == true) {
                            parentObj = live
                            SLog.i("HandBar: 父 leash 已更新，重新挂载")
                        }
                        if (tx != null) Rf.txClose?.invoke(tx)
                    }.onFailure { SLog.e("HandBar: 重挂父 leash 失败", it) }
                }
            }

            // 每帧轮询的快速通道：只在"没有实时矩形"时才允许按 bounds 短路。
            // cvH 也必须一起判：收键盘时 bounds/缩放可能还没提交，但 caption 已经重排过，
            // 只比 bounds 就会漏掉这一帧，白条继续按旧底边画（就是"停在原位"的那一下）。
            val landNow = isLandscape()
            val contactOff = if (!land) com.oupao.wiz.ContactBar.bottomOffset(task) else 0
            // ★ 3962：拖左右下角手柄缩放时，系统不发 onFlexibleTaskChanged，bounds/scale 都要松手
            //   才落定，只有 leash 的 position/矩阵在逐帧变。原来这条快速通道只比 bounds/scale，
            //   缩放中会判成"什么都没变"直接 return —— 白条就钉在原位，松手才跳到新位置。
            //   位置本来就是由 leash 算的，所以把 leash 签名一并纳入判断。
            val leashSig = leashSigOf()
            if (sysTx == null && live == null && !dirty && !animRunning && supposedVisible &&
                s == lastS && vis == lastB && cvH == lastCvH && landNow == lastLand && landNow == land &&
                contactOff == lastOff && leashSig == lastLeashSig
            ) {
                return
            }
            lastLeashSig = leashSig
            lastB = Rect(vis)
            lastS = s
            lastLand = landNow
            lastOff = contactOff

            if (landNow != land) {
                land = landNow
                applyDims()
            }

            // 横屏时白条要竖过来，贴小窗靠屏幕那一侧；换了侧就重排一次
            if (land) {
                val nextRight = vis.centerX() > screenWidth() / 2
                if (nextRight != sideRight) {
                    sideRight = nextRight
                    applyDims()
                }
            }
            val x: Float
            var y: Float

            // 窗口局部坐标（相对 leash 左上角）：竖屏贴底边外侧，横屏贴朝屏幕中央那侧外侧
            val lx: Float
            val ly: Float
            if (!land) {
                lx = cvW / 2f - w / 2f
                // 实测：补上"矩阵没抄到时用 s 顶替"之后，键盘弹出时按外侧算出来的位置就是正确的，
                // 不需要再切内侧、也不需要交回原生。这里禁用 inner 切换，保持单一逻辑。
                val shrunk = false
                if (shrunk != inner) {
                    inner = shrunk
                    applyDims()
                }
                // 键盘弹出：贴窗口内侧底边（原生小白条的位置，键盘上方可见）
                ly = if (inner) (cvH - h).toFloat() else cvH.toFloat()
            } else {
                lx = if (sideRight) -w.toFloat() else cvW.toFloat()
                ly = cvH / 2f - h / 2f
            }
            // 新建窗口的瞬间，系统会先把 leash 设成 (0,0)+scale 1.0 的默认值，
            // 拿它定位会把白条摆到屏幕中部（表现为"错位/像是动画完了才出来"）。
            // 只有当 leash 位置不是这种明显的初始值时才采信。
            val leashDefault = leashX == 0f && leashY == 0f &&
                (b == null || b.left != 0 || b.top != 0)
            // 窗口缩放连续两帧不变 → 认为"接近完全打开"，这时候才让白条出现
            val mNow = if (leashReady()) m00 else s
            if (Math.abs(mNow - prevM) > 0.002f) {
                mStable = 0
                prevM = mNow
            } else {
                mStable++
            }
            val windowSettled = mStable >= 2

            val live2 = !leashX.isNaN() && !leashY.isNaN() && !leashDefault &&
                (Math.abs(m00) > 0.05f || Math.abs(m11) > 0.05f)

            // 冷启动早期：bounds 还没有、leash 也还没抄到（live2=false）。
            // 这时 vis 只能取系统给的实时矩形，而它带的是"未缩放"的宽高，
            // 换算出来的底边落在屏幕外/窗口外 → 白条看着就是"没显示"，
            // 等窗口关了、几何量换成新值才突然冒出来。宁可先不出现。
            // 600ms 是兜底：bounds 一直取不到的话别把白条永久藏掉。
            if (!live2 && b == null && (firstSeenAt == 0L || now - firstSeenAt < 600L)) {
                SLog.r("HandBarDiag", "R11 无 leash 也无 bounds，先不显示", 500L)
                hideNow("R11")
                return
            }
            if (live2) {
                // 用系统每帧给 leash 的 position + 2x2 矩阵把窗口局部坐标换算到屏幕
                // 系统这条 leash 从不发 setMatrix（mRange 一直是初值），
                // m00/m11 还是默认 1.0 —— 直接算会把 y 多算 20% 窗口高（实测偏 404px）。
                val mReady = maxM > 0.01f
                val e00 = if (mReady) m00 else s
                val e11 = if (mReady) m11 else s
                x = leashX + e00 * lx + m01 * ly
                y = leashY + m10 * lx + e11 * ly
            } else if (!land) {
                x = vis.centerX() - (w * rx) / 2f
                y = vis.bottom.toFloat()
            } else {
                y = vis.centerY() - (h * ry) / 2f
                x = if (sideRight) vis.left - w * rx else vis.right.toFloat()
            }

            // 联系人卡片显示时，整条小白条（含 46dp 触摸区）排到卡片下面
            if (!land && contactOff > 0) y += contactOff

            // ★ 上层小窗压到白条区域 → 收起，别让下层白条漏在上层窗口上面。
            //   白条层挂在 displayArea 最上面（2147483645），没法插到别的 task 下面；
            //   联系人卡片 4052 就是同一套处理（coveredAbove）。
            val bx = Math.round(x)
            val by = Math.round(y)
            val barRect = Rect(bx, by, bx + w, by + h)
            if (coveredAbove(t, barRect)) {
                if (!coveredHide) {
                    coveredHide = true
                    hideNow("coveredAbove")
                }
                return
            }
            coveredHide = false

            // 键盘弹出（窗口被压矮）时把控制权交回原生：恢复原生小白条、隐藏我们的。
            // 原生小白条的位置/拖动由系统自己维护，不需要我们猜缩放，也就不会错位。
            if (inner) {
                if (!passthrough.contains(caption)) {
                    passthrough.add(caption)
                    SLog.i("HandBar: 键盘弹出，交回原生小白条")
                }
                runCatching { showNative(caption) }
                hideNow("inner")
                return
            } else if (passthrough.remove(caption)) {
                runCatching { hideNative(caption) }
                SLog.i("HandBar: 键盘收起，重新接管")
            }

            if (!parentIsTask && live == null && (cvH <= 0 || !sKnown)) {
                // 呼出动画早期：既没有实时矩形，caption 还没量出高度、或者缩放值还读不到。
                // 这时候用 scale=1 兜底算出来的位置是"未缩放的窗口底"（屏幕靠下），
                // 下一帧再被真实缩放纠正 —— 视觉上就是从别处闪过来。宁可先不显示。
                if (!sKnown) diag("R10 缩放未知，先不显示")
                hideNow("R10 sKnown=" + sKnown + " cvH=" + cvH)
                return
            }
            // 打开动画期间 bounds、scaleOf、leash 矩形三者都是"动画起点"（整屏宽 + scale 1.0），
            // 彼此还一致，靠"连续两帧一致"反而会把错值放行。这里改成认动画结束标志：
            //   · 实时矩形尺寸与 bounds 不一致 → 缩放已经生效，可以立即显示；
            //   · 否则（本来就是 1:1 的窗）等 260ms 动画跑完再显示。
            if (firstSeenAt == 0L) firstSeenAt = now
            // 白条要等小窗接近完全打开才出现（原生就是这个时机），随后播放"从中间向两端"的展开动画
            if (!visible) {
                if (cvW <= 0 || cvH <= 0) {
                    hideNow("cvSize=" + cvW + "x" + cvH)
                    return
                }
                if (firstSeenAt == 0L) firstSeenAt = now
                // 打开动画约 300ms，200ms 时窗口已展开约 8 成 ——
                // 比原生"接近完全打开"略早一点点，观感上更跟手。
                if (now - firstSeenAt < 150L) {
                    hideNow("entryWait")
                    return
                }
                // 到点了：触发一次展开动画
                animPlayed = true
                animAt = now
            }


            val prev = lastVis
            lastVis = Rect(vis)
            if (!visible && prev != null &&
                (Math.abs(prev.left - vis.left) > 40 || Math.abs(prev.top - vis.top) > 40)
            ) {
                // 位置刚发生大跳（动画还在修正），再等一帧
                hideNow("bigJump")
                return
            }

            if (!visible && firstSeenAt > 0) {
                // 单独限流：这条是排查"白条去哪了"的锚点，别被 diag() 的 900ms 闸门吃掉
                SLog.r("HandBarDiag", "首帧显示，延迟 " + (now - firstSeenAt) + "ms cv=" + cvW + "x" + cvH +
                    " vis=" + vis + " s=" + s + " l2=" + live2 + " b=" + b +
                    " lxy=" + leashX.toInt() + "," + leashY.toInt() + " m=" + m00 + "/" + m11, 300L)
            }
            if (!everShown) {
                val c = controller ?: Rt.get(caption, "mFlexibleTaskController")
                val visNow = if (c != null) {
                    Rt.callLoose(c, "getFlexibleTaskVisibleBounds",
                        arrayOf<Any?>(task)) as? Rect
                } else null
                // 首帧的 s 常常还是 1.0（开窗动画起点）；用实际可见宽 / 布局宽算真实开窗比例。
                // 但开机后的第一帧 visNow 也可能还是未缩放的布局尺寸（比例≈1），
                // 这种值不能当基准 —— 小窗最大只有 0.86，记成 1.0 会永远切不回便捷。
                // 还要等缩放矩阵稳定（windowSettled），否则会把动画中间值当默认尺寸
                // （关闭"新开小窗默认最大"时尤其明显）。
                if (windowSettled && visNow != null && b != null && b.width() > 0) {
                    val ratio = visNow.width().toFloat() / b.width()
                    refreshBase(ratio, b)
                } else {
                    refreshBase(0f, b)
                }
                SLog.i("HandBar: 开窗基准 openScale=" + openScale + " bounds=" + openBounds + " vis=" + visNow + " b=" + b +
                    " zs=" + runCatching { zoomState(task) }.getOrDefault(-1) +
                    " st=" + runCatching {
                        val m = controller?.let {
                            Rt.callLoose(it, "getFlexibleInfoManager", arrayOf<Any?>(task))
                        }
                        (Rt.callNoArgQ(m, "getTaskState") as? Number)?.toInt() ?: -1
                    }.getOrDefault(-1) +
                    " s=" + runCatching { Hooks.scaleOf(task) }.getOrDefault(0f))
            }
            visible = true
            everShown = true
            val scObj = sc ?: run { diag("R7 sc 为空"); return }
            // 绝不把操作塞进系统那笔事务：窗口 reparent/重建时我们的 container 可能已失效，
            // 写进系统事务会直接在 libgui 里 TransactionState::getLayerState 空指针崩掉
            // （dropbox: system_server_native_crash / SIGSEGV fault addr 0x208）。
            if (!Rf.isValid(scObj)) {
                diag("R8 sc 已失效，重建")
                rebuild()
                return
            }
            val tx = Rf.newTx()
            if (tx == null) {
                diag("R9 拿不到 Transaction")
                return
            }
            runCatching {
                Rf.txVis?.invoke(tx, scObj, true)
                Rf.txPos?.invoke(tx, scObj, x, y)
                // 白条整体随窗口变换（抄到的矩阵连回弹/位移一起复刻）
                if (live2) {
                    val mReady = maxM > 0.01f
                    Rf.txMatrix?.invoke(tx, scObj, if (mReady) m00 else rx, m01, m10, if (mReady) m11 else ry)
                } else {
                    Rf.txMatrix?.invoke(tx, scObj, rx, 0f, 0f, ry)
                }
                // 白条本体：长度方向从 0 展开到 100%（以中心为原点，向两端延伸）
                val ap = if (animAt == 0L) 1f else ((now - animAt).toFloat() / 240f).coerceIn(0f, 1f)
                // easeOutBack（c1=1.6）：过冲约 9%，回弹更明显一些
                val q = ap - 1f
                val c1 = 1.6f
                val eb = 1f + (c1 + 1f) * q * q * q + c1 * q * q
                val ax = 0.02f + 0.98f * eb
                runCatching { iv?.scaleX = ax }
                Rf.txAlpha?.invoke(tx, scObj, 1f)
            }.onFailure { SLog.r("HandBarDiag", "U apply 失败 " + it.javaClass.simpleName, 2000L) }
            runCatching { Rf.txApply?.invoke(tx) }
            runCatching { Rf.txClose?.invoke(tx) }
            dirty = false
            diag(
                "U live=" + (live != null) + " vis=[" + vis.left + "," + vis.top + "," + vis.right + "," + vis.bottom +
                    "] s=" + s + " xy=" + x.toInt() + "," + y.toInt() + " wh=" + w + "x" + h +
                    " land=" + land + " sideR=" + sideRight + " parentTask=" + parentIsTask +
                    " cv=" + cvW + "x" + cvH + " l2=" + leashReady() + " hits=" + txHits +
                    " lxy=" + leashX.toInt() + "," + leashY.toInt() + " m=" + m00 + "/" + m11 +
                    " mRange=" + minM + ".." + maxM + " stable=" + mStable + " settled=" + windowSettled
            )
        }

        /**
         * 键盘状态一变就撤条，并把"几何量稳定/入场"的计时全部清零。
         *
         * 不能只调 hideNow：下一帧几何量还没变，会立刻按原来的门限重新显示，
         * 白条又回到旧窗口底边。清零后必须重新满足"cvH 稳定 3 帧 + 缩放稳定 2 帧"，
         * 再走 150ms 展开入场，和开窗时出现的是同一条路径，没有第二套逻辑。
         */
        fun holdForIme() {
            if (stopped) return
            holdGeom = true
            holdAt = SystemClock.uptimeMillis()
            holdCvH = lastCvH
            holdVis = lastVis?.let { Rect(it) }
            cvHStable = 0
            mStable = 0
            firstSeenAt = 0L
            animPlayed = false
            animAt = 0L
            lastVis = null
            hideNow("holdForIme")
        }

        /**
         * 逐帧轮询还在跑、层也建好了 —— 用来发现"白条停摆"的情况。
         *
         * 不能只看 frameCb 非空：回调对象还在、Choreographer 却不再派发的情况实测存在
         * （日志里"建立后只有 n=1 一条 beat，之后整段静默"），这时 frameCb 骗人。
         * 只认"最近 700ms 内真的跑过一帧"。
         */
        fun alive(): Boolean {
            if (stopped || !built) return false
            if (frameCb == null || lastTickAt == 0L) return false
            return SystemClock.uptimeMillis() - lastTickAt < 700L
        }

        /** 停摆后重新拉起：和 attach 时走同一套 ensure + startTick，不另起逻辑 */
        fun restart() {
            if (!ownsSession()) return
            // 旧回调可能还挂在 Choreographer 上但已经不派发了：先丢掉再挂新的，
            // 否则 startTicking 看到 frameCb 非空会直接 return，等于没重启。
            frameCb = null
            lastTickAt = 0L
            ensure()
            startTicking()
            hideNow()
        }

        fun hideNow(why: String = "") {
            // 4795 埋点：只在「由显示变隐藏」那一下打一条，看是哪条分支把白条撤掉的。
            if (visible) {
                SLog.i("HandBarHide: " + (if (why.isEmpty()) "?(无原因)" else why) + " task=" +
                    runCatching { Win.taskId(task) }.getOrDefault(-1))
            }
            visible = false
            dirty = true
            val scObj = sc ?: return
            if (!Rf.isValid(scObj)) return
            runCatching {
                val tx = Rf.newTx() ?: return@runCatching
                Rf.txVis?.invoke(tx, scObj, false)
                Rf.txAlpha?.invoke(tx, scObj, 0f)
                Rf.txApply?.invoke(tx)
                Rf.txClose?.invoke(tx)
            }
        }

        fun release() {
            gOk = false
            deliveryGen.incrementAndGet()
            SLog.i("HandBar: 白条释放 task=" + runCatching { Win.taskId(task) }.getOrDefault(-1))
            taskLeash?.let { leashMap.remove(it, this) }
            frameCb = null
            lastB = null
            lastS = -1f
            lastOff = 0
            val scObj = sc
            val vmObj = vm
            sc = null
            vm = null
            root = null
            iv = null
            built = false
            visible = false
            lastVis = null
            firstSeenAt = 0L
            // 顺序：先让 ExtraViewManager 自己把 view 层摘掉，再 release 我们的 container。
            // 不要手动 reparent(null) —— container 已经无效时会和系统事务打架。
            runCatching { Rf.vmRelease?.invoke(vmObj) }
            if (scObj != null && Rf.isValid(scObj)) {
                runCatching { Rf.scRelease?.invoke(scObj) }
            }
        }

        private var rebuilding = false

        /** 层失效（父层重建/系统回收）时重建一份（防重入，避免无限递归） */
        private fun rebuild() {
            if (rebuilding) return
            rebuilding = true
            try {
                runCatching { release() }
                runCatching { ensure() }
            } finally {
                rebuilding = false
            }
            // 重建后必须马上摆一次：新层初始位置是 (0,0)，
            // 不摆的话表现为"白条偶尔不显示"，直到下一次 relayout 才归位
            onUi { runCatching { update(null, null) } }
        }

        // ---------- 触摸：全部转发给原生 caption ----------

        private fun forward(e: MotionEvent): Boolean {
            try {
                val gen = deliveryGen.get()
                if (!built || !ownsSession() || !isLiveFlexibleTask(task)) {
                    gOk = false
                    return false
                }
                val cv = caption as? View ?: return false
                if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (!computeVisible(task ?: return false)) return false
                    // ★ 3975：用户主动碰白条就是明确手势，立刻解除"返回恢复"期间的判定冻结。
                    //   否则刚开窗/刚从贴边回来时上滑缩小，第一下判不出自由，要再划一次。
                    modeHoldUntil = 0L
                    gDownRawX = e.rawX
                    gDownRawY = e.rawY
                    gDownAt = e.eventTime
                    gAxis = 0
                    gOk = prepare(cv)
                    if (!gOk) return false
                }
                if (!gOk) return false
                // 3600：横屏按"白条自身的方向"换算，而不是照搬屏幕方向。
                //
                // 竖屏时白条横在窗口底边：上滑=转迷你、下滑=转全屏、左右=贴边。
                // 横屏白条竖在窗口侧边（窗口贴屏幕左侧时，白条在窗口右边），用户要求
                // **往窗口里侧划=转迷你、往外侧划=转全屏、沿白条上下滑=贴边**。
                // 系统的判定固定是"窗口坐标"里的：窗口竖直=迷你/全屏，窗口水平=贴边。
                // 所以把屏幕的水平位移投到窗口竖直轴、屏幕竖直位移投到窗口水平轴；
                // 里侧是哪边由 sideRight 决定（白条贴窗口右缘 → 里侧是屏幕左）。
                // 3602/3634 实测：ROM 的手势判定读 rawX/rawY（**屏幕**坐标），
                // 横屏也不会按旋转自动换轴：rawY=迷你/全屏、rawX=贴边，所以必须手工交换。
                // ROM 还有第二条转全屏入口：从侧边朝窗口内侧横拖（rawX）——
                // 起手抖动喂给 rawX 就会先触发一次全屏，这是双振动的来源。
                //
                // 3638/3639：① 横屏默认按横向(迷你/全屏)，另一轴清零；只有纵向明确占优
                //        （≥16dp 且 > 横向*1.6）才切贴边；不做单调钳制（要能缩回来）；
                //        ② raw 必须用**屏幕锚点**——caption 局部锚点横屏时
                //        y≈1700，已经超出屏幕高度 1216，直接当 raw 会被 ROM 判成"越过底边"，
                //        一上手就全屏。构造事件时先用屏幕坐标（raw=屏幕），再 offsetLocation
                //        把 local 调回 caption 局部（命中测试仍用局部锚点）。
                var sx = e.rawX - gDownRawX
                var sy = e.rawY - gDownRawY
                if (land) {
                    val d = cv.resources.displayMetrics.density.coerceAtLeast(1f)
                    if (gAxis == 0) {
                        // 默认按横向（迷你/全屏）处理；只有纵向**明确占优**才切贴边。
                        // 10dp 就锁轴会被起手的纵向抖动抢先（左滑偶尔变贴边），
                        // 现在要求 16dp 且纵向 > 横向 * 1.6 才切，横向不需要锁。
                        val ax = Math.abs(sx)
                        val ay = Math.abs(sy)
                        if (ay >= 16f * d && ay > ax * 1.6f) gAxis = 2
                    }
                    if (gAxis == 2) sx = 0f else sy = 0f
                }
                var mdx: Float
                var mdy: Float
                if (!land) {
                    mdx = sx
                    mdy = sy
                } else {
                    val sign = if (sideRight) 1f else -1f
                    mdx = sy * sign
                    mdy = -sx * sign
                }
                // 竖屏用 caption 局部锚点（3633 的手感）；横屏必须用屏幕锚点，
                // 否则局部 y≈1700 超出屏幕高度 1216，一上手就被判成越过底边。
                val rawOx = if (land) gScreenX else gAnchorX
                val rawOy = if (land) gScreenY else gAnchorY
                val rawX = rawOx + mdx
                val rawY = rawOy + mdy
                val locX = gAnchorX + mdx
                val locY = gAnchorY + mdy
                val ne = MotionEvent.obtain(e.downTime, e.eventTime, e.action, rawX, rawY, e.metaState)
                runCatching { ne.setSource(e.source) }
                ne.offsetLocation(locX - rawX, locY - rawY)

                // 诊断（限流）：横屏手势经过了谁、映射成什么
                if (e.actionMasked == MotionEvent.ACTION_UP) {
                    SLog.r("HandBarDiag", "FWD land=" + land + " sideR=" + sideRight +
                        " sx=" + (e.rawX - gDownRawX).toInt() +
                        " sy=" + (e.rawY - gDownRawY).toInt() +
                        " axis=" + gAxis + " scale=" + gScale, 300L)
                }
                // ★ 4.0-4325：合成事件必须回到 caption 自己的线程派发。
                //
                // 小白条是 FlexibleTaskExtraViewManager 注入的独立 ViewRootImpl（可能挂在
                // main 线程），而 caption 的 ViewRootImpl 在 android.ui 线程。横屏两只手
                // （左手拖白条 + 右手滑屏幕）时，WMS 会把 caption 也加进同一条触摸流，
                // 于是同一个 GestureDetector 被两个线程同时喂事件 —— 它内部的
                // `mCurrentMotionEvent.recycle()` 就成了竞态，第二次 recycle 抛
                // "recycled twice"，直接打死 system_server（软重启）。
                // 日志实证：两次 FATAL 的事件 deviceId=0 / TOOL_TYPE_UNKNOWN，正是这里
                // obtain 出来的合成事件，坐标 y 恒为 gAnchorY。
                // 修法：一律 post 到 caption 的 Looper 再 dispatch，让 GestureDetector
                // 永远只被一个线程驱动；事件也在同一线程回收。
                val fwd = Runnable {
                    try {
                        // 关闭、释放或换会话后，排队的旧触摸只能回收，不能再唤回旧窗。
                        if (gen != deliveryGen.get() || !built || !ownsSession() ||
                            !isLiveFlexibleTask(task) || !cv.isAttachedToWindow) return@Runnable
                        forwarding.set(true)
                        runCatching { cv.dispatchTouchEvent(ne) }
                    } finally {
                        forwarding.remove()
                        ne.recycle()
                    }
                }
                val looper = runCatching { cv.handler?.looper }.getOrNull()
                if (looper != null && looper === Looper.myLooper()) {
                    fwd.run()
                } else if (looper == null || !runCatching { cv.post(fwd) }.getOrDefault(false)) {
                    // view 已 detach：post 失败，自己回收，避免漏一个原生事件
                    runCatching { ne.recycle() }
                }
                // 竖屏下滑够远：原生这里只把窗口拖大、不触发全屏转场；直接调 ROM 入口补上动画。
                // 双模式开启时下滑是切模式，不转全屏。
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                    gOk = false
                }
                return true
            } catch (t: Throwable) {
                SLog.r(TAG, "转发触摸异常 " + t.javaClass.simpleName, 1000L)
                gOk = false
                return false
            }
        }

        /**
         * DOWN 时算好锚点与窗口缩放比。
         *
         * 锚点必须落在 **底部手柄区**（mBottomHandleButtonRegion）——只有落在那里，
         * 原生 getFlexibleTaskActionFlag 才会给出 flag 8，拖动/上滑变迷你/左右贴边
         * 这些底部手势才成立。放到 mHandleButtonRegion（顶部）就只有 flag 1。
         */
        private fun prepare(cv: View): Boolean {
            val cw = cv.width
            val ch = cv.height
            if (cw <= 0 || ch <= 0) return false
            val t = task ?: return false
            val b = Rt.callNoArg(t, "getBounds") as? Rect ?: return false
            val sRaw = runCatching { Hooks.scaleOf(t) }.getOrDefault(0f)
            val sKnown = sRaw > 0.05f && sRaw <= 2f
            var s = if (sKnown) sRaw else 1f
            gScale = (b.width() * s / cw).coerceIn(0.1f, 2f)

            var ax = Float.NaN
            var ay = Float.NaN
            regionOf(caption, "mBottomHandleButtonRegion")?.takeIf { !it.isEmpty }?.let {
                ax = it.exactCenterX()
                ay = it.exactCenterY()
            }
            if (ax.isNaN()) {
                handleRegion(caption)?.takeIf { !it.isEmpty }?.let {
                    ax = it.exactCenterX()
                    ay = it.exactCenterY()
                }
            }
            if (ax.isNaN()) {
                // 兜底：窗口底部居中（独立白条本来就在那儿）
                val d = cv.resources.displayMetrics.density
                ax = cw / 2f
                ay = ch - 16f * d
            }
            gAnchorX = ax
            gAnchorY = ay
            // raw 用屏幕锚点：横屏时 caption 局部 y（≈1700）已经超出屏幕高度（1216），
            // 直接当 raw 用会让 ROM 按“屏幕外/已越过底边”判手势，一上手就触发全屏。
            gScreenX = b.left + ax * gScale
            gScreenY = b.top + ay * gScale
            return true
        }

        // ---------- 状态 ----------

        /**
         * 可见判定全部用几何量，不用 Dock.isDocked ——
         * 它内部依赖 DockKeepC17 的 miss 计数，同一扇窗会来回抖 true/false，
         * 导致白条每 200ms 被隐藏/显示一次（表现为"乱跳"和"偶尔不显示"）。
         */
        private fun computeVisible(t: Any): Boolean {
            if (!isLiveFlexibleTask(t)) return false
            // 迷你窗是另一种状态（不可触摸、只能拖）——只按系统状态判。
            // 千万不能再用 scale<0.35 兜底：打开动画期间窗口缩放本来就从 0.2 涨上来，
            // 会被误判成迷你窗，白条刚显示就被藏掉（日志实测 s=0.2516 → R6）。
            // ZoomConstant 取值（见 RecentsHide.kt 的对照表）：
            //   0=IDLE  1=正常小窗  2=迷你窗  3=悬浮  4=手动缩放/贴边  5=贴边迷你
            //   8=迷你稳定态  9=分屏
            // 只有 0/1 才是"该有底部白条"的状态；2/5/8 是迷你窗、3 是悬浮、9 是分屏，
            // 都不该有。以前只列了 4/8/9，转迷你落在 2（或贴边迷你 5）时就漏判了 ——
            // 表现就是上滑转迷你后白条不消失，还按迷你窗尺寸停在它底边。
            // 拿不到状态（-1）时不在这里下结论，交给下面的几何判定。
            val st = runCatching { zoomState(t) }.getOrDefault(-1)
            if (st > 1) return false
            val cv = caption as? View
            if (cv != null && cv.width <= 0 && cv.height <= 0) return false
            // 贴边：窗口超过一半跑到屏幕外（缩放窗、普通小窗都不会）
            val v = lastB ?: return true
            if (v.width() <= 0) return true
            val sw = screenWidth().toFloat()
            if (sw <= 0f) return true
            val inter = minOf(v.right.toFloat(), sw) - maxOf(v.left.toFloat(), 0f)
            return inter >= v.width() * 0.45f
        }

        /**
         * 本窗之上是否还有可见窗口压住 [rect]（屏幕坐标）。
         *
         * 柔性小窗都在同一个 root task 里，子节点按 z 序排列（索引越大越靠上）；
         * 只比较本窗之后的子节点。拿不到结构时返回 false（宁可显示，也不误收）。
         * 与 ContactBar 的 coveredAbove 同一套判据。
         */
        private fun coveredAbove(t: Any, rect: Rect): Boolean {
            val parent = runCatching { Rt.callNoArg(t, "getParent") }.getOrNull() ?: return false
            val n = (runCatching { Rt.callNoArg(parent, "getChildCount") }.getOrNull() as? Number)
                ?.toInt() ?: return false
            if (n <= 1) return false
            var idx = -1
            val kids = arrayOfNulls<Any>(n)
            for (i in 0 until n) {
                val c = runCatching { Rt.callLoose(parent, "getChildAt", arrayOf<Any?>(i)) }.getOrNull()
                kids[i] = c
                if (c === t) idx = i
            }
            if (idx < 0) return false
            for (i in idx + 1 until n) {
                val c = kids[i] ?: continue
                val vis = runCatching { Rt.callNoArgQ(c, "isVisibleRequested") }.getOrNull()
                if (vis is Boolean && !vis) continue
                val vb = HandBar.visibleRect(c)
                    ?: (runCatching { Rt.callNoArg(c, "getBounds") as? Rect }.getOrNull())
                    ?: continue
                if (!vb.isEmpty && Rect.intersects(vb, rect)) {
                    SLog.r("HandBarDiag", "coveredAbove 命中 c=" + c + " vb=" + vb + " rect=" + rect, 1000L)
                    return true
                }
            }
            return false
        }

        private fun isLandscape(): Boolean {
            val cv = caption as? View
            val rot = cv?.display?.rotation
            if (rot != null) return rot == Surface.ROTATION_90 || rot == Surface.ROTATION_270
            val dm = cv?.resources?.displayMetrics
            return dm != null && dm.widthPixels > dm.heightPixels
        }

        private fun screenWidth(): Int {
            val cv = caption as? View ?: return 0
            val dm = cv.resources.displayMetrics
            return dm.widthPixels
        }

        private fun nativeDrawable(): Drawable? {
            val long = Rt.get(caption, "mBottomHandleLongView") as? View
            val bg = long?.background
            if (bg != null) return runCatching { bg.constantState?.newDrawable()?.mutate() ?: bg.mutate() }.getOrNull()
            val v = Rt.get(caption, "mBottomHandleView") as? ImageView
            val d = v?.drawable ?: return null
            return runCatching { d.constantState?.newDrawable()?.mutate() ?: d.mutate() }.getOrNull()
        }

        private fun fallback(): Drawable = GradientDrawable().apply {
            setColor(COLOR_BAR)
            cornerRadius = 6f
        }

        private fun dp(density: Float, v: Float): Int = (v * density + 0.5f).toInt().coerceAtLeast(1)
    }

    // ==================== 反射句柄 ====================

    private const val FLAGS = 0x01000128 // NOT_FOCUSABLE|NOT_TOUCH_MODAL|LAYOUT_IN_SCREEN|HARDWARE_ACCELERATED

    private object Rf {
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
        val txCrop = runCatching { txCls.getMethod("setCrop", scCls, Rect::class.java) }.getOrNull()
        val txMatrix = runCatching { txCls.getMethod("setMatrix", scCls, f, f, f, f) }.getOrNull()
        val txAlpha = runCatching { txCls.getMethod("setAlpha", scCls, f) }.getOrNull()
        val txVis = runCatching { txCls.getMethod("setVisibility", scCls, b) }.getOrNull()
        val txRelLayer = runCatching { txCls.getMethod("setRelativeLayer", scCls, scCls, i) }.getOrNull()
        val txLayer = runCatching { txCls.getMethod("setLayer", scCls, i) }.getOrNull()
        val txReparent = runCatching { txCls.getMethod("reparent", scCls, scCls) }.getOrNull()
        val txApply = runCatching { txCls.getMethod("apply") }.getOrNull()
        val txClose = runCatching { txCls.getMethod("close") }.getOrNull()
        val scRelease = runCatching { scCls.getMethod("release") }.getOrNull()
        private val scValid = runCatching { scCls.getMethod("isValid") }.getOrNull()

        fun isValid(sc: Any?): Boolean {
            if (sc == null) return false
            val m = scValid ?: return true
            return runCatching { m.invoke(sc) as? Boolean ?: false }.getOrDefault(false)
        }

        val ssCtor = runCatching { ssCls.getConstructor() }.getOrNull()
        val vmCtor = runCatching {
            vmCls.getConstructor(Context::class.java, android.content.res.Configuration::class.java, ssCls)
        }.getOrNull()
        val vmSetView = runCatching {
            vmCls.getMethod(
                "setView", scCls, View::class.java, WindowManager.LayoutParams::class.java,
                Region::class.java, Bundle::class.java
            )
        }.getOrNull()
        val vmRelayout = runCatching {
            vmCls.getMethod("relayout", WindowManager.LayoutParams::class.java)
        }.getOrNull()
        val vmTouch = runCatching { vmCls.getMethod("setTouchRegion", Region::class.java) }.getOrNull()
        val vmRelease = runCatching { vmCls.getMethod("release") }.getOrNull()
        val vmReparent = runCatching {
            vmCls.getMethod("reparent", txCls, scCls)
        }.getOrNull()

        fun newTx(): Any? {
            txCtor?.let { return runCatching { it.newInstance() }.getOrNull() }
            return runCatching {
                txCls.getConstructor().apply { isAccessible = true }.newInstance()
            }.getOrNull()
        }
    }
}
