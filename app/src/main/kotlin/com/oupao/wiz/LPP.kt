package com.oupao.wiz

/**
 * 名称：LPP —— 一次包加载回调的参数载体（包名 / ClassLoader / 进程名）
 *
 * 进程/调用方：所有被 hook 的进程（由 XInit 构造后交给 Module）
 * 关键点：processName 是去重与进程判别的关键（同一 "android" 包会在多个进程回调）；
 *         findClass 失败必须返回 null 而不是抛异常，上层大量依赖这一点做降级。
 */
class LPP {

    @JvmField
    var packageName: String = ""

    @JvmField
    var classLoader: ClassLoader? = null

    /**
     * 真实进程名（android.os.Process.myProcessName()）。
     * 1820fix: LSPosed 对 scope 里的 "android" 包会在**每个**进程回调 onPackageLoaded，
     * 只靠 packageName 判断会把 systemui 误当成 system_server。
     */
    @JvmField
    var processName: String = ""

    constructor()

    constructor(packageName: String, classLoader: ClassLoader?, processName: String = "") {
        this.packageName = packageName
        this.classLoader = classLoader
        this.processName = processName
    }

    /** 按类名加载目标类；失败返回 null（SystemUI hook 大量依赖此行为，不能抛异常冒泡） */
    fun findClass(name: String): Class<*>? =
        runCatching { Class.forName(name, false, classLoader) }.getOrNull()
}
