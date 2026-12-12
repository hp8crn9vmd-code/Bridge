package com.headswap.desk.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProcessCpuTest {
    @Test
    fun ticksAreUtimePlusStime() {
        // Real layout: pid (comm) state ppid ... utime(14) stime(15) ...; comm may contain spaces and ')'.
        val stat = "4242 (com.headswap.desk:delegated) S 812 812 0 0 -1 4194624 51234 0 12 0 1500 320 0 0 20 0 41 0 99887766"
        assertEquals(1820L, ProcessCpu.ticks(stat))
        assertEquals(30L, ProcessCpu.ticks("7 (weird) name)) R 1 1 0 0 -1 0 0 0 0 0 10 20 0 0"))
        assertNull(ProcessCpu.ticks("garbage"))
        assertNull(ProcessCpu.ticks("1 (x) S 1 2 3"))
    }

    @Test
    fun usageIsPercentOfOneCorePerProcess() {
        val start = listOf(ProcessCpu("com.headswap.desk", 100, 5_000), ProcessCpu("com.headswap.desk:delegated", 200, 1_000))
        val end = listOf(ProcessCpu("com.headswap.desk", 100, 11_000), ProcessCpu("com.headswap.desk:delegated", 200, 4_000))
        assertEquals("app:10.0,delegated:5.0", ProcessCpu.usage(start, end, 60_000))
    }

    @Test
    fun processRestartedDuringTheSessionCountsAllItsTime() {
        val start = listOf(ProcessCpu("com.headswap.desk:delegated", 200, 9_000))
        val end = listOf(ProcessCpu("com.headswap.desk:delegated", 300, 1_200))
        assertEquals("delegated:2.0", ProcessCpu.usage(start, end, 60_000))
    }

    @Test
    fun unknownWithoutSamples() {
        assertEquals("?", ProcessCpu.usage(emptyList(), emptyList(), 60_000))
        assertEquals("?", ProcessCpu.usage(emptyList(), listOf(ProcessCpu("com.headswap.desk", 1, 5)), 0))
    }

    @Test
    fun commIsTheNameInsideTheOuterParentheses() {
        assertEquals("aa-gl-relay", ProcessCpu.comm("123 (aa-gl-relay) S 1 2"))
        assertEquals("odd) name", ProcessCpu.comm("123 (odd) name) S 1 2"))
        assertNull(ProcessCpu.comm("no parens"))
    }

    @Test
    fun topThreadsSumsNumberedPoolsAndSortsByUse() {
        val start = mapOf(1 to ("main" to 1_000L), 2 to ("binder:42_1" to 100L), 3 to ("binder:42_2" to 0L), 4 to ("aa-gl-relay" to 500L))
        val end = mapOf(1 to ("main" to 4_000L), 2 to ("binder:42_1" to 1_100L), 3 to ("binder:42_2" to 1_000L),
            4 to ("aa-gl-relay" to 500L), 5 to ("enc-drain" to 6_000L))
        assertEquals("\"enc-drain\"=10.0 \"main\"=5.0 \"binder:#_#\"=3.3",
            ProcessCpu.topThreads(start, end, 60_000))
        assertEquals("\"enc-drain\"=10.0", ProcessCpu.topThreads(start, end, 60_000, limit = 1))
        assertEquals("?", ProcessCpu.topThreads(start, emptyMap(), 60_000))
    }
}
