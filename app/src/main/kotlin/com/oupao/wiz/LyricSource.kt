package com.oupao.wiz

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import org.json.JSONObject

/**
 * 名称：LyricSource —— 状态栏歌词数据源（SystemUI 进程）
 *
 * 协议来自 Flyme 的状态栏歌词（本地 Flyme 12.6 反编译确认）：
 *   音乐 App 把「当前一句歌词」写进同一常驻通知的 tickerText，并带上 Flyme 私有标志
 *   FLAG_ALWAYS_SHOW_TICKER(0x1000000)；Flyme 的 AdvertTickerView.addNotification() 在
 *   「有该标志 + tickerText 非空 + !isClearable + 媒体正在播放」时，把 tickerText 显示到
 *   状态栏（TextSwitcher 切换 + 跑马灯 + DarkIconDispatcher 跟着色）。
 *
 * 本类的职责：在 SystemUI 里旁听通知更新，取出 tickerText 交给显示层；播放状态用公开
 * MediaSessionManager 判定（暂停时隐藏，恢复后先显示上一句，等 App 下一次更新）。
 * 通知本身来自音乐 App（由 FlymeSpoof 让 App 认为自己是魅族机型后再打开它的状态栏歌词开关）。
 *
 * 热路径约束：通知回调里只做两次 int/空值判断，不带标志的通知直接返回，不投 Handler。
 */
object LyricSource {

    fun interface Listener {
        /** text = null → 隐藏；非空 → 显示这一句。回调在主线程。 */
        fun onLine(text: String?)
    }

    private const val TAG = "OupaoLyrics"
    /** Flyme Notification.FLAG_ALWAYS_SHOW_TICKER（greylist，值为 0x1000000） */
    private const val FLAG_ALWAYS_SHOW_TICKER = 0x1000000

    private val handler = Handler(Looper.getMainLooper())

    private var listener: Listener? = null
    /** 默认直接读配置：即使 SystemUI Application 回调没来，ticker 旁听仍能按开关工作 */
    private var gate: () -> Boolean = { Cfg.statusLyrics() }
    private var installed = false

    // ---- 当前 ticker 通知（暂停时保留，恢复后先显示上一句） ----
    @Volatile private var tickerKey: String? = null
    private var tickerText: String? = null
    private var lastEmitted: String? = null

    // ---- 媒体播放状态 ----
    private var mediaPlaying = true   // MediaSessionManager 不可用时按“在播”处理，不误伤歌词
    private var started = false
    private var manager: MediaSessionManager? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val state = HashMap<MediaSession.Token, PlaybackState?>()
    private val callbacks = HashMap<MediaSession.Token, MediaController.Callback>()
    private val controllers = HashMap<MediaSession.Token, MediaController>()

    // ---- 标题歌词源（免作用域）：部分 App（魅族版 QQ）把当前歌词写进 MediaMetadata 标题 ----
    private val TITLE_LYRIC_PKGS = setOf("com.meizu.media.music")
    private var titleLine: String? = null
    private var titlePkg: String? = null
    private var titleAt = 0L
    /** 标题在短时间连续变化，才认定它在写歌词（否则可能是歌名） */
    private var titleActive = false

    // ---- ColorOS lyricInfo 通道（QQ 音乐等：元数据里带整首 LRC 时间轴） ----
    private var lyricLines: List<Pair<Long, String>> = emptyList()
    private var lyricController: MediaController? = null
    private var lyricIdx = -1
    private var polling = false

    // ---------------- 安装（SystemUI 进程） ----------------

