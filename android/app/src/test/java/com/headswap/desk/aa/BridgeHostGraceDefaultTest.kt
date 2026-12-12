package com.headswap.desk.aa

import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeHostGraceDefaultTest {
    /** Physical reconnect gaps measured in the 2026-12-12 log (seconds); each kept the desktop only if under the grace. */
    private val reconnectGapsS = doubleArrayOf(10.6, 3.6, 16.1, 3.2, 5.0, 8.2, 11.7, 5.7, 7.8, 19.3, 5.1, 25.5)

    @Test
    fun defaultGraceCoversMeasuredReconnects() {
        for (gap in reconnectGapsS) assertTrue("gap $gap s", gap * 1000 < BridgeHost.GRACE_MS)
    }

    @Test
    fun defaultGraceStillEndsAbandonedSessions() {
        // A real unplug (56 s and 71 s in the same log) must still release the AA host and desktop.
        assertTrue(BridgeHost.GRACE_MS <= 45_000)
    }
}
