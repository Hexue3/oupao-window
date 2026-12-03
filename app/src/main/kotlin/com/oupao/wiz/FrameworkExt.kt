package com.oupao.wiz

/**
 * 框架隐藏 API / ColorOS 专有 API 的反射桥接层。
 *
 * <p>为什么需要这一层：这些 API 在 AOSP 与公开 SDK 里都不存在或被隐藏：
 * <ul>
 *   <li>{@code android.os.SystemProperties} —— 隐藏类，读系统属性用</li>
 *   <li>{@code android.os.UserHandle.of(int)} / {@code myUserId()} —— 隐藏方法</li>
 *   <li>{@code android.os.UserManager.getUsers()} —— 隐藏方法（公开的是 getUserProfiles）</li>
 *   <li>{@code android.graphics.drawable.AdaptiveIconDrawable.getLayerCount()/getLayer(int)}
 *       —— ColorOS 私有扩展，公开 SDK 里没有</li>
 * </ul>
 *
 * <p>这些 API 在目标设备（ColorOS）上确实存在，直接写会编译不过；
 * 写成反射则编译期无需依赖，运行时按可用性降级——取不到就返回兜底值，
 * 绝不抛异常打断业务流程。
 *
 * <p>所有方法都是「尽力而为」语义：反射失败时返回 null / 0 / 空串，
 * 调用方不需要写 try-catch。
 */
object FrameworkExt {

    // ---------------- SystemProperties ----------------

    /** 读系统属性，取不到返回空串。 */
    @JvmStatic
    fun sysProp(key: String): String = sysProp(key, "")

    /** 读系统属性，取不到返回默认值 {@code def}。 */
    @JvmStatic
    fun sysProp(key: String, def: String): String {
        try {
            val c = Class.forName("android.os.SystemProperties")
            val m = c.getMethod("get", String::class.java, String::class.java)
            val v = m.invoke(null, key, def)
            return if (v == null) def else v.toString()
        } catch (t: Throwable) {
            return def
        }
    }

    // ---------------- UserHandle / UserManager ----------------

    /** 当前用户 id，取不到返回 0。 */
    @JvmStatic
    fun myUserId(): Int {
        try {
            val c = Class.forName("android.os.UserHandle")
            val m = c.getMethod("myUserId")
            val v = m.invoke(null)
            return if (v is Int) v else 0
        } catch (t: Throwable) {
            return 0
        }
    }

    /**
     * 构造指定 uid 对应的 UserHandle，取不到返回 null。
     *
     * <p>{@code android.os.UserHandle} 本身是公开类（只有 of() 等是
     * &#64;hide），所以可以直接用真实类型做返回值——
     * {@code Context.startActivityAsUser(Intent, UserHandle)} 与
     * {@code LauncherApps.startMainActivity(ComponentName, UserHandle, ...)}
     * 都要求这个类型，返 Object 会报「找不到符号」。
     */
    @JvmStatic
    fun userHandleOf(uid: Int): android.os.UserHandle? {
        try {
            // of() 是 @hide，编译期拿不到；用反射调，返回值仍是真实类型
            val m = android.os.UserHandle::class.java.getMethod("of", Int::class.javaPrimitiveType)
            return m.invoke(null, uid) as? android.os.UserHandle
        } catch (t: Throwable) {
            return null
        }
    }

    /** UserHandle 的 Class 对象（隐藏类，运行时反射获取），取不到返回 null。 */
    @JvmStatic
    fun userHandleClass(): Class<*>? {
        try {
            return Class.forName("android.os.UserHandle")
        } catch (t: Throwable) {
            return null
        }
    }

