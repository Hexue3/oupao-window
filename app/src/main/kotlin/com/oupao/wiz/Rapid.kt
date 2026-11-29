package com.oupao.wiz

import android.graphics.RectF
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * 名称：Rapid —— 全屏应用「上滑不松手」多触发面板（分屏 / 浮窗）的改造
 *
 * 进程：com.android.launcher（Boot.installLauncher 安装）
 *
 * ── 逆向结论（OplusLauncher · com.oplus.quickstep.rapidreaction，均有 dex 依据）──
 *   MultiTriggerPanelView  面板容器：U=xp6（管理器）、w=qo6（绘制层）、t=各选项面板、L=当前轴码
 *   rgb（运行时 g6a）      几何参数：r=HashMap<SelectionOptions,Integer>（选项→id）
 *                          q=HashMap<Integer,qgb>（id→三块 RectF）
 *                          **a(F,int,int,int)** = 手指位置 → 轴码（每帧由面板 updateProgress 调）
 *                          **f(Context,int,int)** = 按屏幕重算全部矩形（每次 m() 都调）
 *   xp6.g(option)Z         该选项是否可用
 *   qo6.onDraw / po6       把 rgb 算好的矩形画出来（po6.a(qgb) 时拷贝）
 *
 * ── 轴码 ──
 *   0x30|列：列 2 = SPLIT_WINDOW、列 4 = FLOATING_WINDOW，其余列 → NONE
 *   （g6a.d 反汇编 + 本机日志实测：右半边 0x34 → selectedType=1；左半边 0x32 → NONE）
 *
 * ── 之前改 qgb / po6 无效的原因 ──
 *   它们都是 f() 的下游拷贝，下一次 f() 就覆盖（日志已实证）。
 *
 * ── 本实现（单一实现路径，可完整回退）──
 *   开关打开：
 *     1. `rgb.a(...)` after → 轴码 col2(SPLIT) 改成 col4(FLOAT)
 *        （手指在左半边时，ROM 也按 FLOAT 画/放大/选中/松手，和右边完全一致）
 *     2. `rgb.f()` **after** → SPLIT 三块矩形清零；FLOAT 三块只改左右（各自保留高度）
 *        = 宽 = 屏宽×WIDTH_RATIO、水平居中（卡片/图标/命中同源）
 *     3. 分屏那一项的 View 设 GONE
 *   开关关闭：以上全部不生效，并且把曾经 GONE 的分屏 View **恢复**，回到原厂样子。
 *
 * ── 松手链路（dex 依据）──
 *   面板 c() = checkAndCreateSelectAnimationIfNeed：option=rgb.d(L轴码)，sel=g(option)?option:NONE，
 *   zp6.accept(sel) 按序号换成 selectedType（NONE→0）后调面板字段 x（Function4）→
 *   OplusBaseSwipeUpHandler$initTriggerPanelTransition$1 → gesture.c.U0(I,J,Z,Z)。
 */
object Rapid {

    private const val CLS_PANEL = "com.oplus.quickstep.rapidreaction.widget.MultiTriggerPanelView"
    private const val WIDTH_RATIO = 0.94f
    private const val SPLIT_COL = 2
    private const val FLOAT_COL = 4

    private val installed = HashSet<String>()

    fun install(cl: ClassLoader?) {
        val loader = cl
            ?: runCatching { android.app.ActivityThread.currentApplication()?.classLoader }.getOrNull()
        if (loader == null) return
        runCatching {
            val panel = Class.forName(CLS_PANEL, false, loader)
            val onLayout = panel.getDeclaredMethod(
                "onLayout",
                Boolean::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            )
            runCatching { onLayout.isAccessible = true }
            XBridge.hookMethod(onLayout, XMH.after { p -> onPanel(p.thisObject) })
            SLog.i("Rapid: 已挂钩 MultiTriggerPanelView#onLayout")
        }.onFailure { SLog.i("Rapid: 挂钩失败 " + it) }
    }

    // ==================== 面板 ====================

    private fun onPanel(obj: Any?) {
        val v = obj as? android.view.View ?: return
        val on = Cfg.rapidWide()
        // 先处理可见性：开关关掉时必须把之前藏起来的分屏 View 还原
        splitItems(v).forEach { item ->
            for (n in ITEM_VIEWS) {
                (field(item, n) as? android.view.View)?.let { x ->
                    val want = if (on) android.view.View.GONE else android.view.View.VISIBLE
                    if (x.visibility != want) x.visibility = want
                }
            }
        }
        if (!on) return
        runCatching {
            val xp6 = field(v, "U") ?: return
            val rgb = field(xp6, "c") ?: return
            installRgb(rgb.javaClass)
        }.onFailure { SLog.r("r-rapid", "Rapid: onPanel 异常 " + it, 800L) }
    }

