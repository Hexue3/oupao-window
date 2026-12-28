package com.oupao.wiz

import android.os.SystemClock

/**
 * 3518：开关「重启后清空多任务列表」的 system_server 侧。
 *
 * 两件事：
 *  1. 开机完成 + user 0 解锁 + 开关打开时，写 `sys.oupao_ocr.recents.clear_at = elapsedRealtime`，
 *     由 launcher 进程的 [RecentsBootClearLauncher] 清 user 0 的多任务；
 *  2. **分身用户（997/998/999）的多任务自己清**：原生 API 只清调用者所在用户（桌面 = user 0）。
 *     launcher 调 `removeAllVisibleRecentTasks()` 时会在 system_server 命中本类的钩子，
 *     开机时也会在写时间戳后延迟几秒自己跑一次。
 *
 * 清分身的做法：逐条 `ActivityTaskSupervisor.removeTask(task,true,true,reason)`（ROM 的
 * `removeTasksByPackageName` 同款）。**不要**用 `RecentTasks.removeAllVisibleTasks(userId)`：
 * 它只处理 `isVisibleRecentTask` 为真的条目，开机从磁盘恢复的旧记录 `hasTask=false` 会被整体跳过。
 *
 * 跨进程只走 `sys.` 属性：`Settings.Global` system_server 写会被 SELinux 拒
 * （实测 global=false），`/data/system/oupao_ocr_cfg` 桌面读不到（实测 at=0）。
 */
internal object RecentsClearBoot {

    private const val TAG = "RecentsClearBoot"
    private const val P_CLEAR_AT = "sys.oupao_ocr.recents.clear_at"
    /** 3502~3508 用过的旧标记文件；现在不再需要，启动时清掉。 */
    private const val OLD_MARKER = "/data/system/oupao_ocr_cfg/oupao_recents_clear_boot_id"

