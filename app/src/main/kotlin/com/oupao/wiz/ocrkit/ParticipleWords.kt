package com.oupao.wiz.ocrkit

import java.text.BreakIterator

/**
 * Builds the word list the stock participle page renders. A zero-width marker between
 * paragraphs becomes a full-width spacer in the page and a newline in copied text.
 */
internal object ParticipleWords {
    /** Spans the stock page should keep as one tappable word: links, emails, phone numbers. */
    private val LINK_OR_NUMBER = Regex(
        "(?i)(?:https?://|www\\.)[^\\s\\u3000\\u4e00-\\u9fff，。！？、；：）】》」』”’]+" +
        "|[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}" +
        "|(?:[A-Za-z0-9-]+\\.)+[A-Za-z]{2,}(?:/[^\\s\\u3000\\u4e00-\\u9fff，。！？、；：）】》」』”’]*)?" +
        "|(?<!\\d)(?:\\+?86[-\\s]?)?1[3-9]\\d{9}(?!\\d)" +
        "|(?<!\\d)400[-\\s]?\\d{3}[-\\s]?\\d{4}(?!\\d)" +
        "|(?<!\\d)0\\d{2,3}[-\\s]?\\d{7,8}(?!\\d)",
    )
    private const val TRAILING_PUNCTUATION = ".,;:!?'\")]}。，；：！？）】》」』”’"

    /** The pressed paragraph is one unit: its wrapped lines flow together without breaks. */
    fun segmentParagraph(text: String): ArrayList<String> = segment(text)

    /**
     * Whole-screen OCR lines are first merged into visual rows (same y band), then adjacent rows
     * become one paragraph. Without the row pass every status-bar fragment would be its own
     * paragraph and the page would be mostly gaps.
     */
    fun segmentScreen(lines: List<Pair<String, IntArray>>): ArrayList<String> {
        val rows = ArrayList<ArrayList<Pair<String, IntArray>>>()
        for (line in lines.sortedWith(compareBy({ it.second[1] }, { it.second[0] }))) {
            val row = rows.lastOrNull()
            if (row != null && sameRow(row, line.second)) {
                row.add(line)
            } else {
                rows.add(arrayListOf(line))
            }
        }
        val words = ArrayList<String>()
        var paragraph = ArrayList<String>()
        var previous: IntArray? = null
        fun flush() {
            if (paragraph.isEmpty()) return
            if (words.isNotEmpty()) words.add(OcrConst.PARTICIPLE_PARAGRAPH)
            words.addAll(segment(paragraph.joinToString(" ")))
            paragraph = ArrayList()
        }
        for (row in rows) {
            row.sortBy { it.second[0] }
            val box = intArrayOf(
                row.minOf { it.second[0] }, row.minOf { it.second[1] },
                row.maxOf { it.second[2] }, row.maxOf { it.second[3] })
            val last = previous
            if (last != null && !sameParagraph(last, box)) flush()
            paragraph.add(row.joinToString(" ") { it.first })
            previous = box
        }
        flush()
        return words
    }

    private fun segment(text: String): ArrayList<String> {
        val words = ArrayList<String>()
        var cursor = 0
        for (match in LINK_OR_NUMBER.findAll(text)) {
            val start = match.range.first
            if (start < cursor) continue
            addBreakIteratorWords(text.substring(cursor, start), words)
            var end = match.range.last + 1
            if (match.value.startsWith("http", true) || match.value.startsWith("www.", true)) {
                end = extendWrappedUrl(text, end)
            }
            while (end > start && text[end - 1] in TRAILING_PUNCTUATION) end--
            if (end > start) words.add(text.substring(start, end).filterNot { it.isWhitespace() })
            cursor = end
        }
        addBreakIteratorWords(text.substring(cursor), words)
        return words
    }

    /** A URL the OCR wrapped over several rows arrives with spaces between the pieces. */
    private fun extendWrappedUrl(text: String, from: Int): Int {
        var i = from
        while (i < text.length) {
            if (isUrlChar(text[i])) {
                i++
            } else if (text[i].isWhitespace()) {
                var j = i
                while (j < text.length && text[j].isWhitespace()) j++
                if (j < text.length && isUrlChar(text[j])) i = j else break
            } else {
                break
            }
        }
        return i
    }

    private fun isUrlChar(c: Char): Boolean =
        c.code < 128 && (c.isLetterOrDigit() || c in "-._~:/?#[]@!$&'()*+,;=%")

    private fun addBreakIteratorWords(text: String, words: ArrayList<String>) {
        if (text.isEmpty()) return
        try {
            val iterator = BreakIterator.getWordInstance()
            iterator.setText(text)
            var start = iterator.first()
            var end = iterator.next()
            while (end != BreakIterator.DONE) {
                val word = text.substring(start, end).trim()
                if (word.isNotEmpty()) words.add(word)
                start = end
                end = iterator.next()
            }
        } catch (_: IndexOutOfBoundsException) {
            // Keep whatever was split before the failure; the page still renders it.
        }
    }

    /** Same visual row: the vertical ranges overlap by at least half of the shorter one. */
    private fun sameRow(row: List<Pair<String, IntArray>>, rect: IntArray): Boolean {
        val top = row.minOf { it.second[1] }
        val bottom = row.maxOf { it.second[3] }
        val overlap = Math.min(bottom, rect[3]) - Math.max(top, rect[1])
        val height = Math.min(bottom - top, rect[3] - rect[1])
        return height > 0 && overlap * 2 >= height
    }

    /** Adjacent rows continue the same paragraph when they overlap and the gap is small. */
    private fun sameParagraph(upper: IntArray, lower: IntArray): Boolean {
        val overlap = Math.min(upper[2], lower[2]) - Math.max(upper[0], lower[0])
        if (overlap <= 0) return false
        val height = Math.min(upper[3] - upper[1], lower[3] - lower[1])
        val gap = lower[1] - upper[3]
        return gap <= Math.max(36, (height * 0.9f).toInt()) && gap >= -height
    }
}