    /**
     * UserManager.getUsers()，取不到返回空 List。
     *
     * <p>实现里调用点紧接着就是 {@code List.iterator()}，所以必须返回 List
     * （早先返 Object[]，编译期报「找不到符号 iterator()」）。
     */
    @JvmStatic
    fun usersOf(userManager: Any?): List<Any?> {
        val empty: List<Any?> = java.util.Collections.emptyList()
        if (userManager == null) {
            return empty
        }
        try {
            val m = userManager.javaClass.getMethod("getUsers")
            val v = m.invoke(userManager)
            if (v is java.util.List<*>) {
                return java.util.ArrayList<Any?>(v)
            }
            if (v is Array<*>) {
                return java.util.Arrays.asList(*v)
            }
        } catch (t: Throwable) {
            // 退回到公开 API
        }
        try {
            val m = userManager.javaClass.getMethod("getUserProfiles")
            val v = m.invoke(userManager)
            if (v is java.util.List<*>) {
                return java.util.ArrayList<Any?>(v)
            }
            if (v is Array<*>) {
                return java.util.Arrays.asList(*v)
            }
        } catch (t: Throwable) {
            // ignore
        }
        return empty
    }

    /** UserInfo.id，取不到返回 0。 */
    @JvmStatic
    fun userInfoId(userInfo: Any?): Int {
        if (userInfo == null) {
            return 0
        }
        try {
            val f = userInfo.javaClass.getField("id")
            val v = f.get(userInfo)
            return if (v is Int) v else 0
        } catch (t: Throwable) {
            return 0
        }
    }

    // ---------------- ColorOS AdaptiveIconDrawable ----------------

    /** ColorOS 扩展：AdaptiveIconDrawable 的图层数，取不到返回 0。 */
    @JvmStatic
    fun adaptiveIconLayerCount(drawable: Any?): Int {
        if (drawable == null) {
            return 0
        }
        try {
            val m = drawable.javaClass.getMethod("getLayerCount")
            val v = m.invoke(drawable)
            return if (v is Int) v else 0
        } catch (t: Throwable) {
            return 0
        }
    }

    /** ColorOS 扩展：取 AdaptiveIconDrawable 的第 index 个图层，取不到返回 null。 */
    @JvmStatic
    fun adaptiveIconLayer(drawable: Any?, index: Int): Any? {
        if (drawable == null) {
            return null
        }
        try {
            val m = drawable.javaClass.getMethod("getLayer", Int::class.javaPrimitiveType)
            return m.invoke(drawable, index)
        } catch (t: Throwable) {
            return null
        }
    }

    /**
     * 取 Drawable 的某个图层（兼容 ColorOS 扩展与标准 API），取不到返回 null。
     * 返回 Drawable 而不是 Object：调用点紧接着就是 setBounds/draw，
     * 收成 Object 会让 编译期报「找不到符号」。
     */
    @JvmStatic
    fun drawableLayer(drawable: Any?, index: Int): android.graphics.drawable.Drawable? {
        if (drawable == null) {
            return null
        }
        // 优先 ColorOS 扩展
        val o = adaptiveIconLayer(drawable, index)
        if (o != null) {
            return o as? android.graphics.drawable.Drawable
        }
        try {
            val m = drawable.javaClass.getMethod("getLayer", Int::class.javaPrimitiveType)
            return m.invoke(drawable, index) as? android.graphics.drawable.Drawable
        } catch (t: Throwable) {
            return null
        }
    }

    /** 取 Drawable 的图层数（兼容 ColorOS 扩展），取不到返回 0。 */
    @JvmStatic
    fun drawableLayerCount(drawable: Any?): Int {
        if (drawable == null) {
            return 0
        }
        val n = adaptiveIconLayerCount(drawable)
        if (n > 0) {
            return n
        }
        try {
            val m = drawable.javaClass.getMethod("getLayerCount")
            val v = m.invoke(drawable)
            return if (v is Int) v else 0
        } catch (t: Throwable) {
            return 0
        }
    }

    // ---------------- 通用工具 ----------------

    /**
     * 安全地读取实例字段值（兼容隐藏字段），取不到返回 null。
     *
     * 会沿父类链向上找：system_server 里很多对象（如 ATMS）运行时是厂商子类，
     * 字段声明在父类上，只查 `obj.javaClass` 会漏（实测 ATMS.mRecentTasks 就是这种）。
     */
    @JvmStatic
    fun field(obj: Any?, name: String): Any? {
        if (obj == null) {
            return null
        }
        var c: Class<*>? = obj.javaClass
        while (c != null) {
            try {
                val f = c.getDeclaredField(name)
                f.isAccessible = true
                return f.get(obj)
            } catch (t: Throwable) {
                // 继续往上找
            }
            c = c.superclass
        }
        return null
    }

