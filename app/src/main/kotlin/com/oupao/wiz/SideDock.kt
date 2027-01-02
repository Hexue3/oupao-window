package com.oupao.wiz

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.view.View

/**
 * 「呼出侧边栏中转站」—— 跑在 **com.coloros.smartsidebar** 进程里。
 *
 * ## 为什么必须在这个进程里做
 *
 * 中转站（TransferDock）不是独立 Activity，它是侧边栏面板里的一个页面：
 * ```
 * UserPanelView.toShowTransferPanelOrDialog(Z)
 *   └─ UserListPanel.enterTransferDockPanel(Z, cb)
 *        └─ UserListPanel.showTransferDock()Z
 * ```
 * 面板视图只活在侧边栏的 UI 进程里，外面（system_server / 我们 App）没有任何
 * Intent 能打开它 —— 实测 `TransferDockReceiveActivity`（唯一导出的中转站组件）
 * 是「接收分享」用的，空 Intent 启动会立刻自己结束。
 * 也没有任何 exported 的 action 能显示面板（`oplus.intent.action.EDGEPANEL_TRANSFER_DOCK`
 * 打开的是**设置页**）。
 *
 * 所以：在本进程里挂住 `UserPanelView` 实例，需要时反射调
 * `toShowTransferPanelOrDialog(true)`。
 *
 * ## 触发通道
 *
 * 广播 `com.oupao.wiz.DOCK`（扇形菜单 / adb 自测都发这个）。
 * 面板实例是在 `onAttachedToWindow` 时捕获的 —— 那时才拿得到侧边栏自己的 Context。
 */
object SideDock {

    const val ACTION = "io.github.hexue3.oupao.DOCK"

    /** 3221：按 alias 调 ROM 自己的 PageRoutUtils.startSysTool(bean) 启动工具 */
    const val ACTION_TOOLRUN = "io.github.hexue3.oupao.TOOLRUN"

    /** 3291：模块 App 拨动「屏蔽侧边栏」开关时发过来，立刻同步拦截/还原（替代 1.5s 常驻轮询） */
    const val ACTION_GATE = "io.github.hexue3.oupao.SIDEBAR_GATE"

    private const val CLS_PANEL = "com.oplus.smartsidebar.panelview.edgepanel.mainpanel.UserPanelView"
    private const val CLS_MAIN = "com.oplus.smartsidebar.panelview.edgepanel.PanelMainView"

    @Volatile private var panel: Any? = null
    @Volatile private var main: Any? = null
    @Volatile private var showPanel: java.lang.reflect.Method? = null
    @Volatile private var show: java.lang.reflect.Method? = null
    @Volatile private var ctx: Context? = null
    @Volatile private var rxDone = false
    @Volatile private var installed = false

    /** 3201：侧边栏注册手势区时抓到的 manager / observer（摘除注册用） */
    @Volatile private var gmmInst: Any? = null
    @Volatile private var gmmObs: Any? = null

    /** 3212：屏蔽期间被动过的悬浮条窗口（关掉开关时要还原），以及还原看门狗 */
    @Volatile private var floatBarView: android.view.View? = null
    @Volatile private var floatBarLp: android.view.WindowManager.LayoutParams? = null
    @Volatile private var floatBarFlags = 0
    @Volatile private var floatBarAlpha = 1f
    @Volatile private var restoreWatcher: Runnable? = null
    /** 3214：当前是否处于"已拦"状态（配合看门狗做双向同步） */
    @Volatile private var applied = false

    /** install 时的 ClassLoader，后置的动态类加载要用 */
    @Volatile private var clRef: ClassLoader? = null

    /** 3212：关掉"屏蔽侧边栏"后，把悬浮条还原 + 重新注册手势区（否则必须去系统设置里开关一遍） */
    private fun restoreSwipe() {
        runCatching {
            val v = floatBarView
            val lp = floatBarLp
            if (v != null && lp != null) {
                lp.flags = floatBarFlags
                lp.alpha = floatBarAlpha
                val wm = v.context.getSystemService(android.content.Context.WINDOW_SERVICE)
                    as? android.view.WindowManager
                wm?.updateViewLayout(v, lp)
                SLog.i("SideDock: 已还原侧边栏悬浮条（可见/可触摸）")
            }
        }.onFailure { SLog.e("SideDock: 还原悬浮条失败", it) }
        // 屏蔽期间我们把 registerRegionInputEvent 拦掉了，这里补一次注册
        runCatching {
            val cl = clRef
            val iu = Class.forName("com.oplus.smartsidebar.utils.InputUtils", false, cl)
            // 4785：这版 ROM 的重新注册入口是无参的 InputUtils.n()（内部 registerRegionInputEvent，
            //   name="sidebar", id=0x10000001, RectF(InputUtils.b)）。旧代码找的 m() 在 17.11.4
            //   只有 m(String)（写 sidebar_scene_region），没有无参 m → 一直 NoSuchMethodException，
            //   关开关后手势区永远回不来。旧 ROM 若还有无参 m 则回退。
            val mm = runCatching { iu.getDeclaredMethod("n") }.getOrNull()
                ?: iu.getDeclaredMethod("m")
            mm.isAccessible = true
            mm.invoke(null)
            SLog.i("SideDock: 已重新注册侧边栏手势区（可滑动呼出）")
        }.onFailure { SLog.e("SideDock: 重新注册手势区失败", it) }
    }

    /** 本地同步一次开关状态（看门狗和 3291 的广播共用） */
    private fun syncGateOnce() {
        val allow = swipeAllowed()
        if (allow && applied) {
            restoreSwipe()
            applied = false
        } else if (!allow && !applied && floatBarView != null) {
            applyBlock()
            applied = true
        }
    }

    private fun stopRestoreWatch() {
        restoreWatcher?.let { Handler(Looper.getMainLooper()).removeCallbacks(it) }
        restoreWatcher = null
    }

    /**
     * 3212/3214：看门狗。
     *
     * 3291：**开关关闭（或还没有悬浮条可拦）时不再空转**。
     * 以前一旦启动就每 1.5s 跑一辈子；现在：
     *  - 屏蔽中（!allow）且确实有东西要拦 → 保持 1.5s 兜底；
     *  - 开关关闭 / 还没捕获到悬浮条 → 停掉，等 ACTION_GATE 广播或 addView hook 再启动。
     */
    private fun startRestoreWatch() {
        if (restoreWatcher != null) return
        val h = Handler(Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() {
                syncGateOnce()
                val allow = swipeAllowed()
                if (!allow && (applied || floatBarView != null)) {
                    h.postDelayed(this, 1500L)
                } else {
                    restoreWatcher = null
                }
            }
        }
        restoreWatcher = r
        h.postDelayed(r, 1500L)
    }

    /** 3214：运行中把开关打开时，立即重新拦（悬浮条隐藏 + 注销手势区） */
    private fun applyBlock() {
        runCatching {
            val v = floatBarView
            val lp = floatBarLp
            if (v != null && lp != null) {
                lp.flags = lp.flags or
                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                lp.alpha = 0f
                val wm = v.context.getSystemService(android.content.Context.WINDOW_SERVICE)
                    as? android.view.WindowManager
                wm?.updateViewLayout(v, lp)
            }
            SLog.i("SideDock: 开关打开 → 悬浮条再次隐藏")
        }.onFailure { SLog.e("SideDock: applyBlock 悬浮条失败", it) }
        runCatching {
            Rt.callLoose(gmmInst, "unregisterRegionInputEvent", arrayOf(gmmObs))
            SLog.i("SideDock: 开关打开 → 注销侧边栏手势区")
        }.onFailure { SLog.e("SideDock: applyBlock 注销手势区失败", it) }
    }