    /**
     * 挂 SystemUI 的通知监听。返回真正挂上的 hook 数（0 = 没找到监听类，功能不可用）。
     *
     * 监听类候选与 BubbleNotify 在 ColorOS 16/17 上实测的一致；ColorOS 的 SystemUI
     * 通知监听可能在 AOSP/oplus 两套命名里。
     */
    @JvmStatic
    fun install(cl: ClassLoader?, l: Listener? = null): Int {
        if (l != null) listener = l
        if (installed) return 0
        installed = true
        val names = arrayOf(
            "com.android.systemui.statusbar.NotificationListener",
            "com.android.systemui.statusbar.phone.NotificationListenerWithPlugins",
            "com.oplus.systemui.statusbar.NotificationListener",
            "com.oplus.systemui.statusbar.phone.NotificationListenerWithPlugins",
            "com.oplus.systemui.statusbar.notification.NotificationListener",
        )
        var n = 0
        for (name in names) {
            val cls = runCatching { Rt.cls(cl, name) }.getOrNull() ?: continue
            for (m in cls.declaredMethods) {
                val ps = m.parameterTypes
                if (ps.isEmpty() || !StatusBarNotification::class.java.isAssignableFrom(ps[0])) continue
                when (m.name) {
                    "onNotificationPosted" -> {
                        runCatching { m.isAccessible = true }
                        val cb = object : XMH() {
                            override fun afterHookedMethod(param: XMP) {
                                val sbn = param.args.getOrNull(0) as? StatusBarNotification ?: return
                                // 快路径：绝大多数通知没有 Flyme ticker 标志，直接返回
                                val flags = sbn.notification?.flags ?: 0
                                val hasTicker = sbn.notification?.tickerText != null
                                if (!hasTicker && (flags and FLAG_ALWAYS_SHOW_TICKER) == 0) {
                                    if (sbn.key != tickerKey) return
                                    handler.post { onPosted(sbn) }
                                    return
                                }
                                handler.post { onPosted(sbn) }
                            }
                        }
                        if (XBridge.hookMethod(m, cb) != null) n++
                    }
                    "onNotificationRemoved" -> {
                        runCatching { m.isAccessible = true }
                        val cb = object : XMH() {
                            override fun afterHookedMethod(param: XMP) {
                                val sbn = param.args.getOrNull(0) as? StatusBarNotification ?: return
                                if (sbn.key != tickerKey) return
                                handler.post { hide() }
                            }
                        }
                        if (XBridge.hookMethod(m, cb) != null) n++
                    }
                }
            }
        }
        SLog.i("$TAG: 通知 ticker 旁听 挂上=$n")
        return n
    }

    /** SystemUI Application 就绪后启动媒体状态判定 */
    @JvmStatic
    fun start(ctx: Context, gate: () -> Boolean, l: Listener) {
        listener = l
        this.gate = gate
        if (started) {
            refresh()
            return
        }
        runCatching {
            val m = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: throw IllegalStateException("没有 MediaSessionManager")
            manager = m
            val sl = MediaSessionManager.OnActiveSessionsChangedListener { list -> rebind(list) }
            sessionsListener = sl
            m.addOnActiveSessionsChangedListener(sl, null, handler)
            rebind(m.getActiveSessions(null))
            started = true
            startPoll()
            SLog.i("$TAG: 媒体播放状态旁听已挂")
        }.onFailure {
            // 拿不到就按“在播”处理：ticker 本身已足够判定歌词场景，不至于整段隐藏
            mediaPlaying = true
            SLog.e("$TAG: 媒体状态旁听失败（按在播处理）", it)
        }
    }

    @JvmStatic
    fun stop() {
        stopPoll()
        lyricLines = emptyList()
        lyricController = null
        lyricIdx = -1
        titleLine = null
        titlePkg = null
        titleAt = 0L
        titleActive = false
        handler.removeCallbacksAndMessages(null)
        runCatching { sessionsListener?.let { manager?.removeOnActiveSessionsChangedListener(it) } }
        sessionsListener = null
        for ((token, cb) in callbacks) runCatching { controllers[token]?.unregisterCallback(cb) }
        callbacks.clear()
        controllers.clear()
        state.clear()
        started = false
        tickerKey = null
        tickerText = null
        lastEmitted = null
    }

    /** 开关/宿主变化后重算一次当前应显示的内容 */
    @JvmStatic
    fun refresh() {
        if (!gate()) {
            hide()
            return
        }
        val t = tickerText
        if (t != null && mediaPlaying) {
            if (t != lastEmitted) emit(t) else listener?.onLine(t)
        } else {
            hide()
        }
    }

    /**
     * 当前播放进度（毫秒）；拿不到返回 -1。
     * 用来精确计算「这一句唱了多久」：相邻两句的 position 差就是这一句的真实演唱时长，
     * 不受暂停、开头空拍影响。
     */
    @JvmStatic
    fun positionMs(): Long {
        for (c in controllers.values) {
            val st = runCatching { c.playbackState }.getOrNull() ?: continue
            if (st.state == PlaybackState.STATE_PLAYING) return st.position
        }
        return -1L
    }

    // ---------------- 元数据输入（lyricInfo / 标题歌词） ----------------

