package com.headswap.desk.link

import com.headswap.desk.link.WriteStallGuard.Action
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WriteStallGuardTest {
    @Test fun suspendsOnceAfterTheThresholdAndResumesWhenWritesMove() {
        val g = WriteStallGuard(5_000)
        assertNull(g.update(0))
        assertNull(g.update(4_999))
        assertEquals(Action.SUSPEND, g.update(5_000))
        assertTrue(g.suspended)
        // 12.12 log: the same write kept growing to 56 s; no repeated suspend
        assertNull(g.update(31_584))
        assertNull(g.update(56_641))
        assertEquals(Action.RESUME, g.update(0))
        assertFalse(g.suspended)
        assertNull(g.update(300))
        assertEquals(1, g.stalls)
    }

    @Test fun eachStallIsCounted() {
        val g = WriteStallGuard(5_000)
        repeat(3) {
            assertEquals(Action.SUSPEND, g.update(6_000))
            assertEquals(Action.RESUME, g.update(10))
        }
        assertEquals(3, g.stalls)
    }
}
