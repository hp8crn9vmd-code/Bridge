package com.headswap.desk

import com.headswap.desk.link.BadInnerHeader
import com.headswap.desk.link.InnerCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream

/** Inbound size limits: a corrupt or hostile length must not make Bridge buffer large amounts of memory. */
class InboundLimitsTest {

    private fun dataHeader(declared: Int, type: Int = Msg.VIDEO_HEARTBEAT) = ByteArray(12).also {
        Wire.putU32(it, 0, declared)
        Wire.putU32(it, 8, type)
    }

    @Test
    fun limitsMatchFt() {
        assertEquals(8 * 1024 * 1024, Wire.MAX_OUTER_LEN)
        assertEquals(4 * 1024 * 1024, InnerAssembler.MAX_STREAM_DECLARED)
    }

    @Test
    fun frameParserRejectsOuterAboveLimit() {
        val h = Wire.outerHeader(Ch.CMD, Wire.MAX_OUTER_LEN + 1)
        try {
            FrameParser().feed(h, 0, h.size) { _, _ -> fail("oversized frame accepted") }
            fail("no desync")
        } catch (_: ProtocolDesync) {
        }
    }

    @Test
    fun frameParserWaitsForFrameAtLimit() {
        val h = Wire.outerHeader(Ch.VR, Wire.MAX_OUTER_LEN)
        val p = FrameParser()
        p.feed(h, 0, h.size) { _, _ -> fail("incomplete frame delivered") }
        assertEquals(8, p.pending())
    }

    @Test
    fun socketCodecRejectsStreamAboveLimit() {
        try {
            InnerCodec.read(Ch.VIDEO, DataInputStream(ByteArrayInputStream(dataHeader(InnerAssembler.MAX_STREAM_DECLARED + 1))))
            fail()
        } catch (e: BadInnerHeader) {
            assertTrue(e.message!!.contains("лимит"))
        }
    }

    @Test
    fun socketCodecReadsSmallStream() {
        val body = ByteArray(32) { it.toByte() }
        val inner = InnerCodec.read(Ch.VIDEO, DataInputStream(ByteArrayInputStream(dataHeader(body.size) + body)))!!
        assertEquals(12 + body.size, inner.size)
    }

    @Test
    fun assemblerHoldsSaneHeaderButNotOversizedOne() {
        val a = InnerAssembler()
        val seen = ArrayList<ByteArray>()
        a.feed(Ch.VR, dataHeader(InnerAssembler.MAX_STREAM_DECLARED + 1, Msg.VR_MIC_DATA)) { _, i -> seen += i }
        assertEquals(0, a.waiting())
        assertEquals(1, seen.size) // passed through as-is, not held waiting for 4 MiB
        a.feed(Ch.VR, dataHeader(320, Msg.VR_MIC_DATA)) { _, i -> seen += i }
        assertEquals(1, a.waiting())
    }
}
