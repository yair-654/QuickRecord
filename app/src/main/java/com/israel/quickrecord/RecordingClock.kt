package com.israel.quickrecord

/**
 * How long has really been recorded, leaving out pauses. Feed it
 * SystemClock.elapsedRealtime(), never the time of day: the phone's clock can
 * be corrected in the middle of a recording, and that must not change this.
 */
class RecordingClock {
    private var startedAt = -1L
    private var pausedAt = -1L
    private var pausedTotal = 0L

    val isPaused get() = pausedAt >= 0

    fun start(now: Long) {
        startedAt = now
        pausedAt = -1
        pausedTotal = 0
    }

    fun pause(now: Long) {
        if (startedAt >= 0 && pausedAt < 0) pausedAt = now
    }

    fun resume(now: Long) {
        if (pausedAt >= 0) pausedTotal += now - pausedAt
        pausedAt = -1
    }

    /** Milliseconds recorded up to [now]. A pause that is still going on doesn't count. */
    fun recordedMs(now: Long): Long {
        if (startedAt < 0) return 0
        val end = if (pausedAt >= 0) pausedAt else now
        return (end - startedAt - pausedTotal).coerceAtLeast(0)
    }
}
