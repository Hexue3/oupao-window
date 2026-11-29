package com.oupao.wiz

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 名称：Update —— 设置页「检查更新」（开源仓库 Releases）
 *
 * 进程/调用方：模块 App（只在设置界面用；系统侧进程不碰）
 *
 * 关键点：
 * - 公开仓库，**不需要任何令牌**；但 `api.github.com` 在国内网络/代理下经常被拦（403），
 *   所以走 github.com 的公开页面：
 *   `releases.atom` 取最新 tag → `releases/expanded_assets/<tag>` 取 APK 链接；
 * - 版本以 Release 的 tag 为准（`4.0-4423` / `v4.0-4423`），取末尾数字和 BuildConfig.VERSION_CODE 比；
 * - 调试用：`persist.oupao.update_api` 可把根地址指向本地 mock（默认 https://github.com）。
 */
object Update {

    private const val OWNER = "Hexue3"
    private const val REPO = "oupao-window"

    enum class Phase { IDLE, CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, READY, ERROR }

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

    /** APK 在仓库里的相对路径（/owner/repo/releases/download/...） */
    private var apkPath: String? = null
    private var busy = false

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
    fun autoCheck() {
        if (busy) return
        check(null)
    }

    fun check(ctx: Context?) {
        if (busy) return
        busy = true
        phase = Phase.CHECKING
        message = "正在检查…"
        latestName = ""
        latestCode = 0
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

    fun download(ctx: Context?) {
        val c0 = ctx ?: return
        val path = apkPath ?: run {
            phase = Phase.ERROR
            message = "没有可下载的 APK，请先检查更新"
            return
        }
        if (busy) return
        busy = true
        phase = Phase.DOWNLOADING
        progress = 0
        message = "准备下载…"
        Thread {
            var ok = false
            var lastErr: String? = null
            try {
                for (base in bases()) {
                    try {
                        val c = open(base + path, "application/octet-stream")
                        if (c.responseCode != 200) {
                            lastErr = "HTTP " + c.responseCode
                            continue
                        }
                        val total = c.contentLength
                        val f = File(c0.cacheDir, "oupao-update.apk")
                        if (f.exists()) f.delete()
                        c.inputStream.use { ins ->
                            f.outputStream().use { out ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                var lastPct = -1
                                while (true) {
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
                                        }
                                    }
                                }
                            }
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
                if (!ok) {
                    phase = Phase.ERROR
                    message = "下载失败：无法访问 GitHub（" + (lastErr ?: "网络错误") + "）"
                    SLog.i("Update: 下载所有入口失败 last=$lastErr")
                    return@Thread
                }
                phase = Phase.READY
                progress = 100
                message = "已下载 $latestName，点击安装"
                SLog.i("Update: 下载完成 bytes=" + File(c0.cacheDir, "oupao-update.apk").length())
            } finally {
                busy = false
            }
        }.start()
    }

    /** 交给系统安装器（未知来源权限由系统弹窗引导）。 */
    fun install(ctx: Context?) {
        val c = ctx ?: return
        val f = File(c.cacheDir, "oupao-update.apk")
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
        }.onFailure {
            phase = Phase.ERROR
            message = "无法打开安装器：" + (it.message ?: "未知错误")
        }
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
