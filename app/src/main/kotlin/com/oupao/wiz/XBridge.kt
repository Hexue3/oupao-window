package com.oupao.wiz

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Member
import java.lang.reflect.Method

/**
 * 名称：XBridge —— hook 框架适配层（拦截器链 → before/after 两阶段）
 *
 * 进程/调用方：所有被 hook 的进程（XInit 在回调里 attach 后，全局共用）
 * 关键点：把框架的 Chain.intercept 模型包成 XMH.beforeHookedMethod / afterHookedMethod，
 *         让其余上百个回调类保持简单写法；before 抛异常时仍要执行原方法，
 *         proceed 的异常必须原样抛回（吞成 null 会让 system_server 状态不一致）；
 *         基本类型返回值在 null 时给默认值，否则框架侧会 NPE。
 */
object XBridge {

    /**
     * 由 XInit 在 onModuleLoaded / onPackageLoaded 等回调里注入。
     *
     * 原实现是公开静态字段，供 Hooks/Diag 等直接读取，所以这里也必须是公开字段
     * 而不是私有 setter。
     */
    @Volatile
    @JvmField
    var xp: XposedInterface? = null

    /** 已注册 hook 计数（诊断用） */
    @JvmStatic
    var hookCount = 0
        private set

    @JvmStatic
    fun attach(iface: XposedInterface) {
        xp = iface
    }

    // ---------- hook 入口 ----------

    /**
     * 装一个 hook。返回可撤销句柄；任一环节失败都返回 null 并记日志（不抛异常，
     * 调用方普遍靠 null 判断"没装上"）。
     *
     * [guard]：热路径的“快速放行”条件。返回 false 时**不建 XMP、不复制参数**，
     * 直接走原实现。给每帧/每次窗口事务都会触发、但绝大多数时候无事可做的钩子用
     * （例如无手把会话时的 Transaction 钩子）。
     */
    @JvmStatic
    fun hookMethod(member: Member?, cb: XMH, guard: (() -> Boolean)? = null): XUnhook? {
        if (member == null) return null
        reg(member, cb)
        val exec = member as? Executable ?: return null
        val iface = xp ?: return null
        return runCatching {
            val def = defaultValueFor(exec)
            val handle = iface.hook(exec).intercept { chain -> intercept(chain, cb, def, guard) }
            XUnhook(handle)
        }.onFailure { log(it) }.getOrNull()
    }

    /** 与 hookMethod 同义，保留以对齐原 API */
    @JvmStatic
    fun hookRaw(member: Member?, cb: XMH): XUnhook? = hookMethod(member, cb)

    @JvmStatic
    fun hookAllConstructors(clazz: Class<*>?, cb: XMH): Set<XUnhook> {
        val out = HashSet<XUnhook>()
        if (clazz == null) return out
        runCatching {
            clazz.declaredConstructors.forEach { ctor ->
                hookMethod(ctor, cb)?.let(out::add)
            }
        }
        return out
    }

    // ---------- 拦截器：before → proceed → after ----------

    private fun intercept(
        chain: XposedInterface.Chain,
        cb: XMH,
        def: Any?,
        guard: (() -> Boolean)? = null
    ): Any? {
        // 快速放行：热路径上空转时不做任何分配（XMP + 参数数组都不建）
        if (guard != null) {
            val on = try {
                guard()
            } catch (t: Throwable) {
                false
            }
            if (!on) {
                return chain.proceed() ?: def
            }
        }
        val p = XMP().apply {
            thisObject = chain.thisObject
            args = chain.args.toTypedArray()
        }

        // before；异常时仍要让原方法执行，不能吞掉调用
        try {
            cb.beforeHookedMethod(p)
        } catch (t: Throwable) {
            // 1820fix: before 自身出错时仍要正常调用原方法，但**不要**把原方法的异常吞成 null
            SLog.e("oupao: hook before 异常", t)
            return chain.proceed() ?: def
        }

        // 未要求提前返回则调用原实现（用可能被 before 改过的参数）
        if (!p.returnEarly) {
            // 1820fix: 原实现的异常要原样抛回业务代码（原实现就是这么做的）。
            // 用 runCatching 吞成 null 会让 system_server 里被 hook 的方法状态不一致。
            p.result = chain.proceed(p.args)
        }

        // after 异常不影响返回值
        runCatching { cb.afterHookedMethod(p) }

        return p.result ?: def
    }

    /**
     * 基本类型返回值在 null 时的兜底值。
     * 因为 intercept 返回 Object，void/构造方法返回 null，
     * 而基本类型（boolean/int/...）返回 null 会导致框架侧 NPE，故需给默认值。
     */
    private fun defaultValueFor(exec: Executable): Any? {
        val rt = (exec as? Method)?.returnType ?: return null
        return when (rt) {
            java.lang.Boolean.TYPE -> false
            java.lang.Integer.TYPE -> 0
            java.lang.Byte.TYPE -> 0.toByte()
            java.lang.Short.TYPE -> 0.toShort()
            java.lang.Long.TYPE -> 0L
            java.lang.Float.TYPE -> 0f
            java.lang.Double.TYPE -> 0.0
            java.lang.Character.TYPE -> 0.toChar()
            else -> null
        }
    }

    // ---------- 注册日志 ----------

    /** 记录 hook 注册（模式号越界会额外提示，对应原 reg() 的校验） */
    private fun reg(member: Member, cb: XMH) {
        runCatching {
            hookCount++
            val sb = StringBuilder("Hook注册 ")
                .append(member.declaringClass?.simpleName)
                .append(".")
                .append(member.name)
            if (member is Method) sb.append("(").append(member.parameterTypes.size).append(")")

            if (cb is Hook) {
                val mode = cb.mode
                sb.append(" 模式=").append(mode)
                // 有效模式号 1~22，越界说明分发表里漏了分支
                if (mode !in 1..22) sb.append("  <== 模式号越界(有效 1~22)")
            }
            SLog.i(sb.toString())
        }
    }

    // ---------- 日志转发 ----------

    /** 同时写框架日志（LSPosed 管理器可见）和模块日志 */
    @JvmStatic
    fun log(msg: String) {
        fwLog(msg)
        runCatching { SLog.i(msg) }
    }

    @JvmStatic
    fun log(t: Throwable) {
        fwLog("exception ${t}")
        runCatching { SLog.e("exception", t) }
    }

    @JvmStatic
    fun flog(msg: String) = fwLog(msg)

    @JvmStatic
    fun flog(t: Throwable?) {
        runCatching { fwLog("exception ${t?.toString()}") }
    }

    /** 框架日志：优先级 3 = Log.WARN，tag "oupao" */
    private fun fwLog(msg: String) {
        runCatching { xp?.log(3, "oupao", msg) }
    }
}
