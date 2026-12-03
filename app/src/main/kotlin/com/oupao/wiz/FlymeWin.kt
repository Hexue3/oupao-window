package com.oupao.wiz

import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.view.WindowInsets
import android.view.WindowManager

/**
 * Flyme 小窗（内容上下铺满窗口）。
 *
 * 进程/调用方：system_server（hook `WindowState` / `FlexibleTaskController`）。
 *
 * 两条路径，互相配合、缺一就会「内容没上移但 inset 还在」：
 *  - `setFrames`：app 表面整体上移（原生状态栏高度 - keep），并把这一帧记到 `recByWin`；
 *  - `getInsetsState`：只对记录里的那一帧改 InsetsState —— statusBars 源保持原生高度 h
 *    放在上移后 frame 的顶部、displayFrame 一起移过去，app 内容就从 task.top + keep 开始。
 *    吃 inset 的 app（微信）走这条，自己画状态栏的 app（通达信）靠上一条。
 *  - 底部：开关 + 独立小白条同时开时，`getFlexibleTaskBottomFrameHeight` 返回 0，
 *    ROM 不再给 app 加 16dp 假导航条，内容下移到窗口底。
 *
 * 所有修改都限定小窗 bounds（全屏/过渡一律放行），迷你窗沿用同一份记录。
 * InsetsState / InsetsSource 是 @hide，统一走反射。
 */
object FlymeWin {

    /** 顶部留给三个点的高度：点在上方（上移 18dp），内容从 12dp 开始 */
    private const val KEEP_TOP_DP = 12

    private const val FALLBACK_DENSITY = 3.0f

    @Volatile private var installed = false

    /** 屏幕尺寸缓存（小窗判定用；1s 内复用） */
    @Volatile private var scrW = 0
    @Volatile private var scrH = 0
    @Volatile private var scrAt = 0L

    /** 某个窗口“已经上移过的那一帧”+ 当时的 task bounds（FreeShift 口径：inset 只跟着这一帧走） */
    private class Rec(val bounds: Rect, val shifted: Rect, val native: Int) {
        val shift: Int get() = bounds.top - shifted.top
    }

    /** 按窗口记，而不是按 task：同一 task 里可能有别的 app 窗口，inset 不能串 */
    private val recByWin = java.util.Collections.synchronizedMap(java.util.WeakHashMap<Any, Rec>())

    /**
     * 读原生 inset 状态时的重入保护：
     * `onSetFrames` 里要反射调一次 `getInsetsState(false)` 读真实状态栏高度，
     * 那会再次进到我们自己的 after 钩子 —— 读高度不需要补，直接放行。
     */
    private val reading = ThreadLocal<Boolean>()

    /**
     * 已经归零过底部假导航条的 task。
     * 贴边/ready 过渡期间系统会重新问一次原生高度，若直接按「非小窗」放行，
     * 底部会先恢复 16dp、回到小窗再归零（用户看到的“恢复后再下移”）。
     * 这里只对“曾经是小窗”的 task 在 3/4 过渡里继续返回 0，普通迷你窗不受影响。
     */
    private val bottomZeroed = java.util.concurrent.ConcurrentHashMap.newKeySet<Int>()

    @Volatile private var statusBarPx = 0

    /** WindowState 类（system_server 侧只需解析一次；反射读 insets 时复用） */
    @Volatile private var wsCls: Class<*>? = null

    // ==================== 安装 ====================

