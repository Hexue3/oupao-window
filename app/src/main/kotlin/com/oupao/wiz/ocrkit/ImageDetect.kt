package com.oupao.wiz.ocrkit

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 轻量图片区域检测：找出识屏画面里“像照片”的矩形区域（像素级、零第三方依赖）。
 *
 * 移植自 oupao-screenocr 的 ImageDetect.kt，算法与阈值保持一致，只把输入换成识屏的
 * [OcrResult]（取 [OcrLine.rect]），坐标系与 [OcrLine.rect] 相同：原始 bitmap 像素。
 *
 * 判定思路：先把 bitmap 降采样到宽 ≤ [MAX_W]（320px），按 [CELL]（8px）划格，逐格统计
 * RGB 平均方差 `varAvg`（0~1，除以 255²）与 HSV 饱和度均值 `satAvg`：
 *  - 格子里 `varAvg > 0.018`，或 `varAvg > 0.007 && satAvg > 0.16` → 判为“像照片”的格；
 *  - OCR 文字行覆盖到的格子先记入 `textCell` 并排除（文字/纯色 UI 不是照片）；
 *  - 被 OCR 包围的格（8 邻域 ≥6 个 photo 格）并回 photo，避免表情包/海报上的字把图挖洞；
 *  - 膨胀一格（≥4 邻格）后做 8 邻域 BFS 连通域，按下列阈值过滤，最后按重叠 >12.5%
 *    合并、只留面积最大的 [MAX_RECTS]（4）个。
 *
 * 连通域过滤阈值（含义）：
 *  - `cells < 10`：格数太少的碎块不要；
 *  - `fill < 0.45 && !(fill >= 0.30 && edge >= 0.10)`、`photoFill < 0.50 && edge < 0.10`：
 *    实心图要求填充率高；白底线稿/表情包靠边缘密度（亮度差 >40 的相邻像素占比）放宽；
 *  - `textChars >= 18 && 高度 > 画面 10%`、`maxLineW >= 0.60 && 高度 > 画面 6%`：
 *    聊天消息气泡/文字页不是图片；
 *  - `宽或高 < minSidePx`、`面积 < 全屏 0.8%`：太小；
 *  - 贴边（2% 以内）且该方向不足 60%：排除壁纸/背景插画；
 *  - `textCells / cells > 0.55`：文字太密；
 *  - 面积占比 45%~60%：整页截图/聊天背景；≥60% 只在几乎无文字（textCell ≤5%）时放行。
 *
 * 调用方式（工作线程，OcrEngine.recognize 之后）：
 * ```
 * val ocr = OcrEngine.recognize(context, bitmap)          // OcrResult?
 * val minSidePx = (36 * context.resources.displayMetrics.density).toInt() // 源实现用 36dp
 * val rects = ImageDetect.find(bitmap, ocr, minSidePx)   // List<Rect>，原始 bitmap 像素
 * ```
 * 不传 ocr（null）也能跑，只是少了文字屏蔽，纯色 UI/文字区更容易被当成照片。
 * 返回的 Rect 与 [OcrLine.rect] 同坐标系，可直接用于裁剪/画虚线框。
 */
object ImageDetect {

    /** 降采样目标宽度（px）：只按宽缩，宽 ≤ 320 时不缩放。 */
    private const val MAX_W = 320
    /** 统计网格边长（降采样后的像素）。 */
    private const val CELL = 8
    /** 最多返回几个区域（按面积从大到小）。 */
    private const val MAX_RECTS = 4

    /**
     * 默认最小边长（像素）。源实现由界面层按 `36.dp.roundToPx()` 换算后传入；
     * 调用方有 density 时建议照样传 36dp，这里给一个 96px 的等价缺省值。
     */
    const val DEFAULT_MIN_SIDE_PX = 96

