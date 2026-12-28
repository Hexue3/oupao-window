package com.oupao.wiz

import android.content.Context
import android.graphics.Rect
import com.oupao.wiz.ocrkit.ImageCrops
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * 界面布局补帧来源（App 进程，root 可用）：用 `uiautomator dump` 拿到当前界面的 View 树，
 * 再交给 ocrkit.ImageCrops.detect 找 ImageView/VideoView 的精确 bounds——和 aicy CaptureService
 * 没有目标 App hook 时的兜底路径一致，比纯像素 ImageDetect 准。
 */
object OcrUiTree {
    class Snapshot(val imageRects: List<Rect>, val videoRects: List<Rect>)

    private val NODE_TAG = Pattern.compile("<node\\b[^>]*>")
    private val CLASS_ATTR = Pattern.compile("class=\"([^\"]+)\"")
    private val BOUNDS_ATTR = Pattern.compile("bounds=\"\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]\"")

    /** 跑一次 uiautomator dump（最多 ~2s），拿当前屏的 ImageView/VideoView/视频 surface 区域。 */
    fun dumpAndDetect(context: Context, screenWidth: Int, screenHeight: Int): Snapshot {
        val xml = dumpHierarchy() ?: return Snapshot(emptyList(), emptyList())
        SLog.i("OcrUiTree: dump len=" + xml.length)
        val imageRects = runCatching {
            ImageCrops.detect(context, screenWidth, screenHeight, false) { xml }
        }.getOrDefault(emptyList())
        val videoRects = detectVideoRects(context, xml, screenWidth, screenHeight)
        SLog.i("OcrUiTree: imgs=" + imageRects.size + " vids=" + videoRects.size)
        return Snapshot(imageRects, videoRects)
    }

    /** 把 system_server 提前 dump 好的 XML 转成布局快照（App 进程解析，纯正则很快）。 */
    fun fromXml(context: Context, xml: String, screenWidth: Int, screenHeight: Int): Snapshot {
        val imageRects = runCatching {
            ImageCrops.detect(context, screenWidth, screenHeight, false) { xml }
        }.getOrDefault(emptyList())
        val videoRects = detectVideoRects(context, xml, screenWidth, screenHeight)
        SLog.i("OcrUiTree: fromXml len=" + xml.length + " imgs=" + imageRects.size + " vids=" + videoRects.size)
        return Snapshot(imageRects, videoRects)
    }

    private fun dumpHierarchy(): String? {
        var process: Process? = null
        return try {
            // uiautomator dump 要以 shell(2000) 身份跑：App uid 下会被卡死（timeout 杀掉后没有文件）。
            val path = "/data/local/tmp/oupao_ui_dump.xml"
            val cmd = "id; cat /proc/self/attr/current; echo; /system/bin/su 2000 -c 'id' 2>&1; " +
                "/system/bin/su 2000 -c 'timeout -s KILL 3 /system/bin/uiautomator dump $path >/dev/null 2>&1'; " +
                "cat $path 2>/dev/null; rm -f $path"
            val pb = ProcessBuilder("/system/bin/su", "-c", cmd)
            pb.redirectErrorStream(false)
            val p = pb.start()
            process = p
            runCatching { p.outputStream.close() }
            val errText = StringBuilder()
            val errThread = Thread {
                runCatching {
                    p.errorStream.bufferedReader().use { r ->
                        val buf = CharArray(512)
                        while (true) {
                            val n = r.read(buf)
                            if (n < 0) break
                            if (errText.length < 512) errText.append(buf, 0, n)
                        }
                    }
                }
            }.apply { isDaemon = true; start() }
            val bytes = p.inputStream.use { it.readBytes() }
            p.waitFor(3, TimeUnit.SECONDS)
            errThread.join(100)
            SLog.i("OcrUiTree: dump bytes=" + bytes.size + " exit=" + runCatching { p.exitValue() }.getOrDefault(-1) + " err=" + errText +
                " head=" + String(bytes, 0, minOf(bytes.size, 200), Charsets.UTF_8).replace('\n', '|'))
            if (bytes.isEmpty() || bytes.size > 3 * 1024 * 1024) null else String(bytes, Charsets.UTF_8)
        } catch (t: Throwable) {
            SLog.i("OcrUiTree: dump 失败 " + t.javaClass.simpleName)
            null
        } finally {
            runCatching { process?.destroyForcibly() }
        }
    }

    /** VideoView / SurfaceView / TextureView 的视频画面区域（取面积大的前几块）。 */
    private fun detectVideoRects(context: Context, xml: String, w: Int, h: Int): List<Rect> {
        val density = context.resources.displayMetrics.density
        val minW = (120 * density).toInt()
        val minH = (80 * density).toInt()
        val screenArea = w.toLong() * h.toLong()
        val out = ArrayList<Rect>()
        val matcher = NODE_TAG.matcher(xml)
        while (matcher.find()) {
            val node = matcher.group() ?: continue
            val cls = CLASS_ATTR.matcher(node)
            if (!cls.find()) continue
            val clsName = cls.group(1) ?: continue
            val isVideo = clsName.contains("VideoView") || clsName.contains("SurfaceView") ||
                clsName.contains("TextureView")
            if (!isVideo) continue
            val b = BOUNDS_ATTR.matcher(node)
            if (!b.find()) continue
            val left = b.group(1)?.toIntOrNull() ?: continue
            val top = b.group(2)?.toIntOrNull() ?: continue
            val right = b.group(3)?.toIntOrNull() ?: continue
            val bottom = b.group(4)?.toIntOrNull() ?: continue
            val rect = Rect(maxOf(0, left), maxOf(0, top), minOf(w, right), minOf(h, bottom))
            if (rect.width() < minW || rect.height() < minH) continue
            if (rect.width().toLong() * rect.height() < screenArea * 0.03) continue
            if (out.none { it == rect }) out.add(rect)
        }
        out.sortByDescending { it.width().toLong() * it.height() }
        return out.take(4)
    }
}
