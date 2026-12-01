package com.oupao.wiz

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * 名称：Update —— 设置页「检查更新 / 下载安装」（开源仓库 Releases）
 *
 * 进程/调用方：模块 App（只在设置界面用；系统侧进程不碰）
 *
 * 关键点：
 * - 公开仓库，**不需要任何令牌**；但 `api.github.com` 在国内网络/代理下经常被拦（403），
 *   所以走 github.com 的公开页面：`releases.atom` 取最新 tag → APK 按命名约定拼路径；
 * - 下载支持**暂停/继续**（HTTP Range 续传），进度同时写进通知栏，完成后点通知直接安装；
 * - 调试用：`persist.oupao.update_api` 可把根地址指向本地 mock（默认 https://github.com）。
 */
object Update {

    private const val OWNER = "Hexue3"
    private const val REPO = "oupao-window"

    /** 通知：下载进度 / 下载完成 */
    private const val CH_ID = "oupao_update"
    private const val NID = 0x4f55

    const val ACTION_PAUSE = "io.github.hexue3.oupao.UPDATE_PAUSE"
    const val ACTION_RESUME = "io.github.hexue3.oupao.UPDATE_RESUME"
    const val ACTION_INSTALL = "io.github.hexue3.oupao.UPDATE_INSTALL"

