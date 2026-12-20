package com.israel.quickrecord

import com.israel.quickrecord.BatteryRule.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class BatteryRuleTest {
    @Test fun normalStart() =
        assertEquals(Decision(start = true, low = false, stopAt = 5), BatteryRule.decide(50, false, 5, true))

    @Test fun lowBatteryStartsAndGoesOnToTwoPercent() =
        assertEquals(Decision(start = true, low = true, stopAt = 2), BatteryRule.decide(5, false, 5, true))

    @Test fun almostEmptyStillStarts() =
        assertEquals(Decision(start = true, low = true, stopAt = 0), BatteryRule.decide(2, false, 5, true))

    @Test fun refusesWhenTurnedOff() =
        assertEquals(false, BatteryRule.decide(5, false, 5, false).start)

    @Test fun chargingUnknownOrNoLimitIsANormalStart() {
        assertEquals(false, BatteryRule.decide(3, true, 5, false).low)
        assertEquals(true, BatteryRule.decide(0, false, 5, false).start)
        assertEquals(true, BatteryRule.decide(3, false, 0, false).start)
    }
}
