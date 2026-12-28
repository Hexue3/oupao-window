package com.oupao.wiz.ocrkit

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * Coarse 16x16 luminance hash. Two captures of the same screen produce almost the same hash,
 * while a scroll or page switch moves enough blocks to exceed [MAX_DISTANCE]. It lets the panel
 * reuse the probe OCR only when the panel really shows that frame.
 */
internal object FrameFingerprint {
    private const val SIZE = 16
    private const val MAX_DISTANCE = 40

    fun fromFile(file: File): LongArray? = try {
        // A 1/8 decode is enough for a 16x16 grid and keeps the probe fast.
        val options = BitmapFactory.Options().apply { inSampleSize = 8 }
        val bitmap = BitmapFactory.decodeFile(file.absolutePath, options) ?: return null
        try {
            fromBitmap(bitmap)
        } finally {
            if (!bitmap.isRecycled) bitmap.recycle()
        }
    } catch (_: Throwable) {
        null
    }

    fun fromBitmap(bitmap: Bitmap): LongArray {
        val scaled = if (bitmap.width == SIZE && bitmap.height == SIZE) bitmap
        else Bitmap.createScaledBitmap(bitmap, SIZE, SIZE, true)
        try {
            val pixels = IntArray(SIZE * SIZE)
            scaled.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE)
            val luminance = IntArray(pixels.size)
            var sum = 0L
            for (index in pixels.indices) {
                val pixel = pixels[index]
                val value = (((pixel shr 16) and 0xFF) * 299 +
                    ((pixel shr 8) and 0xFF) * 587 + (pixel and 0xFF) * 114) / 1000
                luminance[index] = value
                sum += value
            }
            val mean = sum / luminance.size
            val hash = LongArray(4)
            for (index in luminance.indices) {
                if (luminance[index] >= mean) {
                    hash[index / 64] = hash[index / 64] or (1L shl (index % 64))
                }
            }
            return hash
        } finally {
            if (scaled !== bitmap && !scaled.isRecycled) scaled.recycle()
        }
    }

    fun matches(first: LongArray?, second: LongArray?): Boolean {
        if (first == null || second == null || first.size != second.size) return false
        var distance = 0
        for (index in first.indices) {
            distance += java.lang.Long.bitCount(first[index] xor second[index])
        }
        return distance <= MAX_DISTANCE
    }
}