    @JvmStatic
    fun install(cl: ClassLoader?) {
        if (installed) return
        installed = true
        wsCls = Rt.cls(cl, "com.android.server.wm.WindowState")

        // 1) app 窗口最终下发的 InsetsState
        runCatching {
            val ws = Rt.cls(cl, "com.android.server.wm.WindowState")
            val m = ws?.let { Rt.methodByName(it, "getInsetsState", 1) }
            if (m != null && m.parameterTypes[0] == Boolean::class.javaPrimitiveType) {
                XBridge.hookMethod(m, XMH.after { p ->
                    val st = patchInsets(p.result, p.thisObject)
                    if (st != null && st !== p.result) p.result = st
                }, { flymeWinOn() })
                SLog.i("FlymeWin: getInsetsState 已挂钩")
            } else {
                SLog.i("FlymeWin: 未找到 WindowState.getInsetsState(boolean)")
            }
        }.onFailure { SLog.e("FlymeWin: 挂 getInsetsState 失败", it) }

        // 1b) 同一个状态还有两条“旁路”出口（FreeShift 也专门 deoptimize 它们）：
        //     不接的话某些帧会绕过 patch，出现一帧原生、一帧上移的闪。
        runCatching {
            val ws = Rt.cls(cl, "com.android.server.wm.WindowState") ?: return@runCatching
            var n = 0
            for (name in arrayOf("getInsetsStateWithVisibilityOverride", "getCompatInsetsState")) {
                val m = ws.declaredMethods.firstOrNull {
                    it.name == name && it.parameterTypes.isEmpty()
                } ?: continue
                XBridge.hookMethod(m, XMH.after { p ->
                    val st = patchInsets(p.result, p.thisObject)
                    if (st != null && st !== p.result) p.result = st
                }, { flymeWinOn() })
                n++
            }
            SLog.i("FlymeWin: 旁路 insets 挂钩数=" + n)
        }.onFailure { SLog.e("FlymeWin: 挂旁路 insets 失败", it) }

        // 2) ColorOS 给灵活窗口补 insets 的入口（返回新对象，必须一起改）
        runCatching {
            val ext = Rt.cls(cl, "com.android.server.wm.WindowStateExtImpl")
            val m = ext?.let { Rt.methodByName(it, "adjustInsetsStateForFlexibleWindowIfNeed", 2) }
            if (m != null) {
                XBridge.hookMethod(m, XMH.after { p ->
                    val st = patchInsets(p.result, p.args.getOrNull(1))
                    if (st != null && st !== p.result) p.result = st
                }, { flymeWinOn() })
                SLog.i("FlymeWin: adjustInsetsStateForFlexibleWindowIfNeed 已挂钩")
            } else {
                SLog.i("FlymeWin: 未找到 adjustInsetsStateForFlexibleWindowIfNeed")
            }
        }.onFailure { SLog.e("FlymeWin: 挂灵活窗口 insets 失败", it) }

        // 3) 底部 16dp 假导航条（原生小白条占位）
        runCatching {
            val ctl = Rt.cls(cl, "com.android.server.wm.FlexibleTaskController")
            val m = ctl?.let { Rt.methodByName(it, "getFlexibleTaskBottomFrameHeight", 1) }
            if (m != null) {
                XBridge.hookMethod(m, XMH.after { p ->
                    val task = p.args.getOrNull(0) ?: return@after
                    val tid = Win.taskId(task)
                    if (tid <= 0) return@after
                    if (!flymeWinOn() || !Cfg.handBar()) {
                        bottomZeroed.remove(tid)
                        return@after
                    }
                    val z = Win.zoomState(task)
                    // 迷你(2)不改 inset：保持 app 原布局，滚动位置不会被重置；
                    // 迷你态的顶部位移由 setFrames 的常量位移负责。
                    val small = normalTask(task)
                    if (small) {
                        bottomZeroed.add(tid)
                    } else if (z != 2 && z != 3 && z != 4) {
                        // 全屏/关闭/普通窗口：清掉延续状态，下次真的进小窗再归零
                        bottomZeroed.remove(tid)
                    }
                    // 2=迷你 / 3=ready / 4=贴边：只要这个 task 之前归零过，就继续返回 0。
                    // 保持 nav inset 在转场前后不变，app 不会因此 relayout（滚动不会回顶部）。
                    val carry = (z == 2 || z == 3 || z == 4) && bottomZeroed.contains(tid)
                    if (!small && !carry) return@after
                    val old = (p.result as? Number)?.toInt() ?: 0
                    if (old > 0) {
                        p.result = 0
                        SLog.r("FlymeWin-bot", "FlymeWin: bottom " + old + "->0 tid=" + tid +
                            " z=" + z + " carry=" + carry, 800L)
                    }
                }, { flymeWinOn() })
                SLog.i("FlymeWin: getFlexibleTaskBottomFrameHeight 已挂钩")
            } else {
                SLog.i("FlymeWin: 未找到 getFlexibleTaskBottomFrameHeight")
            }
        }.onFailure { SLog.e("FlymeWin: 挂底部高度失败", it) }

        // 4) app 表面整体上移：不读 inset、自己画状态栏的 app（通达信等）只有这条路径能去掉顶部留白
        runCatching {
            val ws = Rt.cls(cl, "com.android.server.wm.WindowState")
            var n = 0
            if (ws != null) {
                for (m in ws.declaredMethods) {
                    if (m.name != "setFrames") continue
                    val ps = m.parameterTypes
                    if (ps.isEmpty() || !ps[0].name.endsWith("ClientWindowFrames")) continue
                    XBridge.hookMethod(m, XMH.before { p -> onSetFrames(p) },
                        { flymeWinOn() || recByWin.isNotEmpty() })
                    n++
                }
            }
            SLog.i("FlymeWin: setFrames 挂钩数=" + n)
        }.onFailure { SLog.e("FlymeWin: 挂 setFrames 失败", it) }

        // 5) ROM 会把灵活窗口的 app 表面位置清零：
        //    FlexibleTaskController.updateSurfacePosition(win, point) 里，只要
        //    isFlexibleContainerMaximizing(win,true) || isAdjustBounds(win)，就 p.set(0,0)
        //    （日志：isLandscapeFlexibleContainerMaximizing updateSurfacePosition: from … to Point(0, 0)）。
        //    这等于把我们顶部上移丢掉 → 那一帧内容整体下移 93px（实测 surface y=0 want=-93，松手后偶发）。
        //    直接对撞：位置被清零且这一帧确实是我们上移过的帧时，把 y 补回“上移后 frame - task 顶部”。
        runCatching {
            val ctl = Rt.cls(cl, "com.android.server.wm.FlexibleTaskController") ?: return@runCatching
            val m = Rt.methodByName(ctl, "updateSurfacePosition", 2) ?: return@runCatching
            XBridge.hookMethod(m, XMH.after { p ->
                if (!flymeWinOn()) return@after
                val win = p.args.getOrNull(0) ?: return@after
                val pt = p.args.getOrNull(1) as? Point ?: return@after
                val task = frameTask(win) ?: return@after
                // ★ 4053：转全屏过渡里 zoomState 先变 0，这时再把 y 补回去
                //   等于把上移带进全屏；全屏态一律不补。
                if (fullscreenState(task)) {
                    if (pt.y != 0 || recByWin[win] != null) {
                        SLog.r("FlymeWin-full", "surface full pt=" + pt.y + " tb=" + boundsOf(task) +
                                " frame=" + appliedFrame(win) +
                                " rec=" + (recByWin[win] != null), 500L)
                    }
                    return@after
                }
                if (pt.y != 0) return@after
                val rec = recByWin[win] ?: return@after
                val tb = boundsOf(task) ?: return@after
                val actual = appliedFrame(win) ?: return@after
                if (actual != rec.shifted) return@after
                val wantY = rec.shifted.top - tb.top
                if (wantY == 0) return@after
                pt.y = wantY
                SLog.r("FlymeWin-pos", "FlymeWin: restore surface y=" + wantY +
                    " frame=" + rec.shifted.top + " tb=" + tb.top + " tid=" + Win.taskId(task), 300L)
            }, { flymeWinOn() })
            SLog.i("FlymeWin: FlexibleTaskController.updateSurfacePosition 已挂钩(补位置)")
        }.onFailure { SLog.e("FlymeWin: 挂补位置失败", it) }
    }

