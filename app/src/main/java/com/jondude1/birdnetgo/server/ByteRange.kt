package com.jondude1.birdnetgo.server

/** Parses a single HTTP `Range: bytes=...` header. Browsers need this to seek inside audio clips. */
object ByteRange {
    /**
     * @return the inclusive byte range to send, or null when there is no usable range
     * (absent, malformed, multi-range or outside the file) and the whole file should be sent.
     */
    fun parse(header: String?, length: Long): LongRange? {
        if (header == null || length <= 0) return null
        val spec = header.trim().lowercase()
        if (!spec.startsWith("bytes=") || spec.contains(',')) return null
        val parts = spec.removePrefix("bytes=").split('-', limit = 2)
        if (parts.size != 2) return null
        val startText = parts[0].trim()
        val endText = parts[1].trim()
        return if (startText.isEmpty()) {
            // suffix: the last N bytes
            val n = endText.toLongOrNull() ?: return null
            if (n <= 0) return null
            (maxOf(0L, length - n))..(length - 1)
        } else {
            val start = startText.toLongOrNull() ?: return null
            val end = if (endText.isEmpty()) length - 1 else (endText.toLongOrNull() ?: return null)
            if (start < 0 || start >= length || end < start) return null
            start..minOf(end, length - 1)
        }
    }
}