    /** 面板列表 t 里属于“分屏”的那一项（可多个） */
    private fun splitItems(v: android.view.View): List<Any> {
        val list = field(v, "t") as? ArrayList<*> ?: return emptyList()
        val out = ArrayList<Any>(2)
        for (it in list) {
            if (it == null) continue
            val opt = field(it, "a") ?: continue
            if (opt.toString().contains("SPLIT", true)) out.add(it)
        }
        return out
    }

    private val ITEM_VIEWS = arrayOf("b", "e", "c", "f", "d")

    /** rgb.a(轴码) + rgb.f(几何) 两个挂钩，负责“左边也用浮窗 + 卡片加宽居中” */
    private fun installRgb(cls: Class<*>) {
        if (!installed.add("rgb:" + cls.name)) return

        // a(F,int,int,int)I → 轴码：左半边原来是 col2(SPLIT)，改成 col4(FLOAT)
        var axis: Method? = null
        for (m in cls.declaredMethods) {
            val ps = m.parameterTypes
            if (ps.size == 4 && ps[0] == Float::class.javaPrimitiveType &&
                m.returnType == Int::class.javaPrimitiveType
            ) {
                axis = m
                break
            }
        }
        // f(Context,int,int)V → 几何生成点，after 改矩形
        var geo: Method? = null
        for (m in cls.declaredMethods) {
            val ps = m.parameterTypes
            if (ps.size == 3 && ps[0].simpleName == "Context" &&
                ps[1] == Int::class.javaPrimitiveType && ps[2] == Int::class.javaPrimitiveType &&
                m.returnType == Void.TYPE
            ) {
                geo = m
                break
            }
        }
        val a = axis ?: return
        val t = geo ?: return
        runCatching { a.isAccessible = true }
        runCatching { t.isAccessible = true }
        XBridge.hookMethod(a, XMH.after { p -> runCatching { remapAxis(p) } })
        XBridge.hookMethod(t, XMH.after { p -> runCatching { fix(p.thisObject) } })
        SLog.i("Rapid: 已挂钩 " + cls.name + "#a(axis) + #f(ctx,w,h)")
    }

    /** rgb.a(...) after：轴码 col2(SPLIT) → col4(FLOAT) */
    private fun remapAxis(p: XMP) {
        val code = p.result as? Int ?: return
        if ((code and 0xf0) != 0x30) return
        if ((code and 0x0f) != SPLIT_COL) return
        if (!Cfg.rapidWide()) return
        p.result = 0x30 or FLOAT_COL
    }

    private fun fix(rgb: Any?) {
        if (rgb == null || !Cfg.rapidWide()) return
        val idMap = field(rgb, "r") as? HashMap<*, *> ?: return
        val rectMap = field(rgb, "q") as? HashMap<*, *> ?: return
        val sw = android.content.res.Resources.getSystem().displayMetrics.widthPixels.toFloat()
        val w = sw * WIDTH_RATIO
        val left = (sw - w) / 2f
        for (e in idMap.entries) {
            val name = runCatching { e.key?.toString() }.getOrNull() ?: continue
            val id = e.value ?: continue
            val qgb = rectMap[id] ?: continue
            val all = listOfNotNull(
                field(qgb, "a") as? RectF, field(qgb, "b") as? RectF, field(qgb, "c") as? RectF
            )
            if (all.isEmpty()) continue
            if (name.contains("SPLIT", true)) {
                all.forEach { it.set(0f, 0f, 0f, 0f) }
                continue
            }
            if (!name.contains("FLOAT", true)) continue
            // 只改左右、各自保留高度：压平高度会让图标露出面板、并丢掉选中态
            for (r in all) {
                if (r.height() <= 0f) continue
                r.set(left, r.top, left + w, r.bottom)
            }
        }
    }

    // ==================== 反射小工具 ====================

    private fun field(o: Any, name: String): Any? {
        var c: Class<*>? = o.javaClass
        while (c != null) {
            runCatching {
                val f: Field = c.getDeclaredField(name)
                f.isAccessible = true
                return f.get(o)
            }
            c = c.superclass
        }
        return null
    }
}
