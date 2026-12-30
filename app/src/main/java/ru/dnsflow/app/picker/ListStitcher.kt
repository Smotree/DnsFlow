package ru.dnsflow.app.picker

/** Picking state of one item in the "Наборщик" queue. */
enum class PickStatus {
    /** Ready to pick (not yet processed). */
    PENDING,
    /** Entered into Веб-база search (assumed picked). */
    DONE,
    /** Deferred by the worker (e.g. hasn't arrived on stock yet — retry later). */
    DEFERRED,
}

/** One product item read from the "Список для набора" screen of Веб-база. */
data class PickEntry(
    val code: String,
    val name: String,
    val status: PickStatus = PickStatus.PENDING,
)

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

    /**
     * Combines a freshly collected scroll list [newlyCollected] with previously deferred items
     * [previousDeferred] so items waiting on stock are never lost or duplicated across re-scans.
     *
     * Matching copies are consumed from [newlyCollected] and kept once inside the `DEFERRED` tail,
     * preserving duplicate counts (e.g. if 1 copy was deferred and 2 copies appear on screen, 1 stays
     * `PENDING` and 1 stays `DEFERRED`).
     */
    fun mergeWithDeferred(previousDeferred: List<PickEntry>, newlyCollected: List<PickEntry>): List<PickEntry> {
        if (previousDeferred.isEmpty()) return newlyCollected
        val defCounts = mutableMapOf<Pair<String, String>, Int>()
        for (d in previousDeferred) {
            val k = d.code to d.name
            defCounts[k] = (defCounts[k] ?: 0) + 1
        }
        val freshPending = mutableListOf<PickEntry>()
        for (item in newlyCollected) {
            val k = item.code to item.name
            val left = defCounts[k] ?: 0
            if (left > 0) {
                defCounts[k] = left - 1
            } else {
                freshPending += item.copy(status = PickStatus.PENDING)
            }
        }
        val deferredTail = previousDeferred.map { it.copy(status = PickStatus.DEFERRED) }
        return freshPending + deferredTail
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
