package com.oupao.wiz

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 名称：OriginalImageFetcher —— 识图「取原图」：按点向目标 App 要原图 URL / 本地文件，下载落盘
 * （移植自 aicy OriginalImageFetcher.kt；协议常量改走 [ImageRegionBridge]）
 *
 * 进程/调用方：模块 App（识屏/识图结果面板）。
 * 关键点：
 *  - 目标 App 回 EXTRA_FETCH_URL（http 原图地址）→ [downloadImage]：[upgradeSource] 升级清晰度
 *    （微博 sinaimg 换 /large/、B站去 @缩放后缀并升 https、小红书 imageView2 w→2880）→ 带 Referer/UA 下载；
 *  - 目标 App 回 EXTRA_FETCH_PATH（它自己 cache 里的 png）→ [copyIntoCache] 用 su 拷进本 App 缓存；
 *  - 原始字节直接落盘（magic 判 jpg/png/webp/gif，认不出才解码重编码 PNG），不重解码大图省内存。
 */
internal object OriginalImageFetcher {
    private const val TAG = "OriginalImageFetcher"
    private const val MAX_DOWNLOAD_BYTES = 48L * 1024L * 1024L
    private const val MAX_DIMENSION = 8192
    private const val SOURCE_WIDTH = 2880
    private const val ORIGINALS_DIR = "oupao_screen_ocr/originals"
    private val RESIZE_WIDTH = Regex("(imageView2/[^/]*/w/)\\d+")
    private val SINA_VARIANT = Regex("(https?://[^/]*sinaimg\\.cn)/([^/]+)/")
    /** 微博 CDN 的最终规格，原样请求，不再改写。 */
    private val SINA_FINAL = setOf("large", "woriginal", "largest", "mw2000", "original", "uhd")

    class Fetched(val file: File?, val url: String?)

    @JvmStatic
    fun fetch(context: Context, packageName: String, x: Int, y: Int,
              timeoutMs: Long = 1_500L): File? =
        fetchResult(context, packageName, x, y, timeoutMs)?.file

