package com.oupao.wiz

import java.net.URI
import java.net.URLDecoder

/**
 * XHS video URL extraction. The note payload is Gson-escaped JSON, so "=" and "&" arrive as
 * \u003d and \u0026; a naive URL regex truncates the signed CDN link at "?sign" and the CDN
 * answers 403. Kept free of android imports so app/src/test covers it on the JVM.
 */
internal object XhsVideoUrl {
    private val URL_PATTERN = Regex("https?://[^\"\\\\\\s]+")
    private val UNICODE_ESCAPE = Regex("\\\\u([0-9a-fA-F]{4})")

    fun unescapeUnicode(text: String): String {
        if (!text.contains("\\u")) return text
        return UNICODE_ESCAPE.replace(text) { match ->
            match.groupValues[1].toInt(16).toChar().toString()
        }
    }

    /** First URL in [text] that passes [usable]; trailing quote/comma/backslash from the regex is trimmed. */
    fun first(text: String): String? {
        for (match in URL_PATTERN.findAll(unescapeUnicode(text))) {
            val value = match.value.trimEnd('"', '\\', ',', '}')
            if (usable(value)) return value
        }
        return null
    }

    /** First URL in [text] that looks like a video stream (no signature check). */
    fun firstLikeVideo(text: String): String? {
        for (match in URL_PATTERN.findAll(unescapeUnicode(text))) {
            if (looksLikeVideo(match.value)) return match.value
        }
        return null
    }

    fun looksLikeVideo(url: String): Boolean {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return false
        val lower = url.lowercase()
        if (lower.contains("image") || lower.contains("avatar")) return false
        return lower.contains(".mp4") || lower.contains(".m3u8") ||
            lower.contains("sns-video") || (lower.contains("stream") && lower.contains("video"))
    }

    /** Signed xhscdn links need a non-blank sign parameter; unsigned templates always 403. */
    fun usable(value: String?): Boolean {
        if (value == null || value.length > 16_384) return false
        val uri = try {
            URI(value)
        } catch (_: Exception) {
            return false
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return false
        val host = uri.host ?: return false
        if (host.isEmpty()) return false
        if (!host.endsWith("xhscdn.com")) return true
        return !queryParameter(uri.rawQuery, "sign").isNullOrBlank()
    }

    private fun queryParameter(query: String?, name: String): String? {
        query ?: return null
        for (part in query.split('&')) {
            val eq = part.indexOf('=')
            val key = if (eq < 0) part else part.substring(0, eq)
            if (key != name) continue
            val raw = if (eq < 0) "" else part.substring(eq + 1)
            return try {
                URLDecoder.decode(raw, "UTF-8")
            } catch (_: Exception) {
                raw
            }
        }
        return null
    }
}
