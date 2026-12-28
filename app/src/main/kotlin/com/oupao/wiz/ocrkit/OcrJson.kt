package com.oupao.wiz.ocrkit

import android.graphics.Rect
import android.util.Log
import org.json.JSONArray
import org.json.JSONException

/**
 * Parsed OCR output in the original bitmap's pixel coordinates.
 * Every rect is an android.graphics.Rect (left/top/right/bottom); corners are four [x, y]
 * points in reading order.
 */
data class OcrResult(val lines: List<OcrLine>, val text: String)

data class OcrLine(
    val text: String,
    val rect: Rect,
    val confidence: Double,
    val elements: List<OcrElement>,
    /** One quadrilateral [x0,y0,x1,y1,x2,y2,x3,y3] per character of [text]. */
    val charBoxes: List<IntArray> = emptyList(),
)

data class OcrElement(
    val text: String,
    val rect: Rect,
    val confidence: Double,
    val corners: List<IntArray>,
    val symbols: List<OcrSymbol>,
)

data class OcrSymbol(
    val text: String,
    val rect: Rect,
    val confidence: Double,
    val corners: List<IntArray>,
    val geometrySource: String,
)

/**
 * Parser for the raw JSON array produced by NativeOcr.recognize(). Mirrors the confidence
 * filter and per-character box fill the stock picker relied on, but emits plain OcrResult
 * data classes instead of any picker Gson model. Never throws.
 */
object OcrJson {
    /** Lines at or below this confidence are dropped (same Float test the stock parser used). */
    private const val MIN_CONFIDENCE = 0.5f

    fun parse(raw: String?): OcrResult? = try {
        if (raw.isNullOrBlank()) null else parseLines(JSONArray(raw))
    } catch (error: Throwable) {
        Log.w(OcrConst.TAG, "OCR json parse failed: " + error.javaClass.simpleName)
        null
    }

    private fun parseLines(source: JSONArray): OcrResult {
        val lines = ArrayList<OcrLine>()
        val fullText = StringBuilder()
        val rawTexts = ArrayList<String>()
        for (i in 0 until source.length()) rawTexts.add(source.getJSONObject(i).getString("text"))
        // Whole OCR lines that belong to a URL; their whitespace is dropped below so the
        // line stays continuous for underline/Linkify consumers.
        val urlSpans = LinkClassifier.findLineSpans(rawTexts).toHashSet()
        for (i in 0 until source.length()) {
            val row = source.getJSONObject(i)
            val originalText = row.getString("text")
            if (originalText.isEmpty()) continue
            val score = row.optDouble("confidence", Double.NaN)
            val confidence = if (score.isFinite()) score else 1.0
            if (confidence.toFloat() <= MIN_CONFIDENCE) continue
            val rect = readRect(row.getJSONArray("rect"))
            val characterBoxes = arrayOfNulls<IntArray>(originalText.length)
            fillBoxes(characterBoxes, 0, originalText.length, row.getJSONArray("corners"))
            val elements = ArrayList<OcrElement>()
            val elementRows = row.getJSONArray("elements")
            var searchFrom = 0
            for (n in 0 until elementRows.length()) {
                val element = elementRows.getJSONObject(n)
                val word = element.getString("text")
                val offset = originalText.indexOf(word, searchFrom)
                val symbolRows = element.optJSONArray("symbols")
                val symbols = ArrayList<OcrSymbol>()
                if (symbolRows != null) {
                    for (p in 0 until symbolRows.length()) {
                        val symbol = symbolRows.getJSONObject(p)
                        symbols.add(OcrSymbol(
                            symbol.getString("text"),
                            readRect(symbol.getJSONArray("rect")),
                            symbol.optDouble("confidence", confidence),
                            readCorners(symbol.getJSONArray("corners")),
                            symbol.optString("geometrySource", ""),
                        ))
                    }
                }
                elements.add(OcrElement(
                    word,
                    readRect(element.getJSONArray("rect")),
                    element.optDouble("confidence", confidence),
                    readCorners(element.getJSONArray("corners")),
                    symbols,
                ))
                if (offset < 0 || word.isEmpty()) continue
                fillBoxes(characterBoxes, offset, word.length, element.getJSONArray("corners"))
                if (symbolRows != null) {
                    var symbolFrom = 0
                    for (p in 0 until symbolRows.length()) {
                        val glyph = symbols[p].text
                        val position = word.indexOf(glyph, symbolFrom)
                        if (position < 0 || glyph.isEmpty()) continue
                        fillBoxes(characterBoxes, offset + position, glyph.length,
                            symbolRows.getJSONObject(p).getJSONArray("corners"))
                        symbolFrom = position + glyph.length
                    }
                }
                searchFrom = offset + word.length
            }
            val text: String
            val boxes: List<IntArray>
            if (originalText in urlSpans) {
                val kept = ArrayList<Int>()
                for (ci in originalText.indices) if (!originalText[ci].isWhitespace()) kept.add(ci)
                text = originalText.filterNot { it.isWhitespace() }
                boxes = kept.map { requireBox(characterBoxes[it]) }
            } else {
                text = originalText
                boxes = characterBoxes.map { requireBox(it) }
            }
            lines.add(OcrLine(text, rect, confidence, elements, boxes))
            fullText.append(text).append('\n')
        }
        return OcrResult(lines, glueWrappedUrls(fullText.toString()))
    }