    /** Downloads a URL supplied by the target app or by our own prefetch record. */
    @JvmStatic
    fun fetchUrl(context: Context, url: String): File? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        return try { downloadImage(context, url) } catch (_: Throwable) { null }
    }

    @JvmStatic
    fun fetchResult(context: Context, packageName: String, x: Int, y: Int,
                    timeoutMs: Long = 1_500L): Fetched? {
        if (packageName.isEmpty()) {
            SLog.i("$TAG: skipped: no target package")
            return null
        }
        SLog.i("$TAG: request pkg=" + packageName + " at " + x + "," + y)
        val request = UUID.randomUUID().toString()
        val latch = CountDownLatch(1)
        var path: String? = null
        var url: String? = null
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context, intent: Intent) {
                if (intent.getStringExtra(ImageRegionBridge.EXTRA_FETCH_REQUEST) != request) return
                path = intent.getStringExtra(ImageRegionBridge.EXTRA_FETCH_PATH)
                url = intent.getStringExtra(ImageRegionBridge.EXTRA_FETCH_URL)
                latch.countDown()
            }
        }
        return try {
            context.registerReceiver(receiver,
                IntentFilter(ImageRegionBridge.ACTION_FETCH_IMAGE_RESULT), Context.RECEIVER_EXPORTED)
            try {
                context.sendBroadcast(Intent(ImageRegionBridge.ACTION_FETCH_IMAGE)
                    .setPackage(packageName)
                    .putExtra(ImageRegionBridge.EXTRA_FETCH_REQUEST, request)
                    .putExtra(ImageRegionBridge.EXTRA_FETCH_X, x)
                    .putExtra(ImageRegionBridge.EXTRA_FETCH_Y, y))
                if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                    SLog.i("$TAG: timed out for " + packageName)
                    return null
                }
                val source = path
                val link = url
                val file = when {
                    source != null -> copyIntoCache(context, source)
                    link != null -> downloadImage(context, link)
                    else -> null
                }
                Fetched(file, link)
            } finally {
                // The service context can be torn down while a prefetch thread still waits.
                try { context.unregisterReceiver(receiver) } catch (_: Throwable) { }
            }
        } catch (error: Throwable) {
            SLog.e("$TAG: fetch failed", error)
            null
        }
    }

    /** Downloads the URL the target app itself asked its image loader to show. */
    private fun downloadImage(context: Context, source: String): File? {
        if (!source.startsWith("http://") && !source.startsWith("https://")) return null
        val link = upgradeSource(source)
        val host = runCatching { URL(link).host ?: "" }.getOrDefault("")
        val bili = host.contains("hdslb.com") || host.contains("biliimg.com")
        val referer = when {
            host.contains("sinaimg.cn") -> "https://weibo.com/"
            bili -> "https://www.bilibili.com/"
            else -> "https://www.xiaohongshu.com/"
        }
        val userAgent = if (host.contains("sinaimg.cn") || bili) {
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"
        } else {
            "Mozilla/5.0 (Linux; Android 17) OupaoScreenOcr"
        }
        val connection = try {
            (URL(link).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 10_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", userAgent)
                setRequestProperty("Referer", referer)
            }
        } catch (error: Throwable) {
            SLog.e("$TAG: url invalid", error)
            return null
        }
        try {
            val status = connection.responseCode
            if (status !in 200..299) {
                SLog.i("$TAG: http status=" + status)
                return null
            }
            val declared = connection.contentLengthLong
            if (declared > MAX_DOWNLOAD_BYTES) {
                SLog.i("$TAG: too large=" + declared)
                return null
            }
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.size > MAX_DOWNLOAD_BYTES) return null
            return writeOriginal(context, bytes)
        } catch (error: Throwable) {
            SLog.e("$TAG: download failed", error)
            return null
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Writes the server bytes untouched. Re-decoding a large original (4k+ photos) would need a
     * ~100MB bitmap and often fails on the heap; the untouched file is also the truest original.
     */
    private fun writeOriginal(context: Context, bytes: ByteArray): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val directory = File(context.cacheDir, ORIGINALS_DIR).apply { mkdirs() }
        val extension = imageExtension(bytes)
            ?: return writePng(bytes, bounds, directory)
        val target = File(directory, UUID.randomUUID().toString() + "." + extension)
        try {
            target.writeBytes(bytes)
            SLog.i("$TAG: downloaded " + bounds.outWidth + "x" + bounds.outHeight +
                " " + extension + " " + bytes.size + "B")
        } catch (error: Throwable) {
            SLog.e("$TAG: write failed", error)
            target.delete()
            return null
        }
        return target
    }

    /** Unknown container: decode and re-encode so the capture stays a decodable PNG. */
    private fun writePng(bytes: ByteArray, bounds: BitmapFactory.Options, directory: File): File? {
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val target = File(directory, UUID.randomUUID().toString() + ".png")
        try {
            FileOutputStream(target).use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw IllegalStateException("encode failed")
                }
            }
            SLog.i("$TAG: downloaded " + bitmap.width + "x" + bitmap.height + " png")
        } catch (error: Throwable) {
            SLog.e("$TAG: encode failed", error)
            target.delete()
            return null
        } finally {
            bitmap.recycle()
        }
        return target
    }

    /** xhs thumbnails carry their width in the URL; 微博 serves variants by path segment. */
    @JvmStatic
    fun upgradeSource(source: String): String {
        val host = try { URL(source).host ?: "" } catch (_: Throwable) { "" }
        if (host.endsWith("hdslb.com") || host.endsWith("biliimg.com")) {
            // 明文 HTTP 会被 targetSdk 拦下，B站 CDN 本身支持 https。
            val secure = if (source.startsWith("http://")) "https://" + source.substring(7)
                else source
            // B站 CDN 的 @480w_270h_1c.webp 之类是缩放参数，去掉才是原图。
            val cut = secure.indexOf('@')
            return if (cut > 0) secure.substring(0, cut) else secure
        }
        val match = SINA_VARIANT.find(source)
        if (match != null) {
            // 微博字段里已经拿到最大规格（large/uhd/largest…）时原样使用。
            if (match.groupValues[2].lowercase() in SINA_FINAL) return source
            return source.replaceRange(match.range, match.groupValues[1] + "/large/")
        }
        return source.replace(RESIZE_WIDTH, "$1" + SOURCE_WIDTH)
    }

    /** magic 判型：只认文件头，不解码。 */
    @JvmStatic
    fun imageExtension(bytes: ByteArray): String? {
        if (bytes.size < 12) return null
        if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()) return "jpg"
        if (bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()) return "png"
        if (bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()) return "webp"
        if (bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte()) return "gif"
        return null
    }

    private fun imageExtension(file: File): String? = try {
        val head = ByteArray(12)
        java.io.FileInputStream(file).use { input ->
            var read = 0
            while (read < head.size) {
                val count = input.read(head, read, head.size - read)
                if (count <= 0) break
                read += count
            }
        }
        imageExtension(head)
    } catch (_: Throwable) {
        null
    }

    /** Keeps a huge source under the decode budget instead of failing with OutOfMemoryError. */
    private fun sampleSize(width: Int, height: Int): Int {
        var sample = 1
        while (width / sample > MAX_DIMENSION || height / sample > MAX_DIMENSION) sample *= 2
        return sample
    }

    private fun copyIntoCache(context: Context, source: String): File? {
        val directory = File(context.cacheDir, ORIGINALS_DIR).apply { mkdirs() }
        val staged = File(directory, UUID.randomUUID().toString() + ".tmp")
        try {
            // The hooked app writes into its own cache; root copies that private file here.
            val command = "cp '" + source + "' '" + staged.absolutePath + "' && chmod 644 '" +
                staged.absolutePath + "'"
            val process = ProcessBuilder("/system/bin/su", "-c", command)
                .redirectErrorStream(true).start()
            val finished = process.waitFor(4, TimeUnit.SECONDS)
            val exit = if (finished) process.exitValue() else {
                process.destroyForcibly()
                -1
            }
            SLog.i("$TAG: copy exit=" + exit + " source=" + source)
        } catch (error: Throwable) {
            SLog.e("$TAG: copy failed", error)
        }
        if (!staged.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(staged.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            staged.delete()
            return null
        }
        val extension = imageExtension(staged)
        if (extension != null) {
            val target = File(directory, UUID.randomUUID().toString() + "." + extension)
            if (staged.renameTo(target)) {
                SLog.i("$TAG: original " + bounds.outWidth + "x" + bounds.outHeight + " " + extension)
                return target
            }
        }
        // Unknown container or a failed rename: re-encode so the capture is a real PNG.
        val target = File(directory, UUID.randomUUID().toString() + ".png")
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight)
        }
        val bitmap = BitmapFactory.decodeFile(staged.absolutePath, options)
        staged.delete()
        if (bitmap == null) return null
        try {
            FileOutputStream(target).use { output ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) {
                    throw IllegalStateException("encode failed")
                }
            }
        } catch (error: Throwable) {
            SLog.e("$TAG: encode failed", error)
            target.delete()
            return null
        } finally {
            bitmap.recycle()
        }
        SLog.i("$TAG: original " + bounds.outWidth + "x" + bounds.outHeight + " png")
        return target
    }
}