    // ==================== 顶部 / 底部 ====================

    /** 三点是否需要保留位置：只要开着隐藏三点，就完全不给顶部留位置 */
    private fun keepDots(): Boolean = !Cfg.capClean()

    /**
     * FreeShift 口径：inset **只跟已经上移过的那一帧绑定**。
     * 校验用窗口真正生效的 frame（`mWindowFrames.mFrame`），**不拿实时 task bounds 去比** ——
     * 拖动/松手时 bounds 先变、frame 还没重建，用 bounds 比会整帧不补 → 内容回原生 93px → 闪。
     *
     * statusBars 源保持原生高度 h，位置落在上移后 frame 的顶部，displayFrame 一起移过去：
     * app 内容就从 task.top + keep 开始，而且拖动时 inset 数值不变，不会反复重排。
     */
    private fun patchInsets(state: Any?, win: Any?): Any? {
        if (!flymeWinOn()) return null
        if (win == null || !isBaseAppWindow(win)) return null
        if (reading.get() == true) return null
        val rec = recByWin[win] ?: return null
        val task = taskOf(win) ?: return null
        val tb = boundsOf(task) ?: return null
        // ★ 4053：全屏态（含「下拉小白条转全屏」的过渡：zoomState 比 bounds 先变 0）
        //   一律不补 inset。记录不在这里删：留给 onSetFrames 在全屏帧上还原位移，
        //   否则全屏帧还带着上移、记录却没了，就再也修不回来（表现就是整体上移）。
        // 4153：回退 4152 的 fullByDf 兜底（两次修复都复现说明它不是根因）；
        //   真正的 bug 在 restoreFullscreenFrame 的坐标比较写反，那里单独修。
        if (fullscreenState(task)) {
            if (recByWin[win] != null) {
                SLog.r("FlymeWin-full", "insets full tb=" + tb + " frame=" + appliedFrame(win) +
                        " sb=" + statusBarFrame(state), 500L)
            }
            return null
        }
        // 不再拿实时 task bounds 和记录比：拖动/松手时 bounds 先变、frame 还没重建，
        // 这一比就会整帧不补 → 内容回原生 93px → 闪。只按“实际生效的 frame”校验，
        // frame 还是旧的就用旧记录补，二者始终一致。
        // FreeShift 在 setFrames 返回后校验 window.mWindowFrames.mFrame == 上移后的 Rect，
        // 不相等就把记录丢掉；这里在读取侧做同样的事（更直接）。
        val actual = appliedFrame(win)
        if (actual == null || actual != rec.shifted) {
            // ⚠️ 只在这一次读取放行，**不能删记录**：
            // 松手/回弹时 ROM 会先更新 bounds 再重建 frame，中间必然有几帧对不上；
            // 一删就要等下一次 setFrames 才恢复，那几帧 app 拿到原生 inset = 内容下移 93px（你看到的闪）。
            // 记录留着，下一帧 frame 追上后自然重新命中。
            SLog.r("FlymeWin-miss", "FlymeWin: frame not applied actual=" +
                (actual?.top ?: -1) + " want=" + rec.shifted.top + " tb=" + tb.top, 800L)
            return null
        }
        val st = state ?: return null

        val d = rec.shifted
        val copy = copyState(st) ?: st
        var changed = false
        var hasStatusBar = false

        for (s in sources(copy)) {
            when (typeOf(s)) {
                WindowInsets.Type.statusBars() -> {
                    val f = Rect(d.left, d.top, d.right, d.top + rec.native)
                    callRect(s, "setFrame", Rect(f))
                    callRect(s, "setVisibleFrame", Rect(f))
                    runCatching { Rt.callLoose(s, "setVisible", arrayOf<Any?>(java.lang.Boolean.TRUE)) }
                    hasStatusBar = true
                    changed = true
                }
                WindowInsets.Type.displayCutout() -> {
                    if (removeSource(copy, s)) changed = true
                }
            }
        }
        if (!hasStatusBar) return if (changed) copy else null
        callRect(copy, "setDisplayFrame", d)
        SLog.r("FlymeWin-top", "FlymeWin: top tb=" + rec.bounds.top + " frame=" + d.top +
            " shift=" + rec.shift + " native=" + rec.native, 500L)
        return copy
    }

