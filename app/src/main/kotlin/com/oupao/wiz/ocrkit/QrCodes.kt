package com.oupao.wiz.ocrkit

import android.graphics.Bitmap
import android.graphics.Rect
import android.util.Log
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.multi.qrcode.QRCodeMultiReader

/**
 * Decodes QR codes from a captured frame entirely on device.
 * The payload is only used to confirm that a code exists; nothing is fetched from it.
 */
internal object QrCodes {
    private const val MAX_CODES = 4
    private const val MAX_EDGE = 2400

    class Code(@JvmField val content: String, @JvmField val rect: Rect)

    fun decode(bitmap: Bitmap): List<Code> {
        val longest = Math.max(bitmap.width, bitmap.height)
        val scale = if (longest > MAX_EDGE) MAX_EDGE.toFloat() / longest else 1f
        val width = Math.max(1, Math.round(bitmap.width * scale))
        val height = Math.max(1, Math.round(bitmap.height * scale))
        // Smooth downscaling matters: nearest-neighbour resampling merges QR modules and the
        // decoder then fails on a code that is perfectly readable at full size.
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(bitmap, width, height, true) ?: return emptyList()
        } else bitmap
        return try {
            val pixels = IntArray(width * height)
            scaled.getPixels(pixels, 0, width, 0, 0, width, height)
            val source = RGBLuminanceSource(width, height, pixels)
            val binary = BinaryBitmap(HybridBinarizer(source))
            val hints = mapOf(
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8"
            )
            val results = try {
                QRCodeMultiReader().decodeMultiple(binary, hints)?.toList() ?: emptyList()
            } catch (missing: Throwable) {
                // A single code with an awkward quiet zone can still decode through the
                // single-code reader, so try it before giving up.
                val single = runCatching {
                    com.google.zxing.qrcode.QRCodeReader().decode(binary, hints)
                }.getOrNull()
                if (single == null) emptyList() else listOf(single)
            }
            val codes = ArrayList<Code>()
            val inverse = if (scale < 1f) 1f / scale else 1f
            for (result in results.take(MAX_CODES)) {
                val points = result.resultPoints ?: continue
                if (points.isEmpty()) continue
                var left = Float.MAX_VALUE
                var top = Float.MAX_VALUE
                var right = -Float.MAX_VALUE
                var bottom = -Float.MAX_VALUE
                for (point in points) {
                    if (point == null) continue
                    left = Math.min(left, point.x)
                    top = Math.min(top, point.y)
                    right = Math.max(right, point.x)
                    bottom = Math.max(bottom, point.y)
                }
                if (right <= left || bottom <= top) continue
                val rect = Rect(
                    Math.round(left * inverse), Math.round(top * inverse),
                    Math.round(right * inverse), Math.round(bottom * inverse)
                )
                if (!rect.intersect(0, 0, bitmap.width, bitmap.height) || rect.isEmpty) continue
                codes.add(Code(result.text ?: "", rect))
            }
            codes
        } catch (error: Throwable) {
            Log.w(OcrConst.TAG, "QR decode skipped: " + error.javaClass.simpleName)
            emptyList()
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }
}
