package com.israel.quickrecord

/** When old recordings may be deleted. Pure logic, no Android calls, so it can be tested. */
object AutoDelete {
    const val DAY_MS = 24 * 3600_000L

    enum class Step { WAIT, RUN, SKIP }

    /**
     * Checks once a day. If the date seems to have jumped (a wrong clock could
     * make every recording look old), one day is let pass before anything is
     * deleted. [skippedBefore]: the last check already waited for that reason.
     */
    fun step(lastCheckMs: Long, skippedBefore: Boolean, nowMs: Long): Step {
        val passed = nowMs - lastCheckMs
        return when {
            lastCheckMs <= 0 || passed < 0 -> Step.SKIP
            passed < DAY_MS -> Step.WAIT
            passed > 3 * DAY_MS && !skippedBefore -> Step.SKIP
            else -> Step.RUN
        }
    }

    fun isOld(startedMs: Long, nowMs: Long, days: Int): Boolean =
        days > 0 && startedMs > 0 && nowMs - startedMs > days * DAY_MS
}