    /**
     * 不读 inset、自己画状态栏的 app（通达信等）只能靠把 app 表面整体上移。
     * 上移量 = 原生状态栏高度 - keep；同时 insets 那边把 source 补齐，避免吃 inset 的 app 被移两次。
     */
    /** `oupao_flyme_win` 缓存：这些钩子在每个窗口的每帧/每个 inset 查询里都会问一遍 Cfg（probe + 文件 stat）。 */
    @Volatile
    private var flymeWinAt = 0L
    @Volatile
    private var flymeWinVal = false

    private fun flymeWinOn(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if ((now - flymeWinAt) < 1000L) {
            return flymeWinVal
        }
        val v = runCatching { Cfg.flymeWin() }.getOrDefault(false)
        flymeWinVal = v
        flymeWinAt = now
        return v
    }

    private fun onSetFrames(p: XMP) {
        if (!flymeWinOn()) {
            if (recByWin.isNotEmpty()) recByWin.clear()
            return
        }
        val win = p.thisObject ?: return
        if (!isBaseAppWindow(win)) return
        val task = taskOf(win) ?: return
        val tb = boundsOf(task) ?: return
        val frames = p.args.getOrNull(0) ?: return
        // ★ 4053：全屏态（含「下拉小白条转全屏」的过渡：ROM 先把 zoomState 置 0、
        //   bounds 还是小窗）一律不再上移。否则最后几帧写进去的上移帧会被带进全屏，
        //   表现就是全屏后整体显示区域被上移、底部留黑。
        //   已经写进去的上移帧在这里主动还原（只动我们记录过的窗口）。
        if (fullscreenState(task)) {
            val fr0 = rectField(frames, "frame")
            SLog.r("FlymeWin-full", "setFrames full z=" + zoomStateOf(task) + " tb=" + tb +
                    " fr=" + fr0 + " rec=" + (recByWin[win] != null), 500L)
            restoreFullscreenFrame(win, task, tb, frames, p)
            return
        }
        if (!smallBounds(task)) {
            // 不删记录：窗口只是这一帧不合格（过渡/无 task），删了后续 inset 读取会整段退回原生 → 闪。
            // 记录里的 frame 与真实 frame 不等时 patchInsets 自己会放行，不会误补。
            return
        }
        val fr = rectField(frames, "frame") ?: return
        val native = statusBarHOf(win, tb.height() / 3)
        val tid = Win.taskId(task)
        val keep = if (keepDots()) dp(KEEP_TOP_DP.toFloat()) else 0
        val shift = native - keep
        if (shift <= 0) {
            recByWin.remove(win)
            return
        }
        val geoOk = fr.left == tb.left && fr.right == tb.right && fr.bottom == tb.bottom &&
            fr.top >= tb.top - native && fr.top <= tb.top + native
        if (!geoOk) {
            // 应用内返回/转场帧：沿用上一次位移做相对上移，避免短暂闪回原生。
            // 没记录（新开窗）或迷你/贴边不处理。
            // ⚠️ 不要再用 `tb != rec.bounds` 拦：松手/回弹时 bounds 先变、frame 后建，
            // 一拦就不写记录，紧接着的 insets 读取必然 mismatch → 内容下移 93px 闪一下。
            val rec = recByWin[win] ?: return
            if (!normalTask(task)) return
            val prev = rec.shift
            // 幂等：这一帧的 top 已经在上移位置时不要再减，否则会“移两次”，下一帧回正就抖一下。
            if (fr.top <= tb.top - prev + dp(2f)) {
                // 已经是上移后的帧：记录跟这一帧对齐，避免它比真实 frame 旧一截
                recByWin[win] = Rec(Rect(tb), Rect(fr), native)
                return
            }
            val copy = copyFrames(frames) ?: return
            val f = rectField(copy, "frame") ?: return
            val nTop = f.top - prev
            f.top = nTop
            for (name in arrayOf("parentFrame", "displayFrame", "attachedFrame")) {
                val r = rectField(copy, name)
                if (r != null && r.top > nTop) r.top = nTop
            }
            p.args[0] = copy
            // 记录必须跟着这次真正交给 WMS 的 frame 走，否则下一次 inset 校验会拿旧 frame 比对失败
            recByWin[win] = Rec(Rect(tb), Rect(f), native)
            SLog.r("FlymeWin-frame", "FlymeWin: frame shift(transition) tid=" + tid +
                " top=" + fr.top + "->" + nTop, 1000L)
            return
        }
        val b = Rect(tb)
        val d = Rect(fr.left, fr.top, fr.right, fr.bottom)
        d.top = b.top - shift
        val newTop = d.top
        if (fr.top != newTop) {
            val copy = copyFrames(frames) ?: return
            val f = rectField(copy, "frame") ?: return
            f.top = newTop
            for (name in arrayOf("parentFrame", "displayFrame", "attachedFrame")) {
                val r = rectField(copy, name)
                if (r != null && r.top > newTop) r.top = newTop
            }
            p.args[0] = copy
            SLog.r("FlymeWin-frame", "FlymeWin: frame shift tid=" + tid +
                " native=" + native + " keep=" + keep + " top=" + fr.top + "->" + newTop, 1000L)
        }
        recByWin[win] = Rec(b, d, native)
    }

