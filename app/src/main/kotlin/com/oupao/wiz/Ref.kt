package com.oupao.wiz

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

/**
 * 反射工具（带缓存）。对应 Ref。
 *
 * 这是整个模块调用 SystemUI / ColorOS 私有 API 的地基。
 * hook 回调里高频走这些路径，所以做了三层缓存：
 *   classMc —— 方法缓存：类 → 方法名 → 参数个数 → Method（未命中记 NONE）
 *   classFc —— 字段缓存：类 → 字段名 → Field（未命中记 NONE）
 *   sbTl    —— 每线程复用 StringBuilder
 *
 * 缓存按 Class 对象分桶而不是拼 "类名#方法名#参数个数" 字符串：
 * 迷你窗跟随循环 32ms 一帧、每帧要调 4~6 次无参反射，拼 key 的字符串分配本身
 * 就是可观的开销。未命中也要缓存（NONE），否则探测失败的方法每帧都会重新扫一遍
 * declaredMethods。
 *
 * 所有方法都吞异常返回 null，绝不向上冒泡 ——
 * SystemUI 各版本类名/方法名差异极大，找不到是常态而不是错误。
 */
object Ref {

    private val NONE = Any()
    private val NO_ARGS = arrayOfNulls<Any?>(0)
    private val classMc = ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, ConcurrentHashMap<Int, Any>>>()
    private val classFc = ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>()
    private val sbTl = ThreadLocal<StringBuilder>()


    // ---------- 类加载 ----------

    /** Class.forName(name, false, loader)，失败返回 null */
    @JvmStatic
    fun cls(loader: ClassLoader?, name: String?): Class<*>? {
        if (name == null) return null
        return runCatching { Class.forName(name, false, loader) }.getOrNull()
    }

    // ---------- 方法查找 ----------

    /**
     * 按「方法名 + 参数个数」查找（不校验参数类型）。
     * 沿继承链向上找，命中后写入缓存；找不到也缓存成 NONE，避免高频探测反复扫类。
     */
    @JvmStatic
    fun methodByName(cls: Class<*>?, name: String?, argc: Int): Method? {
        if (name == null || cls == null) return null
        val byName = classMc.getOrPut(cls) { ConcurrentHashMap() }
        val byArgc = byName.getOrPut(name) { ConcurrentHashMap() }
        val cached = byArgc[argc]
        if (cached != null) {
            return if (cached === NONE) null else cached as Method
        }
        var c: Class<*>? = cls
        while (c != null) {
            val methods = runCatching { c.declaredMethods }.getOrNull() ?: break
            for (m in methods) {
                val ok = runCatching { m.name == name && m.parameterTypes.size == argc }
                    .getOrDefault(false)
                if (ok) {
                    byArgc[argc] = m
                    return m
                }
            }
            c = c.superclass
        }
        byArgc[argc] = NONE
        return null
    }

    /**
     * 精确查找：先 getDeclaredMethod，再 getMethod，最后沿父类递归。
     * 与 [methodByName] 的区别是校验参数类型。
     */
    @JvmStatic
    fun method(cls: Class<*>?, name: String, params: Array<Class<*>>?): Method? {
        if (cls == null) return null
        val p = params ?: emptyArray()
        runCatching { cls.getDeclaredMethod(name, *p) }.getOrNull()?.let { return it }
        runCatching { cls.getMethod(name, *p) }.getOrNull()?.let { return it }
        val sup = cls.superclass ?: return null
        return method(sup, name, params)
    }

    // ---------- 字段读取 ----------

    /** 读取对象字段（含父类私有字段），带缓存 */
    @JvmStatic
    fun get(target: Any?, name: String?): Any? {
        if (target == null || name == null) return null
        val cls = target.javaClass
        val byName = classFc.getOrPut(cls) { ConcurrentHashMap() }
        val cached = byName[name]
        if (cached != null) {
            if (cached === NONE) return null
            return runCatching { (cached as Field).get(target) }.getOrNull()
        }
        var f: Field? = null
        var c: Class<*>? = cls
        while (c != null) {
            f = runCatching {
                c!!.getDeclaredField(name).apply { isAccessible = true }
            }.getOrNull()
            if (f != null) break
            c = c.superclass
        }
        if (f == null) {
            byName[name] = NONE
            return null
        }
        byName[name] = f
        return runCatching { f.get(target) }.getOrNull()
    }

    // ---------- 调用 ----------

    /** 调用方法，失败打日志（用于需要排查的调用点） */
    @JvmStatic
    fun invoke(m: Method?, target: Any?, args: Array<Any?>?): Any? {
        if (m == null) return null
        return runCatching {
            if (!m.isAccessible) m.isAccessible = true
            m.invoke(target, *(args ?: NO_ARGS))
        }.onFailure { SLog.e("Ref: invoke FAILED ${m.name}", it) }.getOrNull()
    }

    /** 静默版 invoke：失败不打日志（用于高频探测） */
    @JvmStatic
    fun invokeQ(m: Method?, target: Any?, args: Array<Any?>?): Any? {
        if (m == null) return null
        return runCatching {
            if (!m.isAccessible) m.isAccessible = true
            m.invoke(target, *(args ?: NO_ARGS))
        }.getOrNull()
    }

    /** 按名字调用目标对象上的方法（按参数个数自动匹配） */
    @JvmStatic
    fun callLoose(target: Any?, name: String?, args: Array<Any?>?): Any? {
        if (target == null) return null
        val m = methodByName(target.javaClass, name, args?.size ?: 0)
        return invoke(m, target, args)
    }

    /** 调用无参方法 */
    @JvmStatic
    fun callNoArg(target: Any?, name: String?): Any? {
        if (target == null) return null
        val m = methodByName(target.javaClass, name, 0) ?: return null
        return invoke(m, target, NO_ARGS)
    }

    /** 静默版 callNoArg */
    @JvmStatic
    fun callNoArgQ(target: Any?, name: String?): Any? {
        if (target == null) return null
        val m = methodByName(target.javaClass, name, 0) ?: return null
        return invokeQ(m, target, NO_ARGS)
    }

    // ---------- 构造 ----------

    /** 按参数个数挑构造器实例化 */
    @JvmStatic
    fun newInstance(cls: Class<*>?, args: Array<Any?>?): Any? {
        if (cls == null) return null
        val want = args?.size ?: 0
        val ctors: Array<Constructor<*>> =
            runCatching { cls.declaredConstructors }.getOrNull() ?: return null
        for (c in ctors) {
            if (c.parameterTypes.size != want) continue
            val r = runCatching {
                c.isAccessible = true
                c.newInstance(*(args ?: emptyArray()))
            }
            if (r.isSuccess) return r.getOrNull()
        }
        return null
    }

    // ---------- 内部 ----------

    private fun sb(): StringBuilder {
        return runCatching {
            val s = sbTl.get() ?: StringBuilder().also { sbTl.set(it) }
            s.setLength(0)
            s
        }.getOrDefault(StringBuilder())
    }

    /** 诊断：当前缓存了多少类的方法/字段 */
    @JvmStatic
    fun stat(): String = "Ref: mc=${classMc.size} fc=${classFc.size}"
}
