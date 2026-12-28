package com.oupao.wiz

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * 自创识屏「音乐」能力的纯本地桥（不依赖 aicy-bridge / AI助手 / picker APK）。
 *
 * 两件事：
 *  - [current]：读媒体会话（MediaSessionManager）里正在播放的元数据（歌名 / 歌手 / 应用）；
 *  - [recognizeTargets] / [launch] / [recognize]：按已安装应用给出音乐 App 的「听歌识曲」
 *    入口 Intent，并直接拉起（原版识屏也不做本地音频指纹，只是打开音乐 App 的识曲页）。
 *
 * Intent 与组件名同 aicy MusicTargets（参考 Flyme picker tools/recoginze/b.java）：
 * QQ音乐 `shortcutScheme=recognize`、网易云 `orpheus://identify` + RedirectActivity、
 * 酷狗 `kugou.intent.action.SHORTCUT` + MHShortcutEntryActivity、魅族音乐 `meizu-music://radar/...`。
 * 应用显示名复用 [Mus.label]，包名用 [Mus.cand] 同一套。
 *
 * 权限：不新申请任何权限、不录音频、不联网。
 *  - [current] 只用「已经授予」的 MEDIA_CONTENT_CONTROL（签名/特权权限，本模块清单不声明）；
 *    没授权时 getActiveSessions 抛 SecurityException，这里吞掉按「读不到正在播放」返回 null。
 *  - 拉起识曲页是普通 startActivity（调用方是前台的 OcrOverlayActivity），不走 root。
 */
object OcrMusicBridge {

    private const val TAG = "OcrMusicBridge"

    /** 当前正在播放（或最近一个带元数据的媒体会话） */
    data class NowPlaying(val title: String, val artist: String, val app: String)

    /** 一个可拉起「听歌识曲」的音乐 App（intent 每次都是全新的，可放心加 flag） */
    data class MusicApp(val label: String, val pkg: String, val intent: Intent)

    private class Spec(val label: String, val pkg: String, val intent: (String) -> Intent)

    private val SPECS = listOf(
        Spec("QQ音乐", "com.tencent.qqmusic") { pkg ->
            Intent(Intent.ACTION_VIEW)
                .setComponent(ComponentName(pkg, "com.tencent.qqmusic.third.DispacherActivityForThird"))
                .putExtra("shortcutScheme", "recognize")
                .putExtra("disable_splash_ad", true)
        },
        Spec("网易云音乐", "com.netease.cloudmusic") { pkg ->
            Intent(Intent.ACTION_VIEW, Uri.parse("orpheus://identify"))
                .setComponent(ComponentName(pkg, "com.netease.cloudmusic.activity.RedirectActivity"))
                .putExtra("disable_splash_ad", true)
        },
        Spec("酷狗音乐", "com.kugou.android") { pkg ->
            Intent("kugou.intent.action.SHORTCUT", Uri.parse("orpheus://identify"))
                .setComponent(ComponentName(pkg, "com.kugou.android.app.splash.MHShortcutEntryActivity"))
                .putExtra("disable_splash_ad", true)
        },
        Spec("酷狗极速版", "com.kugou.android.lite") { pkg ->
            Intent("kugou.intent.action.SHORTCUT", Uri.parse("orpheus://identify"))
                .setComponent(ComponentName(pkg, "com.kugou.android.app.splash.MHShortcutEntryActivity"))
                .putExtra("disable_splash_ad", true)
        },
        Spec("魅族音乐", "com.meizu.media.music") { pkg ->
            Intent(Intent.ACTION_VIEW, Uri.parse("meizu-music://radar/..."))
                .setPackage(pkg)
                .putExtra("disable_splash_ad", true)
        },
    )