    enum class Phase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, PAUSED, READY, ERROR }

    var phase by mutableStateOf(Phase.IDLE)
        private set
    var latestName by mutableStateOf("")
        private set
    var latestCode by mutableIntStateOf(0)
        private set
    var message by mutableStateOf("")
        private set
    var progress by mutableIntStateOf(0)
        private set

    /** 新版本的更新日志（检查完成时顺手取好，弹面板前就有内容） */
    var latestNotes by mutableStateOf("")
        private set

    /** 更新面板是否展示（检查出新版本 / 刚升级完时自动打开）。 */
    var panelVisible by mutableStateOf(false)

    /** APK 在仓库里的相对路径（/owner/repo/releases/download/...） */
    private var apkPath: String? = null

    private var appCtx: Context? = null
    private var busy = false

    @Volatile
    private var paused = false

    @Volatile
    private var running = false

    fun attach(ctx: Context?) {
        if (ctx != null) appCtx = ctx.applicationContext
    }

    /** 由 MainActivity 注入：没有通知权限时用它去申请。 */
    var permissionRequester: (() -> Unit)? = null

    private fun canNotify(ctx: Context): Boolean =
        android.os.Build.VERSION.SDK_INT < 33 ||
            ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /** 没有通知权限就先申请（只提示一次）。 */
    fun ensureNotifyPermission() {
        val ctx = appCtx ?: return
        if (!canNotify(ctx)) runCatching { permissionRequester?.invoke() }
    }

    fun openPanel() {
        panelVisible = true
    }

    fun closePanel() {
        panelVisible = false
    }

    /**
     * 访问根地址：直连 github.com；国内无代理时 github.com 可能被墙，
     * 再试一次 GitHub 反代（gh-proxy.com）。有 `persist.oupao.update_api` 时只用它（调试）。
     */
    private fun bases(): List<String> {
        val over = runCatching { Cfg.getProp("persist.oupao.update_api", "") }.getOrDefault("").trim()
        val direct = if (over.isEmpty()) "https://github.com" else over.trimEnd('/')
        return listOf(direct, "https://gh-proxy.com/https://github.com").distinct()
    }

    /** 打开设置界面时调用。 */
    fun autoCheck(ctx: Context?) {
        attach(ctx)
        if (busy) return
        check()
    }

    /** 手动点主页「检查更新」：查完不管有没有新版都弹面板。 */
    fun checkAndShow() {
        if (busy) {
            panelVisible = true
            return
        }
        check(true)
    }

    private var openPanelWhenDone = false

    fun check(openPanelWhenDone_: Boolean = false) {
        if (busy) return
        openPanelWhenDone = openPanelWhenDone_
        busy = true
        phase = Phase.CHECKING
        message = "正在检查…"
        latestName = ""
        latestCode = 0
        latestNotes = ""
        apkPath = null
        Thread {
            var lastErr: String? = null
            var tagFound = false
            try {
                for (base in bases()) {
                    try {
                        // 1) 最新 tag：releases.atom（公开页面，无 API 限流）
                        val atom = readText(base + "/" + OWNER + "/" + REPO + "/releases.atom")
                        val tag = Regex("<id>tag:github\\.com,2008:Repository/\\d+/([^<]+)</id>")
                            .find(atom)?.groupValues?.getOrNull(1)?.trim()
                        if (tag.isNullOrEmpty()) {
                            lastErr = "还没有发布版本"
                            continue
                        }
                        // 2) APK 路径按约定拼：releases/download/<tag>/oupao-<versionName>.apk
                        //    （不用 expanded_assets：该片段在 gh-proxy 这类反代上会 404）
                        val ver = tag.removePrefix("v")
                        apkPath = "/" + OWNER + "/" + REPO + "/releases/download/" + tag + "/oupao-" + ver + ".apk"
                        latestName = tag
                        latestCode = tag.substringAfterLast('-').filter { it.isDigit() }.toIntOrNull() ?: 0
                        tagFound = true
                        break
                    } catch (t: Throwable) {
                        lastErr = (t.message ?: t.javaClass.simpleName)
                    }
                }
                if (!tagFound) {
                    phase = Phase.ERROR
                    message = "检查失败：无法访问 GitHub（" + (lastErr ?: "网络错误") + "）"
                    SLog.i("Update: 所有入口均失败 last=$lastErr")
                    return@Thread
                }
                if (latestCode > BuildConfig.VERSION_CODE) {
                    phase = Phase.AVAILABLE
                    message = "发现新版本 $latestName"
                    // 顺手把这一版的日志取好，面板弹出时正文已就绪
                    latestNotes = runCatching { fetchNotes(latestName) }.getOrDefault("")
                    panelVisible = true
                } else {
                    phase = Phase.UP_TO_DATE
                    message = "已是最新（$latestName）"
                }
                SLog.i("Update: 检查完成 tag=$latestName code=$latestCode cur=${BuildConfig.VERSION_CODE} -> $phase")
            } catch (t: Throwable) {
                phase = Phase.ERROR
                message = "检查失败：" + (t.message ?: t.javaClass.simpleName)
                SLog.e("Update: 检查失败", t)
            } finally {
                busy = false
                // 手动检查：没发现新版本（已是最新/失败）也把面板弹出来
                if (openPanelWhenDone) {
                    openPanelWhenDone = false
                    if (phase != Phase.AVAILABLE) panelVisible = true
                }
            }
        }.start()
    }

    private fun readText(url: String): String {
        val c = open(url, "text/html,application/atom+xml")
        if (c.responseCode != 200) {
            throw IllegalStateException("HTTP " + c.responseCode)
        }
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    // ---------------------------------------------------------------- 下载 / 暂停 / 安装

    private fun apkFile(ctx: Context): File = File(ctx.cacheDir, "oupao-update.apk")

    /** 开始（或继续）下载；已在下载中则忽略。 */
    fun download() {
        val ctx = appCtx ?: return
        val path = apkPath ?: run {
            phase = Phase.ERROR
            message = "没有可下载的 APK，请先检查更新"
            return
        }
        if (running) return
        ensureNotifyPermission()
        ensureChannel(ctx)
        running = true
        paused = false
        phase = Phase.DOWNLOADING
        if (progress == 0) message = "准备下载…"
        Thread {
            var ok = false
            var lastErr: String? = null
            try {
                for (base in bases()) {
                    if (paused) break
                    try {
                        val f = apkFile(ctx)
                        var start = if (f.exists()) f.length() else 0L
                        val c = open(base + path, "application/octet-stream")
                        if (start > 0) c.setRequestProperty("Range", "bytes=$start-")
                        val code = c.responseCode
                        if (code != 200 && code != 206) {
                            lastErr = "HTTP " + code
                            continue
                        }
                        // 服务器不认 Range（回 200）就从头来
                        if (code == 200 && start > 0) {
                            start = 0L
                            if (f.exists()) f.delete()
                        }
                        val remaining = c.contentLength
                        val total = if (remaining > 0) remaining + start else 0L
                        var done = start
                        var lastPct = -1
                        c.inputStream.use { ins ->
                            FileOutputStream(f, start > 0).use { out ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    if (paused) break
                                    val n = ins.read(buf)
                                    if (n <= 0) break
                                    out.write(buf, 0, n)
                                    done += n
                                    if (total > 0) {
                                        val pct = (done * 100 / total).toInt().coerceIn(0, 100)
                                        if (pct != lastPct) {
                                            lastPct = pct
                                            progress = pct
                                            message = "正在下载 $pct%"
                                            notifyProgress(ctx, pct, false)
                                        }
                                    } else {
                                        notifyProgress(ctx, 0, true)
                                    }
                                }
                            }
                        }
                        if (paused) return@Thread
                        if (total > 0 && done < total) {
                            lastErr = "连接中断（" + done + "/" + total + "）"
                            continue
                        }
                        if (f.length() < 1024) {
                            lastErr = "下载的文件无效"
                            continue
                        }
                        ok = true
                        break
                    } catch (t: Throwable) {
                        lastErr = (t.message ?: t.javaClass.simpleName)
                    }
                }
                if (ok) {
                    phase = Phase.READY
                    progress = 100
                    message = "已下载 $latestName，点击安装"
                    notifyComplete(ctx)
                    SLog.i("Update: 下载完成 bytes=" + apkFile(ctx).length())
                } else {
                    phase = Phase.ERROR
                    message = "下载失败：无法访问 GitHub（" + (lastErr ?: "网络错误") + "）"
                    notifyProgress(ctx, progress, false, "下载失败")
                    SLog.i("Update: 下载失败 last=$lastErr")
                }
            } catch (t: Throwable) {
                phase = Phase.ERROR
                message = "下载失败：" + (t.message ?: t.javaClass.simpleName)
                SLog.e("Update: 下载异常", t)
            } finally {
                running = false
            }
        }.start()
    }

    /** 暂停：断流保存已下载部分，下次用 Range 续传。 */
    fun pause() {
        if (!running || phase != Phase.DOWNLOADING) return
        paused = true
        phase = Phase.PAUSED
        message = "已暂停 " + progress + "%"
        val ctx = appCtx ?: return
        notifyProgress(ctx, progress, false, "已暂停 " + progress + "%")
        SLog.i("Update: 暂停于 $progress%")
    }

    fun resume() {
        if (phase != Phase.PAUSED) return
        phase = Phase.DOWNLOADING
        paused = false
        download()
    }

    fun cancelDownload() {
        paused = true
        phase = Phase.IDLE
        progress = 0
        appCtx?.let { apkFile(it).delete() }
        appCtx?.let { (it.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NID) }
    }

    /** 交给系统安装器（未知来源权限由系统弹窗引导）。 */
    fun install(ctx: Context? = null) {
        val c = ctx?.applicationContext ?: appCtx ?: return
        val f = apkFile(c)
        if (!f.exists()) {
            phase = Phase.ERROR
            message = "安装包不存在，请重新下载"
            return
        }
        runCatching {
            // Android 8+：没有「安装未知应用」权限时，系统安装器会立刻关掉，先引导去授权
            if (android.os.Build.VERSION.SDK_INT >= 26 &&
                !c.packageManager.canRequestPackageInstalls()
            ) {
                val s = Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
                    .setData(android.net.Uri.parse("package:" + c.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                c.startActivity(s)
                message = "请先允许「安装未知应用」，返回后再点一次安装"
                SLog.i("Update: 未获安装未知应用权限，已跳转授权页")
                return
            }
            val uri = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".fileprovider", f)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(i)
            (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(NID)
        }.onFailure {
            phase = Phase.ERROR
            message = "无法打开安装器：" + (it.message ?: "未知错误")
        }
    }

    // ---------------------------------------------------------------- 通知

    private fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CH_ID) == null) {
            val ch = NotificationChannel(CH_ID, "模块更新下载", NotificationManager.IMPORTANCE_DEFAULT)
            ch.setSound(null, null)
            ch.enableVibration(false)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
    }

    private fun openAppIntent(ctx: Context): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(
            ctx, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun actionIntent(ctx: Context, action: String, code: Int): PendingIntent {
        val i = Intent(ctx, UpdateReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            ctx, code, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun notifyProgress(ctx: Context, pct: Int, indeterminate: Boolean, override: String? = null) {
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val text = override ?: if (indeterminate) "正在下载…" else "正在下载 $pct%"
            val b = Notification.Builder(ctx, CH_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle("Oupao Window " + latestName)
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .setOngoing(true)
                .setContentIntent(openAppIntent(ctx))
            if (indeterminate) {
                b.setProgress(0, 0, true)
            } else {
                b.setProgress(100, pct, false)
            }
            // 进度样式：通知栏里带拖动手柄的进度条
            if (android.os.Build.VERSION.SDK_INT >= 36 && !indeterminate) {
                runCatching {
                    val ps = Notification.ProgressStyle()
                        .setStyledByProgress(true)
                        .setProgress(pct)
                        .setProgressTrackerIcon(
                            android.graphics.drawable.Icon.createWithResource(ctx, R.mipmap.ic_launcher)
                        )
                    b.setStyle(ps)
                }
            }
            // 暂停 / 继续：同一个按钮按状态切换
            val actionIcon = android.graphics.drawable.Icon.createWithResource(ctx, android.R.drawable.ic_media_pause)
            if (phase == Phase.PAUSED) {
                b.addAction(Notification.Action.Builder(actionIcon, "继续", actionIntent(ctx, ACTION_RESUME, 2)).build())
            } else if (phase == Phase.DOWNLOADING) {
                b.addAction(Notification.Action.Builder(actionIcon, "暂停", actionIntent(ctx, ACTION_PAUSE, 1)).build())
            }
            nm.notify(NID, b.build())
        }.onFailure { SLog.i("Update: 通知失败 " + it.message) }
    }

    private fun notifyComplete(ctx: Context) {
        runCatching {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val b = Notification.Builder(ctx, CH_ID)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("Oupao Window " + latestName + " 已下载")
                .setContentText("点击安装")
                .setOnlyAlertOnce(true)
                .setOngoing(false)
                .setAutoCancel(true)
                .setContentIntent(actionIntent(ctx, ACTION_INSTALL, 3))
            nm.notify(NID, b.build())
        }.onFailure { SLog.i("Update: 通知失败 " + it.message) }
    }

    private fun open(url: String, accept: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 20000
        c.instanceFollowRedirects = true
        c.setRequestProperty("Accept", accept)
        c.setRequestProperty("User-Agent", "oupao-update")
        return c
    }

    // ---------------------------------------------------------------- 更新日志

    private const val K_SEEN_VERSION = "oupao_seen_version"

    private fun seenVersion(): Int =
        runCatching { Cfg.getStrFresh(K_SEEN_VERSION, "0").trim().toIntOrNull() ?: 0 }.getOrDefault(0)

    /** 首次安装或升级后第一次打开模块界面时返回 true。 */
    fun shouldShowChangelog(): Boolean = seenVersion() != BuildConfig.VERSION_CODE

    fun markChangelogShown() {
        runCatching { Cfg.saveStr(K_SEEN_VERSION, BuildConfig.VERSION_CODE.toString()) }
    }

    /** 当前版本的更新日志（取不到返回空串；调用方自行放到 IO 线程）。 */
    fun notesForCurrent(): String = runCatching { fetchNotes(BuildConfig.VERSION_NAME) }.getOrDefault("")

    /** 提前拉好的日志内容（null = 还没拉完）。 */
    @Volatile
    private var changelogCache: String? = null

    fun cachedChangelog(): String? = changelogCache

    /**
     * 提前在后台拉本次版本的日志：App 一启动就调，弹窗时直接用缓存，
     * 避免「弹出来才开始转圈」。
     */
    fun prefetchChangelog() {
        if (!shouldShowChangelog()) return
        if (changelogCache != null) return
        Thread {
            val s = runCatching { fetchNotes(BuildConfig.VERSION_NAME) }.getOrDefault("")
            changelogCache = s
            SLog.i("Update: 更新日志预取完成 len=" + s.length)
        }.start()
    }

    /** 从 releases.atom 里按 tag 取正文（HTML → 纯文本）。 */
    private fun fetchNotes(versionName: String): String {
        val want = versionName.removePrefix("v")
        for (base in bases()) {
            try {
                val atom = readText(base + "/" + OWNER + "/" + REPO + "/releases.atom")
                // entry 块里 id 带 tag；正文在 <content type="html">...</content>
                val entries = atom.split("<entry>")
                for (e in entries) {
                    if (!e.contains("/" + want + "</id>") && !e.contains("/v" + want + "</id>")) continue
                    val m = Regex("<content type=\"html\">([\\s\\S]*?)</content>").find(e) ?: continue
                    val text = htmlToText(m.groupValues[1])
                    if (text.isNotBlank()) {
                        // 去掉开头的版本标题行（"# Oupao Window 4.0-xxxx"）
                        return text.lineSequence()
                            .dropWhile { it.isBlank() || it.trimStart().startsWith("Oupao Window") }
                            .joinToString("\n")
                            .trim()
                    }
                }
            } catch (t: Throwable) {
                SLog.i("Update: 取更新日志失败 " + t.message)
            }
        }
        return ""
    }

    private fun htmlToText(html: String): String {
        var s = html
        // atom 里的正文是转义过的（&lt;p&gt;…），必须先反转义再剥标签
        s = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        s = s.replace("&#39;", "'").replace("&apos;", "'")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&")
        s = s.replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("</(p|div|li|h[1-6])>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("<li[^>]*>", RegexOption.IGNORE_CASE), "· ")
        s = s.replace(Regex("<[^>]+>"), "")
        return s.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
            .trim()
    }
}

/** 通知栏「暂停 / 继续 / 安装」的落点（进程被杀后由系统重新拉起，状态回 IDLE）。 */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            Update.ACTION_PAUSE -> Update.pause()
            Update.ACTION_RESUME -> Update.resume()
            Update.ACTION_INSTALL -> Update.install(ctx)
        }
    }
}
