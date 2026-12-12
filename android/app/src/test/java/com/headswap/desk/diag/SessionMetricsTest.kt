package com.headswap.desk.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class SessionMetricsTest {
    private fun line(m: SessionMetrics, now: Long, frames: Long, battery: Int = 70) =
        m.line(now, "read error: \"EIO\"", "usb-aoa", frames, battery, 2, 1, 1)

    private fun field(line: String, key: String) = Regex("""(?:^| )$key=(\S+)""").find(line)!!.groupValues[1]

    @Test fun reportsAverageAndMinimumFpsOverWindowsWithVideo() {
        val m = SessionMetrics(0, 80)
        m.sample(5_000, 150, 0, 0)   // 30 fps
        m.sample(10_000, 150, 0, 0)  // static desktop: no frames, not a 0 fps window
        m.sample(15_000, 200, 0, 0)  // 10 fps
        val l = line(m, 15_000, 200)
        assertEquals("20.0", field(l, "avgFps"))
        assertEquals("10.0", field(l, "minFps"))
        assertEquals("15", field(l, "durS"))
        assertEquals("200", field(l, "frames"))
    }

    @Test fun shortSamplesOnlyTrackPeaks() {
        val m = SessionMetrics(1_000, -1)
        m.sample(2_000, 10, 900, 1)
        m.sample(3_000, 20, 56_641, 3)
        m.sample(4_000, 30, 100, 2)
        val l = line(m, 4_000, 30, battery = -1)
        assertEquals("56641", field(l, "maxVideoWriteMs"))
        assertEquals("3", field(l, "thermalMax"))
        assertEquals("?", field(l, "avgFps"))
        assertEquals("?", field(l, "minFps"))
        assertEquals("?", field(l, "batteryPct"))
    }

    @Test fun lineIsParseableWhateverTheLocale() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ar-EG"))
            val m = SessionMetrics(0, 80)
            m.sample(6_000, 143, 0, 0)
            val l = line(m, 6_000, 143)
            assertTrue(l, l.startsWith("SESSION METRICS "))
            assertEquals("23.8", field(l, "avgFps"))
            assertEquals("80->70", field(l, "batteryPct"))
            assertEquals("?", field(l, "cpuPct"))
            assertEquals("2", field(l, "framingLost"))
            assertEquals("1", field(l, "framingRecovered"))
            assertEquals("1", field(l, "recoveredUnder1s"))
            assertEquals("0", field(l, "videoStalls"))
            assertTrue(l, l.endsWith("why=\"read error: 'EIO'\""))
        } finally {
            Locale.setDefault(saved)
        }
    }
}
