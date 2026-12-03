package com.oupao.wiz

/**
 * 名称：长按静音 + 贴边保活音频护航
 *
 * 进程/调用方：system_server（音频服务 PlaybackActivityMonitor / HardeningEnforcer）
 * 关键点：ColorOS 的 AudioHardening 会把不可见应用按 uid 静音，这里只对当前
 *   贴边任务放行；selfCall 用于区分本类自己发起的 setVolumeForUid，避免被同一钩子误改。
 */
object Mute {
    @JvmField
    var sPam: Any? = null
    @JvmField
    var sSet: java.util.HashSet<Int>? = null

    /** 本类自己在调 setVolumeForUid 时置位，避免被「贴边保活」钩子误改 */
    @Volatile
    private var selfCall = false

    @JvmStatic
    fun install(p3: ClassLoader?) {
        val cls = try {
            sSet = java.util.HashSet()
            Rt.cls(p3, "com.android.server.audio.PlaybackActivityMonitorExtImpl")
        } catch (t: Throwable) {
            SLog.e("Mute: install 异常", t)
            return
        }
        if (cls == null) {
            Diag.put("Mute", "0")
            SLog.i("Mute: 未找到 PlaybackActivityMonitorExtImpl")
            return
        }
        // 构造钩子只用来抓播放活动监视器实例（ExtImpl），存进 sPam 供 toggle 反射调用
        XBridge.hookAllConstructors(cls, `Mute$C1`())
        hookDockAudio(cls)
        SLog.i("Mute: 静音通道挂钩完成")
    }

    /**
     * 贴边保活的声音护航：
     * ColorOS 的 AudioHardening 会把「不可见应用」的后台播放按 uid 静音
     * （日志 `AudioHardening background playback would be muted ... reason`，
     * 播放器状态变成 `mutedState:clientVolume`）。贴边窗口 visible=false，
     * 于是游戏贴边后没声音；息屏/亮屏重新评估策略才恢复。
     *
     * 系统真实路径（services.jar 反查）：
     *  - `PlaybackActivityMonitor.scheduleAppPauseCheck(int, String, int, int)`：
     *    应用"暂停"后延迟检查 → `fadeOutPlayers` 淡出静音；
     *  - `HardeningEnforcer.blockVolumeMethod/blockFocusMethod`：
     *    后台应用调用音量/焦点 API 被拒 → 触发后台播放静音。
     * 这里只对**当前贴边任务**放行/跳过，其余应用保持系统原行为。
     */
    private fun hookDockAudio(cls: Class<*>) {
        // 1) setVolumeForUid(0) 反向兜底（原实现，保留）
        try {
            val m = Rt.method(
                cls, "setVolumeForUid",
                arrayOf<Class<*>>(java.lang.Float.TYPE, java.lang.Integer.TYPE, String::class.java, java.lang.Boolean.TYPE)
            )
            if (m == null) {
                SLog.i("Mute: 未找到 setVolumeForUid，贴边护航未安装")
            } else {
                XBridge.hookMethod(m, object : XMH() {
                    override fun beforeHookedMethod(p: XMP) {
                        try {
                            if (selfCall) return
                            val vol = (p.args.getOrNull(0) as? Number)?.toFloat() ?: return
                            if (vol > 0.01f) return          // 只拦"静音"方向的调用
                            val uid = (p.args.getOrNull(1) as? Number)?.toInt() ?: return
                            if (sSet?.contains(uid) == true) return   // 用户长按静音优先
                            if (!isDocked(null, uid)) return
                            p.setArg(0, 1.0f)
                            SLog.r("AudioGuard", "贴边保活: 阻止 setVolumeForUid 静音 uid=$uid", 3000L)
                        } catch (ignore: Throwable) {
                        }
                    }
                })
                SLog.i("Mute: setVolumeForUid 贴边护航已挂钩")
            }
        } catch (t: Throwable) {
            SLog.e("Mute: 贴边护航挂钩异常", t)
        }

        // 2) 暂停检查 → 淡出静音：贴边任务直接跳过检查
        try {
            val pam = Rt.cls(cls.classLoader, "com.android.server.audio.PlaybackActivityMonitor")
            val m = if (pam != null) Rt.methodByName(pam, "scheduleAppPauseCheck", 4) else null
            if (m != null) {
                XBridge.hookMethod(m, object : XMH() {
                    override fun beforeHookedMethod(p: XMP) {
                        try {
                            val pkg = p.args.getOrNull(1) as? String
                            if (!isDocked(pkg, null)) return
                            p.setResult(null)
                            SLog.r("AudioGuard", "贴边保活: 跳过暂停淡出检查 pkg=$pkg", 3000L)
                        } catch (ignore: Throwable) {
                        }
                    }
                })
                SLog.i("Mute: scheduleAppPauseCheck 贴边护航已挂钩")
            } else {
                SLog.i("Mute: 未找到 scheduleAppPauseCheck(4)")
            }
        } catch (t: Throwable) {
            SLog.e("Mute: scheduleAppPauseCheck 挂钩异常", t)
        }

        // 3) HardeningEnforcer：贴边任务的音量/焦点 API 不被拒（不触发后台播放静音）
        try {
            val he = Rt.cls(cls.classLoader, "com.android.server.audio.HardeningEnforcer")
            if (he == null) {
                SLog.i("Mute: 未找到 HardeningEnforcer（无音频硬化）")
            } else {
                val allow = object : XMH() {
                    override fun beforeHookedMethod(p: XMP) {
                        try {
                            var uid: Int? = null
                            var pkg: String? = null
                            for (a in p.args) {
                                if (a is String && pkg == null) pkg = a
                                if (a is Number && uid == null) uid = a.toInt()
                            }
                            if (!isDocked(pkg, uid)) return
                            p.setResult(false)
                            SLog.r("AudioGuard", "贴边保活: 放行硬化拦截 uid=$uid pkg=$pkg", 3000L)
                        } catch (ignore: Throwable) {
                        }
                    }
                }
                val mv = Rt.methodByName(he, "blockVolumeMethod", 3)
                if (mv != null) {
                    XBridge.hookMethod(mv, allow)
                    SLog.i("Mute: Hardening blockVolumeMethod 已挂钩")
                }
                val mf = Rt.methodByName(he, "blockFocusMethod", 8)
                if (mf != null) {
                    XBridge.hookMethod(mf, allow)
                    SLog.i("Mute: Hardening blockFocusMethod 已挂钩")
                }
            }
        } catch (t: Throwable) {
            SLog.e("Mute: Hardening 挂钩异常", t)
        }

        // 4) 淡出静音：fadeOutPlayers(FocusRequester, FocusRequester) —— 贴边任务不淡出
        try {
            val pam = Rt.cls(cls.classLoader, "com.android.server.audio.PlaybackActivityMonitor")
            val m = if (pam != null) Rt.methodByName(pam, "fadeOutPlayers", 2) else null
            if (m != null) {
                XBridge.hookMethod(m, object : XMH() {
                    override fun beforeHookedMethod(p: XMP) {
                        try {
                            for (a in p.args) {
                                if (a == null) continue
                                val u = (Rt.get(a, "mCallingUid") as? Number)?.toInt()
                                val pk = Rt.get(a, "mPackageName") as? String
                                if (isDocked(pk, u)) {
                                    p.setResult(false)
                                    SLog.r("AudioGuard", "贴边保活: 跳过淡出静音 uid=$u pkg=$pk", 3000L)
                                    return
                                }
                            }
                        } catch (ignore: Throwable) {
                        }
                    }
                })
                SLog.i("Mute: fadeOutPlayers 贴边护航已挂钩")
            } else {
                SLog.i("Mute: 未找到 fadeOutPlayers(2)")
            }
        } catch (t: Throwable) {
            SLog.e("Mute: fadeOutPlayers 挂钩异常", t)
        }
    }