    /** 每个 system_server 进程只排一次；软重启/开机都是新进程，所以都会写一次。 */
    private val scheduled = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 4338 之后补：清空多任务时**分身用户**（997/998/999）的任务不会被清掉。
     *
     * 原因：`ActivityTaskManagerService.removeAllVisibleRecentTasks()` 内部只清
     * `UserHandle.getCallingUserId()`（桌面进程 = user 0）。挂在它 after 里，
     * 对其它用户逐条 `removeTask`，这样“多任务里点清空全部”也能连分身一起清。
     */
    @JvmStatic
    fun install(cl: ClassLoader?) {
        runCatching {
            val atms = Rt.cls(cl, "com.android.server.wm.ActivityTaskManagerService") ?: return@runCatching
            val m = Rt.methodByName(atms, "removeAllVisibleRecentTasks", 0) ?: return@runCatching
            runCatching { m.isAccessible = true }
            XBridge.hookMethod(m, XMH.after { p ->
                val o = p.thisObject ?: return@after
                // 不能在这个钩子里直接清：调用方此刻持着 ATMS 的锁，RecentTasks 内部回调会被卡住
                if (!pending.compareAndSet(false, true)) return@after
                val t = Thread({
                    try {
                        Thread.sleep(1500L)
                        runCatching { clearOtherUsers(o) }
                    } catch (t: Throwable) {
                        SLog.i("$TAG: 分身清理线程异常 " + t.javaClass.simpleName)
                    } finally {
                        pending.set(false)
                    }
                }, "Oupao-RecentsClone")
                t.isDaemon = true
                t.start()
            })
            SLog.i("$TAG: 已挂钩 ATMS#removeAllVisibleRecentTasks（同时清分身用户）")
        }
    }

    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)

    /** 桌面/手动“清空全部”时由钩子间接调用 */
    private fun clearOtherUsers(atms: Any?) {
        val n = clearCloneTasks(atms)
        if (n >= 0) log("清分身任务完成 n=" + n)
    }

    /**
     * 逐条删掉分身用户的任务。
     *
     * 不能用 `RecentTasks.removeAllVisibleTasks(userId)`：它只处理 `isVisibleRecentTask` 为真的条目，
     * 而开机从磁盘恢复的旧记录 `hasTask=false`，会被整体跳过（实测不清）。
     * 这里沿用 ROM 自己 `removeTasksByPackageName` 的路径：`ActivityTaskSupervisor.removeTask(task,true,true,reason)`。
     */
    private fun clearCloneTasks(atms: Any?): Int {
        if (atms == null) return -1
        val recents = FrameworkExt.field(atms, "mRecentTasks") ?: run {
            log("mRecentTasks 取不到")
            return -1
        }
        val tasks = FrameworkExt.field(recents, "mTasks") as? List<*> ?: run {
            log("mTasks 取不到")
            return -1
        }
        val sup = FrameworkExt.field(recents, "mSupervisor") ?: run {
            log("mSupervisor 取不到")
            return -1
        }
        val taskCls = runCatching {
            Class.forName("com.android.server.wm.Task", false, atms.javaClass.classLoader)
        }.getOrNull() ?: run {
            log("Task 类取不到")
            return -1
        }
        val rm = Rt.method(
            sup.javaClass, "removeTask",
            arrayOf(taskCls, java.lang.Boolean.TYPE, java.lang.Boolean.TYPE, java.lang.String::class.java)
        ) ?: run {
            log("removeTask 取不到")
            return -1
        }
        runCatching { rm.isAccessible = true }

        val clones = otherUserIds().toHashSet()
        if (clones.isEmpty()) {
            log("没有分身用户")
            return -1
        }
        val targets = ArrayList<Any>(8)
        for (t in tasks) {
            if (t == null) continue
            val u = FrameworkExt.field(t, "mUserId") as? Int ?: continue
            if (clones.contains(u)) targets.add(t)
        }
        var n = 0
        for (t in targets) {
            val u = FrameworkExt.field(t, "mUserId")
            runCatching { rm.invoke(sup, t, true, true, "oupao-clone-clear") }
                .onSuccess { n++ }
                .onFailure { log("清 task(user=" + u + ") 失败 " + it.javaClass.simpleName) }
        }
        return n
    }

    private fun systemAtms(): Any? = runCatching {
        val cls = Class.forName("android.app.ActivityTaskManager")
        val get = cls.getDeclaredMethod("getService")
        get.isAccessible = true
        get.invoke(null)
    }.getOrNull()

    /** 分身清理只在“清空全部/开机一次”时打几条，走 logcat 防止 SLog 缓冲丢行 */
    private fun log(m: String) {
        runCatching { android.util.Log.i("oupao", "$TAG: $m") }
        SLog.i("$TAG: $m")
    }

    /** 除 system user（id=0）外的所有用户（ColorOS 分身是 997/998/999，工作资料也在其中） */
    private fun otherUserIds(): List<Int> {
        val ctx = Ctx.get() ?: return emptyList()
        val um = ctx.getSystemService(android.content.Context.USER_SERVICE) ?: return emptyList()
        val out = ArrayList<Int>(4)
        for (u in FrameworkExt.usersOf(um)) {
            val id = FrameworkExt.userInfoId(u)
            if (id != 0 && !out.contains(id)) out.add(id)
        }
        return out
    }

    @JvmStatic
    fun schedule() {
        if (!scheduled.compareAndSet(false, true)) {
            return
        }
        val t = Thread({ run() }, "Oupao-RecentsClearBoot")
        t.isDaemon = true
        t.start()
    }

    private fun run() {
        try {
            runCatching { java.io.File(OLD_MARKER).delete() }
            if (!waitBootCompleted()) {
                SLog.i("$TAG: 未等到 boot_completed，本次不清理")
                return
            }
            if (!waitUserUnlocked()) {
                SLog.i("$TAG: user 0 未解锁，本次不清理")
                return
            }
            if (!switchOnWithRetry()) {
                SLog.i("$TAG: 开关关，跳过")
                return
            }
            val at = SystemClock.elapsedRealtime()
            val ok = FlyState.put(P_CLEAR_AT, at.toString())
            SLog.i("$TAG: 已写时间戳 at=" + at + " ok=" + ok)
            // 桌面只清 user 0（binder 的 callingUserId），且启动时序不稳；分身在这里自己清。
            Thread.sleep(6000L)
            clearClonesWithRetry()
        } catch (t: Throwable) {
            SLog.e("$TAG: 异常", t)
        }
    }

    /**
     * 开机清空分身用户（997/998/999）的多任务。
     *
     * ATMS 在 system_server 里就是 binder 本体，`ActivityTaskManager.getService()` 拿到的就是它。
     * 刚开机时 RecentTasks / TaskSupervisor 可能还没就绪，失败就重试（最多 15 次 × 2s）。
     */
    private fun clearClonesWithRetry() {
        repeat(15) { i ->
            val n = clearCloneTasks(systemAtms())
            if (n >= 0) {
                log("开机清分身完成 n=" + n)
                return
            }
            if (i == 0) log("分身清理首次未成功（会重试）")
            Thread.sleep(2000L)
        }
        log("分身清理 15 次都没成功")
    }

    private fun waitBootCompleted(): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 180_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val v = runCatching { Cfg.getProp("sys.boot_completed", "") }.getOrDefault("")
            if (v == "1") {
                return true
            }
            Thread.sleep(500L)
        }
        SLog.i("$TAG: 等 sys.boot_completed 超时")
        return false
    }

    private fun waitUserUnlocked(): Boolean {
        val deadline = SystemClock.elapsedRealtime() + 120_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            val v = runCatching { Cfg.getProp("sys.user.0.ce_available", "") }.getOrDefault("")
            if (v == "true" || v == "1") {
                return true
            }
            Thread.sleep(500L)
        }
        SLog.i("$TAG: 等 user 0 解锁超时")
        return false
    }

    private fun switchOnWithRetry(): Boolean {
        repeat(3) { i ->
            if (Cfg.recentsClearBoot()) {
                return true
            }
            if (i < 2) {
                Thread.sleep(1000L)
            }
        }
        return false
    }
}
