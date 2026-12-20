package com.israel.quickrecord

import com.israel.quickrecord.PieceCheck.Present
import com.israel.quickrecord.PieceCheck.Recorded
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PieceCheckTest {
    private val one = Recorded(1, "p1.mp4", "p1.mp4", "aaa", null)
    private val two = Recorded(2, "p2.mp4", "p2.mp4", "bbb", "aaa")
    private val three = Recorded(3, "p3.mp4", "p3.mp4", "ccc", "bbb")
    private val all = listOf(one, two, three)

    @Test fun completeRecording() {
        val m = PieceCheck.match(listOf(Present("p1.mp4", 1), Present("p2.mp4", 2), Present("p3.mp4", 3)), all)
        assertTrue(m.missing.isEmpty())
        assertEquals(two, m.entries["p2.mp4"])
        assertNull(PieceCheck.brokenChainAt(all))
    }

    @Test fun deletedPieceIsMissing() {
        val m = PieceCheck.match(listOf(Present("p1.mp4", 1), Present("p3.mp4", 3)), all)
        assertEquals(listOf(two), m.missing)
    }

    @Test fun renamedFilesAreStillFound() {
        val m = PieceCheck.match(listOf(Present("other_p2.mp4", 2), Present("p1.mp4", 1), Present("p3.mp4", 3)), all)
        assertTrue(m.missing.isEmpty())
        assertEquals("bbb", m.entries["other_p2.mp4"]?.sha256)
    }

    @Test fun extraFileIsNotInTheRecord() {
        val m = PieceCheck.match(listOf(Present("p1.mp4", 1), Present("p9.mp4", 9)), listOf(one))
        assertNull(m.entries["p9.mp4"])
    }

    @Test fun removedOrSwappedEntriesBreakTheChain() {
        assertEquals(3, PieceCheck.brokenChainAt(listOf(one, three)))
        assertEquals(2, PieceCheck.brokenChainAt(listOf(two, three)))
        assertEquals(3, PieceCheck.brokenChainAt(listOf(one, three, two)))
    }

    @Test fun pieceWithoutFingerprintDoesNotBreakTheChain() {
        val unread = two.copy(sha256 = null)
        assertNull(PieceCheck.brokenChainAt(listOf(one, unread, three.copy(previousSha256 = null))))
    }
}