    // ==================== 闸门 ====================

    /**
     * frame 位移对正常小窗和迷你/贴边都生效（常量位移，不做逐帧动画）。
     * 迷你窗只是同一份布局被缩放，同一个 shift 在迷你里同样能去掉 app 自己的状态栏；
     * 而且 setFrames 只动表面、不触发 app relayout，滚动位置不会被重置。
     */
    private fun frameTask(win: Any?): Any? {
        if (win == null) return null
        if (!isBaseAppWindow(win)) return null
        val task = taskOf(win) ?: return null
        if (!smallBounds(task)) return null
        return task
    }

    /**
     * 4053：全屏/正在转全屏的 task。
     *
     * `zoomState==0` 是 ROM 的权威全屏态；转全屏过渡里它比 bounds 更早变 0
     * （日志：z=0 时 tb 还是 343）。拿不到 zoomState（反射失败）时只看几何。
     */
    private fun fullscreenState(task: Any?): Boolean {
        if (zoomStateOf(task) == 0) return true
        return fullscreenTask(task)
    }

    /** 几何兜底：铺满屏幕（允许不含导航栏，高度少 160px 以内都算） */
    private fun fullscreenTask(task: Any?): Boolean {
        val tb = boundsOf(task) ?: return false
        val scr = screen() ?: return false
        return tb.left <= 8 && tb.top <= 8 &&
                tb.width() >= scr.width() - 8 &&
                tb.height() >= scr.height() - 160
    }

