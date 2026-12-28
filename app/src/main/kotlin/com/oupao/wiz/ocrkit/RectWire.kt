package com.oupao.wiz.ocrkit

/**
 * Rect wire format "left top right bottom". Rect.flattenToString emits this shape but
 * Rect.unflattenFromString only accepts "[l,t][r,b]", so it cannot be used as a codec.
 * Kept free of android imports so app/src/test covers it on the JVM.
 */
internal object RectWire {
    fun encode(left: Int, top: Int, right: Int, bottom: Int): String =
        "$left $top $right $bottom"

    /** Parses the wire format; null for malformed or empty rectangles. */
    fun decodeBounds(value: String?): IntArray? {
        val parts = value?.trim()?.split(' ') ?: return null
        if (parts.size != 4) return null
        val numbers = IntArray(4)
        for (index in 0 until 4) {
            numbers[index] = parts[index].toIntOrNull() ?: return null
        }
        return if (numbers[0] >= numbers[2] || numbers[1] >= numbers[3]) null else numbers
    }
}
