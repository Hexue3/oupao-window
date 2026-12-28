package com.oupao.wiz

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.graphics.Rect
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import com.oupao.wiz.ocr.BuildConfig
import com.oupao.wiz.ocrkit.RectWire
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 名称：VideoSourceBridge / VideoSourceProvider —— 「识别视频」的播放直链回传通道
 *
 * 进程/调用方：App 进程发起（request）→ 抖音/小红书 hook 进程（PlayingVideoAdapter / XhsVideoAdapter
 *              收到 ACTION_SCAN 广播后，把当前正在播放的视频直链经 ContentProvider.call 回传）。
 * 关键点：一次性 nonce + 调用方 UID 校验，只认当前挂起的那一次请求；url 必须是 http(s) 且
 *         无 userInfo，rect 必须落在窗口 bounds 内；AUTHORITY / ACTION_SCAN 用
 *         BuildConfig.APPLICATION_ID 拼（manifest 里写 ${applicationId}.video-source）。
 *         本文件只做传输，不落盘、不上传任何媒体字节。
 */
internal object VideoSourceBridge {
    const val TAG = "OupaoVideo"
    const val AUTHORITY = "${BuildConfig.APPLICATION_ID}.video-source"
    const val ACTION_SCAN = "${BuildConfig.APPLICATION_ID}.SCAN_VIDEO"
    const val SOURCE_PACKAGE = "com.ss.android.ugc.aweme"
    const val XHS_PACKAGE = "com.xingin.xhs"
    val PACKAGES = setOf(SOURCE_PACKAGE, XHS_PACKAGE)
    val uri: Uri = Uri.parse("content://$AUTHORITY")

    data class Source(val url: String, val rect: Rect, val width: Int, val height: Int, val identity: String)

    private class Request(val uid: Int, val nonce: String) {
        val ready = CountDownLatch(1)
        var source: Source? = null
    }

    private var pending: Request? = null

    fun request(context: Context, packageName: String): Source? {
        if (packageName !in PACKAGES) return null
        val uid = context.packageManager.getApplicationInfo(packageName, 0).uid
        val request = Request(uid, UUID.randomUUID().toString())
        synchronized(this) { pending = request }
        try {
            context.sendBroadcast(Intent(ACTION_SCAN).setPackage(packageName)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
                .putExtra("nonce", request.nonce))
            request.ready.await(1_200L, TimeUnit.MILLISECONDS)
            return synchronized(this) { request.source }
        } finally {
            synchronized(this) { if (pending === request) pending = null }
        }
    }

    @Synchronized
    fun respond(uid: Int, extras: Bundle?): Boolean {
        val request = pending ?: return false
        if (uid != request.uid || extras?.getString("nonce") != request.nonce || request.ready.count == 0L) return false
        val url = extras.getString("url")
        if (url != null && url.length <= 16_384) {
            val parsed = Uri.parse(url)
            val rect = decodeRect(extras.getString("rect"))
            val width = extras.getInt("width")
            val height = extras.getInt("height")
            val identity = extras.getString("identity")
            if (!identity.isNullOrEmpty() && identity.length <= 256 && parsed.scheme in listOf("http", "https") && !parsed.host.isNullOrEmpty() &&
                parsed.userInfo == null && rect != null && width in 1..16384 && height in 1..16384 &&
                !rect.isEmpty && rect.left >= 0 && rect.top >= 0 && rect.right <= width && rect.bottom <= height) {
                request.source = Source(url, rect, width, height, identity)
            }
        }
        request.ready.countDown()
        return true
    }

    /** 矩形线编码：复用 ocrkit/RectWire 的 "left top right bottom" 格式。 */
    fun encodeRect(rect: Rect): String =
        RectWire.encode(rect.left, rect.top, rect.right, rect.bottom)

    fun decodeRect(value: String?): Rect? {
        val bounds = RectWire.decodeBounds(value) ?: return null
        return Rect(bounds[0], bounds[1], bounds[2], bounds[3])
    }
}

class VideoSourceProvider : ContentProvider() {
    override fun onCreate() = true
    override fun call(authority: String, method: String, arg: String?, extras: Bundle?): Bundle {
        if (authority != VideoSourceBridge.AUTHORITY) throw SecurityException("Unknown authority")
        return call(method, arg, extras)
    }
    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val accepted = method == "respond" && arg == null &&
            VideoSourceBridge.respond(Binder.getCallingUid(), extras)
        return Bundle().apply { putBoolean("accepted", accepted) }
    }
    override fun getType(uri: Uri): String? = null
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
}