    /** 目标是否就是当前"贴边保活"的任务（pkg/uid 传一个即可） */
    private fun isDocked(pkg: String?, uid: Int?): Boolean {
        if (!Dock.keepOn()) return false
        val task = Dock.sTask ?: return false
        if (Dock.sId != 0 && FlyH.taskById(Dock.sId) == null) return false
        val dockedPkg = Dock.sPkg
        if (pkg != null && dockedPkg != null && pkg == dockedPkg) return true
        val tu = Win.taskUid(task)
        return uid != null && tu >= 0 && uid == tu
    }

    private fun logToggle(unmuting: Boolean, uid: Int, pkg: String?) {
        SLog.i("长按静音: pkg=$pkg uid=$uid -> ${if (!unmuting) "已静音" else "已恢复"}")
    }

    private fun setVol(vol: Float, uid: Int, pkg: String?): Boolean {
        val pam = try {
            sPam
        } catch (t: Throwable) {
            SLog.e("Mute: setVolumeForUid 异常", t)
            return false
        } ?: return false
        val m = Rt.method(
            pam.javaClass, "setVolumeForUid",
            arrayOf<Class<*>>(java.lang.Float.TYPE, java.lang.Integer.TYPE, String::class.java, java.lang.Boolean.TYPE)
        ) ?: return false
        m.isAccessible = true
        selfCall = true
        try {
            m.invoke(pam, vol, uid, pkg ?: "", true)
        } catch (t: Throwable) {
        } finally {
            selfCall = false
        }
        return true
    }

    @JvmStatic
    fun toggle(uid: Int, pkg: String?) {
        if (sPam == null) {
            SLog.i("Mute: 通道未就绪")
            return
        }
        var set = sSet
        if (set == null) {
            set = java.util.HashSet()
            sSet = set
        }
        val muted = set.contains(uid)
        // 集合中存在 = 已由本功能静音 → 本次恢复 1.0；否则压到 0 并记入集合
        val vol = if (muted) 1.0f else 0f
        if (setVol(vol, uid, pkg)) {
            if (muted) set.remove(uid) else set.add(uid)
            logToggle(muted, uid, pkg)
        } else {
            SLog.i("长按静音: 调用失败 pkg=$pkg")
        }
    }
}
