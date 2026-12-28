package com.oupao.wiz

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import java.io.File
import java.io.FileOutputStream
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference

/**
 * OcrGestureTrigger —— 「两指长按」抢先抓一帧预截图并拉起自创识屏浮层。
 *
 * 进程/调用方：system_server（[Boot.installFeatures] 里装，受主开关保护）。
 *
 * 做什么：
 *  1. 反射 hook `com.android.server.wm.WindowManagerService#systemReady`，拿到 WMS 本体；
 *  2. 反射 `registerPointerEventListener(PointerEventListener, int displayId)` 注册**只读**监听
 *     （和 FlyH 的旁听同一条输入通道，互不影响）；onPointerEvent 只看 MotionEvent，绝不改动、
 *     不消费、不注入任何事件；
 *  3. 状态机：第一指按下后 450ms 内两指保持不动（≤24dp）→ 触发一次；
 *  4. 触发时在 system_server 内直接抓一帧（`WMS.captureDisplay(ScreenCaptureInternal...)`，
 *     退路 `android.window.ScreenCapture.capture`），PNG 写到 `/data/system/oupao_ocr_pre_<uptime>.png`，
 *     然后拉起 `io.github.hexue3.oupao.ocr/com.oupao.wiz.OcrOverlayActivity`；
 *  5. 预截图协议（App 进程侧由主代理接入）：
 *     - 目录 `/data/system`，前缀 `oupao_ocr_pre_`，后缀 `.png`，文件名里的数字 = 触发时的
 *       `SystemClock.uptimeMillis()`；
 *     - 文件属 system（uid 1000），**App 进程不能直接读**，要 `su` 拷出来再删：
 *       `su -c 'f=$(ls -t /data/system/oupao_ocr_pre_*.png 2>/dev/null | head -1); [ -n "$f" ] && cp "$f" <app缓存目录>/x.png && rm -f "$f"'`；
 *     - 只认**新鲜**文件：`now - lastModified <= PRE_MAX_AGE_MS(10s)`（避免把上一轮的旧帧当本次背景）；
 *     - system_server 侧兜底：写新帧时清掉超过 PRE_TTL_MS(2min) 的旧帧，新帧 2 分钟后也自动删；
 *     - 同进程里也可以直接调 [consumePreCapture]（返回最新一张；App 进程调用因权限会得到 null）。
 *
 * 不做什么：不取消/不注入触摸（底层 App 的长按菜单靠「我们的全屏浮层在 ~450ms 抢先盖上去」
 * 被顶掉）；不碰 OcrOverlayActivity / OupaoScreenOcr / Cfg（只读 Cfg.ownScreenOcr()）。
 *
 * 互斥（两指长按识屏 vs 角区手势/扇形菜单/Aicy 工具）：对外只读 [isTwoFingerActive] / [justFired]。
 *  - 两指按下 → 触发、抬指、取消期间 inTwoFingerGesture=true；触发后 1.2s（FIRE_RING_MS）内 justFired=true
 *    （防手指回弹时角区菜单被误呼出盖掉浮层）；
 *  - 角区入口（CornerGesture.onDown/onMove、CornerInput.observe、CornerPilfer.decidePilfer）与
 *    Tools.aicyScreen 用 `Cfg.ownScreenOcr() && ...` 判一下直接让路，单指角区手势不受影响；
 *  - 跨 App 的 Aicy Bridge（com.oupao.aicycompat，PREVIEW/CAPTURE）读不到本进程标记，不做跨 App 拦截。
 */
object OcrGestureTrigger {

    /** 自创识屏的包名 / 浮层类名（固定值，system_server 里不依赖 App 的 BuildConfig）。 */
    const val PKG_SELF = "io.github.hexue3.oupao.ocr"
    const val OVERLAY_CLASS = "com.oupao.wiz.OcrOverlayActivity"

    /** 预截图协议。 */
    const val PRE_DIR = "/data/system"
    const val PRE_PREFIX = "oupao_ocr_pre_"
    const val PRE_SUFFIX = ".png"
    const val PRE_GLOB = "/data/system/oupao_ocr_pre_*.png"
    /** App 侧只认这个时间窗内的预截图（从文件 lastModified 算）。 */
    const val PRE_MAX_AGE_MS = 10_000L
    /** 预截图兜底寿命：超过 2 分钟一定删掉（写新帧时扫一遍 + 新帧定时删）。 */
    const val PRE_TTL_MS = 120_000L

    // ---- 状态机参数（与 oupao-screenocr/InputWatch.kt 同一套手感） ----
    /** 第一指按下起算，两指按住达到这个时长触发。 */
    private const val HOLD_MS = 450L
    /** 两指落点后立即抢抓第一帧（0ms），不能等长按计时到点再去抓——那时页面长按菜单已经弹出。 */
    private const val EARLY_CAPTURE_AT_MS = 0L
    /** 第一指按下起算，超过这个时长还没抬指/还在拖 → 取消（不再触发）。 */
    private const val CANCEL_AFTER_MS = 700L
    /** 两指允许的最大移动距离。 */
    private const val SLOP_DP = 24f
    /** 触发一次后的冷却。 */
    private const val COOLDOWN_MS = 2_000L
    /**
     * 触发后的「刚触发」抑制窗口：这段时间里 [isTwoFingerActive] / [justFired] 仍为 true，
     * 用来挡住手指抬起/回弹时角区手势把扇形菜单（或 Aicy）呼出来盖掉识屏浮层。
     */
    private const val FIRE_RING_MS = 1_200L
    /** 第二指落得很晚（第一指已按住 >450ms）时，仍要求两指同时按满这个时长才触发。 */
    private const val MIN_PAIR_MS = 150L

