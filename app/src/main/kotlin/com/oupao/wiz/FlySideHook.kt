package com.oupao.wiz

import android.content.Context
import android.util.Log
import android.view.MotionEvent

/**
 * SystemUI 侧：**仲裁 + 旁听** ColorOS 的侧滑／角落手势检测器。
 *
 * 关键点（4248）：
 *  ColorOS 17 的侧滑返回由
 *  `com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector`
 *  这条链决定（FreeShift 也是挂这个类的 `onMotionEventImpl`）。它的输入区覆盖左右边带
 *  （本机实测边带约 67px），而我们的角区从屏幕最边缘一直算到 1.7×半径（约 187px）——
 *  两者在**最外侧那 67px** 重叠。
 *
 *  结果就是：从屏幕最边缘／圆角外向内划时，侧滑返回检测器先认领整条流 → 我们的角区
 *  拿不到手势 → 呼不出；而稍微靠内（边带以外）的部分又能呼出。桌面上返回手势不走这条
 *  检测器，所以桌面一直是正常的 —— 和用户反馈的现象完全对上。
 *
 *  以前 BackGate 挂的是 `DisplayBackGestureHandlerImpl` / `EdgeBackGestureHandler`，
 *  这两个类在 C17 上已经不在事件链上（日志里 BackGate 一条 DOWN 都没打印过），等于没生效。
 *
 * 做法（照 FreeShift 的仲裁思路，但更保守）：
 *  按下点落在角区时，这条手势在检测器里**整条不处理**（DOWN/MOVE/UP/CANCEL 全部
 *  returnEarly）。只有角区里的手势会被抑制，别处／边带中段的返回手势完全不受影响，
 *  也不会像 2712 那样把普通点击顶掉（我们只在 before 阶段跳过原方法，不注入任何事件）。
 *
 * 另外保留原有的"只读旁听"，把事件喂给 [FlyFanH]（这条在 system_server 侧通常是 no-op，
 * 真正画菜单的是 FlyFanBr）。
 */
object FlySideHook {

    private const val TAG = "OupaoFlySide"

    private const val CLS = "com.oplus.systemui.navigationbar.gesture.sidegesture.SideGestureDetector"

    @Volatile
    private var done = false

    @Volatile
    private var lastLog = 0L

    @Volatile
    private var downIn = false

    /** 4248：当前这条手势是否要对侧滑检测器"整条不处理" */
    @Volatile
    private var suppress = false

    @JvmStatic
    fun install(cl: ClassLoader?) {
        if (done) return
        val loader = cl ?: runCatching { FlySideHook::class.java.classLoader }.getOrNull()
        val cls = runCatching { Class.forName(CLS, false, loader) }.getOrNull()
        if (cls == null) {
            SLog.i("FlySideHook: 找不到 SideGestureDetector，跳过（侧滑仲裁不可用）")
            return
        }
        var n = 0
        for (m in cls.declaredMethods) {
            val ps = m.parameterTypes
            if (ps.isEmpty() || ps[0] != MotionEvent::class.java) continue
            if (XBridge.hookMethod(m, Watch(m)) != null) n++
        }
        done = n > 0
        SLog.i("FlySideHook: 已挂 " + n + " 个方法（侧滑仲裁 + 旁听）")
    }