    /** ROM 的 zoomState；拿不到返回 null（不要和真实的 0=全屏 混为一谈） */
    private fun zoomStateOf(task: Any?): Int? {
        if (task == null) return null
        val w = runCatching { Rt.callNoArg(task, "getWrapper") }.getOrNull() ?: return null
        val ext = runCatching { Rt.callNoArg(w, "getExtImpl") }.getOrNull() ?: return null
        val v = runCatching { Rt.callNoArg(ext, "getFlexibleZoomState") }.getOrNull()
                ?: runCatching { Rt.get(ext, "mFlexibleZoomState") }.getOrNull()
        return (v as? Number)?.toInt()
    }

    /**
     * 4053：全屏帧上把之前的上移还原掉。
     *
     * 只处理 `recByWin` 里记录过的窗口（确实被我们上移过），且只在 frame 顶边
     * 还高于 task 顶边时动手；原生全屏帧本来就相等，不会碰。
     */
    private fun restoreFullscreenFrame(win: Any, task: Any, tb: Rect, frames: Any, p: XMP) {
        val rec = recByWin.remove(win) ?: return
        val fr = rectField(frames, "frame") ?: return
        // 4153：⚠️ 坐标比较写反的确定性 bug —— 3978/4053 都漏了，所以两次修复都会复现。
        //   小窗上移值 rec.shifted.top 是在【旧坐标系】(tb.top=259) 里算的（frame 顶 124）。
        //   转全屏后 tb.top 变成 0，上移残留帧 fr.top=124 反而 ">= tb.top(0)"，
        //   旧条件 `fr.top >= tb.top` 把它误判成"原生全屏帧"直接 return，记录还被上面 remove 了
        //   → 没人还原，内容卡在上移位置、底部空一截。
        //   正确判据：fr.top == rec.shifted.top（确认是我们上移过的帧）且 fr.top > tb.top
        //   （顶边还在 task 顶边之下 = 上移残留）才还原；原生全屏帧 top<=tb.top 不碰。
        if (fr.top != rec.shifted.top || fr.top <= tb.top) return
        val copy = copyFrames(frames) ?: return
        val f = rectField(copy, "frame") ?: return
        f.top = tb.top
        for (name in arrayOf("parentFrame", "displayFrame", "attachedFrame")) {
            val r = rectField(copy, name)
            // 4153：同理，上移残留时这些 frame 的 top 也 > tb.top（旧坐标里被压到 124），
            //   旧条件 `r.top < tb.top` 永远不会命中 → 拉不回来。改成 > 才对。
            if (r != null && r.top > tb.top) r.top = tb.top
        }
        p.args[0] = copy
        SLog.r("FlymeWin-full", "FlymeWin: 全屏还原 top=" + fr.top + "->" + tb.top +
                " tid=" + Win.taskId(task), 500L)
    }

