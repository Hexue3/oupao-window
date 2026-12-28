package com.oupao.wiz

import com.oupao.wiz.ocr.BuildConfig

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.os.SystemClock
import com.oupao.wiz.ocrkit.Entity
import com.oupao.wiz.ocrkit.EntityRules
import com.oupao.wiz.ocrkit.ImageCrops
import com.oupao.wiz.ocrkit.ImageDetect
import com.oupao.wiz.ocrkit.OcrLine
import com.oupao.wiz.ocrkit.LinkClassifier
import com.oupao.wiz.ocrkit.OcrEngine
import com.oupao.wiz.ocrkit.QrCodes
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * 自创识屏（工具入口「欧泡识屏」）：抓当前屏幕 → 本机 OCR → 自绘结果面板。
 *
 * 入口：Tools 「tool#oupao_screen_ocr」→ [fire] 拉起模块自己的全屏透明浮层 [OcrOverlayActivity]
 * （App 进程）。开关判定、抓屏、识别都在那个 Activity 里做：
 *  - 总开关 `Cfg.ownScreenOcr()`（功能根页底部「欧泡自创识屏」）关着 → 只弹提示，不抓屏；
 *  - 抓屏：root `su -c 'exec timeout -s KILL 15s sh -c "exec /system/bin/screencap -p"'`
 *    （与 Aicy Bridge 的 CaptureService.capturePng 同一条路），PNG 落 App 缓存目录；
 *  - 识别：com.oupao.wiz.ocrkit.OcrEngine（离线 PP-OCRv5）+ QrCodes + LinkClassifier；
 *  - 面板：[OcrOverlayActivity] 里 Compose 自绘：抓到的这一帧做全屏背景（冻结当前页面），
 *    结果内容铺满屏幕，不依赖任何外部识屏 App。
 */
object OupaoScreenOcr {

    /** 一次识屏的结果（面板直接渲染） */
    class Result(
        val text: String,
        val links: List<String>,
        val phones: List<String>,
        val qrCodes: List<String>,
        val entities: List<Entity> = emptyList(),
        val imageRects: List<Rect> = emptyList(),
        val ocrLines: List<OcrLine> = emptyList(),
        val videoRects: List<Rect> = emptyList(),
        val crops: List<ImageCrop> = emptyList(),
        val imageUrls: List<ImageUrl> = emptyList(),
        val videoUrl: String = "",
        val captureMs: Long = 0L,
        val ocrMs: Long = 0L,
    )

    /** 一张已裁剪落盘的屏幕图片（识图结果，可直接保存/分享）。 */
    class ImageCrop(val rect: Rect, val path: String)

    /** 目标 App 内 hook 回传的原图地址（微博/B站/小红书）。 */
    class ImageUrl(val rect: Rect, val url: String)

    sealed class ScanOutcome {
        class Ok(val result: Result) : ScanOutcome()
        class Failed(val message: String) : ScanOutcome()
    }

    private val PNG_MAGIC = byteArrayOf(137.toByte(), 80, 78, 71, 13, 10, 26, 10)
    private const val MAX_PNG_BYTES = 20L * 1024 * 1024
    /** 解码最大边：超过就按 2 的幂 inSampleSize 降采样（大图保护；本机 1264x2780 不触发） */
    private const val MAX_DECODE_EDGE = 3200

    private val PHONE = Regex(
        "(?<!\\d)(?:\\+?86[-\\s]?)?1[3-9]\\d{9}(?!\\d)" +
            "|(?<!\\d)400[-\\s]?\\d{3}[-\\s]?\\d{4}(?!\\d)" +
            "|(?<!\\d)0\\d{2,3}[-\\s]?\\d{7,8}(?!\\d)"
    )

