package com.oupao.wiz

import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState

/**
 * 自创识屏「视频 / 媒体信息」的纯本地读取（不依赖 aicy-bridge / AI助手 / picker APK）。
 *
 * 与 [OcrMusicBridge] 同一套策略（媒体会话、同权限边界），区别只在于这里多带了播放进度/总时长，
 * 以及「当前 App 是不是视频 App」的判断，给识屏面板标注「视频画面」和媒体标题用：
 *  - 优先读 `MediaSessionManager.getActiveSessions(null)`：正在播放的会话优先，其次第一个带标题的；
 *  - 没有 MEDIA_CONTENT_CONTROL（签名/特权权限，本模块清单不声明）时 getActiveSessions 抛
 *    SecurityException，这里吞掉按「读不到」返回 null（和 OcrMusicBridge.current 完全一致）；
 *  - MediaMetadataRetriever 只能从本地文件 / URI 读；识屏没有视频文件输入，也不扫用户目录，
 *    所以不做 retriever 兜底，保持纯只读。
 *
 * 权限：不申请任何新权限、不联网、不录音频、不读用户文件；只读系统本来就开放给本进程的媒体会话。
 */
data class MediaInfo(
    /** 应用显示名（PackageManager 取不到时退回包名） */
    val app: String,
    val title: String,
    /** 歌手 / 副标题；没有就是空串 */
    val artist: String,
    val isPlaying: Boolean,
    /** 当前播放进度（毫秒）；未知为 -1 */
    val positionMs: Long,
    /** 总时长（毫秒）；直播或未知为 -1 */
    val durationMs: Long,
    /** 来源包名（追加字段，带默认值不影响按 6 个参数构造）；直接传给 [OcrMediaInfo.isVideoApp] 判断「视频画面」 */
    val pkg: String = "",
)

object OcrMediaInfo {

    private const val TAG = "OcrMediaInfo"

    /**
     * 常见视频 / 短视频 / 直播 App 的包名（及其子包），用于面板标注「视频画面」。
     * 只按「pkg == 前缀」或「pkg 以 前缀. 开头」匹配，不做模糊包含，避免误标。
     */
    private val VIDEO_PREFIX = listOf(
        // 抖音系（抖音 / 抖音极速版 / 抖音火山版 / 抖音直播）
        "com.ss.android.ugc.aweme",
        "com.ss.android.ugc.live",
        // 快手系（快手 / 快手极速版）
        "com.smile.gifmaker",
        "com.kuaishou.nebula",
        // 哔哩哔哩系（B站 / 概念版 / HD）
        "tv.danmaku.bili",
        "com.bilibili.app.in",
        // 腾讯视频
        "com.tencent.qqlive",
        // 爱奇艺
        "com.qiyi.video",
        // 优酷
        "com.youku.phone",
        // 芒果TV
        "com.hunantv.imgo",
        // 西瓜视频 / 微视 / 好看视频 / 搜狐视频
        "com.ss.android.ugc.ixigua",
        "com.tencent.weishi",
        "com.baidu.haokan",
        "com.sohu.sohuvideo",
        // 小红书 / 微博
        "com.xingin.xhs",
        "com.sina.weibo",
        // 直播：斗鱼 / 虎牙
        "air.tv.douyu.android",
        "com.duowan.kiwi",
    )

    /**
     * 当前媒体信息：优先返回 STATE_PLAYING 的会话，其次第一个带标题的会话。
     * 没有权限、没有会话、没有标题都返回 null（不崩）。
     * 时长取 MediaMetadata.METADATA_KEY_DURATION，进度取 PlaybackState.position，取不到都是 -1。
     */
    @JvmStatic
    fun current(context: Context): MediaInfo? {
        val ctx = context.applicationContext ?: context
        val mgr = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        val sessions: List<MediaController> = try {
            mgr.getActiveSessions(null)
        } catch (_: SecurityException) {
            // 未授予 MEDIA_CONTENT_CONTROL：正常情况，按「读不到」处理
            null
        } catch (t: Throwable) {
            SLog.r(TAG, "getActiveSessions 失败: " + t.javaClass.simpleName, 5000L)
            null
        } ?: return null
        val pm = ctx.packageManager
        var fallback: MediaInfo? = null
        for (c in sessions) {
            val info = read(pm, c) ?: continue
            if (info.isPlaying) return info
            if (fallback == null) fallback = info
        }
        return fallback
    }

    /** 这个包名是不是常见视频 / 直播 App（面板标注「视频画面」用）。大小写不敏感，空串返回 false。 */
    @JvmStatic
    fun isVideoApp(pkg: String): Boolean {
        val p = pkg.trim().lowercase()
        if (p.isEmpty()) return false
        return VIDEO_PREFIX.any { p == it || p.startsWith("$it.") }
    }

    private fun read(pm: PackageManager, controller: MediaController): MediaInfo? {
        return try {
            val md = controller.metadata ?: return null
            val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
            if (title.isEmpty()) return null
            val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim().orEmpty()
            val pkg = controller.packageName
            if (pkg.isNullOrEmpty()) return null
            val ps = controller.playbackState
            val duration = md.getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0L } ?: -1L
            val position = ps?.position?.takeIf { it >= 0L } ?: -1L
            MediaInfo(
                app = Mus.label(pm, pkg).ifEmpty { pkg },
                title = title,
                artist = artist,
                isPlaying = ps?.state == PlaybackState.STATE_PLAYING,
                positionMs = position,
                durationMs = duration,
                pkg = pkg,
            )
        } catch (t: Throwable) {
            null
        }
    }
}
