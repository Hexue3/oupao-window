package com.oupao.wiz.ocrkit

/** Local URL extraction, the same layer as the picker's phone-number regex. */
internal object LinkClassifier {
    private val START = Regex("(?i)(?:https?://|www\\.)")
    private val URLISH = Regex("^[A-Za-z0-9\\-._~:/?#\\[\\]@!$&'()*+,;=%]+$")
    private const val TRAILING = ".,;:!?'\")]}。，；：！？）】》」』”’"

    /** A URL whose OCR line pieces are separated by whitespace (the picker matches by
     * substring in the original OCR text, so each piece needs its own LinkItem). */
    data class LinkPieces(val url: String, val pieces: List<String>, val spaced: String)

    fun findLinkPieces(text: String): ArrayList<LinkPieces> {
        val out = ArrayList<LinkPieces>()
        if (text.isEmpty()) return out
        for (line in text.split('\n')) {
            val start = START.find(line)?.range?.first ?: continue
            val pieces = ArrayList<String>()
            for (part in line.substring(start).split(Regex("\\s+"))) {
                var s = part.trim()
                while (s.isNotEmpty() && s.last() in TRAILING) s = s.dropLast(1)
                if (s.isEmpty() || s.all { it.isDigit() }) break
                if (!URLISH.matches(s)) break
                pieces.add(s)
            }
            if (pieces.isNotEmpty()) {
                val url = pieces.joinToString("")
                out.add(LinkPieces(url, pieces, pieces.joinToString(" ")))
            }
        }
        return out
    }

    fun findLinks(text: String): ArrayList<String> =
        ArrayList(findLinkPieces(text).map { it.url })

    fun fullUrlForPiece(piece: String, text: String): String? =
        findLinkPieces(text).firstOrNull { g ->
            piece in g.pieces || piece == g.spaced ||
                piece.filterNot { it.isWhitespace() }.let { it.length >= 3 && it in g.url }
        }?.url

    /** Whole substrings of the ORIGINAL OCR lines that belong to a URL (inner spaces kept,
     * e.g. "60eOb79&utm source=friend"), because the picker matches per line text. */
    fun findLineSpans(lines: List<String>): ArrayList<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val start = START.find(line)?.range?.first
            if (start == null) {
                i++
                continue
            }
            out.add(line.substring(start).trim())
            var j = i + 1
            while (j < lines.size && isUrlPieceLine(lines[j])) {
                out.add(lines[j].trim())
                j++
            }
            i = j
        }
        return out
    }

    private fun isUrlPieceLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty() || t.all { it.isDigit() }) return false
        return t.all { c ->
            c.code < 128 && (c.isLetterOrDigit() || c in "-._~:/?#[]@!$&'()*+,;=%") || c.isWhitespace()
        }
    }

}
