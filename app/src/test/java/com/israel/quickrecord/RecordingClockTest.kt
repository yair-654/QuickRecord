package com.israel.quickrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingClockTest {
    @Test fun notStarted() = assertEquals(0, RecordingClock().recordedMs(5_000))

    @Test fun leavesOutPauses() {
        val c = RecordingClock()
        c.start(1_000)
        c.pause(4_000)
        assertTrue(c.isPaused)
        c.resume(10_000)
        assertFalse(c.isPaused)
        assertEquals(5_000, c.recordedMs(12_000))
    }

    @Test fun stoppingWhilePausedLeavesOutThatPause() {
        val c = RecordingClock()
        c.start(1_000)
        c.pause(4_000)
        assertEquals(3_000, c.recordedMs(60_000))
    }
}
