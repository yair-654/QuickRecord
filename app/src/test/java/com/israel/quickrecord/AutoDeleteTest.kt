package com.israel.quickrecord

import com.israel.quickrecord.AutoDelete.DAY_MS
import com.israel.quickrecord.AutoDelete.Step
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDeleteTest {
    private val now = 1_800_000_000_000L

    @Test fun oncePerDay() {
        assertEquals(Step.WAIT, AutoDelete.step(now - DAY_MS + 1, false, now))
        assertEquals(Step.RUN, AutoDelete.step(now - DAY_MS, false, now))
    }

    @Test fun nothingIsDeletedRightAfterTheDateJumps() {
        assertEquals(Step.SKIP, AutoDelete.step(now - 400 * DAY_MS, false, now))
        assertEquals(Step.SKIP, AutoDelete.step(now + DAY_MS, false, now))
        assertEquals(Step.SKIP, AutoDelete.step(0, false, now))
    }

    @Test fun aRarelyUsedPhoneStillGetsThere() =
        assertEquals(Step.RUN, AutoDelete.step(now - 10 * DAY_MS, true, now))

    @Test fun age() {
        assertTrue(AutoDelete.isOld(now - 31 * DAY_MS, now, 30))
        assertFalse(AutoDelete.isOld(now - 29 * DAY_MS, now, 30))
        assertFalse(AutoDelete.isOld(0, now, 30)) // unknown date: keep
        assertFalse(AutoDelete.isOld(now - 999 * DAY_MS, now, 0)) // turned off
    }
}
