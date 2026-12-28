package com.apkup.util

import java.io.ByteArrayOutputStream

/**
 * Strict RFC-3986 percent-decoding utilities for URL path segments.
 *
 * Unlike [java.net.URLDecoder.decode], '+' is preserved literally and never turned into a space.
 */
object Rfc3986Decoder {

    private fun decodePercentEncoded(raw: String): String {
        val bytes = ByteArrayOutputStream(raw.length)
        var i = 0
        var literalStart = 0
        while (i < raw.length) {
            if (raw[i] == '%' && i + 2 < raw.length) {
                val hi = Character.digit(raw[i + 1], 16)
                val lo = Character.digit(raw[i + 2], 16)
                if (hi >= 0 && lo >= 0) {
                    if (literalStart < i) {
                        bytes.write(raw.substring(literalStart, i).toByteArray(Charsets.UTF_8))
                    }
                    bytes.write((hi shl 4) or lo)
                    i += 3
                    literalStart = i
                    continue
                }
            }
            i++
        }
        if (literalStart < raw.length) {
            bytes.write(raw.substring(literalStart).toByteArray(Charsets.UTF_8))
        }
        return bytes.toString(Charsets.UTF_8.name())
    }

    /**
     * Decodes a Git release tag from an RFC-3986 URL segment.
     * Allows '/' (for slash-separated tags such as "android/v2.0"), while rejecting
     * ISO control characters, empty results, and path traversal segments (".", "..").
     */
    fun decodeTag(raw: String): String? {
        val rawDecoded = decodePercentEncoded(raw)
        if (rawDecoded.any { Character.isISOControl(it) }) return null
        val decoded = rawDecoded.trim()
        if (decoded.isEmpty()) return null
        if (decoded == "." || decoded == ".." || decoded.contains("..")) return null
        if (decoded.split('/', '\\').any { it == "." || it == ".." }) return null
        return decoded
    }

    /**
     * Decodes a release asset filename from an RFC-3986 URL segment.
     * Rejects ISO control characters, empty results, ".", "..", and any path separators ('/' or '\\'),
     * while preserving '+' literally.
     */
    fun decodeFileName(raw: String): String? {
        val rawDecoded = decodePercentEncoded(raw)
        if (rawDecoded.any { Character.isISOControl(it) }) return null
        val decoded = rawDecoded.trim()
        if (decoded.isEmpty()) return null
        if (decoded == "." || decoded == "..") return null
        if (decoded.contains('/') || decoded.contains('\\')) return null
        return decoded
    }
}
