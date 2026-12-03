package com.oupao.wiz

import android.graphics.RectF
import android.util.Log
import android.view.View
import java.lang.reflect.Field
import java.lang.reflect.Method

/**
 * 名称：Rapid —— 全屏应用「上滑不松手」多触发面板（分屏 / 浮窗）的改造
 *
 * 进程：com.android.launcher（Boot.installLauncher 安装）
 *
 * ── 与 C16/C17 的兼容策略（4467 重写）──
 *   旧实现按**混淆名**取字段（面板 U/t、rgb r/q、item b/e/c/f/d）并写死轴码 0x30|2→4。
 *   用户 C16 桌面版本不同，字段名/轴码可能变，导致「加宽不生效」且无任何报错。
 *   现在全部改为**按形状定位**：
 *     面板  → ArrayList 字段（元素带 enum 字段）= 各选项面板
 *             item 里所有 View 类型字段 = 需要隐藏/恢复的视图
 *     rgb   → 某字段的对象，类里有 (int)->enum 与 (Context,int,int)->void 两个方法
 *     轴码  → hook `(int)->enum`：返回 SPLIT 时替换成 FLOAT 枚举常量（不碰具体数值）
 *     矩形  → 两个 HashMap：enum→Integer、Integer→(含 3 个 RectF 的对象)
 *
 *   开关：`oupao_rapid_wide`（Flyme式UI 页「上滑转浮窗加宽」），默认关。
 *   launcher 读不到模块私有目录，开关值走 prefs / Settings.Global 镜像。
 */
object Rapid {