    /** 正常小窗（排除迷你/ready/贴边）：这些状态改 inset 会让 app 重新布局 */
    private fun normalTask(task: Any?): Boolean {
        if (!smallBounds(task)) return false
        val z = Win.zoomState(task)
        return z != 2 && z != 3 && z != 4
    }

    /** 只按几何判定：正常小窗和迷你/贴边都算 */
    private fun smallBounds(task: Any?): Boolean {
        if (task == null) return false
        val tb = boundsOf(task) ?: return false
        val scr = screen() ?: return false
        if (tb.width() <= 0 || tb.height() <= 0) return false
        // 放大回全屏的过渡帧 bounds 已经铺满屏幕：绝不能动
        if (tb.width() >= scr.width() - 8 && tb.height() >= scr.height() - 8) return false
        return tb.width() < scr.width() - 80 || tb.height() < scr.height() - 80
    }

    private fun isBaseAppWindow(win: Any?): Boolean {
        val lp = Rt.get(win, "mAttrs") as? WindowManager.LayoutParams ?: return false
        if (lp.type != WindowManager.LayoutParams.TYPE_BASE_APPLICATION ||
            lp.width != WindowManager.LayoutParams.MATCH_PARENT ||
            lp.height != WindowManager.LayoutParams.MATCH_PARENT
        ) return false
        // FreeShift 口径的资格闸门：**全屏覆盖层不搬**。
        // 微信点开图片是同 task 里的另一个窗口（ImageGalleryUI），它也满足 type/尺寸，
        // 但它自己请求隐藏状态栏 / 带 FULLSCREEN 类 flag；再给它上移 93px 就会把顶部内容挤出窗口。
        if ((lp.flags and 0x4400) != 0) return false
        val visible = runCatching {
            Rt.callLoose(win, "isRequestedVisible", arrayOf<Any?>(WindowInsets.Type.statusBars()))
        }.getOrNull()
        // 只有明确返回 false 才排除；反射拿不到时按原逻辑放行，避免误伤
        if (visible is Boolean && !visible) return false
        return true
    }

    private fun taskOf(win: Any?): Any? {
        val t = runCatching { Rt.callNoArg(win, "getTask") }.getOrNull()
        return t ?: Rt.get(win, "mTask")
    }

    private fun boundsOf(task: Any?): Rect? {
        val b = runCatching { Rt.callNoArg(task, "getBounds") }.getOrNull() ?: Rt.get(task, "mBounds")
        return b as? Rect
    }

    private fun screen(): Rect? {
        val now = android.os.SystemClock.uptimeMillis()
        if (scrW > 0 && scrH > 0 && now - scrAt < 1000L) return Rect(0, 0, scrW, scrH)
        val c: Context = Cfg.sysContext() ?: return if (scrW > 0) Rect(0, 0, scrW, scrH) else null
        return runCatching {
            val wm = c.getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val p = Point()
            wm.defaultDisplay.getRealSize(p)
            if (p.x > 0 && p.y > 0) {
                scrW = p.x
                scrH = p.y
                scrAt = now
                Rect(0, 0, p.x, p.y)
            } else null
        }.getOrNull()
    }

    private fun dp(v: Float): Int {
        val d = runCatching {
            Cfg.sysContext()?.resources?.displayMetrics?.density
        }.getOrNull() ?: FALLBACK_DENSITY
        return Math.max(1, Math.round(v * d))
    }

    // ==================== InsetsState / InsetsSource 反射 ====================

    private fun sources(st: Any): List<Any> {
        val n = (runCatching { Rt.callNoArg(st, "sourceSize") }.getOrNull() as? Number)?.toInt() ?: return emptyList()
        val out = ArrayList<Any>(n)
        for (i in 0 until n) {
            val s = runCatching { Rt.callLoose(st, "sourceAt", arrayOf<Any?>(i)) }.getOrNull() ?: continue
            out.add(s)
        }
        return out
    }

    private fun typeOf(source: Any?): Int =
        (runCatching { Rt.callNoArg(source, "getType") }.getOrNull() as? Number)?.toInt() ?: -1

    /** 诊断用：当前 InsetsState 里 statusBars 源的 frame（全屏态判断 inset 是否还是 0） */
    private fun statusBarFrame(state: Any?): Rect? {
        if (state == null) return null
        for (s in sources(state)) {
            if (typeOf(s) != WindowInsets.Type.statusBars()) continue
            return runCatching { Rt.callNoArg(s, "getFrame") }.getOrNull() as? Rect
        }
        return null
    }