    /**
     * 找出 [bitmap] 里“像照片”的区域。
     *
     * @param bitmap 当前识屏的原始截图（与 OCR 用的是同一张，像素坐标系一致）。
     * @param ocr    [OcrEngine.recognize] 的解析结果，用于屏蔽文字格；null 时不做文字屏蔽。
     * @param minSidePx 区域最小宽/高（原始像素），默认 [DEFAULT_MIN_SIDE_PX]；头像/小图标靠它过滤。
     * @return 原始 bitmap 像素坐标下的矩形，最多 [MAX_RECTS] 个，按面积从大到小；没有则 empty。
     */
    fun find(
        bitmap: Bitmap,
        ocr: OcrResult?,
        minSidePx: Int = DEFAULT_MIN_SIDE_PX,
    ): List<Rect> {
        if (bitmap.width < 32 || bitmap.height < 32) return emptyList()
        val scale = min(1f, MAX_W.toFloat() / bitmap.width)
        val w = (bitmap.width * scale).toInt().coerceAtLeast(16)
        val h = (bitmap.height * scale).toInt().coerceAtLeast(16)
        val small = if (scale < 1f) {
            runCatching { Bitmap.createScaledBitmap(bitmap, w, h, true) }.getOrNull()
                ?: return emptyList()
        } else {
            bitmap
        }
        val pixels = IntArray(w * h)
        small.getPixels(pixels, 0, w, 0, 0, w, h)
        if (small !== bitmap) runCatching { small.recycle() }

        val cw = (w + CELL - 1) / CELL
        val ch = (h + CELL - 1) / CELL
        if (cw < 4 || ch < 4) return emptyList()

        val textCell = BooleanArray(cw * ch)
        ocr?.lines?.forEach { line ->
            val box = line.rect
            val l = (box.left * scale).toInt().coerceIn(0, w - 1) / CELL
            val t = (box.top * scale).toInt().coerceIn(0, h - 1) / CELL
            val r = (box.right * scale).toInt().coerceIn(0, w - 1) / CELL
            val b = (box.bottom * scale).toInt().coerceIn(0, h - 1) / CELL
            for (cy in t..b) for (cx in l..r) textCell[cy * cw + cx] = true
        }

        val photo = BooleanArray(cw * ch)
        for (cy in 0 until ch) {
            val y0 = cy * CELL
            val y1 = min(h, y0 + CELL)
            for (cx in 0 until cw) {
                val x0 = cx * CELL
                val x1 = min(w, x0 + CELL)
                if (x1 <= x0 || y1 <= y0) continue
                var n = 0
                var sr = 0L; var sg = 0L; var sb = 0L
                var sr2 = 0L; var sg2 = 0L; var sb2 = 0L
                var satSum = 0f
                for (y in y0 until y1) {
                    for (x in x0 until x1) {
                        val p = pixels[y * w + x]
                        val r = (p shr 16) and 0xFF
                        val g = (p shr 8) and 0xFF
                        val b = p and 0xFF
                        sr += r; sg += g; sb += b
                        sr2 += r * r; sg2 += g * g; sb2 += b * b
                        val mx = max(r, max(g, b))
                        val mn = min(r, min(g, b))
                        satSum += if (mx == 0) 0f else (mx - mn).toFloat() / mx
                        n++
                    }
                }
                if (n == 0) continue
                val mr = sr.toFloat() / n
                val mg = sg.toFloat() / n
                val mb = sb.toFloat() / n
                val vr = (sr2.toFloat() / n - mr * mr).coerceAtLeast(0f)
                val vg = (sg2.toFloat() / n - mg * mg).coerceAtLeast(0f)
                val vb = (sb2.toFloat() / n - mb * mb).coerceAtLeast(0f)
                val varAvg = (vr + vg + vb) / 3f / (255f * 255f)
                val satAvg = satSum / n

                val textLike = textCell[cy * cw + cx]
                photo[cy * cw + cx] = !textLike &&
                    (varAvg > 0.018f || (varAvg > 0.007f && satAvg > 0.16f))
            }
        }

        // OCR 文字落在图片内部（表情包/海报上的字）时不要把图片切成洞：
        // 8 邻域里 >=6 个是 photo 的文字格，并入 photo。
        val solid = photo.copyOf()
        for (cy in 0 until ch) for (cx in 0 until cw) {
            val id = cy * cw + cx
            if (!textCell[id] || solid[id]) continue
            var c = 0
            for (dy in -1..1) for (dx in -1..1) {
                if (dx == 0 && dy == 0) continue
                val x = cx + dx; val y = cy + dy
                if (x in 0 until cw && y in 0 until ch && photo[y * cw + x]) c++
            }
            if (c >= 6) solid[id] = true
        }

        // 膨胀一次，连接照片里的文字/低对比小块；文字行（且本身不像照片）作为隔断，
        // 避免把“背景插画 + 聊天气泡”连成一大块。
        val dilated = BooleanArray(cw * ch)
        for (cy in 0 until ch) for (cx in 0 until cw) {
            val id = cy * cw + cx
            if (textCell[id] && !solid[id]) {
                dilated[id] = false
                continue
            }
            var c = 0
            for (dy in -1..1) for (dx in -1..1) {
                val x = cx + dx; val y = cy + dy
                if (x in 0 until cw && y in 0 until ch && solid[y * cw + x]) c++
            }
            dilated[id] = solid[id] || c >= 4
        }

        val seen = BooleanArray(cw * ch)
        val out = ArrayList<Rect>()
        val q = ArrayDeque<Int>()
        val fullArea = bitmap.width.toFloat() * bitmap.height
        for (start in dilated.indices) {
            if (!dilated[start] || seen[start]) continue
            q.clear(); q.add(start); seen[start] = true
            var minCx = cw; var maxCx = 0; var minCy = ch; var maxCy = 0
            var cells = 0; var textCells = 0; var photoCells = 0
            while (q.isNotEmpty()) {
                val id = q.removeFirst()
                val cx = id % cw; val cy = id / cw
                minCx = min(minCx, cx); maxCx = max(maxCx, cx)
                minCy = min(minCy, cy); maxCy = max(maxCy, cy)
                cells++
                if (textCell[id]) textCells++
                if (solid[id]) photoCells++
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val x = cx + dx; val y = cy + dy
                    if (x !in 0 until cw || y !in 0 until ch) continue
                    val ni = y * cw + x
                    if (dilated[ni] && !seen[ni]) {
                        seen[ni] = true; q.add(ni)
                    }
                }
            }
            if (cells < 10) continue
            val bboxCells = (maxCx - minCx + 1).toFloat() * (maxCy - minCy + 1)
            val fill = cells / bboxCells
            val photoFill = photoCells / bboxCells
            val sl = minCx * CELL
            val st = minCy * CELL
            val sr = min(w, (maxCx + 1) * CELL)
            val sb = min(h, (maxCy + 1) * CELL)
            val ed = edgeDensity(pixels, w, h, sl, st, sr, sb)
            val rect = Rect(
                (minCx * CELL / scale).toInt().coerceIn(0, bitmap.width - 1),
                (minCy * CELL / scale).toInt().coerceIn(0, bitmap.height - 1),
                ((maxCx + 1) * CELL / scale).toInt().coerceIn(0, bitmap.width),
                ((maxCy + 1) * CELL / scale).toInt().coerceIn(0, bitmap.height)
            )
            // 区域里落进去的文字量：聊天气泡/整页截图文字多，表情包最多几个字
            var textChars = 0
            var maxLineW = 0f
            ocr?.lines?.forEach { line ->
                val lb = line.rect
                val ix = min(lb.right, rect.right) - max(lb.left, rect.left)
                val iy = min(lb.bottom, rect.bottom) - max(lb.top, rect.top)
                if (ix > 0 && iy > 0 &&
                    ix.toLong() * iy * 2 >= lb.width().toLong() * lb.height()
                ) {
                    textChars += line.text.length
                    val wFrac = ix.toFloat() / rect.width().coerceAtLeast(1)
                    if (wFrac > maxLineW) maxLineW = wFrac
                }
            }
            Log.d(
                OcrConst.TAG,
                "ImageDetect: cand ${sl},${st},${sr - sl}x${sb - st} " +
                    "cells=$cells fill=${"%.2f".format(fill)} " +
                    "photo=${"%.2f".format(photoFill)} edge=${"%.2f".format(ed)} " +
                    "text=${"%.2f".format(if (cells > 0) textCells.toFloat() / cells else 0f)} " +
                    "chars=$textChars lineW=${"%.2f".format(maxLineW)}"
            )
            // 实心图片：fill/photoFill 都高；
            // 白底线稿表情包：photoFill 低，但边缘密度高，放宽 fill。
            if (fill < 0.45f && !(fill >= 0.30f && ed >= 0.10f)) continue
            if (photoFill < 0.50f && ed < 0.10f) continue
            // 高大区域里 >=18 个字：是聊天气泡/文字页，不是单张图片。
            // 表情包里的字（如“!!?”/“扎啤活动”）远小于 18 字。
            if (textChars >= 18 && rect.height() > bitmap.height * 0.10f) continue
            // 有一条文字横穿区域 60% 以上宽度，且区域较高 → 消息气泡，不是图片。
            if (maxLineW >= 0.60f && rect.height() > bitmap.height * 0.06f) continue
            if (rect.width() < minSidePx || rect.height() < minSidePx) continue
            if (rect.width().toFloat() * rect.height() < fullArea * 0.008f) continue
            // 排除贴边的背景插画/壁纸：贴边且不是大面积整图时不要
            val edge = (bitmap.width * 0.02f).toInt().coerceAtLeast(2)
            val touchesX = rect.left <= edge || rect.right >= bitmap.width - edge
            val touchesY = rect.top <= edge || rect.bottom >= bitmap.height - edge
            if (touchesX && rect.width() < bitmap.width * 0.6f) continue
            if (touchesY && rect.height() < bitmap.height * 0.6f) continue
            if (textCells.toFloat() / cells > 0.55f) continue
            // 45%~60% 的“大块”通常是聊天背景/整页截图，不是单张图片；
            // 真·全屏图（>60%）只在几乎无文字时放行。
            val areaPct = rect.width().toFloat() * rect.height() / fullArea
            if (areaPct > 0.45f && areaPct < 0.60f) continue
            if (areaPct >= 0.60f && textCells.toFloat() / cells > 0.05f) continue
            out.add(rect)
        }