    private fun onMetadata(c: MediaController, md: MediaMetadata?) {
        if (md == null) return
        applyLyricInfo(c, md)
        applyTitleLyric(c, md)
    }

    /**
     * ColorOS lyricInfo：`{"noLyric":false,"lyric":"[00:12.34]歌词\n..."}`，自带时间轴。
     * 解析成 (毫秒 → 句子) 后按播放进度推进；Flyme ticker 有数据时优先 ticker，避免双源打架。
     */
    private fun applyLyricInfo(c: MediaController, md: MediaMetadata) {
        val raw = runCatching { md.getString("lyricInfo") }.getOrNull()
        if (raw.isNullOrEmpty()) {
            clearLyricInfo()
            return
        }
        val lrc = runCatching {
            val o = JSONObject(raw)
            if (o.optBoolean("noLyric")) "" else o.optString("lyric")
        }.getOrDefault("")
        val lines = parseLrc(lrc)
        if (lines.isEmpty()) {
            clearLyricInfo()
            return
        }
        lyricController = c
        lyricLines = lines
        lyricIdx = -1
        startPoll()
    }

    /**
     * 标题歌词源：魅族版 QQ 把「当前这句」直接写进 MediaMetadata 的 TITLE（流体云显示的也是它）。
     * 这条数据在 SystemUI 侧就能读到，不需要注入 App、不需要作用域。
     * 只在没有 Flyme ticker、也没有 lyricInfo 时使用，避免把歌名当歌词。
     */
    private fun applyTitleLyric(c: MediaController, md: MediaMetadata) {
        val pkg = runCatching { c.packageName }.getOrNull() ?: return
        if (pkg !in TITLE_LYRIC_PKGS) {
            if (titlePkg != null && titlePkg != pkg) {
                titlePkg = null
                titleLine = null
            }
            return
        }
        val t = runCatching { md.description?.title?.toString() }.getOrNull()?.trim()
        if (t.isNullOrEmpty()) return
        if (t == titleLine) return
        val now = android.os.SystemClock.uptimeMillis()
        // 20 秒内标题再次变化 → 它在逐句更新，可当歌词用；切歌（间隔久）会重置判定
        titleActive = titleAt > 0L && now - titleAt < 20_000L
        titleAt = now
        titleLine = t
        titlePkg = pkg
        if (titleActive && gate() && mediaPlaying && tickerText == null && lyricLines.isEmpty()) emit(t)
    }

    private fun clearLyricInfo() {
        lyricLines = emptyList()
        lyricController = null
        lyricIdx = -1
        stopPoll()
        if (tickerText == null && lastEmitted != null) emit(null)
    }