    private fun copyState(st: Any): Any? {
        return runCatching {
            for (c in st.javaClass.declaredConstructors) {
                val ps = c.parameterTypes
                if (ps.size == 2 && ps[0] == st.javaClass && ps[1] == Boolean::class.javaPrimitiveType) {
                    c.isAccessible = true
                    return@runCatching c.newInstance(st, true)
                }
            }
            for (c in st.javaClass.declaredConstructors) {
                val ps = c.parameterTypes
                if (ps.size == 1 && ps[0] == st.javaClass) {
                    c.isAccessible = true
                    return@runCatching c.newInstance(st)
                }
            }
            null
        }.getOrNull()
    }

    /** removeSource 有 (InsetsSource) 和 (int) 两个重载，必须按参数类型分 */
    private fun removeSource(st: Any, source: Any): Boolean {
        return runCatching {
            val id = (runCatching { Rt.callNoArg(source, "getId") }.getOrNull() as? Number)?.toInt()
            for (m in st.javaClass.declaredMethods) {
                if (m.name != "removeSource" || m.parameterTypes.size != 1) continue
                m.isAccessible = true
                val p = m.parameterTypes[0]
                if (p == Integer.TYPE) {
                    if (id == null) continue
                    m.invoke(st, id)
                    return@runCatching true
                }
                if (p.isInstance(source)) {
                    m.invoke(st, source)
                    return@runCatching true
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun callRect(target: Any?, name: String, r: Rect) {
        runCatching { Rt.callLoose(target, name, arrayOf<Any?>(r)) }
    }

    private fun rectField(obj: Any?, name: String): Rect? {
        val v = runCatching { Rt.get(obj, name) }.getOrNull()
        return v as? Rect
    }

    /** WindowState.mWindowFrames.mFrame：ROM 最终采用的客户端 frame（FreeShift 用它做一致性校验） */
    private fun appliedFrame(win: Any?): Rect? {
        val wf = runCatching { Rt.get(win, "mWindowFrames") }.getOrNull() ?: return null
        return rectField(wf, "mFrame")
    }

    private fun copyFrames(frames: Any): Any? {
        return runCatching {
            val c = frames.javaClass.getDeclaredConstructor(frames.javaClass)
            c.isAccessible = true
            c.newInstance(frames)
        }.getOrNull()
    }

    /**
     * 这一帧真正生效的状态栏高度（FreeShift 口径：读窗口自己的 `getInsetsState(false)`，
     * 取 statusBars 源的最大高度），拿不到或明显不合理时退回资源值。
     * 用资源常量在横屏/无状态栏场景会多算一段，直接用真实状态最稳。
     */
    private fun statusBarHOf(win: Any, limit: Int): Int {
        val h = runCatching {
            val cls = wsCls ?: return@runCatching 0
            val m = Rt.methodByName(cls, "getInsetsState", 1) ?: return@runCatching 0
            reading.set(true)
            val st = try {
                m.invoke(win, java.lang.Boolean.FALSE)
            } finally {
                reading.remove()
            } ?: return@runCatching 0
            var hh = 0
            for (s in sources(st)) {
                if (typeOf(s) != WindowInsets.Type.statusBars()) continue
                val r = runCatching { Rt.callNoArg(s, "getFrame") }.getOrNull() as? Rect ?: continue
                if (r.height() > hh) hh = r.height()
            }
            hh
        }.getOrDefault(0)
        if (h > 0 && (limit <= 0 || h < limit)) return h
        return statusBarH()
    }

    /** 原生状态栏高度（本机 135px）；拿不到就按 38.6dp 兜底 */
    private fun statusBarH(): Int {
        if (statusBarPx > 0) return statusBarPx
        val c = Cfg.sysContext()
        if (c != null) {
            val id = runCatching {
                c.resources.getIdentifier("status_bar_height", "dimen", "android")
            }.getOrDefault(0)
            if (id > 0) {
                val v = runCatching { c.resources.getDimensionPixelSize(id) }.getOrDefault(0)
                if (v > 0) {
                    statusBarPx = v
                    return v
                }
            }
        }
        val v = dp(38.6f)
        statusBarPx = v
        return v
    }
}