    private const val CLS_PANEL = "com.oplus.quickstep.rapidreaction.widget.MultiTriggerPanelView"
    private const val WIDTH_RATIO = 0.94f
    private const val TAG = "oupao"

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
            log("Rapid: 已挂钩 MultiTriggerPanelView#onLayout")
        }.onFailure { log("Rapid: 挂钩失败 " + it) }
    }

    // ==================== 面板 ====================

    private fun onPanel(obj: Any?) {
        val v = obj as? View ?: return
        val on = Cfg.rapidWide()
        val items = findItems(v)
        // 可见性：开关关掉时必须把之前藏起来的分屏 View 还原
        for (item in items) {
            val split = optionOf(item)?.toString()?.contains("SPLIT", true) == true
            val want = if (on && split) View.GONE else View.VISIBLE
            for (x in viewsOf(item)) {
                if (x.visibility != want) x.visibility = want
            }
        }
        if (!on) return
        runCatching {
            val rgb = findRgb(v) ?: run {
                log("Rapid: 没找到 rgb(几何类)")
                return
            }
            installRgb(rgb.javaClass)
        }.onFailure { log("Rapid: onPanel 异常 " + it) }
    }

    /** 面板各选项列表：某个 ArrayList 字段，元素类里有 enum 类型字段 */
    private fun findItems(panel: Any): List<Any> {
        for (f in allFields(panel)) {
            val list = runCatching { f.get(panel) }.getOrNull() as? ArrayList<*> ?: continue
            if (list.isEmpty()) continue
            val first = list[0] ?: continue
            if (optionOf(first) != null) {
                return list.filterNotNull()
            }
        }
        return emptyList()
    }

    /** item 里表示选项的 enum 字段值 */
    private fun optionOf(item: Any): Enum<*>? {
        for (f in allFields(item)) {
            if (!f.type.isEnum) continue
            return runCatching { f.get(item) }.getOrNull() as? Enum<*>
        }
        return null
    }

    /** item 里所有 View 字段（分屏项要隐藏 5 个视图） */
    private fun viewsOf(item: Any): List<View> {
        val out = ArrayList<View>(6)
        for (f in allFields(item)) {
            if (!View::class.java.isAssignableFrom(f.type)) continue
            (runCatching { f.get(item) }.getOrNull() as? View)?.let { out.add(it) }
        }
        return out
    }

    /**
     * 找到几何类实例：从面板字段里（含一层下钻）找"类里有 (int)->enum 与 (Context,int,int)->void"的对象。
     */
    private fun findRgb(panel: Any): Any? {
        for (f in allFields(panel)) {
            val v = runCatching { f.get(panel) }.getOrNull() ?: continue
            if (hasRgbShape(v.javaClass)) return v
            // 下钻一层：管理器里持有 rgb
            for (g in allFields(v)) {
                val w = runCatching { g.get(v) }.getOrNull() ?: continue
                if (hasRgbShape(w.javaClass)) return w
            }
        }
        return null
    }

    private fun axisOf(cls: Class<*>): Method? {
        for (m in cls.declaredMethods) {
            if (!m.returnType.isEnum) continue
            val ps = m.parameterTypes
            if (ps.size == 1 && ps[0] == Integer.TYPE) return m
        }
        return null
    }

    /** 旧版（C17）：a(F,int,int,int)I → 轴码整数 */
    private fun axisIntOf(cls: Class<*>): Method? {
        for (m in cls.declaredMethods) {
            if (m.returnType != Integer.TYPE) continue
            val ps = m.parameterTypes
            if (ps.size == 4 && ps[0] == Float::class.javaPrimitiveType) return m
        }
        return null
    }

    /** 几何类标志：有 (Context,int,int)->void 且带一个轴码方法（enum 版或旧整数版） */
    private fun hasRgbShape(cls: Class<*>): Boolean =
        geoOf(cls) != null && (axisOf(cls) != null || axisIntOf(cls) != null)

    private fun geoOf(cls: Class<*>): Method? {
        for (m in cls.declaredMethods) {
            if (m.returnType != Void.TYPE) continue
            val ps = m.parameterTypes
            if (ps.size == 3 && ps[0].simpleName == "Context" &&
                ps[1] == Integer.TYPE && ps[2] == Integer.TYPE
            ) return m
        }
        return null
    }

    private fun installRgb(cls: Class<*>) {
        if (!installed.add("rgb2:" + cls.name)) return
        val geo = geoOf(cls) ?: return
        runCatching { geo.isAccessible = true }
        XBridge.hookMethod(geo, XMH.after { p -> runCatching { fix(p.thisObject) } })
        var n = 1
        // 新桌面：d(int)->enum
        axisOf(cls)?.let { a ->
            runCatching { a.isAccessible = true }
            XBridge.hookMethod(a, XMH.after { p -> runCatching { remapAxis(p) } })
            n++
        }
        // 旧桌面：a(F,int,int,int)->int 轴码
        axisIntOf(cls)?.let { a ->
            runCatching { a.isAccessible = true }
            XBridge.hookMethod(a, XMH.after { p -> runCatching { remapAxisInt(p) } })
            n++
        }
        log("Rapid: 已挂钩 " + cls.name + " 钩子数=" + n)
    }

    /** 轴码后处理（旧版整数）：col2(SPLIT) → col4(FLOAT) */
    private fun remapAxisInt(p: XMP) {
        if (!Cfg.rapidWide()) return
        val code = p.result as? Int ?: return
        if ((code and 0xf0) != 0x30) return
        if ((code and 0x0f) != 2) return
        p.result = 0x30 or 4
    }

    /** 轴码后处理：option 是 SPLIT 时换成 FLOAT 枚举常量（不依赖具体数值，C16/C17 通用） */
    private fun remapAxis(p: XMP) {
        if (!Cfg.rapidWide()) return
        val cur = p.result as? Enum<*> ?: return
        if (!cur.toString().contains("SPLIT", true)) return
        val target = runCatching {
            cur.javaClass.enumConstants?.firstOrNull {
                it?.toString()?.contains("FLOAT", true) == true
            } as? Enum<*>
        }.getOrNull() ?: return
        p.result = target
    }

    /** 几何后处理：SPLIT 三块清零；FLOAT 三块只改左右 = 屏宽×0.94 居中 */
    private fun fix(rgb: Any?) {
        if (rgb == null || !Cfg.rapidWide()) return
        val maps = findMaps(rgb) ?: run {
            log("Rapid: 没找到矩形表")
            return
        }
        val idMap = maps.first
        val rectMap = maps.second
        val sw = android.content.res.Resources.getSystem().displayMetrics.widthPixels.toFloat()
        if (sw <= 0f) return
        val w = sw * WIDTH_RATIO
        val left = (sw - w) / 2f
        for (e in idMap.entries) {
            val name = runCatching { e.key?.toString() }.getOrNull() ?: continue
            val id = e.value ?: continue
            val qgb = rectMap[id] ?: continue
            val rects = rectsOf(qgb)
            if (rects.isEmpty()) continue
            if (name.contains("SPLIT", true)) {
                rects.forEach { it.set(0f, 0f, 0f, 0f) }
                continue
            }
            if (!name.contains("FLOAT", true)) continue
            // 只改左右、保留高度：压平高度会让图标露出面板并丢选中态
            for (r in rects) {
                if (r.height() <= 0f) continue
                r.set(left, r.top, left + w, r.bottom)
            }
        }
    }

    /** 按形状找两张表：enum→Integer、Integer→（含 3 个 RectF 的对象） */
    private fun findMaps(rgb: Any): Pair<HashMap<*, *>, HashMap<*, *>>? {
        var idMap: HashMap<*, *>? = null
        var rectMap: HashMap<*, *>? = null
        for (f in allFields(rgb)) {
            val m = runCatching { f.get(rgb) }.getOrNull() as? HashMap<*, *> ?: continue
            if (m.isEmpty()) continue
            val k = m.keys.firstOrNull() ?: continue
            when {
                k.javaClass.isEnum -> if (idMap == null) idMap = m
                (m.values.firstOrNull()?.let { rectsOf(it).size >= 3 } == true) ->
                    if (rectMap == null) rectMap = m
            }
        }
        val a = idMap ?: return null
        val b = rectMap ?: return null
        return a to b
    }

    /** 对象里的 RectF 字段（qgb 的 a/b/c 三块） */
    private fun rectsOf(qgb: Any): List<RectF> {
        val out = ArrayList<RectF>(3)
        for (f in allFields(qgb)) {
            if (f.type != RectF::class.java) continue
            (runCatching { f.get(qgb) }.getOrNull() as? RectF)?.let { out.add(it) }
        }
        return out
    }

    // ==================== 反射小工具 ====================

    /** 本类+父类的所有字段 */
    private fun allFields(o: Any): List<Field> {
        val out = ArrayList<Field>(24)
        var c: Class<*>? = o.javaClass
        var depth = 0
        while (c != null && c != Any::class.java && depth < 8) {
            for (f in runCatching { c!!.declaredFields }.getOrDefault(emptyArray())) {
                runCatching { f.isAccessible = true }
                out.add(f)
            }
            c = c.superclass
            depth++
        }
        return out
    }

    /** launcher 进程写不了模块日志文件，统一走 logcat（tag=oupao） */
    private fun log(msg: String) {
        runCatching { Log.i(TAG, msg) }
        runCatching { SLog.i("Rapid: " + msg) }
    }
}