        out.sortByDescending { it.width().toLong() * it.height() }
        val final = merge(out).take(MAX_RECTS)
        if (final.isEmpty()) {
            Log.d(OcrConst.TAG, "ImageDetect: none")
        } else {
            Log.i(OcrConst.TAG, "ImageDetect: " + final.joinToString("; ") {
                "${it.left},${it.top},${it.width()}x${it.height()}"
            })
        }
        return final
    }

    private fun merge(src: List<Rect>): List<Rect> {
        val out = ArrayList<Rect>()
        for (r in src) {
            val hit = out.firstOrNull { overlap(it, r) }
            if (hit == null) out.add(Rect(r)) else hit.union(r)
        }
        return out
    }

    private fun overlap(a: Rect, b: Rect): Boolean {
        val ix = min(a.right, b.right) - max(a.left, b.left)
        val iy = min(a.bottom, b.bottom) - max(a.top, b.top)
        if (ix <= 0 || iy <= 0) return false
        val inter = ix.toLong() * iy
        val minArea = min(a.width().toLong() * a.height(), b.width().toLong() * b.height())
        return inter * 8 >= minArea // >12.5% 较小者面积
    }

    /** 区域内的边缘密度：白底线稿/表情包没有高饱和，但边缘多。 */
    private fun edgeDensity(
        pixels: IntArray, w: Int, h: Int,
        l: Int, t: Int, r: Int, b: Int
    ): Float {
        val x0 = l.coerceIn(0, w - 1)
        val y0 = t.coerceIn(0, h - 1)
        val x1 = r.coerceIn(x0 + 1, w)
        val y1 = b.coerceIn(y0 + 1, h)
        var e = 0
        var n = 0
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val p = pixels[y * w + x]
                if (x + 1 < x1) {
                    val q = pixels[y * w + x + 1]
                    if (abs(luma(q) - luma(p)) > 40) e++
                }
                if (y + 1 < y1) {
                    val q = pixels[(y + 1) * w + x]
                    if (abs(luma(q) - luma(p)) > 40) e++
                }
                n++
            }
        }
        return if (n > 0) e.toFloat() / n else 0f
    }

    private fun luma(p: Int): Int {
        val r = (p shr 16) and 0xFF
        val g = (p shr 8) and 0xFF
        val b = p and 0xFF
        return (r * 77 + g * 150 + b * 29) shr 8
    }
}
