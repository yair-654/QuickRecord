package com.israel.quickrecord

import com.israel.quickrecord.ButtonService.Companion.DOWN
import com.israel.quickrecord.ButtonService.Companion.UP
import com.israel.quickrecord.GestureDetector.Result.ARMED
import com.israel.quickrecord.GestureDetector.Result.NONE
import com.israel.quickrecord.GestureDetector.Result.TRIGGERED
import org.junit.Assert.assertEquals
import org.junit.Test

class GestureDetectorTest {
    private fun run(gesture: String, vararg presses: Pair<Int, Long>): List<GestureDetector.Result> {
        val d = GestureDetector()
        return presses.map { (dir, at) -> d.press(dir, 10_000 + at, gesture) }
    }

    @Test fun threeDownTriggers() =
        assertEquals(listOf(NONE, NONE, TRIGGERED), run("down3", DOWN to 0, DOWN to 300, DOWN to 600))

    @Test fun slowPressesDoNot() =
        assertEquals(listOf(NONE, NONE, NONE), run("down3", DOWN to 0, DOWN to 300, DOWN to 1000))

    @Test fun mixedButtonsDoNotCountForEither3() =
        assertEquals(listOf(NONE, NONE, NONE), run("either3", UP to 0, DOWN to 200, UP to 400))

    @Test fun alternateTriggers() =
        assertEquals(listOf(NONE, NONE, TRIGGERED), run("alt3", UP to 0, DOWN to 200, UP to 400))

    @Test fun bothNeedsToBeQuick() {
        assertEquals(listOf(NONE, TRIGGERED), run("both", UP to 0, DOWN to 100))
        assertEquals(listOf(NONE, NONE), run("both", UP to 0, DOWN to 500))
    }

    @Test fun cooldownIgnoresExtraPresses() =
        assertEquals(listOf(NONE, TRIGGERED, NONE, NONE), run("down2", DOWN to 0, DOWN to 200, DOWN to 400, DOWN to 600))

    @Test fun confirmAfterTheBuzz() =
        assertEquals(listOf(NONE, ARMED, TRIGGERED), run("confirm", DOWN to 0, DOWN to 200, DOWN to 1000))

    @Test fun confirmTooQuickTooLateOrWrongButton() {
        assertEquals(listOf(NONE, ARMED, NONE), run("confirm", DOWN to 0, DOWN to 200, DOWN to 300))
        assertEquals(listOf(NONE, ARMED, NONE), run("confirm", DOWN to 0, DOWN to 200, DOWN to 2500))
        assertEquals(listOf(NONE, ARMED, NONE), run("confirm", DOWN to 0, DOWN to 200, UP to 1000))
    }

    @Test fun volumeIsSavedOncePerGesture() {
        var saved = 0
        val d = GestureDetector { saved++ }
        for (t in longArrayOf(10_000, 10_200, 10_400)) d.press(DOWN, t, "down3")
        assertEquals(1, saved)
    }
}
