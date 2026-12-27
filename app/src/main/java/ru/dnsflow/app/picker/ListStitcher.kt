package ru.dnsflow.app.picker

/** One product item read from the "Список для набора" screen of Веб-база. */
data class PickEntry(val code: String, val name: String)

/**
 * Pure parser and overlap-stitcher for scrolling lists.
 *
 * In `com.dnsriteil.mobilewebsales`, each row exposes its contentDescription as:
 * `"5973131 Специальная смазка для ЭИ Bosch в тубе объёмом 45 мл"`
 * Real lists can contain consecutive duplicates (e.g. 3 identical boxes of SvetoCopy paper),
 * so stitching matches the longest suffix-prefix overlap between consecutive scroll snapshots
 * instead of deduplicating globally.
 */
object ListStitcher {
    private val ROW_RE = Regex("""^\s*(\d{6,8})\s+(.+?)\s*$""", RegexOption.DOT_MATCHES_ALL)
    private val CODE_ONLY_RE = Regex("""^\s*(\d{6,8})\s*$""")
    private val ORDER_RE = Regex("""^\d[A-Za-zА-Яа-я]-\d+""")

    /** Parses a single Accessibility node description/text into a [PickEntry], or null if unrelated. */
    fun parseRow(raw: String): PickEntry? {
        val cleaned = raw.replace('\n', ' ').replace(Regex("""\s+"""), " ").trim()
        if (cleaned.isEmpty() || ORDER_RE.containsMatchIn(cleaned)) return null
        val m = ROW_RE.matchEntire(cleaned) ?: return null
        val code = m.groupValues[1]
        val name = m.groupValues[2].trim()
        if (name.length < 2) return null
        return PickEntry(code, name)
    }

    /** Parses manually pasted text lines (accepts `"5973131 Name"` or bare `"5973131"`). */
    fun parseManual(text: String): List<PickEntry> =
        text.lines().mapNotNull { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty()) return@mapNotNull null
            parseRow(trimmed) ?: CODE_ONLY_RE.matchEntire(trimmed)?.groupValues?.get(1)?.let { PickEntry(it, "") }
        }

    /**
     * Merges a newly visible scroll window [visible] onto the accumulated list [existing].
     *
     * Finds the largest `k` (`0..min(existing.size, visible.size)`) such that the last `k` items
     * of [existing] match the first `k` items of [visible], and appends `visible.drop(k)`.
     * If [visible] is completely contained inside the recent tail of [existing] (e.g. end-of-list
     * bounce), returns [existing] unchanged.
     */
    fun stitch(existing: List<PickEntry>, visible: List<PickEntry>): List<PickEntry> {
        if (visible.isEmpty()) return existing
        if (existing.isEmpty()) return visible
        val maxTail = minOf(existing.size, visible.size + 6)
        if (containsSublist(existing.takeLast(maxTail), visible)) return existing

        val maxOverlap = minOf(existing.size, visible.size)
        for (k in maxOverlap downTo 1) {
            if (matches(existing.subList(existing.size - k, existing.size), visible.subList(0, k))) {
                return existing + visible.drop(k)
            }
        }
        return existing + visible
    }

    private fun matches(a: List<PickEntry>, b: List<PickEntry>): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) {
            if (a[i].code != b[i].code || a[i].name != b[i].name) return false
        }
        return true
    }

    private fun containsSublist(haystack: List<PickEntry>, needle: List<PickEntry>): Boolean {
        if (needle.size > haystack.size) return false
        for (start in 0..(haystack.size - needle.size)) {
            if (matches(haystack.subList(start, start + needle.size), needle)) return true
        }
        return false
    }
}
