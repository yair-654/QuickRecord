package com.israel.quickrecord

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryNamesTest {
    private val id = "20261125_220512"

    @Test fun namesSurviveARoundTrip() {
        for (title in listOf(null, "", "My trip", "שלום עולם", "a_p07", "dots. and / slashes")) {
            for (index in listOf(1, 12, 100)) {
                val name = Library.pieceName(true, id, index, title)
                assertEquals(name, Pair(id, index), Library.parseName(name))
            }
        }
    }

    @Test fun newAndOldNames() {
        assertEquals("VID_${id}_p01.mp4", Library.pieceName(true, id, 1, null))
        assertEquals("AUD_${id}_My-trip_p02.m4a", Library.pieceName(false, id, 2, " My trip "))
        assertEquals(Pair(id, 1), Library.parseName("VID_$id.mp4"))
        assertNull(Library.parseName("VID_holiday.mp4"))
    }

    @Test fun folderNamesAreMadeSafe() {
        assertEquals("a-b", Prefs.sanitizeFolder("a/b"))
        assertEquals("QuickRecord", Prefs.sanitizeFolder(" .. "))
        assertEquals("QuickRecord", Prefs.sanitizeFolder(""))
    }
}
