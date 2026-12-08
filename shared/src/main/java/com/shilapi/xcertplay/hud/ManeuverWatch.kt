package com.shilapi.xcertplay.hud

/**
 * Counts the Apple maneuver types this build never mapped.
 *
 * The fallback draws them as "straight", which is safe but hides the gap, so the count lives in the
 * diagnostics report: after a few drives it says which mappings are still missing. Pure functions
 * over a compact string ("12:3,99:1") keep it testable and cheap to persist.
 */
object ManeuverWatch {
    const val MAX_TRACKED = 12

    /** Parses "12:3,99:1" into counts, largest first; malformed input reads as empty. */
    fun parse(raw: String?): List<Pair<Int, Int>> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(',')
            .mapNotNull { part ->
                val i = part.indexOf(':')
                if (i <= 0) return@mapNotNull null
                val type = part.substring(0, i).trim().toIntOrNull() ?: return@mapNotNull null
                val count = part.substring(i + 1).trim().toIntOrNull() ?: return@mapNotNull null
                if (count <= 0 || type < 0) null else type to count
            }
            .sortedByDescending { it.second }
            .take(MAX_TRACKED)
    }

    fun format(entries: List<Pair<Int, Int>>): String =
        entries.take(MAX_TRACKED).joinToString(",") { it.first.toString() + ":" + it.second }

    /** Records one sighting; a known type leaves the string untouched. */
    fun record(raw: String?, apple: Int): String? {
        if (BaiduTurn.isKnown(apple)) return raw
        val entries = parse(raw).toMutableList()
        val index = entries.indexOfFirst { it.first == apple }
        if (index >= 0) {
            val (type, count) = entries[index]
            entries[index] = type to (count + 1)
        } else {
            entries += apple to 1
        }
        return format(entries.sortedByDescending { it.second })
    }

    /** One diagnostics line, or null when nothing unknown has been seen. */
    fun summary(raw: String?): String? {
        val entries = parse(raw)
        if (entries.isEmpty()) return null
        return entries.joinToString(" ") { "type" + it.first + "×" + it.second }
    }
}