    /**
     * 工具入口（MorePanel / 扇形菜单 / 引索条都走 Tools.fire → fireNow）。
     * 只负责拉起浮层；开关判定在 [OcrOverlayActivity]（App 进程读 prefs 才是权威值）。
     */
    @JvmStatic
    fun fire(c: Context): Boolean {
        return try {
            val it = Intent()
                .setClassName(BuildConfig.APPLICATION_ID, OcrOverlayActivity::class.java.name)
                .addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION or
                        Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                )
            c.startActivity(it)
            SLog.i("OupaoScreenOcr: 已请求欧泡识屏")
            true
        } catch (t: Throwable) {
            SLog.e("OupaoScreenOcr: 请求失败", t)
            false
        }
    }

    /**
     * 整个流程（阻塞，必须在工作线程调用）：抓屏 → 解码 → OCR → 二维码 → 链接/电话。
     * 引擎/模型缺失、抓屏失败、解码失败都返回 [ScanOutcome.Failed]（文案直接给面板用）。
     */
    @JvmStatic
    fun scan(context: Context, foregroundPkg: String = "", uiSnapshot: OcrUiTree.Snapshot? = null): ScanOutcome {
        val app = context.applicationContext
        val started = SystemClock.elapsedRealtime()
        // 两指长按触发时 system_server 已经预抓了一帧（避免长按菜单先弹出），优先复用；
        // 否则直接 su screencap 抓帧，结果页拿它当全屏背景。
        val pre = consumePreCapture(app)
        val file = pre ?: capture(app)
            ?: return ScanOutcome.Failed("抓屏失败，请确认已在 SukiSU 给本模块授权 ROOT")
        val bitmap = decode(file)
        val captureMs = SystemClock.elapsedRealtime() - started
            if (bitmap == null) {
                runCatching { file.delete() }
                return ScanOutcome.Failed("截图解码失败")
            }
            try {
                if (!OcrEngine.available(app)) {
                SLog.i("OupaoScreenOcr: OCR 引擎不可用（缺 so 或 ocr 模型资产）")
                return ScanOutcome.Failed("OCR 引擎不可用（缺少离线识别模型）")
            }
            val ocrStarted = SystemClock.elapsedRealtime()
            val ocr = OcrEngine.recognize(app, bitmap)
            val ocrMs = SystemClock.elapsedRealtime() - ocrStarted
            val text = ocr?.text?.trim().orEmpty()
            val codes = QrCodes.decode(bitmap).map { it.content.trim() }.filter { it.isNotEmpty() }.distinct()
            val links = LinkClassifier.findLinks(text).distinct()
            val phones = phonesIn(text)
            val entities = EntityRules.extract(text)
            // 图片区域四档：目标 App hook 回传（原图 URL，aicy 同款）→ 无障碍真坐标 → uiautomator dump → 像素兜底
            var imageRects: List<Rect> = emptyList()
            var imageUrls: List<ImageUrl> = emptyList()
            var videoRects: List<Rect> = emptyList()
            var videoUrl = ""
            var source = "none"
            if (foregroundPkg.isNotEmpty()) {
                val hooked = runCatching { ImageRegionBridge.request(app, foregroundPkg, 800L) }.getOrNull()
                if (!hooked.isNullOrEmpty()) {
                    imageRects = hooked.map { it.rect }
                    imageUrls = hooked.mapNotNull { r ->
                        r.url?.takeIf { it.startsWith("http") }?.let { ImageUrl(r.rect, it) }
                    }
                    source = "hook"
                }
                if (foregroundPkg in VideoSourceBridge.PACKAGES) {
                    val v = runCatching { VideoSourceBridge.request(app, foregroundPkg) }.getOrNull()
                    if (v != null) {
                        videoUrl = v.url
                        if (v.width > 0 && v.height > 0) {
                            val rect = Rect(
                                (v.rect.left.toLong() * bitmap.width / v.width).toInt(),
                                (v.rect.top.toLong() * bitmap.height / v.height).toInt(),
                                (v.rect.right.toLong() * bitmap.width / v.width).toInt(),
                                (v.rect.bottom.toLong() * bitmap.height / v.height).toInt(),
                            )
                            if (!rect.isEmpty) videoRects = listOf(rect) + videoRects
                        }
                    }
                }
            }
            if (imageRects.isEmpty()) {
                imageRects = AccessibilityImageBounds.recent()
                if (imageRects.isNotEmpty()) source = "a11y"
            }
            if (imageRects.isEmpty()) {
                val ui = uiSnapshot
                    ?: runCatching { OcrUiTree.dumpAndDetect(app, bitmap.width, bitmap.height) }.getOrNull()
                if (ui != null) {
                    imageRects = ui.imageRects
                    if (videoRects.isEmpty()) videoRects = ui.videoRects
                    if (imageRects.isNotEmpty()) source = "uitree"
                }
                if (imageRects.isEmpty()) {
                    imageRects = runCatching { ImageDetect.find(bitmap, ocr) }.getOrDefault(emptyList())
                    source = "pixel"
                }
            }
            // 把图片框实际裁出来（圆角 PNG），供面板保存/分享；只对布局来源（准框）裁剪
            val cropDir = File(app.cacheDir, "oupao_screen_ocr/crops")
            runCatching {
                cropDir.listFiles()?.forEach { it.delete() }
                cropDir.mkdirs()
            }
            val crops: List<ImageCrop> = if (source != "pixel") {
                runCatching {
                    ImageCrops.createCrops(bitmap, imageRects.take(6), cropDir).map {
                        ImageCrop(it.rect, File(cropDir, it.name).absolutePath)
                    }
                }.getOrDefault(emptyList())
            } else emptyList()
            SLog.i(
                "OupaoScreenOcr: 识别完成 " + (SystemClock.elapsedRealtime() - started) +
                    "ms 抓屏=" + captureMs + "ms OCR=" + ocrMs +
                    "ms 行=" + (ocr?.lines?.size ?: 0) + " 字=" + text.length +
                    " 链=" + links.size + " 电话=" + phones.size + " 码=" + codes.size +
                    " 实体=" + entities.size + " 图片区=" + imageRects.size + "(" + source + ")" +
                    " 原图链=" + imageUrls.size + " 视频区=" + videoRects.size +
                    " 视频链=" + (if (videoUrl.isEmpty()) 0 else 1) + " 裁剪=" + crops.size
            )
            return ScanOutcome.Ok(
                Result(
                    text = text, links = links, phones = phones, qrCodes = codes,
                    entities = entities, imageRects = imageRects, ocrLines = ocr?.lines.orEmpty(),
                    videoRects = videoRects, crops = crops, imageUrls = imageUrls,
                    videoUrl = videoUrl, captureMs = captureMs, ocrMs = ocrMs,
                )
            )
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun phonesIn(text: String): List<String> =
        PHONE.findAll(text).map { it.value.trim() }.distinct().toList()

    /**
     * 把 system_server 预抓的那一帧读进 App 缓存、删掉原文件；只接受 10 秒内的新鲜帧。
     * 不能用 su cp 直接写进 App 自己的 cache 目录：root(ksu) 写入其他 App 的 data 目录会被 SELinux 拒；
     * 改成 su 读字节到 stdout，由 App 自己写文件。
     */
    private fun consumePreCapture(app: Context): File? {
        val dst = captureFile(app)
        val nowSec = System.currentTimeMillis() / 1000
        val maxAgeSec = OcrGestureTrigger.PRE_MAX_AGE_MS / 1000
        val cmd = "f=\$(ls -t " + OcrGestureTrigger.PRE_GLOB + " 2>/dev/null | head -1); " +
            "if [ -n \"\$f\" ] && [ \$(( " + nowSec + " - \$(stat -c %Y \"\$f\" 2>/dev/null || echo 0) )) -le " +
            maxAgeSec + " ]; then cat \"\$f\"; rm -f \"\$f\"; fi"
        var process: Process? = null
        try {
            runCatching {
                dst.parentFile?.mkdirs()
                dst.delete()
            }
            val p = ProcessBuilder("/system/bin/su", "-c", cmd).start()
            process = p
            runCatching { p.outputStream.close() }
            FileOutputStream(dst).use { fos ->
                p.inputStream.use { input -> input.copyTo(fos, 64 * 1024) }
            }
            val code = if (p.waitFor(2, TimeUnit.SECONDS)) p.exitValue() else {
                p.destroyForcibly()
                -1
            }
            if (code != 0 || dst.length() <= PNG_MAGIC.size.toLong() || !hasPngMagic(dst)) {
                SLog.i("OupaoScreenOcr: 无可用预抓帧（exit=" + code + " size=" + dst.length() + "），改用现抓")
                runCatching { dst.delete() }
                return null
            }
            SLog.i("OupaoScreenOcr: 使用预抓帧 " + dst.length() + " bytes")
            return dst
        } catch (t: Throwable) {
            SLog.i("OupaoScreenOcr: 读取预抓帧失败 " + t.javaClass.simpleName)
            runCatching { dst.delete() }
            return null
        } finally {
            runCatching { process?.destroyForcibly() }
        }
    }

    private fun captureFile(c: Context): File = File(c.cacheDir, "oupao_screen_ocr/frame.png")

    /**
     * 结果页背景用的那一帧：抓屏时留下的 PNG（识别后不再立刻删），按全分辨率解码。
     * 没有帧（抓屏失败）返回 null。Activity onDestroy 时一并清理。
     */
    @JvmStatic
    fun frameBitmap(context: Context): Bitmap? {
        val f = captureFile(context.applicationContext)
        return if (f.exists()) decode(f) else null
    }

    /** 冻结帧 PNG 文件（保存「视频当前帧」/分享用）；不存在返回 null。 */
    @JvmStatic
    fun frameFile(context: Context): File? {
        val f = captureFile(context.applicationContext)
        return if (f.exists() && f.length() > PNG_MAGIC.size) f else null
    }

    /** 浮层销毁时清掉抓屏残留（帧 + 识图裁剪）。 */
    fun cleanup(c: Context) {
        val app = c.applicationContext
        runCatching { captureFile(app).delete() }
        runCatching {
            File(app.cacheDir, "oupao_screen_ocr/crops").listFiles()?.forEach { it.delete() }
        }
    }

    /**
     * root 抓屏：`su -c 'exec timeout -s KILL 15s sh -c "exec /system/bin/screencap -p"'`，
     * stdout 的 PNG 直接写进缓存文件（stderr 单独排空不混进数据流）。
     * 需要在 SukiSU「超级用户」里给本模块授权 ROOT（新包名不会继承正式版授权）。
     */
    private fun capture(app: Context): File? {
        val out = captureFile(app)
        runCatching {
            out.parentFile?.mkdirs()
            out.delete()
        }
        var process: Process? = null
        try {
            // 注意：本机 sh -c "exec /system/bin/screencap -p" 经 stdout 重定向会产出 0 字节 PNG；
            // 直接让 su 跑 /system/bin/screencap -p（不经 sh/timeout 包一层）实测稳定。
            val p = ProcessBuilder("/system/bin/su", "-c", "/system/bin/screencap -p").start()
            process = p
            runCatching { p.outputStream.close() }
            // stderr 单独排空（redirectErrorStream 会把 su/timeout 的提示写进 PNG 数据流）
            val errText = StringBuilder()
            val errThread = Thread {
                runCatching {
                    p.errorStream.bufferedReader().use { reader ->
                        val buf = CharArray(512)
                        while (true) {
                            val n = reader.read(buf)
                            if (n < 0) break
                            if (errText.length < 1024) errText.append(buf, 0, n)
                        }
                    }
                }
            }.apply {
                isDaemon = true
                name = "OupaoScreenOcr-stderr"
                start()
            }
            var total = 0L
            var overflow = false
            FileOutputStream(out).use { fos ->
                p.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_PNG_BYTES) {
                            overflow = true
                            break
                        }
                        fos.write(buf, 0, n)
                    }
                }
            }
            val code = if (p.waitFor(2, TimeUnit.SECONDS)) p.exitValue() else {
                p.destroyForcibly()
                -1
            }
            runCatching { errThread.join(200) }
            val size = out.length()
            if (overflow || code != 0 || size < PNG_MAGIC.size || size > MAX_PNG_BYTES) {
                SLog.i("OupaoScreenOcr: 抓屏失败 exit=" + code + " size=" + size + " err=" + errText)
                runCatching { out.delete() }
                return null
            }
            if (!hasPngMagic(out)) {
                SLog.i("OupaoScreenOcr: 抓屏结果不是 PNG（魔数不对）size=" + size)
                runCatching { out.delete() }
                return null
            }
            return out
        } catch (t: Throwable) {
            SLog.e("OupaoScreenOcr: 抓屏异常", t)
            runCatching { out.delete() }
            return null
        } finally {
            runCatching { process?.destroyForcibly() }
        }
    }

    private fun shellQuote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

    private fun hasPngMagic(file: File): Boolean = try {
        val sig = ByteArray(PNG_MAGIC.size)
        FileInputStream(file).use { input ->
            input.read(sig) == sig.size && sig.contentEquals(PNG_MAGIC)
        }
    } catch (t: Throwable) {
        false
    }

    /** 解码 PNG（ARGB_8888 软件位图——OcrEngine 不接受 HARDWARE 位图）；过大时 inSampleSize 保护。 */
    private fun decode(file: File): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, bounds)
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            var sample = 1
            while (maxOf(w, h) / sample > MAX_DECODE_EDGE) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inScaled = false
            }
            BitmapFactory.decodeFile(file.absolutePath, opts)
        } catch (t: Throwable) {
            SLog.e("OupaoScreenOcr: 解码截图失败", t)
            null
        }
    }
}
