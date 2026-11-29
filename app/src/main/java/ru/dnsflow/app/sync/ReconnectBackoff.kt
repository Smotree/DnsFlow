package ru.dnsflow.app.sync

/**
 * Pauses between connection attempts to a host that is in sight: quick at first (the usual
 * case is a short drop, or the host noticing the old link is gone a moment later), then
 * slower so a host that keeps refusing is not flooded.
 */
object ReconnectBackoff {
    private const val FIRST_MS = 500L
    private const val MAX_MS = 8_000L

    /** Pause before attempt number [attempt] (0 = first retry). */
    fun delayMs(attempt: Int): Long = (FIRST_MS shl attempt.coerceIn(0, MAX_SHIFT)).coerceAtMost(MAX_MS)

    /** Largest shift that still fits under [MAX_MS] (500 · 2⁴ = 8000). */
    private const val MAX_SHIFT = 4
}
