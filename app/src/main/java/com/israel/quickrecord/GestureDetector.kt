package com.israel.quickrecord

/**
 * Recognises the chosen gesture from a stream of volume presses.
 * Presses belong together when each comes within [GAP_MS] of the last.
 * Pure logic, no Android calls, so it can be tested.
 */
class GestureDetector(private val onFirstPress: () -> Unit = {}) {

    enum class Result { NONE, ARMED, TRIGGERED }

    companion object {
        const val GAP_MS = 600L
        const val BOTH_GAP_MS = 400L
        const val COOLDOWN_MS = 1500L
        /** "Double tap, then confirm": the confirm press must come after the buzz… */
        const val CONFIRM_MIN_MS = 250L
        /** …and before this, or the double tap is forgotten. */
        const val CONFIRM_MAX_MS = 2000L
    }

    private val presses = ArrayDeque<Pair<Int, Long>>()
    private var cooldownUntil = 0L
    /** Double tap + confirm: the button of the double tap, while waiting for the confirm press. */
    private var armedDir = 0
    private var armedAt = 0L

    /** [dir]: [ButtonService.UP] or [ButtonService.DOWN]. [now]: SystemClock.uptimeMillis(). */
    fun press(dir: Int, now: Long, gesture: String): Result {
        if (now < cooldownUntil) return Result.NONE
        if (gesture == "confirm") return confirmPress(dir, now)
        armedDir = 0
        add(dir, now)
        return if (matches(gesture)) trigger(now) else Result.NONE
    }

    private fun add(dir: Int, now: Long) {
        if (presses.isNotEmpty() && now - presses.last().second > GAP_MS) presses.clear()
        if (presses.isEmpty()) onFirstPress()
        presses.addLast(dir to now)
        while (presses.size > 4) presses.removeFirst()
    }

    private fun trigger(now: Long): Result {
        presses.clear()
        armedDir = 0
        cooldownUntil = now + COOLDOWN_MS
        return Result.TRIGGERED
    }

    /**
     * Double tap, then confirm: two quick presses of one button arm it (one
     * short buzz), then one more press of the same button, after the buzz and
     * within 2 seconds, triggers. Anything else forgets the double tap.
     */
    private fun confirmPress(dir: Int, now: Long): Result {
        if (armedDir != 0) {
            if (dir == armedDir && now - armedAt in CONFIRM_MIN_MS..CONFIRM_MAX_MS) return trigger(now)
            // Wrong button, too quick or too late: start over with this press.
            armedDir = 0
            presses.clear()
        }
        add(dir, now)
        if (presses.size >= 2 && presses.takeLast(2).all { it.first == dir }) {
            presses.clear()
            armedDir = dir
            armedAt = now
            return Result.ARMED
        }
        return Result.NONE
    }

    private fun matches(g: String): Boolean {
        fun last(n: Int, dir: Int) = presses.size >= n && presses.takeLast(n).all { it.first == dir }
        return when (g) {
            "down2" -> last(2, ButtonService.DOWN)
            "up2" -> last(2, ButtonService.UP)
            "up3" -> last(3, ButtonService.UP)
            "either3" -> last(3, ButtonService.UP) || last(3, ButtonService.DOWN)
            "alt3" -> presses.size >= 3 && presses.takeLast(3).let { (a, b, c) ->
                a.first != b.first && b.first != c.first
            }
            "both" -> presses.size >= 2 && presses.takeLast(2).let { (a, b) ->
                a.first != b.first && b.second - a.second <= BOTH_GAP_MS
            }
            else -> last(3, ButtonService.DOWN)
        }
    }
}