    /** 安全地调用无参方法，取不到返回 null。 */
    @JvmStatic
    fun call(obj: Any?, name: String): Any? {
        if (obj == null) {
            return null
        }
        try {
            val m = obj.javaClass.getMethod(name)
            return m.invoke(obj)
        } catch (t: Throwable) {
            return null
        }
    }

    // ---------------- @hide：Context.startActivityAsUser ----------------

    /** Context.startActivityAsUser(Intent, UserHandle)——@hide，反射调用。 */
    @JvmStatic
    fun startActivityAsUser(context: Any?, intent: Any?, user: Any?) {
        if (context == null || intent == null) {
            return
        }
        try {
            val m = context.javaClass.getMethod(
                "startActivityAsUser",
                android.content.Intent::class.java,
                android.os.UserHandle::class.java
            )
            m.invoke(context, intent, user)
        } catch (t: Throwable) {
            try {
                context.javaClass.getMethod("startActivity", android.content.Intent::class.java)
                    .invoke(context, intent)
            } catch (ignored: Throwable) {
            }
        }
    }

    // ---------------- @hide：PendingIntent.getIntent / send ----------------

    /** PendingIntent.getIntent()——@hide。 */
    @JvmStatic
    fun pendingIntentGetIntent(pi: Any?): android.content.Intent? {
        if (pi == null) {
            return null
        }
        try {
            val m = pi.javaClass.getMethod("getIntent")
            return m.invoke(pi) as? android.content.Intent
        } catch (t: Throwable) {
            return null
        }
    }

    /** PendingIntent.send(Context)——@hide 的单参重载。 */
    @JvmStatic
    fun pendingIntentSend(pi: Any?, context: Any?): Boolean {
        if (pi == null) {
            return false
        }
        try {
            val m = pi.javaClass.getMethod("send", android.content.Context::class.java)
            m.invoke(pi, context)
            return true
        } catch (ignored: Throwable) {
            return false
        }
    }

    /** PendingIntent.send(Context, int, Intent, OnFinished, Handler, String, Bundle)。 */
    @JvmStatic
    fun pendingIntentSendFull(
        pi: Any?, context: Any?, code: Int,
        intent: Any?, onFinished: Any?,
        handler: Any?, str: String?, bundle: Any?
    ): Boolean {
        if (pi == null) {
            return false
        }
        try {
            val m = pi.javaClass.getMethod(
                "send",
                android.content.Context::class.java, Int::class.javaPrimitiveType,
                android.content.Intent::class.java,
                Class.forName("android.app.PendingIntent\$OnFinished"),
                android.os.Handler::class.java, String::class.java, android.os.Bundle::class.java
            )
            m.invoke(pi, context, code, intent, onFinished, handler, str, bundle)
            return true
        } catch (ignored: Throwable) {
            return false
        }
    }

    /**
     * AppOpsManager.checkOpNoThrow(int op, int uid, String pkg)。
     *
     * 这个重载在 android-35 的 stub jar 里是 @hide（只剩 String 版），
     * 设备运行时却一直都在——原实现调的就是它，所以走反射。
     * 取不到时返回 0（MODE_ALLOWED），与原逻辑的默认值一致。
     */
    @JvmStatic
    fun appOpsCheck(appOps: Any?, op: Int, uid: Int, pkg: String?): Int {
        if (appOps == null) {
            return 0
        }
        try {
            val m = appOps.javaClass.getMethod(
                "checkOpNoThrow", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType,
                String::class.java
            )
            val r = m.invoke(appOps, op, uid, pkg)
            if (r is Int) {
                return r
            }
        } catch (ignored: Throwable) {
        }
        return 0
    }
}
