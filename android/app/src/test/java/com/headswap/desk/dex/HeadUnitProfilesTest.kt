package com.headswap.desk.dex

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadUnitProfilesTest {
    private val honda = "Baidu CarLife SEMIDRIVE 1.0.0 0000000012345678"

    @Test fun sameUnitSameKey() {
        assertEquals(HeadUnitProfiles.key(honda), HeadUnitProfiles.key("  Baidu  CarLife SEMIDRIVE\t1.0.0 0000000012345678 "))
    }

    @Test fun differentUnitsDifferentKeys() {
        assertNotEquals(HeadUnitProfiles.key(honda), HeadUnitProfiles.key("Baidu CarLife Desay G6S 1.0.0 99"))
    }

    @Test fun keyIsShortHexWithoutTheLabel() {
        val key = HeadUnitProfiles.key(honda)!!
        assertTrue(HeadUnitProfiles.valid(key))
        assertEquals(16, key.length)
        assertFalse(key.contains("Baidu"))
    }

    @Test fun nothingToRecognise() {
        assertNull(HeadUnitProfiles.key(null))
        assertNull(HeadUnitProfiles.key("   "))
    }

    @Test fun prefNamesAreScopedAndChecked() {
        val key = HeadUnitProfiles.key(honda)!!
        assertEquals("hu.$key.desktop_density", HeadUnitProfiles.pref(key, HeadUnitProfiles.DENSITY))
        assertFalse(HeadUnitProfiles.valid("../../x"))
        assertFalse(HeadUnitProfiles.valid(null))
        try {
            HeadUnitProfiles.pref("bad", HeadUnitProfiles.DENSITY)
            throw AssertionError("expected a rejection")
        } catch (_: IllegalArgumentException) {
        }
    }
}