    /** A URL wrapped by OCR over several lines arrives with '\n' between the pieces; glue the
     * pieces back (same rule as ParticipleWords) so consumers see one whole URL. */
    internal fun glueWrappedUrls(text: String): String {
        val lines = text.split('\n')
        val out = ArrayList<String>(lines.size)
        for (raw in lines) {
            val line = raw
            if (out.isNotEmpty() && isUrlHead(out[out.size - 1]) && isUrlTail(line)) {
                out[out.size - 1] = out[out.size - 1] + " " + line.trim()
            } else {
                out.add(line)
            }
        }
        return out.joinToString("\n")
    }

    private fun isUrlHead(text: String): Boolean =
        text.contains("://") || text.contains("www.", ignoreCase = true)

    private fun isUrlTail(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return false
        if (trimmed.all { it.isDigit() }) return false
        return trimmed.all { c ->
            c.code < 128 && (c.isLetterOrDigit() || c in "-._~:/?#[]@!$&'()*+,;=%") || c.isWhitespace()
        }
    }

    private fun readRect(array: JSONArray): Rect {
        if (array.length() != 4) throw JSONException("Invalid OCR rect")
        return Rect(array.getInt(0), array.getInt(1), array.getInt(2), array.getInt(3))
    }

    private fun readCorners(array: JSONArray): List<IntArray> {
        if (array.length() != 4) throw JSONException("Invalid OCR corners")
        return List(4) { index ->
            val point = array.getJSONArray(index)
            if (point.length() != 2) throw JSONException("Invalid OCR corner point")
            intArrayOf(point.getInt(0), point.getInt(1))
        }
    }

    private fun requireBox(box: IntArray?): IntArray =
        box ?: throw JSONException("Missing OCR character box")

    /**
     * Splits a grouped quadrilateral over [count] characters. Recognizer symbol geometry
     * calls this again per symbol to replace the interpolated estimates.
     * Each box is flattened to [x0,y0,x1,y1,x2,y2,x3,y3].
     */
    private fun fillBoxes(target: Array<IntArray?>, start: Int, count: Int, points: JSONArray) {
        if (points.length() != 4 || start < 0 || count <= 0 || start + count > target.size) {
            throw JSONException("Invalid OCR character span")
        }
        val p0 = points.getJSONArray(0)
        val p1 = points.getJSONArray(1)
        val p2 = points.getJSONArray(2)
        val p3 = points.getJSONArray(3)
        for (i in 0 until count) {
            val left = i.toDouble() / count
            val right = (i + 1).toDouble() / count
            val box = IntArray(8)
            putInterpolated(box, 0, p0, p1, left)
            putInterpolated(box, 2, p0, p1, right)
            putInterpolated(box, 4, p3, p2, right)
            putInterpolated(box, 6, p3, p2, left)
            target[start + i] = box
        }
    }

    private fun putInterpolated(box: IntArray, at: Int, a: JSONArray, b: JSONArray, fraction: Double) {
        box[at] = Math.round(a.getDouble(0) + (b.getDouble(0) - a.getDouble(0)) * fraction).toInt()
        box[at + 1] = Math.round(a.getDouble(1) + (b.getDouble(1) - a.getDouble(1)) * fraction).toInt()
    }
}
