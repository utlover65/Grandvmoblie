package com.utlover65.grandvandroid

/** Parses the single byte-range form supported by the upstream asset server. */
internal object AssetRange {
    fun parse(header: String?, size: Long): Pair<Long, Long>? {
        if (header == null || size <= 0 || !header.startsWith("bytes=")) return null
        val parts = header.removePrefix("bytes=").split('-', limit = 2)
        if (parts.size != 2) return null
        return runCatching {
            if (parts[0].isEmpty()) {
                val suffix = parts[1].toLong().coerceAtMost(size)
                require(suffix > 0)
                (size - suffix) to suffix
            } else {
                val start = parts[0].toLong()
                val end = if (parts[1].isEmpty()) size - 1 else parts[1].toLong().coerceAtMost(size - 1)
                require(start < size && end >= start)
                start to (end - start + 1)
            }
        }.getOrNull()
    }
}
