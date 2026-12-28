package com.oupao.wiz

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import com.oupao.wiz.ocr.BuildConfig
import com.oupao.wiz.ocrkit.RectWire
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 名称：ImageRegionBridge —— 自创识屏「识图」拿精确图片框 + 原图 URL 的广播桥
 * （移植自 aicy ImageRegionProvider.kt 的 ImageRegionBridge）
 *
 * 进程/调用方：模块 App 调 [request]；目标 App 进程里的 [ImageSourceAdapter] 回包。
 * 关键点：
 *  - 走广播而不是 ContentProvider：部分 ROM 的包可见性会把 provider 调用过滤掉（aicy 坑点 54）；
 *  - nonce 防串包；矩形走 RectWire（"l t r b"），回包每项 "rect|url"，无 url 写 "-"，项间 ';'；
 *  - 目标侧只认 [PACKAGES]（微博 / B站 / 小红书），其它包 request 直接返回 null。
 *  - 下面 FETCH_* 一套是「按屏幕点取原图」的通道（ImageSourceAdapter 的 receiver 里第二条分支），
 *    协议与 aicy BridgeContract 完全一致，只是 authority 前缀换成 BuildConfig.APPLICATION_ID。
 */
internal object ImageRegionBridge {
    const val APP_PACKAGE = BuildConfig.APPLICATION_ID
    const val ACTION_SCAN = "$APP_PACKAGE.SCAN_IMAGE_REGIONS"
    const val ACTION_REPLY = "$APP_PACKAGE.IMAGE_REGIONS_REPLY"

    // 按点取原图（ImageSourceAdapter 回包；同 aicy BridgeContract 的 EXTRA 名）
    const val ACTION_FETCH_IMAGE = "$APP_PACKAGE.FETCH_IMAGE"
    const val ACTION_FETCH_IMAGE_RESULT = "$APP_PACKAGE.FETCH_IMAGE_RESULT"
    const val EXTRA_FETCH_REQUEST = "fetch_request"
    const val EXTRA_FETCH_X = "fetch_x"
    const val EXTRA_FETCH_Y = "fetch_y"
    const val EXTRA_FETCH_PATH = "fetch_path"
    const val EXTRA_FETCH_URL = "fetch_url"

    val PACKAGES = setOf("com.sina.weibo", "tv.danmaku.bili", "com.xingin.xhs")
    private const val MAX_REGIONS = 32
    private const val MAX_COORDINATE = 20_000

    class Region(val rect: Rect, val url: String?)

    /** 问目标 App 要当前页面的图片格；超时/失败/未适配的包都返回 null。 */
    @JvmStatic
    fun request(context: Context, packageName: String, timeoutMs: Long = 1_300L): List<Region>? {
        if (packageName !in PACKAGES) return null
        val nonce = UUID.randomUUID().toString()
        val latch = CountDownLatch(1)
        var regions: List<Region>? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                if (intent.getStringExtra("nonce") != nonce) return
                val parsed = ArrayList<Region>()
                for (part in (intent.getStringExtra("regions") ?: "").split(';')) {
                    if (parsed.size >= MAX_REGIONS) break
                    val bar = part.indexOf('|')
                    if (bar <= 0) continue
                    val b = RectWire.decodeBounds(part.substring(0, bar)) ?: continue
                    val rect = Rect(b[0], b[1], b[2], b[3])
                    if (rect.left < 0 || rect.top < 0 || rect.right > MAX_COORDINATE ||
                        rect.bottom > MAX_COORDINATE) continue
                    val url = part.substring(bar + 1).takeIf { it.startsWith("http") }
                    parsed.add(Region(rect, url))
                }
                regions = parsed
                latch.countDown()
            }
        }
        return try {
            context.registerReceiver(receiver, IntentFilter(ACTION_REPLY),
                Context.RECEIVER_EXPORTED)
            context.sendBroadcast(Intent(ACTION_SCAN).setPackage(packageName)
                .putExtra("nonce", nonce))
            if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                SLog.i("ImageRegionBridge: timed out for $packageName")
                null
            } else {
                regions
            }
        } catch (error: Throwable) {
            SLog.e("ImageRegionBridge: request failed", error)
            null
        } finally {
            try { context.unregisterReceiver(receiver) } catch (_: Throwable) { }
        }
    }
}