    /** 我们自己正在展开面板（放行用；拦滑动时判断） */
    @Volatile private var selfShow = false

    @JvmStatic
    fun install(cl: ClassLoader?) {
        if (installed) return
        installed = true
        clRef = cl
        // 先把广播注册上：在 :ui 进程一起来就注册（不能等 UserPanelView 构造出来才注册——
        // 重启后第一次点工具中转站时面板还没建，广播没人收就会直接丢）
        if (isSidebarUiProcess()) {
            runCatching {
                val ac = appCtx()
                if (ac != null && ctx == null) ctx = ac
                register()
            }.onFailure { android.util.Log.i("oupao", "SideDock: 提前注册广播异常 " + it) }
            // 再延后补一次（进程刚启动 Application 未就绪时）
            Handler(Looper.getMainLooper()).postDelayed({ register() }, 1500L)
        }
        runCatching {
            val c = Rt.cls(cl, CLS_PANEL)
            if (c == null) {
                SLog.i("SideDock: 类未找到 $CLS_PANEL")
                return
            }
            // 呼出方法：toShowTransferPanelOrDialog(boolean)
            show = c.declaredMethods.firstOrNull {
                it.name == "toShowTransferPanelOrDialog" &&
                    it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == java.lang.Boolean.TYPE
            }?.also { it.isAccessible = true }
            if (show == null) SLog.i("SideDock: 方法未找到 toShowTransferPanelOrDialog(Z)")

            // 捕获实例 + Context。
            // ⚠️ 不要挂 onAttachedToWindow：它声明在 View 上，一挂就是**所有 View**都会命中
            //    （实测抓到的是 PanelMainView / FloatBarMainView → 反射调用抛
            //     IllegalArgumentException: Expected receiver of type UserPanelView）。
            //    这里只挂 UserPanelView **自己声明**的无参方法 + 它的构造方法，并做 isInstance 过滤。
            val capture = object : XMH() {
                override fun beforeHookedMethod(param: XMP) = grab(param.thisObject, c)
                override fun afterHookedMethod(param: XMP) = grab(param.thisObject, c)
            }
            var n = 0
            for (m in c.declaredMethods) {
                if (java.lang.reflect.Modifier.isStatic(m.modifiers)) continue
                if (m.parameterTypes.isNotEmpty()) continue
                if (m.name == "onAttachedToWindow") continue
                m.isAccessible = true
                if (XBridge.hookMethod(m, capture) != null) n++
            }
            runCatching {
                c.declaredConstructors.forEach { ctor ->
                    ctor.isAccessible = true
                    if (XBridge.hookMethod(ctor, capture) != null) n++
                }
            }
            SLog.i("SideDock: 已挂捕获点 " + n + " 个 show=" + (show != null))
            installTransferDockHooks(cl)

            // 面板容器 PanelMainView：开机后第一次呼出时，面板窗口还没建出来，
            // 只切页面是没用的（实测：调用了但屏幕无变化）。先让它把面板展开。
            val mc = Rt.cls(cl, CLS_MAIN)
            if (mc == null) {
                SLog.i("SideDock: 类未找到 $CLS_MAIN")
            } else {
                showPanel = mc.declaredMethods.firstOrNull {
                    it.name == "showOrDismissPanelByScale\$default"
                }?.also { it.isAccessible = true }
                val capMain = object : XMH() {
                    override fun afterHookedMethod(param: XMP) {
                        val o = param.thisObject ?: return
                        if (mc.isInstance(o) && main == null) {
                            main = o
                            SLog.i("SideDock: 已捕获 PanelMainView showPanel=" + (showPanel != null))
                        }
                    }
                }
                runCatching {
                    mc.declaredConstructors.forEach { ctor ->
                        ctor.isAccessible = true
                        XBridge.hookMethod(ctor, capMain)
                    }
                }

                // ===== 屏蔽「边缘滑动呼出侧边栏」=====
                // showOrDismissPanelByScale 是**手势/缩放**那条展开路径，滑动呼出就走它；
                // 只拦 show=true，收起(false) 一律放行；我们自己 fire() 时置 selfShow 放行。
                // 恢复原样：setprop persist.oupao.sidebar_swipe 1
                val sw = mc.declaredMethods.firstOrNull {
                    it.name == "showOrDismissPanelByScale" &&
                        it.parameterTypes.size == 5 &&
                        it.parameterTypes[0] == java.lang.Boolean.TYPE
                }
                if (sw == null) {
                    SLog.i("SideDock: 未找到 showOrDismissPanelByScale(5参)")
                } else {
                    sw.isAccessible = true
                    val okHook = XBridge.hookMethod(sw, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            val showIt = param.args.getOrNull(0) as? Boolean ?: return
                            if (!showIt) return                 // 收起：放行
                            if (selfShow) return               // 我们自己发起的：放行
                            if (swipeAllowed()) return         // 用户要求恢复滑动：放行
                            param.result = false
                            param.returnEarly = true
                            SLog.i("SideDock: 已拦截滑动呼出侧边栏")
                        }
                    }) != null
                    SLog.i("SideDock: 滑动入口屏蔽 hook=" + okHook)
                }

                // 手势真正走的是这条：UI 进程的 IUiProcessHandler.showScalePanelFromRect(...)
                // （:edgepanel 常驻进程经 binder 调过来）。我们自己的 fire() 不经过它，
                // 所以在这里拦最干净 —— 滑动不弹，扇形菜单照常。
                val hc = Rt.cls(
                    cl,
                    "com.oplus.smartsidebar.panelview.edgepanel.data.viewdatahandlers" +
                        ".ViewDataHandlerImpl\$mUiProcessHandler\$2\$1"
                )
                if (hc == null) {
                    SLog.i("SideDock: 未找到 showScalePanelFromRect 的实现类")
                } else {
                    val sm = hc.declaredMethods.firstOrNull { it.name == "showScalePanelFromRect" }
                    if (sm == null) {
                        SLog.i("SideDock: 未找到 showScalePanelFromRect")
                    } else {
                        sm.isAccessible = true
                        val ok2 = XBridge.hookMethod(sm, object : XMH() {
                            override fun beforeHookedMethod(param: XMP) {
                                val toShow = param.args.getOrNull(2) as? Boolean ?: return
                                if (!toShow) return
                                if (swipeAllowed()) return
                                param.returnEarly = true
                                SLog.i("SideDock: 已拦截 showScalePanelFromRect（滑动呼出）")
                            }
                        }) != null
                        SLog.i("SideDock: showScalePanelFromRect 屏蔽 hook=" + ok2)
                    }
                }

                // ===== 3201：把**边缘手势区**本身让给系统（恢复侧滑返回）=====
                //
                // 侧边栏 APK 里 InputUtils.m() 的原实现是：
                //   com.oplus.smartsidebar.utils.InputUtils.m()
                //     → OplusGestureMonitorManager.getInstance()
                //       .registerRegionInputEvent(observer, "sidebar", 0x10000001, [RectF(InputUtils.b)])
                // 也就是说：侧边栏靠**注册一个边缘手势区域**来抢触摸。只拦"弹出面板"
                // （以前的 showOrDismissPanelByScale / showScalePanelFromRect）时，
                // 触摸已经被这个区域消费掉了，系统自己的"边缘侧滑返回"照样收不到 ——
                // 用户反馈"屏蔽了侧边栏，但这个位置也不能侧滑返回"就是这个原因。
                //
                // 开关打开时干脆**不注册/不更新**这个区域，边缘就还给系统了；
                // 万一注册已经发生（运行中才拨开关），下次它想更新/弹出时顺手 unregister。
                runCatching {
                    val gmm = Rt.cls(cl, "android.os.OplusGestureMonitorManager")
                        ?: Class.forName("android.os.OplusGestureMonitorManager", false, cl)
                    if (gmm == null) {
                        SLog.i("SideDock: 未找到 OplusGestureMonitorManager")
                    } else {
                        for (nm in arrayOf("registerRegionInputEvent", "updateRegionInputEvent")) {
                            val gm = gmm.declaredMethods.firstOrNull {
                                it.name == nm && it.parameterTypes.size == 4
                            } ?: continue
                            gm.isAccessible = true
                            val okG = XBridge.hookMethod(gm, object : XMH() {
                                override fun beforeHookedMethod(param: XMP) {
                                    gmmInst = param.thisObject
                                    gmmObs = param.args.getOrNull(0)
                                    // 3206：**把侧边栏的手势区彻底摘掉** —— 这条注册会让系统的边缘
                                    // 返回区把 sidebar 那一段挖掉（dumpsys input 里可见
                                    // `Remote : tag=sidebar validRegion=[1143,266][1217,796]`，
                                    // GestureMode 排除区正是 [1149,135][1216,266] + [1149,796][1216,2640]），
                                    // 于是那条边既没有侧边栏、也没有系统返回。
                                    // 摘掉之后边缘完全回到系统手里：原生的侧滑返回（带动效）。
                                    if (!swipeAllowed()) {
                                        param.result = false
                                        param.returnEarly = true
                                        runCatching {
                                            Rt.callLoose(gmmInst, "unregisterRegionInputEvent",
                                                arrayOf(gmmObs))
                                        }
                                        SLog.i("SideDock: 已摘除侧边栏手势区（边缘还给系统返回） " + nm)
                                    }
                                }
                            }) != null
                            SLog.i("SideDock: " + nm + " hook=" + okG)
                        }
                    }
                }.onFailure { SLog.e("SideDock: 手势区 hook 失败", it) }

                // 3206：不许侧边栏把占用区写回去（system_server 会把它清成 0 0 0 0）
                runCatching {
                    val pm = android.provider.Settings.Secure::class.java.getMethod(
                        "putString",
                        android.content.ContentResolver::class.java,
                        String::class.java,
                        String::class.java
                    )
                    val okS = XBridge.hookMethod(pm, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            val k = param.args.getOrNull(1) as? String ?: return
                            if (k != "sidebar_scene_region") return
                            if (swipeAllowed()) return
                            param.result = true
                            param.returnEarly = true
                            SLog.i("SideDock: 拒绝侧边栏写回 sidebar_scene_region")
                        }
                    }) != null
                    SLog.i("SideDock: sidebar_scene_region 写入拦截 hook=" + okS)
                }.onFailure { SLog.e("SideDock: region 写入拦截失败", it) }

                // ===== 3209：把侧边栏那条**悬浮条窗口**变成不可触摸/透明 =====
                //
                // 实测：`dumpsys window` 里有一个
                //   Window{.. OplusOSEdgeFloatBar}  package=com.coloros.smartsidebar
                //   frame=[1188,267][1216,795]  ty=2314  fl=NOT_FOCUSABLE NOT_TOUCH_MODAL
                // —— 28px 宽、正好压在右边那条边缘上，且**可触摸**。
                // 这才是"屏蔽了侧边栏，但那条边连返回都不响应"的真凶：
                // 触摸被这个窗口吃掉，系统的边缘返回收不到。
                // 开关打开时把它改成 NOT_TOUCHABLE + 透明（窗口还在，但穿透/看不见）。
                runCatching {
                    val wmi = Class.forName("android.view.WindowManagerImpl", false, cl)
                    var n2 = 0
                    for (nm in arrayOf("addView", "updateViewLayout")) {
                        val wm = wmi.declaredMethods.firstOrNull {
                            it.name == nm && it.parameterTypes.size == 2
                        } ?: continue
                        wm.isAccessible = true
                        val okW = XBridge.hookMethod(wm, object : XMH() {
                            override fun beforeHookedMethod(param: XMP) {
                                // 3217：**这里不能因为"开关是关"就提前 return** ——
                                //   否则"先关后开"时拿不到原始 LP，也没起看门狗，
                                //   开关再打开就没法把悬浮条重新藏起来（贴边失效的老问题）。
                                // 3211：**别把面板本体也当成悬浮条** —— 面板和悬浮条都用 ty=2314，
                                //   之前按 type 一刀切，结果 `ColorOSEdgePanel` 也被改成 alpha=0 +
                                //   NOT_TOUCHABLE → 中转站（侧边栏面板）呼出后完全看不见/点不到。
                                //   现在只认"窄且高"的那个（28x528），并显式排除面板实例。
                                val v = param.args.getOrNull(0)
                                if ((v != null) && (v === panel)) return
                                val lp = param.args.getOrNull(1) as? android.view.WindowManager.LayoutParams
                                    ?: return
                                if (lp.type != 2314) return
                                val narrow = lp.width in 2..48
                                val tall = lp.height >= 200
                                if (!narrow || !tall) return
                                // 3215：**不管开关开还是关，先把原始 LP 记下来**。
                                //   之前只在"屏蔽中"才记，于是"先关后开"时 floatBarView 一直是 null，
                                //   看门狗没法把悬浮条再藏起来 → 那条 28px 又吃掉边缘（用户实测）。
                                if (floatBarView == null) {
                                    floatBarView = v as? android.view.View
                                    floatBarLp = lp
                                    floatBarFlags = lp.flags
                                    floatBarAlpha = lp.alpha
                                    SLog.i("SideDock: 已记录悬浮条 LP alpha=" + floatBarAlpha
                                            + " flags=" + floatBarFlags)
                                    // 3292：悬浮条所在进程（:edgepanel）之前没有 Context，
                                    //   ACTION_GATE 接收器没注册 → 关→开时收不到广播。
                                    //   这里用 View 的 Context 补齐注册。
                                    runCatching {
                                        val vc = (v as? android.view.View)?.context
                                        if (vc != null) {
                                            if (ctx == null) ctx = vc
                                            register()
                                        }
                                    }
                                }
                                if (swipeAllowed()) {
                                    applied = false
                                    startRestoreWatch()
                                    return
                                }
                                lp.flags = lp.flags or
                                    android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                                lp.alpha = 0f
                                SLog.i("SideDock: 悬浮条窗口已改为不可触摸 type=" + lp.type
                                        + " w=" + lp.width + " h=" + lp.height)
                                applied = true
                                startRestoreWatch()
                            }
                        }) != null
                        if (okW) n2++
                    }
                    SLog.i("SideDock: OplusOSEdgeFloatBar 处理 hook=" + n2)
                }.onFailure { SLog.e("SideDock: 悬浮条 hook 失败", it) }

                // 3210：**删掉 3202~3205 那套"观察者→广播→注入返回"**。
                // 边缘已经整个还给系统了（手势区不注册 / 占用区清空 / 悬浮条不可触摸），
                // 系统原生的侧滑返回就够了；再留着这套会出现"偶尔系统返回、偶尔模拟返回"，
                // 甚至一次手势退两层。只保留"面板绝不弹"这一条（下面这个 hook 已在上面
                // 的 showScalePanelFromRect / showOrDismissPanelByScale 里覆盖）。
            }
        }.onFailure { SLog.e("SideDock: install 失败", it) }
    }

    /**
     * 是否允许边缘滑动呼出。
     *
     * 开关：模块界面「FlymeUI」页 → `oupao_sidebar_noswipe`（**默认关 = 不屏蔽**，2799 起）。
     *
     * ## 2830：通道顺序反过来 —— 先读 Settings.Global
     *
     * 以前只能读系统属性 `persist.oupao.sidebar_swipe`，而那个属性**只有 root 能写**
     * （App 用 `su -c setprop`；system_server 侧 `SystemProperties.set` 被 SELinux 拒）。
     * 用户把模块的 root 关掉后：开关能拨、配置也写了，但属性不动
     * → 看着关了，其实还在屏蔽滑动。
     *
     * 现在：App 拨开关 → `push()` 广播 → system_server `Cfg.apply()` 写
     * `Settings.Global["oupao_oupao_sidebar_noswipe"]`（system_server 有写权），
     * 本进程用**自己**的 Context 直接读（读设置不需要权限）。属性只作为 adb/root 覆盖。
     */
    private fun swipeAllowed(): Boolean {
        // 3146：只认权威 prefs（本进程在作用域里，直读同一个存储）；
        // Settings.Global / persist 属性两条老通道已删除（都写不进去过）。
        runCatching { if (Cfg.prefsReady()) return !Cfg.sidebarNoSwipe() }
        // prefs 没接上时退回文件通道（Cfg 内部已按 App 文件 → 系统侧文件取值）
        return !Cfg.sidebarNoSwipe()
    }

    /** 只接受真正的 UserPanelView 实例（其余 View 也会命中同一条 hook） */
    private fun grab(o: Any?, c: Class<*>) {
        if (o == null || panel != null) return
        if (!c.isInstance(o)) return
        panel = o
        SLog.i("SideDock: 已捕获面板实例 " + o.javaClass.name)
        // UserPanelView 不一定是 View（实测拿不到 getContext），优先用本进程的 Application
        val cc = (o as? View)?.context ?: appCtx()
        if (cc != null) {
            ctx = cc
            SLog.i("SideDock: 已拿到侧边栏 Context pkg=" + cc.packageName)
            register()
        } else {
            SLog.i("SideDock: 拿不到 Context，广播未注册")
        }
    }

    /** ActivityThread.currentApplication() —— 本进程的 Application（侧边栏自己的 Context） */
    private fun appCtx(): Context? = runCatching {
        val at = Class.forName("android.app.ActivityThread")
        val cur = at.getMethod("currentActivityThread").invoke(null)
        at.getMethod("currentApplication").invoke(null) as? Context
            ?: (at.getMethod("getApplication").invoke(cur) as? Context)
    }.getOrNull()

    private var receiverObj: BroadcastReceiver? = null
    private var regAttempts = 0

    private fun register() {
        if (rxDone) return
        if (!isSidebarUiProcess()) {
            // :edgepanel 进程不处理中转站，但避免重复注册广播：:edgepanel 不注册本组 action
            return
        }
        // ctx 优先取 Application；Application 还没建好时用 ActivityThread systemContext 兜底，失败后退避重试
        val c = ctx ?: appCtx() ?: systemCtxFallback()
        if (c == null) {
            scheduleRegRetry("ctx=null")
            return
        }
        if (ctx == null) ctx = c
        runCatching {
            val r = receiverObj ?: object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val act = intent?.action
                    if (act == ACTION_TOOLRUN) {
                        val a = intent.getStringExtra("alias")
                        android.util.Log.i("oupao", "SideDock: 收到工具启动请求 alias=" + a)
                        runTool(a)
                        return
                    }
                    if (act == ACTION_GATE) {
                        syncGateOnce()
                        if (!swipeAllowed() && (applied || floatBarView != null)) startRestoreWatch() else stopRestoreWatch()
                        return
                    }
                    if (!isSidebarUiProcess()) return
                    val hasExtra = intent?.hasExtra("fromLeft") == true
                    val fromLeft = if (hasExtra) intent.getBooleanExtra("fromLeft", false) else null
                    android.util.Log.i("oupao", "SideDock: 收到广播，准备呼出中转站 fromLeft=" + fromLeft)
                    fire("broadcast", fromLeft)
                }
            }
            receiverObj = r
            val f = IntentFilter(ACTION)
            f.addAction(ACTION_TOOLRUN)
            f.addAction(ACTION_GATE)
            // 注意：registerReceiver 无粘性广播时本来就返回 null，不能拿 != null 判断成功！
            // 必须 try-catch：不抛异常即成功。
            c.registerReceiver(r, f, 2)
            rxDone = true
            regAttempts = 0
            android.util.Log.i("oupao", "SideDock: 广播已注册成功 proc=" + currentProcessName())
        }.onFailure {
            android.util.Log.i("oupao", "SideDock: 广播注册失败: " + it)
            scheduleRegRetry(it.toString())
        }
    }

    private fun systemCtxFallback(): Context? = runCatching {
        val at = Class.forName("android.app.ActivityThread")
        val cur = at.getMethod("currentActivityThread").invoke(null)
        (at.getMethod("getSystemContext").invoke(cur) as? Context)?.applicationContext
    }.getOrNull()

    private fun scheduleRegRetry(why: String) {
        if (rxDone) return
        regAttempts++
        if (regAttempts > 12) {
            android.util.Log.i("oupao", "SideDock: 广播重试超过上限仍失败: " + why)
            return
        }
        val delay = (regAttempts * 1500L).coerceAtMost(8000L)
        Handler(Looper.getMainLooper()).postDelayed({ register() }, delay)
    }

    /**
     * 「翻译 / 全局翻译」—— 必须**在本进程**发出去。
     *
     * ## 为什么不能从 system_server 发
     *
     * 侧边栏的原实现确认：`TranslationTool.handle()` 最后是
     * `AppPlatformUtils.m(intent)` → `PageRoutUtils.startActivity(intent)`
     * （就是普通 `startActivity`，没有窗口模式的魔法）；
     * `GlobalTranslationTool.handle()` 是 `startForegroundService`。
     * 也就是说意图/参数我们本来就和它一模一样 —— 唯一不同的是**调用方身份**：
     * 翻译应用靠这个（`getLaunchedFromPackage` / calling uid）决定走浮窗还是全屏，
     * 冷启动时也靠它判断是否放行。所以只能在侧边栏进程里调。
     *
     * ## 做法
     *
     * 优先直接用侧边栏自己的工具类（`…models.tools.GlobalTranslationTool` /
     * `TranslationTool`）：构造 → 反射把 `AbsTool.mValidPkg` 设成正确的翻译应用包
     * （这个字段平时由面板建工具列表时填，我们不构造列表所以得自己填）→ 调 `handle()`。
     * 反射失败再退回「本进程直接发同一套意图」。
     */
    @JvmStatic
    /** 翻译应用包名，顺序与侧边栏 `GlobalTranslationTool.checkAvailablePackage()` 一致 */
    private fun transPkg(c: Context): String? {
        for (p in arrayOf("com.oplus.translate", "com.coloros.translate", "com.coloros.ocrscanner")) {
            if (runCatching { c.packageManager.getApplicationInfo(p, 0) }.isSuccess) return p
        }
        return null
    }

    /** 当前进程名（优先 Application/ActivityThread 的 processName，回退 /proc） */
    private fun currentProcessName(): String {
        runCatching {
            val p = android.app.Application::class.java.getMethod("getProcessName").invoke(null) as? String
            if (!p.isNullOrEmpty()) return p
        }
        runCatching {
            val f = java.io.File("/proc/self/cmdline").readBytes()
            val s = String(f, Charsets.UTF_8).substringBefore('\u0000')
            if (s.isNotEmpty()) return s
        }
        return ""
    }

    private fun isSidebarUiProcess(): Boolean {
        val p = currentProcessName()
        if (p.isEmpty()) return true
        if (p == "com.coloros.smartsidebar:ui") return true
        // 兼容部分 301/无多进程 ROM：侧边栏 UI 直接跑在默认主进程（排除 :edgepanel / :setting 等非面板进程）
        if (p == "com.coloros.smartsidebar") return true
        return false
    }

    /**
     * 真正呼出中转站 —— 4801 起改回使用「系统原生侧边栏窗口（PanelMainView）」，
     * 不再自建 overlay 窗口单独 new 一个 TransferDockPanel。
     *
     * 原因：拖拽时原卡片变暗、拖出后整个面板缩小贴边、以及面板原生上下长度，全部依赖
     * ROM 自己的 PanelMainView + UserListPanel 状态机和高度计算，自建窗口拿不到。
     * 全部入口均用 public 类名 / public 方法名 / 参数个数匹配，兼容 R8 混淆版侧边栏。
     */
    @JvmStatic
    @JvmOverloads
    fun fire(from: String, fromLeft: Boolean? = null) {
        if (!isSidebarUiProcess()) {
            SLog.i("SideDock: 非 :ui 进程不呼出中转站 from=" + from + " proc=" + currentProcessName())
            return
        }
        if (fromLeft != null) lastExplicitSide = if (fromLeft) 1 else 2
        val effLeft = fromLeft ?: (lastExplicitSide == 1)
        Handler(Looper.getMainLooper()).post {
            val ok = runCatching { openNativeTransferDock(effLeft) }
                .onFailure { SLog.e("SideDock: 原生呼出中转站异常", it) }
                .getOrDefault(false)
            SLog.i("SideDock: 原生中转站呼出已发起=$ok from=$from left=$effLeft")
            // 注意：不做任何「延时补发重开」——用户呼出后立刻关闭时绝不能把它再拉起来。
        }
    }

    @Volatile private var lastExplicitSide: Int = 0

    private const val CLS_VIEW_DATA_HANDLER =
        "com.oplus.smartsidebar.panelview.edgepanel.data.viewdatahandlers.ViewDataHandlerImpl"

    /** 从 ViewDataHandlerImpl 单例拿原生 PanelMainView（public 方法，不依赖被混淆的 hook 点） */
    private fun nativePanelShowing(): Boolean {
        val pm = nativeMainView(clRef) ?: return false
        return runCatching { pm.javaClass.getMethod("isPanelToShow").invoke(pm) as? Boolean ?: false }
            .getOrDefault(false)
    }

    private fun nativeMainView(cl: ClassLoader?): Any? {
        val c = Rt.cls(cl, CLS_VIEW_DATA_HANDLER) ?: return null
        val inst = runCatching {
            c.getField("INSTANCE").get(null)
        }.getOrNull() ?: return null
        return runCatching {
            inst.javaClass.getMethod("getMPanelMainView").invoke(inst)
        }.getOrNull()
    }

    /** 我方呼出中转站的时间戳：在此之后的一段时间内屏蔽系统的「自动退回主列表」检查 */
    @Volatile private var selfOpenUntil = 0L
    /** 用户主动关闭（返回箭头/返回键/点面板外/侧滑收起）窗口：窗口内的 exitTransferPanel/closePanel 放行，窗口外视为自动关闭拦截 */
    @Volatile private var userCloseUntil = 0L

    /** 纯内存展开侧别：在此时间戳之前，原生读取悬浮条侧别时返回目标侧（不写任何 Settings） */
    @Volatile private var openSideUntil = 0L
    @Volatile private var openSideLeft = false

    /**
     * 中转站页内行为定制（hook 的均为 public 类 / public 方法，R8 混淆版同样保留原名）：
     * 1. checkAutoCloseTransferPanel(Z)：拦截系统「5 分钟内关闭过中转站就自动退回上一级」。
     * 2. TransferDockPanel.exit()：非多选态下改调 closePanel() 直接关闭整个中转站。
     * 3. 纯内存展开侧别（不写 Settings、不事后平移）：
     *    原生展开时通过 EdgePanelSettingsValueProxy.getFloatBarIsLeft(ctx)（t.j() 内部调它）
     *    读取「展开对齐侧」。在我方发起展开后的 1.5s 窗口内，让该方法返回目标侧 openSideLeft，
     *    同时把展开期间外部同步进来的 mIsLeft 也保持为 openSideLeft —— 这样原生 sourceRect、
     *    弹簧起点/终点从第一帧起就在目标侧计算，原生展开动画直接在目标侧播放。
     */
    private fun installTransferDockHooks(cl: ClassLoader?) {
        runCatching {
            val ulpCls = Rt.cls(cl, "com.oplus.smartsidebar.panelview.edgepanel.mainpanel.UserListPanel")
            val m = ulpCls?.methods?.firstOrNull {
                it.name == "checkAutoCloseTransferPanel" && it.parameterTypes.size == 1
            }
            if (m != null) {
                XBridge.hookMethod(m, object : XMH() {
                    override fun beforeHookedMethod(param: XMP) {
                        if (android.os.SystemClock.uptimeMillis() < selfOpenUntil) {
                            param.returnEarly = true
                        }
                    }
                })
                SLog.i("SideDock: 已挂 checkAutoCloseTransferPanel 防退回 hook")
            }
        }.onFailure { SLog.e("SideDock: 挂 checkAutoCloseTransferPanel hook 失败", it) }

        runCatching {
            val tdpCls = Rt.cls(cl, "com.oplus.smartsidebar.panelview.transferdock.view.TransferDockPanel")
            if (tdpCls != null) {
                // closePanel() 实现自接口 TransferDockEditOperation，R8 保留原名
                val closeM = tdpCls.methods.firstOrNull { it.name == "closePanel" && it.parameterTypes.isEmpty() }
                closeM?.isAccessible = true
                // collapsePanelAnimator(ViewGroup, Function2)：接口 PanelSwitchAnim 的 override，R8 保留原名！
                // exit() 内部唯一会调用的收起动画就是它 —— 钩住它即可在「不依赖 exit 方法名」的前提下：
                //   1) 用户主动返回（触摸/返回键窗口内）非编辑态 → 关掉整个面板（返回直接关闭）；
                //   2) 非用户操作的自动收起（日夜切换 stale 等）→ 在置 isExiting 之前拦下（其实 exit 已置位，
                //      在 before 里清回 false 并 returnEarly，面板原地不动）。
                val colM = tdpCls.methods.firstOrNull {
                    it.name == "collapsePanelAnimator" && it.parameterTypes.size == 2 &&
                        it.parameterTypes[0] == android.view.ViewGroup::class.java
                } ?: tdpCls.methods.firstOrNull {
                    !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                        it.returnType == java.lang.Void.TYPE && it.parameterTypes.size == 2 &&
                        android.view.ViewGroup::class.java.isAssignableFrom(it.parameterTypes[0]) &&
                        it.parameterTypes[1].name.startsWith("kotlin.jvm.functions.Function")
                }
                colM?.isAccessible = true
                if (colM != null) {
                    XBridge.hookMethod(colM, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            // 只处理「用户主动返回（点返回箭头/返回键）」：非编辑态转成关闭整个面板。
                            // 非用户操作绝不打断收起动画（避免 isExiting 卡 true / onExit 回调不触发）——
                            // 让它正常退出，再由 UserListPanel 的 after 恢复钩子同帧用原生 enter 拉回。
                            val tdp = param.thisObject ?: return
                            if (!isUserOperatingDock()) return
                            val inEdit = runCatching {
                                tdp.javaClass.methods.firstOrNull {
                                    it.name == "checkInEditState" && it.parameterTypes.isEmpty()
                                }?.invoke(tdp) as? Boolean ?: false
                            }.getOrDefault(false)
                            if (inEdit) return
                            userCloseUntil = android.os.SystemClock.uptimeMillis() + 1500L
                            param.returnEarly = true
                            runCatching { closeM?.invoke(tdp) }
                        }
                    })
                    dlog("SideDock: 已挂混淆免疫 collapsePanelAnimator 拦截=${colM.name}")
                } else {
                    dlog("SideDock: 未找到 collapsePanelAnimator")
                }
                if (closeM != null) {
                    XBridge.hookMethod(closeM, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            if (isUserOperatingDock()) return
                            param.returnEarly = true
                            logAutoCloseBlocked("closePanel", param)
                        }
                    })
                }
            }
        }.onFailure { SLog.e("SideDock: 挂 TransferDockPanel 关闭拦截失败", it) }

        // 原生铁律：mTransferDockPanel 显示时 mUserList 必须隐藏，两者互斥。
        // 绝不 returnEarly removeView / exitTransferPanel（否则「View 留容器但字段被置 null、主列表被 setVisibility(0)」会叠加显示）。
        // 改为 after 观察 + 同帧原生 enterTransferDockPanel 拉回（原生 enter 内部会 addView + 置字段 + 隐藏 mUserList）。
        runCatching {
            val ulpCls = Rt.cls(cl, "com.oplus.smartsidebar.panelview.edgepanel.mainpanel.UserListPanel")
            if (ulpCls != null) {
                var hookedCnt = 0
                for (m in ulpCls.declaredMethods) {
                    if (java.lang.reflect.Modifier.isStatic(m.modifiers)) continue
                    if (m.returnType != java.lang.Void.TYPE) continue
                    if (m.parameterTypes.size != 1 || m.parameterTypes[0] != java.lang.Boolean.TYPE) continue
                    if (m.name.startsWith("on") || m.name == "invoke") continue
                    if (m.name.contains("Recent", ignoreCase = true)) continue
                    m.isAccessible = true
                    val tag = m.name
                    if (XBridge.hookMethod(m, object : XMH() {
                            override fun afterHookedMethod(param: XMP) {
                                if (isUserOperatingDock() || !isDockHostWindowVisible(param.thisObject)) return
                                if (isDockShowingInContainer(param.thisObject)) return
                                logAutoCloseBlocked("afterExit($tag)", param)
                                requestNativeReenterDock(param.thisObject, ulpCls)
                            }
                        }) != null) {
                        hookedCnt++
                    }
                }

                // 兜底观察（只读不拦）：其它非 f(boolean) 路径（如 lambda removeView / enterRecentPanel）移除中转站时
                // 等本轮调用栈执行完（字段置 null、列表可见性都落定后）再重新 enter，绝不产生半截状态。
                val rm = ulpCls.getMethod("removeView", android.view.View::class.java)
                XBridge.hookMethod(rm, object : XMH() {
                    override fun afterHookedMethod(param: XMP) {
                        val child = param.args.getOrNull(0) as? android.view.View ?: return
                        if (child.javaClass.name != "com.oplus.smartsidebar.panelview.transferdock.view.TransferDockPanel") return
                        if (isUserOperatingDock() || !isDockHostWindowVisible(param.thisObject)) return
                        if (isDockShowingInContainer(param.thisObject)) return
                        logAutoCloseBlocked("afterRemoveView", param)
                        requestNativeReenterDock(param.thisObject, ulpCls)
                    }
                })
                val dt = ulpCls.getMethod("dispatchTouchEvent", android.view.MotionEvent::class.java)
                XBridge.hookMethod(dt, object : XMH() {
                    override fun beforeHookedMethod(param: XMP) {
                        lastPanelTouchAt = android.os.SystemClock.uptimeMillis()
                    }
                })
                dlog("SideDock: 已挂中转站自动退回同帧恢复钩子 ${hookedCnt} 个（零 returnEarly）")
            }
        }.onFailure { SLog.e("SideDock: 挂自动退出恢复失败", it) }

        // 用户主动滑出普通侧边栏主面板（PANEL_SHOW_STATE）或系统收起时：设置放行窗口，绝不把中转站拉回来
        runCatching {
            val hc = Rt.cls(
                cl,
                "com.oplus.smartsidebar.panelview.edgepanel.data.viewdatahandlers" +
                    ".ViewDataHandlerImpl\$mUiProcessHandler\$2\$1"
            ) ?: Class.forName("com.oplus.smartsidebar.aidl.IUiProcessHandler\$Stub", false, cl).declaredClasses.firstOrNull()
            if (hc != null) {
                val sm = hc.declaredMethods.firstOrNull { it.name == "showScalePanelFromRect" && it.parameterTypes.size == 5 }
                if (sm != null) {
                    XBridge.hookMethod(sm, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            val st = param.args.getOrNull(1)?.toString()
                            val toShow = param.args.getOrNull(2) as? Boolean ?: true
                            if (!toShow || st != "FILE_DOCK_SHOW_STATE") {
                                val now = android.os.SystemClock.uptimeMillis()
                                userCloseUntil = now + 2500L
                                lastPanelTouchAt = now
                            }
                        }
                    })
                }
                val um = hc.declaredMethods.firstOrNull { it.name == "toUpdateSingleState" && it.parameterTypes.size == 2 }
                if (um != null) {
                    XBridge.hookMethod(um, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            val st = param.args.getOrNull(0)?.toString()
                            if (st != null && st != "FILE_DOCK_SHOW_STATE" && st != "BAR_TIPS_SHOW_FOR_FILE_DOCK") {
                                val now = android.os.SystemClock.uptimeMillis()
                                userCloseUntil = now + 2500L
                            }
                        }
                    })
                }
            }
        }.onFailure { SLog.e("SideDock: 挂普通面板呼出放行 hook 失败", it) }

        // PanelMainView：返回键放行 + 触摸记录 + 窗口隐藏期间放行（用户点外面/侧滑收起整个面板时正常销毁子页）
        runCatching {
            val pmCls = Rt.cls(cl, CLS_MAIN)
            if (pmCls != null) {
                pmCls.getMethod("dispatchKeyEvent", android.view.KeyEvent::class.java).let { km ->
                    XBridge.hookMethod(km, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            val ev = param.args.getOrNull(0) as? android.view.KeyEvent
                            if (ev != null && ev.keyCode == android.view.KeyEvent.KEYCODE_BACK) {
                                lastPanelTouchAt = android.os.SystemClock.uptimeMillis()
                                userCloseUntil = lastPanelTouchAt + 1500L
                            }
                        }
                    })
                }
                pmCls.getMethod("dispatchTouchEvent", android.view.MotionEvent::class.java).let { tm ->
                    XBridge.hookMethod(tm, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            lastPanelTouchAt = android.os.SystemClock.uptimeMillis()
                        }
                    })
                }
                pmCls.getMethod("onWindowVisibilityChanged", Int::class.javaPrimitiveType).let { vm ->
                    XBridge.hookMethod(vm, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            val vis = param.args.getOrNull(0) as? Int ?: 0
                            if (vis != 0) userCloseUntil = android.os.SystemClock.uptimeMillis() + 1500L
                        }
                    })
                }
            }
        }.onFailure { SLog.e("SideDock: 挂 PanelMainView 手动放行 hook 失败", it) }

        runCatching {
            // 内存读侧别的方法：getFloatBarIsLeft(Context) -> boolean（t.j() 展开对齐侧读它）
            val proxyCls = Class.forName(
                "com.coloros.edgepanel.utils.EdgePanelSettingsValueProxy", false, cl
            )
            val getLeftM = proxyCls.getMethod("getFloatBarIsLeft", android.content.Context::class.java)
            XBridge.hookMethod(getLeftM, object : XMH() {
                override fun afterHookedMethod(param: XMP) {
                    if (android.os.SystemClock.uptimeMillis() < openSideUntil) {
                        param.setResult(openSideLeft)
                    }
                }
            })

            // 展开期间防止 :edgepanel 的 AIDL 或系统回调把 mIsLeft 改回悬浮条所在侧
            val pmCls = Rt.cls(cl, CLS_MAIN)
            if (pmCls != null) {
                for (nm in arrayOf("updatePanelLeftOrRight", "setMIsLeft")) {
                    val m = pmCls.methods.firstOrNull {
                        it.name == nm && it.parameterTypes.size == 1 &&
                            it.parameterTypes[0] == java.lang.Boolean.TYPE
                    } ?: continue
                    XBridge.hookMethod(m, object : XMH() {
                        override fun beforeHookedMethod(param: XMP) {
                            if (android.os.SystemClock.uptimeMillis() < openSideUntil) {
                                param.setArg(0, openSideLeft)
                            }
                        }
                    })
                }
            }
            SLog.i("SideDock: 已挂纯内存展开侧别 hook")
        }.onFailure { SLog.e("SideDock: 挂纯内存侧别 hook 失败", it) }
    }

    @Volatile private var lastPanelTouchAt = 0L

    /** 是否处于「用户正在主动操作中转站面板」窗口（触摸后 1.5s 内或手动关面板窗口内）。 */
    private fun isUserOperatingDock(): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        return now < userCloseUntil || (now - lastPanelTouchAt) in 0..1800L
    }

    /** 检查中转站所在的 PanelMainView 窗口是否仍可见（不可见 = 用户正在收起整个面板，不拦销毁）。 */
    private fun isDockHostWindowVisible(ulp: Any?): Boolean {
        val v = ulp as? android.view.View ?: return true
        if (v.visibility != android.view.View.VISIBLE || v.windowVisibility != android.view.View.VISIBLE) return false
        var p: android.view.ViewParent? = v.parent
        while (p != null) {
            if (p is android.view.View && p.javaClass.name == CLS_MAIN) {
                return p.visibility == android.view.View.VISIBLE && p.windowVisibility == android.view.View.VISIBLE
            }
            p = p.parent
        }
        return true
    }

    private const val TDP_NAME = "com.oplus.smartsidebar.panelview.transferdock.view.TransferDockPanel"

    /** 当前 UserListPanel 容器里是否仍有中转站子 View */
    private fun isDockShowingInContainer(ulpObj: Any?): Boolean {
        val vg = ulpObj as? android.view.ViewGroup ?: return false
        for (i in 0 until vg.childCount) {
            if (vg.getChildAt(i)?.javaClass?.name == TDP_NAME) return true
        }
        return false
    }

    /**
     * 非用户主动退出完成后的「同帧恢复」：
     * 此时原生的 removeView、字段置 null、mUserList.setVisibility(0) 已经全部执行完毕（状态干净），
     * 立即调用原生 enterTransferDockPanel(true, null, true) 重新切入（原生内部会 addView、设字段、隐藏 mUserList）。
     * 在同一帧里完成，不会闪现主列表；若在 closePanel（关整个窗）之后调用，主窗口不可见会被 isDockHostWindowVisible 挡掉。
     */
    private fun requestNativeReenterDock(ulpObj: Any?, ulpCls: Class<*>) {
        val runReenter = {
            runCatching {
                if (isUserOperatingDock() || !isDockHostWindowVisible(ulpObj)) return@runCatching
                if (isDockShowingInContainer(ulpObj)) return@runCatching
                val v = ulpObj as? android.view.View
                if (v != null && (v.width == 0 || v.height == 0)) {
                    // 面板正在缩回/隐藏动画中，交给延时兜底判断
                    Handler(Looper.getMainLooper()).postDelayed({
                        runCatching {
                            if (!isUserOperatingDock() && isDockHostWindowVisible(ulpObj) && !isDockShowingInContainer(ulpObj)) {
                                invokeEnterDock(ulpObj, ulpCls)
                            }
                        }
                    }, 350L)
                    return@runCatching
                }
                invokeEnterDock(ulpObj, ulpCls)
            }
        }
        runReenter()
    }

    private fun invokeEnterDock(ulpObj: Any?, ulpCls: Class<*>) {
        val enterFn = ulpCls.methods.firstOrNull {
            it.name == "enterTransferDockPanel" && it.parameterTypes.size == 3
        } ?: ulpCls.methods.firstOrNull {
            it.parameterTypes.size == 3 &&
                it.parameterTypes[0] == java.lang.Boolean.TYPE &&
                it.parameterTypes[2] == java.lang.Boolean.TYPE &&
                it.parameterTypes[1].name.startsWith("kotlin.jvm.functions.Function")
        } ?: return
        enterFn.isAccessible = true
        enterFn.invoke(ulpObj, true, null, true)
        // 确保主列表隐藏（原生 enter 已做，双保险防止后续回调把 mUserList 改回可见）
        runCatching {
            val mListField = ulpCls.declaredFields.firstOrNull {
                android.view.View::class.java.isAssignableFrom(it.type) &&
                    (it.name == "mUserList" || it.type.name.contains("RecyclerView"))
            }
            mListField?.isAccessible = true
            (mListField?.get(ulpObj) as? android.view.View)?.visibility = android.view.View.INVISIBLE
        }
        dlog("SideDock: 已同帧原生恢复中转站页 enterFn=${enterFn.name}")
    }

    private fun logAutoCloseBlocked(kind: String, param: XMP) {
        runCatching {
            val st = Thread.currentThread().stackTrace
            val frames = ArrayList<String>()
            for (el in st) {
                val cn = el.className ?: ""
                if (cn.startsWith("com.oplus.smartsidebar") || cn.startsWith("com.coloros")) {
                    if (cn.contains("SideDock") || cn.contains("XBridge")) continue
                    frames.add(el.methodName + "(" + cn.substringAfterLast('.') + ":" + el.lineNumber + ")")
                    if (frames.size >= 3) break
                }
            }
            val msg = "SideDock: 拦截自动关闭中转站 [$kind] from " + frames.joinToString(" <- ")
            android.util.Log.i("oupao", msg)
            XBridge.log(msg)
        }
    }

    private fun dlog(msg: String) {
        android.util.Log.i("oupao", msg)
        runCatching { XBridge.log(msg) }
    }

    private fun openNativeTransferDock(effLeft: Boolean): Boolean {
        val cl = clRef
        val vdhCls = Rt.cls(cl, CLS_VIEW_DATA_HANDLER) ?: run {
            dlog("SideDock: 失败——找不到 ViewDataHandlerImpl 类"); return false
        }
        val vdh = runCatching { vdhCls.getField("INSTANCE").get(null) }.getOrNull() ?: run {
            dlog("SideDock: 失败——ViewDataHandlerImpl.INSTANCE 为空"); return false
        }
        val fileDockState = runCatching {
            Class.forName("com.oplus.smartsidebar.aidl.SingleStateType", false, cl)
                .getField("FILE_DOCK_SHOW_STATE").get(null)
        }.getOrNull() ?: run {
            dlog("SideDock: 失败——SingleStateType.FILE_DOCK_SHOW_STATE 不存在"); return false
        }

        // showScalePanelFromGesture(boolean, Rect, int, float, int, float, float, SingleStateType, long)
        // 301 R8 会把该方法名混淆掉！按精确参数类型签名匹配（SingleStateType 参数类型直接用枚举实例的 javaClass，不受改名影响）
        val sg = vdhCls.methods.firstOrNull {
            it.name == "showScalePanelFromGesture" && it.parameterTypes.size == 9
        } ?: vdhCls.methods.firstOrNull {
            !java.lang.reflect.Modifier.isStatic(it.modifiers) &&
                it.returnType == java.lang.Boolean.TYPE &&
                it.parameterTypes.size == 9 &&
                it.parameterTypes[0] == java.lang.Boolean.TYPE &&
                it.parameterTypes[1] == android.graphics.Rect::class.java &&
                it.parameterTypes[2] == java.lang.Integer.TYPE &&
                it.parameterTypes[3] == java.lang.Float.TYPE &&
                it.parameterTypes[4] == java.lang.Integer.TYPE &&
                it.parameterTypes[5] == java.lang.Float.TYPE &&
                it.parameterTypes[6] == java.lang.Float.TYPE &&
                it.parameterTypes[7] == fileDockState.javaClass &&
                it.parameterTypes[8] == java.lang.Long.TYPE
        } ?: run {
            dlog("SideDock: 失败——找不到 showScalePanelFromGesture(9参签名)")
            return false
        }
        dlog("SideDock: 使用展开方法 " + sg.name + "(9参签名匹配)")

        val now = android.os.SystemClock.uptimeMillis()
        selfOpenUntil = now + 3500L
        openSideLeft = effLeft
        openSideUntil = now + 1500L

        val pm = nativeMainView(cl) ?: (main as? Any?)
        val pmCls = pm?.javaClass
        // 用 Android 框架层 View 可见性判断侧边栏面板是否已在屏幕上（不依赖 isPanelToShow 方法名）
        val showing = (pm as? android.view.View)?.let {
            it.visibility == android.view.View.VISIBLE && it.windowVisibility == android.view.View.VISIBLE && it.isShown
        } ?: false
        dlog("SideDock: 准备呼出 pm=" + (pm != null) + " showing=" + showing + " effLeft=" + effLeft)

        if (showing && pmCls != null) {
            // 面板已在显示：直接原地切入中转站（按签名找 3 参 enterTransferDockPanel 与 getUserListPanel）
            val directOk = runCatching {
                val userPanel = pmCls.methods.firstOrNull {
                    it.parameterTypes.isEmpty() &&
                        it.returnType.name == "com.oplus.smartsidebar.panelview.edgepanel.mainpanel.UserPanelView"
                }?.invoke(pm) ?: return@runCatching false
                val ulp = userPanel.javaClass.methods.firstOrNull {
                    it.parameterTypes.isEmpty() &&
                        it.returnType.name == "com.oplus.smartsidebar.panelview.edgepanel.mainpanel.UserListPanel"
                }?.invoke(userPanel) ?: return@runCatching false
                val enter = ulp.javaClass.methods.firstOrNull {
                    it.parameterTypes.size == 3 &&
                        it.parameterTypes[0] == java.lang.Boolean.TYPE &&
                        it.parameterTypes[2] == java.lang.Boolean.TYPE &&
                        it.parameterTypes[1].name.startsWith("kotlin.jvm.functions.Function")
                } ?: return@runCatching false
                enter.isAccessible = true
                enter.invoke(ulp, true, null, true)
                dlog("SideDock: 面板已在显示，原地切入中转站页成功 (fn=${enter.name})")
                true
            }.onFailure { dlog("SideDock: 原地切入异常 " + it) }.getOrDefault(false)
            if (directOk) return true
        }

        // 先把 mIsLeft 设为目标侧（openSideUntil 锁定期内不会被外部改回）
        if (pm != null && pmCls != null) {
            runCatching {
                val mLeft = pmCls.methods.firstOrNull {
                    it.name == "updatePanelLeftOrRight" && it.parameterTypes.size == 1 &&
                        it.parameterTypes[0] == java.lang.Boolean.TYPE
                }
                mLeft?.invoke(pm, effLeft)
            }
        }
        selfShow = true
        val okCall = runCatching {
            sg.invoke(vdh, true, null, 0, 0f, 0, 0f, if (effLeft) -1200f else 1200f, fileDockState, 0L)
            true
        }.onFailure { dlog("SideDock: showScalePanelFromGesture 调用失败 " + it) }.getOrDefault(false)
        selfShow = false
        dlog("SideDock: 原生展开已发起=" + okCall + " effLeft=" + effLeft)
        return okCall
    }

    /** 诊断：当前捕获状态 */
    @JvmStatic
    fun state(): String =
        "panel=" + (panel != null) + " method=" + (show != null) + " ctx=" + (ctx != null) + " rx=" + rxDone

    // ────────────────────────────────────────────────────────────────
    // 3221：侧边栏工具清单 / 通用启动
    //
    // 实测系统行为（侧边栏条目）：
    //   EntryBeanHelper.getActiveInstance().getAllAppListForTool() → EntryBean 列表
    //   PageRoutUtils.startSysTool(EntryBean)（**静态**）→ 启动该工具
    // 这样面板里就能列全侧边栏的工具，而不是我们手写的那 12 个。
    // ────────────────────────────────────────────────────────────────
    private const val CLS_ENTRY_HELPER =
        "com.oplus.smartsidebar.panelview.edgepanel.data.entrybeans.EntryBeanHelper"
    private const val CLS_ENTRY_BEAN =
        "com.oplus.smartsidebar.panelview.edgepanel.data.entrybeans.models.beans.EntryBean"
    private const val CLS_ROUTE =
        "com.oplus.smartsidebar.panelview.edgepanel.utils.PageRoutUtils"

    /** 取侧边栏当前的工具 bean 列表（拿不到返回空） */
    private fun toolBeans(): List<Any> = runCatching {
        val cl = clRef
        val helper = Class.forName(CLS_ENTRY_HELPER, false, cl)
        val owner = helper.getMethod("getActiveInstance").invoke(null) ?: return emptyList()
        @Suppress("UNCHECKED_CAST")
        (helper.getMethod("getAllAppListForTool").invoke(owner) as? List<Any>) ?: emptyList()
    }.getOrDefault(emptyList())

    /** 按 alias 启动侧边栏自己的工具（ROM 的 PageRoutUtils.startSysTool 是静态方法） */
    private fun runTool(alias: String?) {
        if (alias.isNullOrEmpty()) return
        // 3224：**不再先展开面板** —— 用户反馈"补齐的工具都会顺带呼出侧边栏"，
        //   而原来那 12 个工具是不弹面板的。这里直接调 ROM 的启动入口，
        //   需要面板上下文才能工作的工具（最近文件/清理存储）就用它自己的兜底行为。
        runToolNow(alias)
    }

    private fun runToolNow(alias: String) {
        runCatching {
            val cl = clRef
            val beanCls = Class.forName(CLS_ENTRY_BEAN, false, cl)
            val gAlias = beanCls.getMethod("getAlias")
            val b = toolBeans().firstOrNull {
                runCatching { gAlias.invoke(it) == alias }.getOrDefault(false)
            }
            if (b == null) {
                SLog.i("SideDock: TOOLRUN 找不到 alias=" + alias)
                return
            }
            val route = Class.forName(CLS_ROUTE, false, cl)
            val m = route.getMethod("startSysTool", beanCls)
            m.isAccessible = true
            m.invoke(null, b)
            SLog.i("SideDock: TOOLRUN 已启动 alias=" + alias)
        }.onFailure { SLog.e("SideDock: TOOLRUN 失败 alias=" + alias, it) }
    }

}