    /** LRC 解析：支持一行多个 [mm:ss.xx] 标签；忽略 [ar:][ti:] 等元信息行 */
    private fun parseLrc(lrc: String): List<Pair<Long, String>> {
        if (lrc.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Long, String>>()
        for (rawLine in lrc.split('\n')) {
            var s = rawLine.trim()
            if (s.isEmpty()) continue
            val times = ArrayList<Long>()
            while (s.startsWith("[")) {
                val end = s.indexOf(']')
                if (end <= 1) break
                val tag = s.substring(1, end)
                val t = parseLrcTime(tag)
                if (t == null) break
                times.add(t)
                s = s.substring(end + 1)
            }
            if (times.isEmpty() || s.isEmpty()) continue
            for (t in times) out.add(t to s)
        }
        out.sortBy { it.first }
        return out
    }

    private fun parseLrcTime(tag: String): Long? {
        // mm:ss 或 mm:ss.xx / mm:ss.xxx
        val m = Regex("^(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?$").find(tag.trim()) ?: return null
        val min = m.groupValues[1].toLongOrNull() ?: return null
        val sec = m.groupValues[2].toLongOrNull() ?: return null
        val fracRaw = m.groupValues[3]
        val ms = when (fracRaw.length) {
            0 -> 0L
            1 -> fracRaw.toLong() * 100
            2 -> fracRaw.toLong() * 10
            else -> fracRaw.padEnd(3, '0').substring(0, 3).toLong()
        }
        return min * 60_000 + sec * 1000 + ms
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!polling) return
            // 看门狗：直接查会话真实状态。暂停/停止后回调有延迟时，也能在 300ms 内收起歌词。
            val actuallyPlaying = controllers.values.any { ctl ->
                runCatching { ctl.playbackState?.state == PlaybackState.STATE_PLAYING }
                    .getOrDefault(false)
            }
            if (!actuallyPlaying) {
                if (gate() && lastEmitted != null) emit(null)
                handler.postDelayed(this, 500L)
                return
            }
            val c = lyricController
            if (c != null && gate() && tickerText == null && mediaPlaying) {
                val pos = runCatching { c.playbackState?.position ?: -1L }.getOrDefault(-1L)
                if (pos >= 0) {
                    var idx = -1
                    for (i in lyricLines.indices) {
                        if (lyricLines[i].first <= pos) idx = i else break
                    }
                    if (idx != lyricIdx) {
                        lyricIdx = idx
                        emit(if (idx >= 0) lyricLines[idx].second else null)
                    }
                }
            }
            handler.postDelayed(this, 300L)
        }
    }

    private fun startPoll() {
        if (polling) return
        polling = true
        handler.postDelayed(pollRunnable, 250L)
    }

    private fun stopPoll() {
        polling = false
        handler.removeCallbacks(pollRunnable)
    }

    // ---------------- 通知 ticker ----------------

    private fun onPosted(sbn: StatusBarNotification) {
        val n = sbn.notification
        val text = n?.tickerText?.toString()?.trim()
        val flyme = n != null && (n.flags and FLAG_ALWAYS_SHOW_TICKER) != 0
        val ok = gate() && flyme && !text.isNullOrEmpty() && !sbn.isClearable && mediaPlaying
        if (!ok) {
            // 当前正在显示的这条通知被更新成“不再像歌词”——按 Flyme 的语义收起
            if (sbn.key != null && sbn.key == tickerKey) hide()
            return
        }
        if (sbn.key == tickerKey && text == tickerText) return
        tickerKey = sbn.key
        tickerText = text
        emit(text!!)
    }

    private fun hide() {
        tickerKey = null
        tickerText = null
        if (lastEmitted != null) emit(null)
    }

    private fun emit(text: String?) {
        lastEmitted = text
        runCatching { listener?.onLine(text) }
    }

    // ---------------- 媒体播放状态 ----------------

    private fun rebind(list: List<MediaController>?) {
        val seen = HashSet<MediaSession.Token>()
        for (c in list ?: emptyList()) {
            val token = runCatching { c.sessionToken }.getOrNull() ?: continue
            seen.add(token)
            if (callbacks.containsKey(token)) continue
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(st: PlaybackState?) {
                    state[token] = st
                    updatePlaying()
                }

                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    onMetadata(c, metadata)
                }

                override fun onSessionDestroyed() {
                    callbacks.remove(token)?.let { runCatching { c.unregisterCallback(it) } }
                    controllers.remove(token)
                    state.remove(token)
                    if (lyricController?.sessionToken == token) clearLyricInfo()
                    if (titlePkg != null && runCatching { c.packageName }.getOrNull() == titlePkg) {
                        titlePkg = null
                        titleLine = null
                    }
                    updatePlaying()
                }
            }
            runCatching {
                c.registerCallback(cb, handler)
                callbacks[token] = cb
                controllers[token] = c
                state[token] = c.playbackState
                onMetadata(c, c.metadata)
            }
        }
        val stale = callbacks.keys.filter { !seen.contains(it) }
        for (token in stale) {
            val cb = callbacks.remove(token)
            controllers.remove(token)?.let { c ->
                cb?.let { runCatching { c.unregisterCallback(it) } }
            }
            state.remove(token)
        }
        updatePlaying()
    }

    private fun updatePlaying() {
        // 没有任何会话信息时按“在播”处理：ticker 的 Flyme 标志本身已经足够判定场景，
        // 避免 MediaSessionManager 权限/时序问题把歌词误伤成永不显示。
        if (state.isEmpty()) {
            mediaPlaying = true
            return
        }
        val playing = state.values.any { it?.state == PlaybackState.STATE_PLAYING }
        if (playing == mediaPlaying) return
        mediaPlaying = playing
        if (!playing) {
            // 暂停：隐藏，但保留 tickerText/lyricIdx，恢复后重新按进度取当前句
            if (lastEmitted != null) emit(null)
            lyricIdx = -1
        } else {
            val t = tickerText
            if (t != null && gate()) emit(t)
            else if (gate() && lyricLines.isEmpty()) {
                val tl = titleLine
                if (tl != null) emit(tl)
            }
        }
    }
}
