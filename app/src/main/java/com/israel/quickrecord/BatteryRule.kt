package com.israel.quickrecord

/** What to do with a low battery. Pure logic, no Android calls, so it can be tested. */
object BatteryRule {
    /** A recording started on a low battery goes on down to here, and is saved before the phone dies. */
    const val LAST_PERCENT = 2

    /**
     * [start]: may a recording start now. [low]: it starts although the battery
     * is at the limit, so it's saved in short pieces. [stopAt]: the percentage
     * at which it must stop (0 = never).
     */
    data class Decision(val start: Boolean, val low: Boolean, val stopAt: Int)

    fun decide(percent: Int, charging: Boolean, limit: Int, startAnyway: Boolean): Decision = when {
        limit <= 0 || percent !in 1..limit || charging -> Decision(start = true, low = false, stopAt = limit)
        !startAnyway -> Decision(start = false, low = true, stopAt = limit)
        else -> Decision(start = true, low = true, stopAt = if (percent > LAST_PERCENT) LAST_PERCENT else 0)
    }
}
