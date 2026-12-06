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
 * 通知来自音乐 App 自己（如 LunaBeat）：这类「原生支持状态栏歌词」的 App 完全不走在线源；
 * 没有 ticker / lyricInfo / 标题歌词的 App 才由本类的在线源（网易云/QQ LRC + 本地缓存）兜底。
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
    /** ticker 通知来自哪个包：原生支持状态栏歌词的 App 不再走在线源 */
    private var tickerPkg: String? = null
    private var lastEmitted: String? = null

    // ---- 媒体播放状态 ----
    private var mediaPlaying = true   // MediaSessionManager 不可用时按“在播”处理，不误伤歌词
    private var started = false
    private var manager: MediaSessionManager? = null
    private var sessionsListener: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private val state = HashMap<MediaSession.Token, PlaybackState?>()
    private val callbacks = HashMap<MediaSession.Token, MediaController.Callback>()
    private val controllers = HashMap<MediaSession.Token, MediaController>()
    /** 曾经拿到过媒体会话：之后会话全部消失 = 音乐 App 被关闭，按“已停止”处理（不再当 ticker 未知场景） */
    private var sawController = false
    /** 各包（会话）上次看到的播放进度：STATE_PLAYING 但进度长时间不动 = 会话已死/被关闭 */
    private val posMark = HashMap<String, Long>()
    private val posMarkAt = HashMap<String, Long>()
    private var lastPollLogAt = 0L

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
    /** 当前 lyricLines 是否来自在线歌词源（无 lyricInfo 的 App） */
    private var lyricFromOnline = false

    // ---- 在线歌词源（免作用域通用兜底）：歌名+歌手 → 网易云 LRC ----
    private val netExec = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "oupao-lyric-net").apply { isDaemon = true }
    }
    private val onlineCache = HashMap<String, List<Pair<Long, String>>>()
    private val onlineFailAt = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private var onlineKey: String? = null
    private var onlineFetching: String? = null
    /** 在线歌词落盘目录：SystemUI files/oupao_lyrics（离线可复用） */
    private var cacheDir: java.io.File? = null

    private const val NET_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0 Mobile Safari/537.36"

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
            // 在线歌词的本地缓存（离线也能显示听过的歌）：SystemUI 自己的 DE 目录
            cacheDir = runCatching {
                java.io.File(ctx.filesDir, "oupao_lyrics").apply { mkdirs() }
            }.getOrNull()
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
        sawController = false
        posMark.clear()
        posMarkAt.clear()
        started = false
        tickerKey = null
        tickerText = null
        tickerPkg = null
        lastEmitted = null
        onlineKey = null
        onlineFetching = null
        lyricFromOnline = false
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
            // 没有 ticker 时可能是 lyricInfo/在线歌词在显示：立刻按进度补一句，不等轮询
            if (lyricController != null && lyricLines.isNotEmpty()) {
                lyricIdx = -1
                startPoll()
                emitCurrentNow()
            }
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
        scheduleOnline(c, md)
    }

    /**
     * ColorOS lyricInfo：`{"noLyric":false,"lyric":"[00:12.34]歌词\n..."}`，自带时间轴。
     * 解析成 (毫秒 → 句子) 后按播放进度推进；Flyme ticker 有数据时优先 ticker，避免双源打架。
     */
    private fun applyLyricInfo(c: MediaController, md: MediaMetadata) {
        val raw = runCatching { md.getString("lyricInfo") }.getOrNull()
        if (raw.isNullOrEmpty()) {
            // 没有 ColorOS 歌词：如果当前这扇会话的歌词来自在线源，保留，别清掉
            if (lyricFromOnline && lyricController === c) return
            clearLyricInfo()
            return
        }
        val lrc = runCatching {
            val o = JSONObject(raw)
            if (o.optBoolean("noLyric")) "" else o.optString("lyric")
        }.getOrDefault("")
        val lines = parseLrc(lrc)
        if (lines.isEmpty()) {
            if (lyricFromOnline && lyricController === c) return
            clearLyricInfo()
            return
        }
        lyricController = c
        lyricLines = lines
        lyricIdx = -1
        lyricFromOnline = false
        startPoll()
        emitCurrentNow()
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

    /**
     * 4658：通用在线歌词源（免作用域）。
     *
     * 有些播放器既不发 Flyme ticker、也不写 ColorOS lyricInfo、也不把歌词写标题（酷我、
     * 网易云等）。它们只把「歌名 + 歌手」放进 MediaMetadata —— 这是公开数据，SystemUI
     * 侧就能读到，不需要 hook 对方进程。我们拿它去网易云公开接口查 LRC，再按
     * PlaybackState.position 推进当前句，效果和 lyricInfo 通道一致。
     *
     * 只在「有歌名+歌手、没有 lyricInfo、不是标题歌词 App」时触发；同一首歌只查一次，
     * 失败 10 分钟内不重试，避免来回切歌把请求打爆。
     */
    private fun scheduleOnline(c: MediaController, md: MediaMetadata) {
        if (!gate()) return
        val pkg = runCatching { c.packageName }.getOrNull() ?: return
        if (pkg in TITLE_LYRIC_PKGS) return
        // 这个 App 自己发了 Flyme ticker（原生支持状态栏歌词）→ 完全不走在线源
        if (tickerPkg != null && tickerPkg == pkg) return
        if (!runCatching { md.getString("lyricInfo") }.getOrNull().isNullOrEmpty()) {
            onlineKey = null
            return
        }
        val title = runCatching { md.description?.title?.toString() }.getOrNull()?.trim() ?: return
        val artist = runCatching { md.description?.subtitle?.toString() }.getOrNull()?.trim().orEmpty()
        if (title.isEmpty() || title.length > 80) return
        if (artist.isEmpty() || artist.length > 80) return
        val key = title + "\u0001" + artist
        if (key == onlineKey) return
        onlineKey = key
        lyricIdx = -1
        val cached = onlineCache[key]
        if (cached != null && cached.isNotEmpty()) {
            applyOnlineLines(c, cached)
            return
        }
        if (onlineFetching == key) return
        onlineFetching = key
        // 换歌了：先把上一首的在线歌词收掉，避免串歌
        if (lyricFromOnline) {
            lyricLines = emptyList()
            lyricIdx = -1
            stopPoll()
            if (lastEmitted != null) emit(null)
        }
        netExec.execute { fetchOnline(key, title, artist, c) }
    }

    private fun fetchOnline(key: String, title: String, artist: String, c: MediaController) {
        var lines: List<Pair<Long, String>>? = null
        var lrcText: String? = null
        var fromDisk = false
        var err = ""
        try {
            // 1) 本地缓存优先（已联网查过的歌，离线也能显示）
            val disk = readDisk(key)
            if (!disk.isNullOrEmpty()) {
                val parsed = parseLrc(disk)
                if (parsed.isNotEmpty()) {
                    lines = parsed
                    lrcText = disk
                    fromDisk = true
                    SLog.i("$TAG: 歌词缓存命中 lines=" + parsed.size + " " + title + " / " + artist)
                }
            }
            // 2) 没有缓存再联网；命中失败 10 分钟内不重试
            if (lines.isNullOrEmpty()) {
                val failAt = onlineFailAt[key]
                val fresh = failAt == null ||
                    android.os.SystemClock.uptimeMillis() - failAt >= 10 * 60_000L
                if (fresh) {
                    // 多源依次尝试：网易云 → QQ 音乐。谁先命中用谁。
                    var lrc = fetchNetease(title, artist)
                    if (lrc.isNullOrEmpty()) lrc = fetchQQ(title, artist)
                    if (!lrc.isNullOrEmpty()) {
                        val parsed = parseLrc(lrc)
                        if (parsed.isNotEmpty()) {
                            lines = parsed
                            lrcText = lrc
                            SLog.i("$TAG: 在线歌词命中 lines=" + parsed.size +
                                " " + title + " / " + artist)
                        }
                    }
                }
            }
        } catch (t: Throwable) {
            err = t.javaClass.simpleName + ":" + (t.message ?: "")
        }
        // 联网拿到的结果落盘，下次离线直接用
        val text = lrcText
        if (!fromDisk && text != null && lines != null && lines!!.isNotEmpty()) {
            writeDisk(key, text)
        }
        val got = lines
        handler.post {
            onlineFetching = null
            if (onlineKey != key) return@post
            if (got != null && got.isNotEmpty()) {
                if (onlineCache.size > 24) onlineCache.clear()
                onlineCache[key] = got
                if (gate()) applyOnlineLines(c, got)
            } else {
                onlineFailAt[key] = android.os.SystemClock.uptimeMillis()
                SLog.i("$TAG: 在线歌词未命中 " + title + " / " + artist +
                    (if (err.isNotEmpty()) " err=$err" else ""))
            }
        }
    }

    private fun cacheFile(key: String): java.io.File? {
        val d = cacheDir ?: return null
        val h = runCatching {
            java.security.MessageDigest.getInstance("SHA-1")
                .digest(key.toByteArray(Charsets.UTF_8))
                .joinToString("") { String.format("%02x", it) }
        }.getOrNull() ?: return null
        return java.io.File(d, h + ".lrc")
    }

    private fun readDisk(key: String): String? = runCatching {
        val f = cacheFile(key) ?: return null
        if (!f.exists() || f.length() <= 0L) null else f.readText()
    }.getOrNull()

    private fun writeDisk(key: String, lrc: String) {
        runCatching {
            val f = cacheFile(key) ?: return
            f.writeText(lrc)
            val fs = cacheDir?.listFiles() ?: return
            if (fs.size > 200) {
                fs.sortedBy { it.lastModified() }.take(fs.size - 200)
                    .forEach { runCatching { it.delete() } }
            }
        }
    }

    /** 匹配打分：歌名完全一致 4 分 / 包含 2 分；歌手双向包含 3 分 */
    private fun scoreOf(name: String, artists: String, title: String, artist: String): Int {
        val wantName = normMatch(title)
        val wantArtist = normMatch(artist)
        val n = normMatch(name)
        val a = normMatch(artists)
        var score = 0
        if (n.isNotEmpty() && n == wantName) score += 4
        else if (n.isNotEmpty() && wantName.isNotEmpty() &&
            (n.contains(wantName) || wantName.contains(n))
        ) score += 2
        // 歌手双向包含：酷我给「Eric周兴哲」，网易云/QQ 写「周兴哲」
        if (a.isNotEmpty() && wantArtist.isNotEmpty() &&
            (a.contains(wantArtist) || wantArtist.contains(a))
        ) score += 3
        return score
    }

    /** 网易云：搜索 → 选最匹配 → 取 LRC */
    private fun fetchNetease(title: String, artist: String): String? {
        val q = java.net.URLEncoder.encode("$title $artist", "UTF-8")
        val search = httpGet(
            "https://music.163.com/api/search/get/web?csrf_token=&s=$q" +
                "&type=1&offset=0&total=true&limit=6"
        )
        val songs = runCatching {
            JSONObject(search).optJSONObject("result")?.optJSONArray("songs")
        }.getOrNull() ?: return null
        var bestId = -1L
        var bestScore = 0
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val id = s.optLong("id", -1L)
            if (id <= 0) continue
            val artists = runCatching {
                val arr = s.optJSONArray("artists") ?: s.optJSONArray("ar")
                val sb = StringBuilder()
                if (arr != null) {
                    for (j in 0 until arr.length()) {
                        arr.optJSONObject(j)?.optString("name")?.let { sb.append(it) }
                    }
                }
                sb.toString()
            }.getOrDefault("")
            val sc = scoreOf(s.optString("name"), artists, title, artist)
            if (sc > bestScore) {
                bestScore = sc
                bestId = id
            }
        }
        if (bestScore < 5 || bestId <= 0) return null
        val body = httpGet("https://music.163.com/api/song/lyric?id=$bestId&lv=1&kv=1&tv=-1")
        val lrc = runCatching {
            JSONObject(body).optJSONObject("lrc")?.optString("lyric").orEmpty()
        }.getOrDefault("")
        SLog.i("$TAG: 网易云 " + (if (lrc.isEmpty()) "无 LRC" else "命中 id=$bestId") +
            " " + title + " / " + artist)
        return lrc.ifEmpty { null }
    }

    /** QQ 音乐：搜索 → 选最匹配 → 按 mid 取 LRC */
    private fun fetchQQ(title: String, artist: String): String? {
        val q = java.net.URLEncoder.encode("$title $artist", "UTF-8")
        val search = httpGet(
            "https://c.y.qq.com/soso/fcgi-bin/client_search_cp?format=json&n=6&p=1" +
                "&w=$q&cr=1&new_json=1",
            "https://y.qq.com/"
        )
        val songs = runCatching {
            JSONObject(search).optJSONObject("data")
                ?.optJSONObject("song")?.optJSONArray("list")
        }.getOrNull() ?: return null
        var bestMid: String? = null
        var bestScore = 0
        for (i in 0 until songs.length()) {
            val s = songs.optJSONObject(i) ?: continue
            val mid = s.optString("mid")
            if (mid.isEmpty()) continue
            val artists = runCatching {
                val arr = s.optJSONArray("singer")
                val sb = StringBuilder()
                if (arr != null) {
                    for (j in 0 until arr.length()) {
                        arr.optJSONObject(j)?.optString("name")?.let { sb.append(it) }
                    }
                }
                sb.toString()
            }.getOrDefault("")
            val sc = scoreOf(s.optString("name"), artists, title, artist)
            if (sc > bestScore) {
                bestScore = sc
                bestMid = mid
            }
        }
        if (bestScore < 5 || bestMid == null) return null
        val body = httpGet(
            "https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=$bestMid" +
                "&format=json&nobase64=1",
            "https://y.qq.com/"
        )
        val lrc = runCatching {
            JSONObject(body).optString("lyric")
        }.getOrDefault("")
        SLog.i("$TAG: QQ音乐 " + (if (lrc.isEmpty()) "无 LRC" else "命中 mid=$bestMid") +
            " " + title + " / " + artist)
        return lrc.ifEmpty { null }
    }

    /** 比较用归一化：小写、去空格和常见标点/括号，避免「(Live)」「（女声版）」这类后缀干扰 */
    private fun normMatch(s: String): String = s.lowercase()
        .replace(
            Regex("[\\s\\p{Punct}（）【】「」《》〈〉·・、，。！？：；\"'“”‘’…～｜]"),
            ""
        )

    private fun applyOnlineLines(c: MediaController, lines: List<Pair<Long, String>>) {
        lyricController = c
        lyricLines = lines
        lyricIdx = -1
        lyricFromOnline = true
        startPoll()
        emitCurrentNow()
    }

    /**
     * 立刻按当前播放进度出一句（不等 300ms 轮询）。
     * 新歌/新歌词集到达时用，用户体感就是"一点播放歌词马上出现"。
     */
    private fun emitCurrentNow() {
        if (!gate()) return
        val t = tickerText
        if (t != null && mediaPlaying) {
            if (t != lastEmitted) emit(t)
            return
        }
        val c = lyricController ?: return
        if (!mediaPlaying || lyricLines.isEmpty()) return
        val pos = runCatching { c.playbackState?.position ?: -1L }.getOrDefault(-1L)
        if (pos < 0) return
        var idx = -1
        for (i in lyricLines.indices) {
            if (lyricLines[i].first <= pos) idx = i else break
        }
        lyricIdx = idx
        if (idx >= 0) emit(lyricLines[idx].second) else if (lastEmitted != null) emit(null)
    }

    private fun httpGet(url: String, referer: String = "https://music.163.com"): String {
        val conn = (java.net.URL(url).openConnection() as java.net.HttpURLConnection)
        conn.connectTimeout = 6000
        conn.readTimeout = 8000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", NET_UA)
        conn.setRequestProperty("Referer", referer)
        return try {
            if (conn.responseCode !in 200..299) "" else
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    private fun clearLyricInfo() {
        lyricLines = emptyList()
        lyricController = null
        lyricIdx = -1
        lyricFromOnline = false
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
            val nowMs = android.os.SystemClock.uptimeMillis()
            // 看门狗：直接查会话真实状态。暂停/停止后回调有延迟时，也能在 300ms 内收起歌词。
            // 另外：STATE_PLAYING 但播放进度长时间不动 = 会话已死（App 被上滑关闭后残留），按已停止处理。
            var playing = false
            var alive = false
            for (ctl in controllers.values) {
                val pkg = runCatching { ctl.packageName }.getOrNull() ?: continue
                alive = true
                val st = runCatching { ctl.playbackState }.getOrNull()
                if (st == null || st.state != PlaybackState.STATE_PLAYING) {
                    posMark.remove(pkg)
                    posMarkAt.remove(pkg)
                    continue
                }
                val pos = st.position
                val prev = posMark[pkg]
                val prevAt = posMarkAt[pkg] ?: 0L
                if (prev != null && pos == prev && nowMs - prevAt > 2500L) {
                    // 口头上还在播、进度却 2.5s 不动：会话残留，不再当作在播
                    continue
                }
                if (prev == null || pos != prev) {
                    posMark[pkg] = pos
                    posMarkAt[pkg] = nowMs
                }
                playing = true
            }
            // 没有任何会话：从没拿到过会话（Flyme ticker 场景）按未知/在播；拿到过又全没了 = App 被关闭
            if (!alive && !sawController) playing = true
            if (nowMs - lastPollLogAt > 3000L) {
                lastPollLogAt = nowMs
                XBridge.log(
                    "OupaoLyrics: poll n=" + controllers.size + " playing=" + playing +
                        " saw=" + sawController + " ctl=" +
                        runCatching { lyricController?.packageName }.getOrNull()
                )
            }
            if (!playing) {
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
        tickerPkg = sbn.packageName
        emit(text!!)
    }

    private fun hide() {
        tickerKey = null
        tickerText = null
        tickerPkg = null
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
                    val pk = runCatching { c.packageName }.getOrNull()
                    val wasLyric = lyricController?.sessionToken == token
                    if (wasLyric) clearLyricInfo()
                    if (titlePkg != null && pk == titlePkg) {
                        titlePkg = null
                        titleLine = null
                    }
                    // 会话销毁 = App 被关闭/停止播放：立刻收歌词（不能等轮询，也避免
                    // state 清空后被当成"在播"继续显示）。其他会话还在播时不影响。
                    if (wasLyric || (tickerPkg != null && pk == tickerPkg)) {
                        lyricIdx = -1
                        hide()
                    }
                    updatePlaying()
                }
            }
            runCatching {
                c.registerCallback(cb, handler)
                callbacks[token] = cb
                controllers[token] = c
                state[token] = c.playbackState
                sawController = true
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
        // SystemUI 重启时歌曲可能已经在播、之后不会再有 metadata 回调：
        // 这里用现有会话的元数据补一次在线歌词请求。
        if (lyricLines.isEmpty() && mediaPlaying) {
            for (c in controllers.values) {
                val md = runCatching { c.metadata }.getOrNull() ?: continue
                if (runCatching { md.description?.title }.getOrNull() == null) continue
                scheduleOnline(c, md)
                break
            }
        }
    }

    private fun updatePlaying() {
        // 没有任何会话信息时：从没拿到过会话 → 按"在播"处理（Flyme ticker 场景）；
        // 曾经有会话、现在全没了 → App 已被关闭，按已停止处理并立刻收起。
        if (state.isEmpty()) {
            val nowPlaying = !sawController
            if (mediaPlaying == nowPlaying) return
            mediaPlaying = nowPlaying
            if (!nowPlaying) {
                if (lastEmitted != null) emit(null)
                lyricIdx = -1
            }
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