    /**
     * 角区判定：只看几何（sys.oupao.fly.r / .lr 这份真理），不再看 Cfg/输入法/游戏门禁。
     *
     * 4249：上一版这里用了 Cfg.flyMaster() / Hooks.imeShown() / Hooks.gameBlock()，
     *   而 SystemUI 进程里这几个判定不可靠（Cfg 走 remote prefs、imeShown 依赖 WMS 侧状态），
     *   实测日志里一条抑制都没有 → 等于没生效。功能开没开由 sys.oupao.fly.lr 决定就够了：
     *   功能关掉时它是 0，这里自然不抑制。
     */
    private fun inCorner(ev: MotionEvent): Boolean {
        return try {
            val r = FlyS.radiusNow()
            val lr = FlyS.lrNow()
            if (r <= 0 || lr == 0) {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    SLog.r("r-sidegate0", "FlySideHook: 几何为空 r=" + r + " lr=" + lr, 5000L)
                }
                return false
            }
            val dm = android.content.res.Resources.getSystem().displayMetrics
            val w = dm.widthPixels.toFloat()
            val h = dm.heightPixels.toFloat()
            val sd = FlyGeom.side(ev.rawX, ev.rawY, w, h, r.toFloat(), lr)
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                SLog.r(
                    "r-sidegate-geo",
                    "FlySideHook: DOWN " + ev.rawX.toInt() + "," + ev.rawY.toInt() +
                        " wh=" + w.toInt() + "x" + h.toInt() + " r=" + r + " lr=" + lr +
                        " side=" + sd,
                    300L
                )
            }
            sd != FlyGeom.SIDE_NONE
        } catch (t: Throwable) {
            SLog.e("FlySideHook: inCorner 异常", t)
            false
        }
    }

    private class Watch(private val m: java.lang.reflect.Method) : XMH() {

        override fun beforeHookedMethod(param: XMP) {
            try {
                val ev = param.args.getOrNull(0) as? MotionEvent ?: return
                val a = ev.actionMasked
                if (a == MotionEvent.ACTION_DOWN) {
                    suppress = inCorner(ev)
                    if (suppress) {
                        SLog.r(
                            "r-sidegate",
                            "FlySideHook: 角区 DOWN → 侧滑检测器整条不处理 " +
                                ev.rawX.toInt() + "," + ev.rawY.toInt(),
                            300L
                        )
                    }
                }
                if (!suppress) return
                if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) suppress = false
                when (m.returnType) {
                    Void.TYPE -> param.setResult(null)
                    java.lang.Boolean.TYPE -> param.setResult(false)
                    java.lang.Integer.TYPE -> param.setResult(0)
                    else -> return
                }
            } catch (_: Throwable) {
            }
        }

        override fun afterHookedMethod(param: XMP) {
            try {
                val ev = param.args.getOrNull(0) as? MotionEvent ?: return
                val ctx = param.thisObject as? Context
                feed(ev, ctx)
            } catch (_: Throwable) {
            }
        }
    }

    private fun feed(ev: MotionEvent, ctx: Context?) {
        // 2912：拿到 SystemUI 的 Context 就把「小白条隐藏」广播注册上（只注册一次）
        runCatching { NavPill.registerWith(ctx) }
        val x = ev.rawX
        val y = ev.rawY
        // 3436 探针：SystemUI 侧这条手势流收到了哪些 action（桌面上 UP 丢失时对照用）
        logOnce("ev a=" + ev.actionMasked + " x=" + x.toInt() + " y=" + y.toInt() + " in=" + downIn)
        val lr = FlyState.lr()
        val r = FlyState.radius()
        if (lr == 0 || r <= 0) return
        val dm = ctx?.resources?.displayMetrics
        val w = dm?.widthPixels?.toFloat() ?: return
        val h = dm?.heightPixels?.toFloat() ?: return
        val side = FlyGeom.side(x, y, w, h, r.toFloat(), lr)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downIn = side != FlyGeom.SIDE_NONE
                if (downIn) {
                    FlyFanH.show(ctx, side)
                    FlyFanH.move(x, y, false)
                    logOnce("down x=" + x.toInt() + " y=" + y.toInt() + " side=" + side)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (downIn && FlyFanH.alive()) FlyFanH.move(x, y, FlyFanH.progressOf(x, y) >= 0.999f)
            }
            MotionEvent.ACTION_UP -> {
                if (downIn && FlyFanH.alive()) {
                    // 3436：和 FlyFanBr 的 UP 分支对齐 ——
                    //   划满且选中了 → 启动；否则按「未选应用时松手收起」开关决定收起还是停留。
                    if (FlyFanH.progressOf(x, y) >= 0.999f && FlyFanH.sel() >= 0) {
                        FlyFanH.release()
                    } else if (FlyFanH.staying()) {
                        // 3438：已经停住 → 这一下是点击，别再 stay()（会把选中重置）
                    } else {
                        val stayOff = runCatching { Cfg.flyStayOff() }.getOrDefault(false)
                        if (stayOff) FlyFanH.hide() else FlyFanH.stay()
                    }
                }
                downIn = false
            }
            MotionEvent.ACTION_CANCEL -> {
                downIn = false
                FlyFanH.hide()
            }
        }
    }

    private fun logOnce(msg: String) {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastLog < 300L) return
        lastLog = now
        log(msg)
    }

    private fun log(msg: String) {
        try {
            Log.i(TAG, msg)
        } catch (_: Throwable) {
        }
    }
}
