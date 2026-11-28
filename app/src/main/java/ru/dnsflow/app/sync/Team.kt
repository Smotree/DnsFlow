package ru.dnsflow.app.sync

/** A phone taking part in a shared acceptance. [id] is stable per install, [name] is what people see. */
data class Member(val id: String, val name: String)

/**
 * How the 1C check is divided: into [parts] equal consecutive ranges of places, and which part
 * each phone of the team shows ([assignment]: member id → part, 1-based). A part may have no
 * phone (more people than phones) and several phones may share a part.
 */
data class SplitPlan(val parts: Int, val assignment: Map<String, Int>) {
    init {
        require(parts in 1..MAX_PARTS) { "parts $parts" }
    }

    val isSplit: Boolean get() = parts > 1

    /** Part of [memberId], or 0 when not split or the phone is not in the plan. */
    fun partOf(memberId: String): Int = if (isSplit) assignment[memberId]?.takeIf { it in 1..parts } ?: 0 else 0

    fun assign(memberId: String, part: Int): SplitPlan = copy(assignment = assignment + (memberId to part.coerceIn(1, parts)))

    /**
     * The same team over [newParts] parts: phones keep their part while it still exists, the
     * others are spread evenly again, so changing the count never leaves a phone without a part.
     */
    fun withParts(newParts: Int, team: List<Member>): SplitPlan {
        val n = newParts.coerceIn(1, MAX_PARTS)
        return SplitPlan(n, team.withIndex().associate { (i, m) ->
            m.id to (assignment[m.id]?.takeIf { it in 1..n } ?: evenPart(i, n))
        })
    }

    companion object {
        const val MAX_PARTS = 10

        /** One part per phone, in team order: the first phone shows the first part. */
        fun even(team: List<Member>, parts: Int = team.size): SplitPlan {
            val n = parts.coerceIn(1, MAX_PARTS)
            return SplitPlan(n, team.withIndex().associate { (i, m) -> m.id to evenPart(i, n) })
        }

        private fun evenPart(index: Int, parts: Int) = index % parts + 1

        /**
         * Places of part [part] (1-based) out of [total]: positions [first]..[last], the same rule
         * as Repo.split (place i goes to part i * parts / total + 1). Empty range when there are none.
         */
        fun range(part: Int, parts: Int, total: Int): IntRange {
            val from = ((part - 1) * total + parts - 1) / parts + 1
            val to = (part * total + parts - 1) / parts
            return from..to
        }
    }
}
