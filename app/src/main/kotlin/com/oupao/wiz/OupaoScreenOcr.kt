package com.oupao.wiz

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import com.oupao.wiz.ocr.LinkClassifier
import com.oupao.wiz.ocr.OcrEngine
import com.oupao.wiz.ocr.QrCodes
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
 *  - 识别：com.oupao.wiz.ocr.OcrEngine（离线 PP-OCRv5）+ QrCodes + LinkClassifier；
 *  - 面板：[OcrOverlayActivity] 里 Compose 自绘，不依赖任何外部识屏 App。
 */
object OupaoScreenOcr {

    /** 一次识屏的结果（面板直接渲染） */
    class Result(
        val text: String,
        val links: List<String>,
        val phones: List<String>,
        val qrCodes: List<String>,
    )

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
            SLog.i("OupaoScreenOcr: 已请求自创识屏")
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
    fun scan(context: Context): ScanOutcome {
        val app = context.applicationContext
        val started = SystemClock.elapsedRealtime()
        val file = capture(app)
            ?: return ScanOutcome.Failed("抓屏失败，请确认本模块已获得 root 权限")
        val bitmap = decode(file)
        // 截图只用于这次识别：解码完立刻删（隐私，不把屏幕留在缓存里）
        runCatching { file.delete() }
        if (bitmap == null) return ScanOutcome.Failed("截图解码失败")
        try {
            if (!OcrEngine.available(app)) {
                SLog.i("OupaoScreenOcr: OCR 引擎不可用（缺 so 或 ocr 模型资产）")
                return ScanOutcome.Failed("OCR 引擎不可用（缺少离线识别模型）")
            }
            val ocr = OcrEngine.recognize(app, bitmap)
            val text = ocr?.text?.trim().orEmpty()
            val codes = QrCodes.decode(bitmap).map { it.content.trim() }.filter { it.isNotEmpty() }.distinct()
            val links = LinkClassifier.findLinks(text).distinct()
            val phones = phonesIn(text)
            SLog.i(
                "OupaoScreenOcr: 识别完成 " + (SystemClock.elapsedRealtime() - started) +
                    "ms 行=" + (ocr?.lines?.size ?: 0) + " 字=" + text.length +
                    " 链=" + links.size + " 电话=" + phones.size + " 码=" + codes.size
            )
            return ScanOutcome.Ok(Result(text, links, phones, codes))
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    }

    private fun phonesIn(text: String): List<String> =
        PHONE.findAll(text).map { it.value.trim() }.distinct().toList()

    private fun captureFile(c: Context): File = File(c.cacheDir, "oupao_screen_ocr/frame.png")

    /** 浮层销毁时清掉抓屏残留（正常情况下 scan 解码后已经删了）。 */
    fun cleanup(c: Context) {
        runCatching { captureFile(c.applicationContext).delete() }
    }

    /**
     * root 抓屏：`su -c 'exec timeout -s KILL 15s sh -c "exec /system/bin/screencap -p"'`，
     * stdout 的 PNG 直接写进缓存文件（stderr 单独排空，不混进数据流）。
     */
    private fun capture(app: Context): File? {
        val out = captureFile(app)
        runCatching {
            out.parentFile?.mkdirs()
            out.delete()
        }
        var process: Process? = null
        try {
            val inner = "exec /system/bin/screencap -p"
            val command = "exec timeout -s KILL 15s sh -c " + shellQuote(inner)
            val p = ProcessBuilder("/system/bin/su", "-c", command).start()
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