    /**
     * 当前正在播放：优先 PlaybackState.STATE_PLAYING 的会话，其次第一个带标题的会话。
     * 需要已授予 MEDIA_CONTENT_CONTROL；没有权限、没有会话、没有标题都返回 null（不崩）。
     * [NowPlaying.app] 是应用显示名（取不到时退回包名）。
     */
    @JvmStatic
    fun current(context: Context): NowPlaying? {
        val ctx = context.applicationContext ?: context
        val mgr = ctx.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
            ?: return null
        val sessions: List<MediaController> = try {
            mgr.getActiveSessions(null)
        } catch (_: SecurityException) {
            // 未授予 MEDIA_CONTENT_CONTROL：正常情况，按「读不到正在播放」处理
            null
        } catch (t: Throwable) {
            SLog.r(TAG, "getActiveSessions 失败: " + t.javaClass.simpleName, 5000L)
            null
        } ?: return null
        val pm = ctx.packageManager
        var fallback: NowPlaying? = null
        for (c in sessions) {
            val np = read(pm, c) ?: continue
            if (c.playbackState?.state == PlaybackState.STATE_PLAYING) return np
            if (fallback == null) fallback = np
        }
        return fallback
    }

    private fun read(pm: PackageManager, controller: MediaController): NowPlaying? {
        return try {
            val md = controller.metadata ?: return null
            val title = md.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim().orEmpty()
            if (title.isEmpty()) return null
            val artist = md.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                ?: md.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()?.takeIf { it.isNotEmpty() }
                ?: md.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim().orEmpty()
            val pkg = controller.packageName
            if (pkg.isNullOrEmpty()) return null
            NowPlaying(title, artist, Mus.label(pm, pkg).ifEmpty { pkg })
        } catch (t: Throwable) {
            null
        }
    }

    /**
     * 已安装且支持「听歌识曲」的音乐 App 列表（按 SPECS 顺序）。
     * 可用性只看 PackageManager 里装没装：不判 resolveActivity（从未启动/被速冻的应用会解析不到），
     * 也不判 ApplicationInfo.enabled（ColorOS 应用速冻会把空闲应用置 enabled=false，但仍能拉起）。
     */
    @JvmStatic
    fun recognizeTargets(context: Context): List<MusicApp> {
        val ctx = context.applicationContext ?: context
        val pm = ctx.packageManager
        val out = ArrayList<MusicApp>(SPECS.size)
        for (s in SPECS) {
            if (!installed(pm, s.pkg)) continue
            val label = Mus.label(pm, s.pkg).takeIf { it.isNotEmpty() && it != s.pkg } ?: s.label
            out.add(MusicApp(label, s.pkg, s.intent(s.pkg)))
        }
        return out
    }

    /** 拉起某个应用的识曲页；失败时 Toast 提示并返回 false。 */
    @JvmStatic
    fun launch(context: Context, app: MusicApp): Boolean {
        val ctx = context.applicationContext ?: context
        return try {
            ctx.startActivity(Intent(app.intent).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            SLog.i("$TAG: 已拉起识曲 ${app.pkg}")
            true
        } catch (t: Throwable) {
            SLog.e("$TAG: 拉起识曲失败 ${app.pkg}", t)
            toast(ctx, "无法打开${app.label}的识曲页")
            false
        }
    }

    /**
     * 一步到位：拉起第一个可用的识曲应用；一个都没有时 Toast 提示并返回 false。
     * （要弹应用选择列表就用 [recognizeTargets] + [launch]。）
     */
    @JvmStatic
    fun recognize(context: Context): Boolean {
        val ctx = context.applicationContext ?: context
        val targets = recognizeTargets(ctx)
        if (targets.isEmpty()) {
            toast(ctx, "没找到支持听歌识曲的音乐应用（QQ音乐 / 网易云音乐 / 酷狗音乐 / 魅族音乐）")
            return false
        }
        return launch(ctx, targets[0])
    }

    private fun installed(pm: PackageManager, pkg: String): Boolean = try {
        pm.getApplicationInfo(pkg, 0)
        true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    } catch (_: Throwable) {
        false
    }

    private fun toast(ctx: Context, msg: String) {
        runCatching {
            Handler(Looper.getMainLooper()).post {
                runCatching { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show() }
            }
        }
    }
}