    private val main = Handler(Looper.getMainLooper())

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OcrGestureTrigger").apply { isDaemon = true }
    }

    /** 预抓帧/取消之间的互斥。 */
    private val lock = Any()

    // ---- 注册相关（只有 install / 主线程读写） ----
    @Volatile
    private var installed = false

    @Volatile
    private var registered = false

    @Volatile
    private var tries = 0

    private val wmsRef = AtomicReference<Any?>(null)

    @Volatile
    private var bindPosted = false

    // ---- 状态机（input 线程写 active/moved，主线程定时器读写） ----
    @Volatile
    private var active = false

    @Volatile
    private var fired = false

    @Volatile
    private var downTime = 0L

    /**
     * 手势代次：每次新两指按下/取消（未触发时）自增。
     * 预抓可能晚于 450ms 触发点才返回（captureDisplay 偶尔慢），所以存帧只认「同一代次」，
     * 不能再用 active/fired 判——触发后 active 已被清 false，会把这张早帧误丢掉。
     */
    @Volatile
    private var gestureGen = 0

    @Volatile
    private var lastFireAt = 0L

    /**
     * 两指长按进行中：两指按下（[startPair]）置 true，抬指/取消/超距（[cancel]）或触发
     * （[onHoldReached]）清 false。input 线程写，任意线程读。
     *
     * 互斥用途：`Cfg.ownScreenOcr() && OcrGestureTrigger.isTwoFingerActive()` 时角区手势
     * （CornerGesture / CornerInput / CornerPilfer）直接让路：不跟踪、不抢流、不弹扇形菜单。
     * **只有两指同时按下才会置位** → 单指角区手势完全不受影响。
     */
    @Volatile
    private var inTwoFingerGesture = false

    private var id0 = -1
    private var id1 = -1
    private var x0 = 0f
    private var y0 = 0f
    private var x1 = 0f
    private var y1 = 0f

    /** 提前抓到的干净帧（内存里，触发写入文件；取消/超时立即回收）。 */
    @Volatile
    private var pendingBmp: Bitmap? = null

    // ---- 单指长按弹胶囊（识屏/识别音乐/识图/识别视频） ----
    /** 单次抓帧最长等待；超时放弃，防止 captureDisplay 卡死拖垮触发线程。 */
    private const val CAPTURE_TIMEOUT_MS = 1_500L
    private const val SINGLE_HOLD_MS = 500L
    /** 单指落点后先预抓帧的延迟：要早于页面自己的长按菜单（约 400~500ms）弹出。 */
    private const val SINGLE_EARLY_MS = 180L

    private val singleWorker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OcrSingleTrigger").apply { isDaemon = true }
    }
    private val singleLock = Any()

    @Volatile
    private var singleActive = false

    @Volatile
    private var singleFired = false

    @Volatile
    private var singleGen = 0

    private var sDownTime = 0L
    private var sId = -1
    private var sx = 0f
    private var sy = 0f

    /** 单指预抓到的干净帧（火之前存这里；触发后转进 capsuleBmp 给胶囊动作拉起识屏用）。 */
    @Volatile
    private var singlePending: Bitmap? = null

    /** 胶囊弹出时的那一帧（点「识屏/识图/识别视频」时保存成预截图文件）。 */
    private var capsuleBmp: Bitmap? = null

    @Volatile
    private var lastSingleFireAt = 0L

    private val singleEarlyRunnable = Runnable { onSingleEarlyCapture() }
    private val singleHoldRunnable = Runnable { onSingleHoldReached() }

    /**
     * 两指长按进行中 / 刚触发（触发后 [FIRE_RING_MS] 内）。
     *
     * 角区手势入口（CornerGesture.onDown/onMove、CornerInput.observe、CornerPilfer.decidePilfer）
     * 用 `Cfg.ownScreenOcr() && OcrGestureTrigger.isTwoFingerActive()` 做最小互斥：
     * 为 true 时直接 return —— 不跟踪、不抢流、不弹扇形菜单、不给 Aicy 让路。
     * 单指手势期间恒为 false（只有两指同时按下才置 inTwoFingerGesture）。
     */
    @JvmStatic
    fun isTwoFingerActive(): Boolean {
        if (inTwoFingerGesture) return true
        return justFired()
    }

    /**
     * 触发瞬间的内存标记：两指长按刚触发（[FIRE_RING_MS] 内）为 true。
     * 供同进程的 Tools.aicyScreen（aicy_screen_identify）等入口避让。
     *
     * 边界（重要）：这个标记只在 **system_server 进程** 里有效（本对象就是在 system_server 装的）。
     *  - 同进程：角区手势 / FlyFanH / Tools.aicyScreen 能读到它并避让；
     *  - 跨 App：Aicy Bridge（com.oupao.aicycompat 的 RelayActivity / PREVIEW、它自己的手势钩子）
     *    读不到本进程的静态字段，本模块**不做跨 App 拦截**；那边只能靠 OcrOverlayActivity
     *    抢先盖上去顶掉。
     */
    @JvmStatic
    fun justFired(): Boolean {
        val t = lastFireAt
        return t != 0L && SystemClock.uptimeMillis() - t in 0 until FIRE_RING_MS
    }

    private val slopPx: Float by lazy {
        val d = runCatching { Cfg.sysContext()?.resources?.displayMetrics?.density ?: 3f }
            .getOrDefault(3f)
        SLOP_DP * d
    }

    private val fireRunnable = Runnable { onHoldReached() }

    private val earlyRunnable = Runnable { onEarlyCapture() }

    private val cancelRunnable = Runnable {
        if (active && !fired) {
            SLog.v("OcrGesture: 超时取消 (>" + CANCEL_AFTER_MS + "ms)")
            active = false
            recyclePending()
        }
    }

    // ================== 安装 ==================

    /**
     * system_server 启动时调用（Boot.installFeatures 里，主开关打开才会走到）。
     * 只在这里挂 1 个 hook：WMS.systemReady（after）。之后在回调里拿 WMS 注册指针监听。
     */
    @JvmStatic
    fun install(cl: ClassLoader?) {
        if (installed) return
        installed = true
        val wmsCls = runCatching {
            Class.forName("com.android.server.wm.WindowManagerService", false, cl)
        }.getOrNull()
        if (wmsCls == null) {
            SLog.i("OcrGesture: 找不到 WindowManagerService，跳过")
            return
        }
        val ready = runCatching { wmsCls.getDeclaredMethod("systemReady") }.getOrNull()
        if (ready == null) {
            SLog.i("OcrGesture: WMS 没有 systemReady()，跳过")
            return
        }
        ready.isAccessible = true
        val h = XBridge.hookMethod(ready, XMH.after { p ->
            runCatching { bindWms(p.thisObject) }
                .onFailure { SLog.e("OcrGesture: systemReady 回调异常", it) }
        })
        SLog.i("OcrGesture: WMS.systemReady 钩子=" + (h != null))
        // 模块若晚于 systemReady 装载：XInit 兜底把 system_server 的 ClassLoader 送进来再试一次
        runCatching { FlyH.wms?.let { bindWms(it) } }
            .onFailure { SLog.e("OcrGesture: FlyH.wms 复用失败", it) }
    }

    /** XInit 在 system_server 每次装载时兜底（晚于 systemReady 也能拿到 WMS）。 */
    @JvmStatic
    fun onSystemServerLoaded(cl: ClassLoader?) {
        if (registered && wmsRef.get() != null) return
        runCatching { FlyH.wms?.let { bindWms(it) } }
        if (wmsRef.get() != null) return
        runCatching {
            val wmsCls = Class.forName("com.android.server.wm.WindowManagerService", false, cl)
            val inst = wmsCls.getDeclaredField("mThis").apply { isAccessible = true }.get(null)
            bindWms(inst)
        }.onFailure { SLog.i("OcrGesture: 兜底拿 WMS 失败 " + it.javaClass.simpleName) }
    }

    /** systemReady 之后拿到 WMS 实例 → 延迟到主线程注册指针监听（钩子里不能同步注册，怕死锁）。 */
    private fun bindWms(wms: Any?) {
        if (wms == null) return
        if (!wmsRef.compareAndSet(null, wms)) return
        SLog.i("OcrGesture: 拿到 WMS，1.2s 后注册指针监听")
        if (bindPosted) return
        bindPosted = true
        main.postDelayed({ retryRegister() }, 1_200L)
    }

    private fun retryRegister() {
        if (registered) return
        runCatching { register() }
            .onFailure { SLog.e("OcrGesture: 注册指针监听异常", it) }
        if (registered) {
            SLog.i("OcrGesture: 指针监听就绪（第 " + (tries + 1) + " 次尝试）")
            return
        }
        if (tries++ < 50) {
            main.postDelayed({ retryRegister() }, 400L)
        } else {
            SLog.i("OcrGesture: 指针监听注册失败（重试上限）")
        }
    }

    private fun register() {
        val w = wmsRef.get() ?: return
        val loader = w.javaClass.classLoader ?: return
        val iface = runCatching {
            Class.forName("android.view.WindowManagerPolicyConstants\$PointerEventListener", false, loader)
        }.getOrNull()
        if (iface == null) {
            SLog.i("OcrGesture: 找不到 PointerEventListener")
            return
        }
        val proxy = Proxy.newProxyInstance(loader, arrayOf(iface), PointerHandler())
        // 同 FlyH.reg：用 WMS 自己的 classLoader 找接口，再按方法名+参数个数查找
        // （getDeclaredMethod 在部分 ROM 上因 ClassLoader 不同会找不到，Rt.methodByName 可跨父类/签名匹配）。
        val m = Rt.methodByName(w.javaClass, "registerPointerEventListener", 2)
        if (m == null) {
            SLog.i("OcrGesture: WMS 没有 registerPointerEventListener(PointerEventListener,int)")
            return
        }
        m.isAccessible = true
        m.invoke(w, proxy, Integer.valueOf(0))
        registered = true
    }

    /** 只读旁听：绝不修改/吞掉 MotionEvent，也不往系统里注入任何事件。 */
    private class PointerHandler : java.lang.reflect.InvocationHandler {
        override fun invoke(proxy: Any?, method: Method?, args: Array<Any?>?): Any? {
            val name = method?.name ?: return null
            if (name == "onPointerEvent" && args != null && args.isNotEmpty()) {
                val ev = args[0] as? MotionEvent ?: return null
                runCatching { onEvent(ev) }
                    .onFailure { SLog.x("OcrGesture.onEvent", it) }
                return null
            }
            return when (name) {
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "OcrGestureTrigger-pointer"
                "equals" -> proxy === args?.getOrNull(0)
                else -> null
            }
        }
    }

    // ================== 状态机（input 线程） ==================

    private fun onEvent(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                resetLocked()
                // 两指几乎同时落下时，有的机型把它们合成同一个 ACTION_DOWN(pointerCount=2)
                if (ev.pointerCount == 2) startPair(ev)
                else if (ev.pointerCount == 1) startSingle(ev)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                // 第二指落下：单指长按作废，转两指长按流程
                cancelSingle("第二指落下")
                val pc = ev.pointerCount
                if (pc == 2) {
                    startPair(ev)
                } else if (pc > 2) {
                    cancel("三指及以上")
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (singleActive && !singleFired) {
                    val si = ev.findPointerIndex(sId)
                    if (si < 0) {
                        cancelSingle("指针丢失")
                    } else if (ev.pointerCount > 1) {
                        cancelSingle("多指")
                    } else {
                        val d = kotlin.math.hypot(ev.getX(si) - sx, ev.getY(si) - sy)
                        if (d > slopPx) cancelSingle("移动超距 d=" + d.toInt())
                    }
                }
                if (!active || fired) return
                val i0 = ev.findPointerIndex(id0)
                val i1 = ev.findPointerIndex(id1)
                if (i0 < 0 || i1 < 0) {
                    cancel("指针丢失")
                    return
                }
                val slop = slopPx
                val d0 = kotlin.math.hypot(ev.getX(i0) - x0, ev.getY(i0) - y0)
                val d1 = kotlin.math.hypot(ev.getX(i1) - x1, ev.getY(i1) - y1)
                if (d0 > slop || d1 > slop) {
                    cancel("移动超距 d0=" + d0.toInt() + " d1=" + d1.toInt())
                } else if (ev.pointerCount > 2) {
                    cancel("三指及以上")
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                cancelSingle("抬指")
                cancel("抬指")
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelSingle("结束/取消")
                cancel("结束/取消")
            }
        }
    }

    /** 新的一指按下：把上一手势的残留清干净（不改冷却）。 */
    private fun resetLocked() {
        gestureGen++
        singleGen++
        singleActive = false
        singleFired = false
        main.removeCallbacks(singleEarlyRunnable)
        main.removeCallbacks(singleHoldRunnable)
        recycleSinglePending()
        active = false
        fired = false
        inTwoFingerGesture = false
        main.removeCallbacks(fireRunnable)
        main.removeCallbacks(earlyRunnable)
        main.removeCallbacks(cancelRunnable)
        recyclePending()
    }

    private fun startPair(ev: MotionEvent) {
        val now = SystemClock.uptimeMillis()
        // 手势模式二选一：单指模式开启时，两指长按不再触发（避免两个手势同时生效）
        if (Cfg.ocrSingleFinger()) return
        if (now - lastFireAt < COOLDOWN_MS) return
        main.removeCallbacks(fireRunnable)
        main.removeCallbacks(earlyRunnable)
        main.removeCallbacks(cancelRunnable)
        recyclePending()
        gestureGen++
        fired = false
        active = true
        inTwoFingerGesture = true
        // 第一指按下的时刻（MotionEvent.downTime 是整个手势第一根手指落下的时间）
        downTime = ev.downTime
        id0 = ev.getPointerId(0)
        id1 = ev.getPointerId(1)
        x0 = ev.getX(0)
        y0 = ev.getY(0)
        x1 = ev.getX(1)
        y1 = ev.getY(1)

        val sinceFirst = (now - downTime).coerceAtLeast(0L)
        // 450ms 从第一指按下起算；第二指落得很晚时也要求两指同按 MIN_PAIR_MS
        val fireAt = maxOf(downTime + HOLD_MS, now + MIN_PAIR_MS)
        val cancelAt = maxOf(downTime + CANCEL_AFTER_MS, fireAt + 250L)
        // 两指落点后立刻预抓（约 1ms 后），必须早于底层 App 的长按菜单弹出时间（约 300~500ms）。
        val earlyAt = maxOf(downTime + EARLY_CAPTURE_AT_MS, now + 1L)
        main.postDelayed(cancelRunnable, cancelAt - now)
        main.postDelayed(fireRunnable, fireAt - now)
        val early = earlyAt < fireAt
        if (early) main.postDelayed(earlyRunnable, earlyAt - now)
        SLog.v(
            "OcrGesture: 两指按下 sinceFirst=" + sinceFirst + "ms fireIn=" + (fireAt - now) +
                "ms earlyIn=" + (if (early) earlyAt - now else -1) + "ms"
        )
    }

    private fun cancel(reason: String) {
        if (!active) return
        if (!fired) SLog.v("OcrGesture: 取消（" + reason + "）")
        active = false
        inTwoFingerGesture = false
        main.removeCallbacks(fireRunnable)
        main.removeCallbacks(earlyRunnable)
        main.removeCallbacks(cancelRunnable)
        // 已触发时 pendingBmp 归 worker 所有，不在这里回收；预抓代次只在尚未触发时作废
        if (!fired) {
            gestureGen++
            recyclePending()
        }
    }

    private fun recyclePending() {
        synchronized(lock) {
            val b = pendingBmp
            pendingBmp = null
            if (b != null && !b.isRecycled) runCatching { b.recycle() }
        }
    }

    // ================== 单指长按（弹胶囊） ==================

    private fun startSingle(ev: MotionEvent) {
        val now = SystemClock.uptimeMillis()
        if (now - lastSingleFireAt < COOLDOWN_MS) return
        if (!Cfg.ownScreenOcr() || !Cfg.ocrSingleFinger()) return
        main.removeCallbacks(singleEarlyRunnable)
        main.removeCallbacks(singleHoldRunnable)
        recycleSinglePending()
        singleGen++
        singleFired = false
        singleActive = true
        sDownTime = ev.downTime
        sId = ev.getPointerId(0)
        sx = ev.getX(0)
        sy = ev.getY(0)
        main.postDelayed(singleEarlyRunnable, SINGLE_EARLY_MS)
        main.postDelayed(singleHoldRunnable, SINGLE_HOLD_MS)
        SLog.v("OcrGesture: 单指按下 earlyIn=" + SINGLE_EARLY_MS + " holdIn=" + SINGLE_HOLD_MS + "ms")
    }

    private fun cancelSingle(reason: String) {
        if (!singleActive) return
        val wasFired = singleFired
        singleActive = false
        main.removeCallbacks(singleEarlyRunnable)
        main.removeCallbacks(singleHoldRunnable)
        if (!wasFired) {
            singleGen++
            recycleSinglePending()
            SLog.v("OcrGesture: 单指取消（" + reason + "）")
        }
    }

    private fun recycleSinglePending() {
        synchronized(singleLock) {
            val b = singlePending
            singlePending = null
            if (b != null && !b.isRecycled) runCatching { b.recycle() }
        }
    }

    private fun recycleCapsuleBmp() {
        synchronized(singleLock) {
            val b = capsuleBmp
            capsuleBmp = null
            if (b != null && !b.isRecycled) runCatching { b.recycle() }
        }
    }

    private fun onSingleEarlyCapture() {
        if (!singleActive || singleFired) return
        runCatching {
            singleWorker.execute {
                runCatching { doSingleEarlyGrab() }
                    .onFailure { SLog.e("OcrGesture: 单指预抓异常", it) }
            }
        }.onFailure { SLog.e("OcrGesture: 提交单指预抓失败", it) }
    }

    private fun doSingleEarlyGrab() {
        if (!singleActive || singleFired) return
        if (!Cfg.ownScreenOcr() || !Cfg.ocrSingleFinger()) return
        if (!eligible()) return
        if (singlePending != null) return
        val gen = singleGen
        val bmp = captureDisplayTimed() ?: return
        var kept = false
        synchronized(singleLock) {
            if (gen == singleGen && singlePending == null) {
                singlePending = bmp
                kept = true
            }
        }
        if (kept) {
            SLog.i(
                "OcrGesture: 单指预抓成功 " + bmp.width + "x" + bmp.height +
                    " after=" + (SystemClock.uptimeMillis() - sDownTime) + "ms"
            )
        } else {
            runCatching { if (!bmp.isRecycled) bmp.recycle() }
        }
    }

    private fun onSingleHoldReached() {
        if (!singleActive || singleFired) return
        val now = SystemClock.uptimeMillis()
        singleFired = true
        singleActive = false
        lastSingleFireAt = now
        SLog.i("OcrGesture: 单指长按触发 held=" + (now - sDownTime) + "ms")
        runCatching {
            singleWorker.execute {
                runCatching { doSingleFire() }
                    .onFailure { SLog.e("OcrGesture: 单指触发异常", it) }
            }
        }.onFailure { SLog.e("OcrGesture: 提交单指任务失败", it) }
    }

    private fun doSingleFire() {
        if (!Cfg.ownScreenOcr() || !Cfg.ocrSingleFinger()) {
            recycleSinglePending()
            return
        }
        if (Cfg.sleepingNow()) {
            SLog.i("OcrGesture: 单指跳过（灭屏/锁屏）")
            recycleSinglePending()
            return
        }
        if (!userUnlocked()) {
            SLog.i("OcrGesture: 单指跳过（未解锁）")
            recycleSinglePending()
            return
        }
        if (runCatching { Hooks.imeShown() }.getOrDefault(false)) {
            SLog.i("OcrGesture: 单指跳过（输入法可见）")
            recycleSinglePending()
            return
        }
        if (isSelfForeground()) {
            SLog.i("OcrGesture: 单指跳过（浮层已在前台）")
            recycleSinglePending()
            return
        }
        var bmp = synchronized(singleLock) { singlePending.also { singlePending = null } }
        val early = bmp != null
        if (bmp == null) bmp = captureDisplayTimed()
        if (bmp == null) {
            SLog.i("OcrGesture: 单指无帧，无法弹胶囊")
            return
        }
        synchronized(singleLock) {
            capsuleBmp?.let { if (!it.isRecycled) runCatching { it.recycle() } }
            capsuleBmp = bmp
        }
        SLog.i("OcrGesture: 单指胶囊帧 frame=" + (if (early) "early" else "late"))
        main.post {
            val ctx = runCatching { Cfg.sysContext() }.getOrNull()
            if (ctx == null) {
                recycleCapsuleBmp()
                return@post
            }
            val ok = OcrCapsule.show(
                ctx,
                onAction = { action -> onCapsuleAction(action) },
                onDismiss = { recycleCapsuleBmp() },
            )
            SLog.i("OcrGesture: 单指胶囊显示=" + ok)
            if (!ok) recycleCapsuleBmp()
        }
    }

    /** 胶囊按钮点击：识屏/识图/识视频 存预截帧再拉起浮层；识别音乐 进 App 拉起音乐 App 识曲页。 */
    private fun onCapsuleAction(action: OcrCapsule.Action) {
        singleWorker.execute {
            runCatching {
                when (action) {
                    OcrCapsule.Action.SCREEN, OcrCapsule.Action.IMAGE, OcrCapsule.Action.VIDEO -> {
                        val bmp = synchronized(singleLock) { capsuleBmp }
                        val path = if (bmp != null) savePre(bmp) else null
                        recycleCapsuleBmp()
                        val mode = when (action) {
                            OcrCapsule.Action.SCREEN -> "screen"
                            OcrCapsule.Action.IMAGE -> "image"
                            else -> "video"
                        }
                        val ok = launchOverlay(mode)
                        SLog.i("OcrGesture: 胶囊动作 " + action + " pre=" + (path ?: "无") + " launch=" + ok)
                    }
                    OcrCapsule.Action.MUSIC -> {
                        recycleCapsuleBmp()
                        val ok = launchOverlay("music")
                        SLog.i("OcrGesture: 胶囊动作 识别音乐 launch=" + ok)
                    }
                }
            }.onFailure { SLog.e("OcrGesture: 胶囊动作失败", it) }
        }
    }

    // ================== 定时器（主线程） ==================

    /** 到 450ms：触发一次，交 worker 做（慢的）检查 + 抓帧 + 拉起。 */
    private fun onHoldReached() {
        if (!active || fired) return
        val now = SystemClock.uptimeMillis()
        if (now - lastFireAt < COOLDOWN_MS) return
        fired = true
        active = false
        inTwoFingerGesture = false
        lastFireAt = now
        SLog.i("OcrGesture: 两指长按触发 held=" + (now - downTime) + "ms")
        runCatching { worker.execute { runCatching { doFire() }.onFailure { SLog.e("OcrGesture: doFire 异常", it) } } }
            .onFailure { SLog.e("OcrGesture: 提交抓帧任务失败", it) }
    }

    /** 落点后立即抓一张干净画面放内存（早于底层 App 的长按菜单/选择器弹出）。 */
    private fun onEarlyCapture() {
        if (!active || fired) return
        runCatching { worker.execute { runCatching { doEarlyGrab() }.onFailure { SLog.e("OcrGesture: doEarlyGrab 异常", it) } } }
            .onFailure { SLog.e("OcrGesture: 提交预抓任务失败", it) }
    }

    // ================== worker 线程 ==================

    private fun doEarlyGrab() {
        if (!active || fired) return
        if (pendingBmp != null) return
        if (!eligible()) return
        val gen = gestureGen
        val bmp = captureDisplayTimed() ?: return
        var kept = false
        synchronized(lock) {
            // 只认同代次：触发（fired）后 active 已清 false，但这一代次的早帧仍必须保留给 doFire；
            // 取消/新手势会让 gestureGen 变化，那种情况才丢弃。
            if (gen == gestureGen && pendingBmp == null) {
                pendingBmp = bmp
                kept = true
            }
        }
        if (kept) {
            SLog.i("OcrGesture: 预抓成功 " + bmp.width + "x" + bmp.height +
                " after=" + (SystemClock.uptimeMillis() - downTime) + "ms")
        } else {
            runCatching { if (!bmp.isRecycled) bmp.recycle() }
        }
    }

    /**
     * 触发：门槛复查 → 取帧（预抓帧优先，没有就现场抓）→ 写预截图 PNG → 拉起浮层。
     * 任何一步失败都不抛，能拉起浮层就拉起（浮层自己有 su screencap 兜底）。
     */
    private fun doFire() {
        val t0 = SystemClock.uptimeMillis()
        if (!Cfg.ownScreenOcr()) {
            SLog.i("OcrGesture: 欧泡识屏开关关着，不触发")
            recyclePending()
            return
        }
        if (Cfg.sleepingNow()) {
            SLog.i("OcrGesture: 跳过（灭屏/锁屏）")
            recyclePending()
            return
        }
        if (!userUnlocked()) {
            SLog.i("OcrGesture: 跳过（用户未解锁）")
            recyclePending()
            return
        }
        if (runCatching { Hooks.imeShown() }.getOrDefault(false)) {
            SLog.i("OcrGesture: 跳过（输入法可见）")
            recyclePending()
            return
        }
        if (isSelfForeground()) {
            SLog.i("OcrGesture: 跳过（浮层已在前台）")
            recyclePending()
            return
        }

        var bmp: Bitmap? = null
        try {
            bmp = synchronized(lock) { pendingBmp.also { pendingBmp = null } }
            val early = bmp != null
            if (bmp == null) bmp = captureDisplayTimed()
            val path = if (bmp != null) savePre(bmp) else null
            val ok = launchOverlay()
            SLog.i(
                "OcrGesture: 触发完成 pre=" + (path ?: "无") + " launch=" + ok +
                    " frame=" + (if (early) "early" else if (bmp != null) "late" else "none") +
                    " cost=" + (SystemClock.uptimeMillis() - t0) + "ms"
            )
        } catch (t: Throwable) {
            SLog.e("OcrGesture: doFire 失败", t)
            runCatching { launchOverlay() }
        } finally {
            if (bmp != null && !bmp.isRecycled) runCatching { bmp.recycle() }
        }
    }

    /** 触发门槛（都在 worker 线程调，不占 input 线程/main）。 */
    private fun eligible(): Boolean {
        if (!Cfg.ownScreenOcr()) return false
        if (Cfg.sleepingNow()) return false
        if (!userUnlocked()) return false
        if (runCatching { Hooks.imeShown() }.getOrDefault(false)) return false
        if (isSelfForeground()) return false
        return true
    }

    private fun userUnlocked(): Boolean = runCatching {
        val c = Cfg.sysContext() ?: return true
        val um = c.getSystemService(Context.USER_SERVICE) as? android.os.UserManager ?: return true
        um.isUserUnlocked
    }.getOrDefault(true)

    /** 前台是我们自己的浮层 → 不重复触发（否则会对自己再抓一帧、叠一层）。 */
    private fun isSelfForeground(): Boolean = runCatching {
        val atmCls = Class.forName("android.app.ActivityTaskManager")
        val atm = atmCls.getMethod("getService").invoke(null) ?: return false
        val m = atm.javaClass.methods.firstOrNull {
            it.name == "getFocusedRootTaskInfo" && it.parameterTypes.isEmpty()
        } ?: return false
        val info = m.invoke(atm) ?: return false
        val f = info.javaClass.fields.firstOrNull { it.name == "topActivity" } ?: return false
        val cn = f.get(info) as? ComponentName ?: return false
        cn.packageName == PKG_SELF
    }.getOrDefault(false)

    // ================== 预截图文件协议 ==================

    /** 把这一帧写成 PNG 到 /data/system/oupao_ocr_pre_<uptime>.png；失败返回 null。 */
    private fun savePre(bmp: Bitmap): String? {
        val f = File(PRE_DIR, PRE_PREFIX + SystemClock.uptimeMillis() + PRE_SUFFIX)
        val ok = runCatching {
            FileOutputStream(f).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }.getOrDefault(false)
        if (!ok) {
            runCatching { f.delete() }
            SLog.i("OcrGesture: 预截图写入失败 " + f.absolutePath)
            return null
        }
        sweepPreFiles()
        // 兜底：2 分钟后还没被 App 消费掉就删掉
        main.postDelayed({ runCatching { if (f.exists()) f.delete() } }, PRE_TTL_MS)
        return f.absolutePath
    }

    /** 清掉超过 PRE_TTL_MS 的旧预截图（/data/system 里不留垃圾）。 */
    private fun sweepPreFiles() {
        runCatching {
            val cutoff = System.currentTimeMillis() - PRE_TTL_MS
            File(PRE_DIR).listFiles { f ->
                f.isFile && f.name.startsWith(PRE_PREFIX) && f.lastModified() < cutoff
            }?.forEach { runCatching { it.delete() } }
        }
    }

    /**
     * 取最新一张预截图（同进程调用；App 进程没权限读 /data/system，会得到 null）。
     *
     * 返回的文件**不会被删除**：调用方读完/拷走后自行 `rm`（或等 2 分钟兜底清理）。
     * 过期的（> [PRE_MAX_AGE_MS]）一律不返回，并顺手删掉更早的旧帧。
     *
     * App 进程请走 su（见类注释的协议）：
     *   `su -c 'f=$(ls -t /data/system/oupao_ocr_pre_*.png 2>/dev/null | head -1); [ -n "$f" ] && cp "$f" <dst> && rm -f "$f"'`
     */
    @JvmStatic
    fun consumePreCapture(): File? = runCatching {
        val files = File(PRE_DIR).listFiles { f ->
            f.isFile && f.name.startsWith(PRE_PREFIX) && f.name.endsWith(PRE_SUFFIX)
        } ?: return null
        val now = System.currentTimeMillis()
        val newest = files.filter { now - it.lastModified() <= PRE_MAX_AGE_MS }
            .maxByOrNull { it.lastModified() } ?: return null
        files.forEach {
            if (it != newest && now - it.lastModified() > PRE_TTL_MS) runCatching { it.delete() }
        }
        newest
    }.getOrNull()

    // ================== 抓帧 ==================

    /**
     * 带超时的同步抓帧：captureDisplay 偶尔会卡在同步 listener 的锁上永不返回，
     * 会把单线程 worker 永久堵死（之后长按全部没反应）。这里每次放到一次性 daemon 线程里，
     * 最多等 [CAPTURE_TIMEOUT_MS]；超时就放弃这次抓帧，worker 继续处理后续手势。
     * 被放弃的线程若之后返回，会自行回收位图。
     */
    private fun captureDisplayTimed(timeoutMs: Long = CAPTURE_TIMEOUT_MS): Bitmap? {
        val holder = java.util.concurrent.atomic.AtomicReference<Bitmap?>()
        val abandoned = java.util.concurrent.atomic.AtomicBoolean(false)
        val t = Thread({
            val b = runCatching { captureDisplay() }.getOrNull()
            if (abandoned.get()) {
                if (b != null && !b.isRecycled) runCatching { b.recycle() }
            } else {
                holder.set(b)
            }
        }, "OcrCaptureOnce").apply { isDaemon = true }
        t.start()
        t.join(timeoutMs)
        if (t.isAlive) {
            abandoned.set(true)
            SLog.i("OcrGesture: 抓帧超时(" + timeoutMs + "ms)，放弃本次")
            return null
        }
        return holder.get()
    }

    /**
     * system_server 内同步抓一帧。按候选顺序（都是本机实测/已知存在的形状）：
     *  1. `WMS.captureDisplay(int, ScreenCaptureInternal.CaptureArgs, ScreenCaptureListener)`
     *     —— ColorOS 17 实测可用（aicy SystemTrigger 同一条路），同步 listener，进程内直出 Bitmap；
     *  2. `android.window.ScreenCapture.capture(ScreenCaptureParams, Executor, OutcomeReceiver)`
     *     —— Android 17 新公开 API，ColorOS 17 的 ScreenCapture 只有这一个方法。
     * 都失败就返回 null（浮层自己有 su screencap 兜底）。
     */
    private fun captureDisplay(): Bitmap? {
        val wms = wmsRef.get() ?: return null
        tryInternal(wms)?.let { return it }
        tryA17()?.let { return it }
        SLog.i("OcrGesture: 抓帧失败（两条路都不行）")
        return null
    }

    private fun tryInternal(wms: Any): Bitmap? = runCatching {
        val builderCls = Class.forName("android.window.ScreenCaptureInternal\$CaptureArgs\$Builder")
        val builder = builderCls.getConstructor().newInstance()
        val args = builderCls.getMethod("build").invoke(builder)
        val internalCls = Class.forName("android.window.ScreenCaptureInternal")
        val listener = internalCls.getMethod("createSyncCaptureListener").invoke(null)
        val argsCls = Class.forName("android.window.ScreenCaptureInternal\$CaptureArgs")
        val listenerCls = Class.forName("android.window.ScreenCaptureInternal\$ScreenCaptureListener")
        val m = wms.javaClass.getMethod(
            "captureDisplay", Integer.TYPE, argsCls, listenerCls
        )
        m.isAccessible = true
        m.invoke(wms, Integer.valueOf(0), args, listener)
        val shot = listener.javaClass.getMethod("getBuffer").invoke(listener) ?: return null
        shot.javaClass.getMethod("asBitmap").invoke(shot) as? Bitmap
    }.onFailure { SLog.v("OcrGesture: ScreenCaptureInternal 不可用 " + it) }.getOrNull()

    /** android.window.ScreenCapture.capture(ScreenCaptureParams, Executor, OutcomeReceiver)，同步等结果。 */
    private fun tryA17(): Bitmap? = runCatching {
        val sc = Class.forName("android.window.ScreenCapture")
        val paramsCls = Class.forName("android.window.ScreenCapture\$ScreenCaptureParams")
        val builderCls = Class.forName("android.window.ScreenCapture\$ScreenCaptureParams\$Builder")
        val outcomeCls = Class.forName("android.os.OutcomeReceiver")
        val builder = builderCls.getConstructor(Integer.TYPE).newInstance(Integer.valueOf(0))
        callByName(builder, "setPixelFormat", Integer.valueOf(android.graphics.PixelFormat.RGBA_8888))
        callByName(builder, "setCaptureMode", Integer.valueOf(0))
        callByName(builder, "setIncludeSystemOverlays", java.lang.Boolean.TRUE)
        val params = builderCls.getMethod("build").invoke(builder)
        val latch = java.util.concurrent.CountDownLatch(1)
        val result = arrayOfNulls<Any?>(1)
        val receiver = Proxy.newProxyInstance(
            outcomeCls.classLoader, arrayOf(outcomeCls),
            java.lang.reflect.InvocationHandler { proxy, method, margs ->
                when (method.name) {
                    "onResult" -> {
                        result[0] = margs?.getOrNull(0)
                        latch.countDown()
                        null
                    }
                    "onError" -> {
                        latch.countDown()
                        null
                    }
                    "hashCode" -> System.identityHashCode(proxy)
                    "equals" -> proxy === margs?.getOrNull(0)
                    "toString" -> "OcrGesture-outcome"
                    else -> null
                }
            }
        )
        val executor = java.util.concurrent.Executor { r -> r.run() }
        val capture = sc.getMethod(
            "capture", paramsCls, java.util.concurrent.Executor::class.java, outcomeCls
        )
        capture.invoke(null, params, executor, receiver)
        if (!latch.await(3, java.util.concurrent.TimeUnit.SECONDS)) return null
        val r = result[0] ?: return null
        if (r is Bitmap) return r
        val hw = callByName(r, "getHardwareBuffer") as? android.hardware.HardwareBuffer ?: return null
        val cs = callByName(r, "getColorSpace") as? android.graphics.ColorSpace
        val wrapped = runCatching { Bitmap.wrapHardwareBuffer(hw, cs) }.getOrNull()
        val out = wrapped?.let { runCatching { it.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull() }
        wrapped?.recycle()
        runCatching { hw.close() }
        out
    }.onFailure { SLog.v("OcrGesture: ScreenCapture 不可用 " + it) }.getOrNull()

    private fun callByName(target: Any, name: String, vararg args: Any?): Any? = runCatching {
        val m = target.javaClass.methods.firstOrNull {
            it.name == name && it.parameterTypes.size == args.size
        } ?: return null
        m.isAccessible = true
        m.invoke(target, *args)
    }.getOrNull()

    // ================== 拉起浮层 ==================

    private class MediaSnap(
        val pkg: String,
        val title: String,
        val artist: String,
        val playing: Boolean,
        val duration: Long,
    )

    /** 当前前台包名（ActivityTaskManager 反射，同 isSelfForeground）。 */
    private fun topPackageName(): String = runCatching {
        val atmCls = Class.forName("android.app.ActivityTaskManager")
        val atm = atmCls.getMethod("getService").invoke(null) ?: return ""
        val m = atm.javaClass.methods.firstOrNull {
            it.name == "getFocusedRootTaskInfo" && it.parameterTypes.isEmpty()
        } ?: return ""
        val info = m.invoke(atm) ?: return ""
        val f = info.javaClass.fields.firstOrNull { it.name == "topActivity" } ?: return ""
        val cn = f.get(info) as? ComponentName ?: return ""
        cn.packageName
    }.getOrDefault("")

    /** system_server 视角的 MediaSession（App 进程无 MEDIA_CONTENT_CONTROL，调 getActiveSessions 会抛 SecurityException）。 */
    private fun mediaSnapshot(): MediaSnap? = runCatching<MediaSnap?> {
        val ctx = Cfg.sysContext() ?: return@runCatching null
        val msm = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE)
            as? android.media.session.MediaSessionManager ?: return@runCatching null
        val sessions = msm.getActiveSessions(null)
        val playing = sessions.firstOrNull {
            it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING &&
                !it.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty()
        }
        val any = playing ?: sessions.firstOrNull {
            !it.metadata?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).isNullOrEmpty()
        } ?: return@runCatching null
        val md = any.metadata
        val title = md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE).orEmpty()
        val artist = md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST).orEmpty()
        val duration = md?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: -1L
        MediaSnap(
            pkg = any.packageName,
            title = title,
            artist = artist,
            playing = any.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING,
            duration = duration,
        )
    }.getOrNull()

    /**
     * 拉起 `io.github.hexue3.oupao.ocr/com.oupao.wiz.OcrOverlayActivity`。
     * 首选 system_server 的 system Context 直接 startActivity；抛异常才退回 `am start`。
     */
    private fun launchOverlay(mode: String? = null): Boolean {
        val intent = Intent()
            .setClassName(PKG_SELF, OVERLAY_CLASS)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
        if (!mode.isNullOrEmpty()) intent.putExtra("ocr_mode", mode)
        // 前台包名 + MediaSession 媒体信息：App 进程拿不到 MEDIA_CONTENT_CONTROL，由 system_server 读好传过去
        runCatching {
            val fg = topPackageName()
            if (fg.isNotEmpty()) intent.putExtra("foreground_pkg", fg)
            val m = mediaSnapshot()
            if (m != null) {
                intent.putExtra("media_pkg", m.pkg)
                intent.putExtra("media_title", m.title)
                intent.putExtra("media_artist", m.artist)
                intent.putExtra("media_playing", m.playing)
                intent.putExtra("media_duration", m.duration)
            }
            SLog.i("OcrGesture: 拉起上下文 fg=" + fg + " media=" + (m?.let { it.pkg + ":" + it.title } ?: "无"))
        }
        val c = runCatching { Cfg.sysContext() }.getOrNull()
        if (c != null) {
            try {
                c.startActivity(intent)
                SLog.i("OcrGesture: 已拉起 OcrOverlayActivity mode=" + (mode ?: "screen"))
                return true
            } catch (t: Throwable) {
                SLog.e("OcrGesture: startActivity 失败，改用 am start", t)
            }
        }
        return amStart(mode)
    }

    private fun amStart(mode: String? = null): Boolean = runCatching {
        val args = ArrayList<String>()
        args.add("/system/bin/am")
        args.add("start")
        args.add("-n")
        args.add("$PKG_SELF/$OVERLAY_CLASS")
        args.add("-f")
        args.add("0x10210000") // NEW_TASK | NO_ANIMATION | EXCLUDE_FROM_RECENTS
        if (!mode.isNullOrEmpty()) {
            args.add("--es")
            args.add("ocr_mode")
            args.add(mode)
        }
        val p = Runtime.getRuntime().exec(args.toTypedArray())
        runCatching { p.outputStream.close() }
        runCatching { p.errorStream.close() }
        val done = p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
        if (!done) runCatching { p.destroyForcibly() }
        val ok = done && p.exitValue() == 0
        SLog.i("OcrGesture: am start ok=" + ok + " exit=" + if (done) p.exitValue() else -1)
        ok
    }.getOrDefault(false)
}
