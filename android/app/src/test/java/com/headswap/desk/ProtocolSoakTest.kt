package com.headswap.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Roadmap 1.2: a long head-unit -> phone stream with the faults seen in real logs, fed through the same
 * FrameParser + InnerAssembler pair that StreamTransport uses. Each fault may cost the messages around it, but
 * framing must come back on its own, quickly, and nothing but a bounded burst of shifted bytes may be delivered.
 */
class ProtocolSoakTest {
    private enum class Fault { LOST_INNER, LOST_HEADER, LOST_TAIL, STALE_BYTES, RECONNECT }

    private class Sent(val chan: Int, val inner: ByteArray)

    private class Run(
        val sent: List<Sent>, val faults: List<Fault>, val delivered: List<Pair<Int, ByteArray>>,
        val resyncs: Int, val desyncs: Int, val searching: Boolean, val maxSkip: Long,
    )

    /** Inject only this fault kind (null: a random kind each time). */
    private var forced: Fault? = null

    private fun frame(chan: Int, inner: ByteArray) = Wire.outerHeader(chan, inner.size) + inner

    /** One second of head-unit traffic: heartbeat, touches, a command, and microphone PCM (random bytes). */
    private fun second(rnd: Random, t: Int): List<Pair<Int, ByteArray>> {
        val out = ArrayList<Pair<Int, ByteArray>>()
        out += Ch.VIDEO to Wire.dataInner(Msg.VIDEO_HEARTBEAT, t, null)
        repeat(rnd.nextInt(6)) { out += Ch.TOUCH to Wire.cmdInner(Msg.TOUCH_ACTION, Msgs.touchAction(rnd.nextInt(3), rnd.nextInt(1920), rnd.nextInt(720))) }
        if (rnd.nextInt(4) == 0) out += Ch.CMD to Wire.cmdInner(Msg.HU_PROTOCOL_VERSION, Msgs.protocolVersion(4, rnd.nextInt(9)))
        if (rnd.nextInt(3) == 0) repeat(8) {
            val pcm = ByteArray(640 + rnd.nextInt(1400)).also(rnd::nextBytes)
            out += Ch.VR to Wire.dataInner(Msg.VR_MIC_DATA, t, pcm)
        }
        return out
    }

    private fun simulate(seed: Long, seconds: Int, faultEveryS: Int, readSize: Int): Run {
        val rnd = Random(seed)
        val sent = ArrayList<Sent>()
        val faults = ArrayList<Fault>()
        val delivered = ArrayList<Pair<Int, ByteArray>>()
        var resyncs = 0
        var desyncs = 0
        var maxSkip = 0L
        var assembler = InnerAssembler()
        var parser = FrameParser()
        fun newParser() {
            val a = InnerAssembler().also { assembler = it }
            parser = FrameParser(onDesync = { desyncs++ }) { skipped -> a.reset(); resyncs++; maxSkip = maxOf(maxSkip, skipped) }
        }
        newParser()
        var pending = ByteArray(0)
        fun push(bytes: ByteArray) {
            pending += bytes
            while (pending.size >= readSize) {
                parser.feed(pending, 0, readSize) { ch, inner -> assembler.feed(ch, inner) { c, m -> delivered += c to m } }
                pending = pending.copyOfRange(readSize, pending.size)
            }
        }
        var previous = ByteArray(0)
        for (t in 0 until seconds) {
            val fault = if (t > 0 && t % faultEveryS == 0) (forced ?: Fault.entries[rnd.nextInt(Fault.entries.size)]) else null
            if (fault != null) faults += fault
            when (fault) {
                Fault.STALE_BYTES -> push(previous.copyOfRange(rnd.nextInt(previous.size - 1) + 1, previous.size))
                Fault.RECONNECT -> {
                    // USB detach: unread bytes die with the old session; the new one starts mid-frame.
                    if (pending.isNotEmpty()) parser.feed(pending, 0, pending.size) { ch, inner -> assembler.feed(ch, inner) { c, m -> delivered += c to m } }
                    pending = ByteArray(0)
                    newParser()
                    push(previous.copyOfRange(rnd.nextInt(previous.size - 1) + 1, previous.size))
                }
                else -> {}
            }
            for ((i, msg) in second(rnd, t).withIndex()) {
                val f = frame(msg.first, msg.second)
                val damage = if (i == 0) fault else null
                val bytes = when (damage) {
                    Fault.LOST_INNER -> f.copyOfRange(0, 8)
                    Fault.LOST_HEADER -> f.copyOfRange(8, f.size)
                    Fault.LOST_TAIL -> f.copyOfRange(0, 8 + (f.size - 8) / 2)
                    else -> { sent += Sent(msg.first, msg.second); f }
                }
                push(bytes)
                previous = f
            }
        }
        if (pending.isNotEmpty()) parser.feed(pending, 0, pending.size) { ch, inner -> assembler.feed(ch, inner) { c, m -> delivered += c to m } }
        return Run(sent, faults, delivered, resyncs, desyncs, parser.searching, maxSkip)
    }

    private fun key(chan: Int, inner: ByteArray) = chan.toString() + ":" + inner.contentHashCode() + ":" + inner.size

    private fun check(run: Run) {
        val sentKeys = HashMap<String, Int>()
        run.sent.forEach { sentKeys.merge(key(it.chan, it.inner), 1, Int::plus) }
        val got = HashMap<String, Int>()
        var garbage = 0
        for ((c, m) in run.delivered) {
            val k = key(c, m)
            if (k in sentKeys) got.merge(k, 1, Int::plus) else garbage++
        }
        val lost = run.sent.size - got.values.sum()
        val faults = run.faults.size
        assertTrue("faults injected: $faults", faults >= 50)
        // Every fault costs at most the damaged message and one shifted read; never the traffic that follows.
        assertTrue("lost $lost of ${run.sent.size} over $faults faults", lost <= faults * 2)
        assertTrue("garbage $garbage over $faults faults", garbage <= faults * 2)
        assertTrue("resync skipped ${run.maxSkip} bytes", run.maxSkip < 64 * 1024)
        assertEquals("every lost frame recovered", run.desyncs, run.resyncs)
        assertFalse("stream ends aligned", run.searching)
    }

    /** Every kind of fault on its own costs at most the damaged message, never the traffic after it. */
    @Test
    fun eachFaultCostsOnlyTheDamagedMessage() {
        for (fault in Fault.entries) {
            forced = fault
            try {
                val run = simulate(seed = 5, seconds = 600, faultEveryS = 30, readSize = 4096)
                val sentKeys = run.sent.map { key(it.chan, it.inner) }.toHashSet()
                val good = run.delivered.count { key(it.first, it.second) in sentKeys }
                val faults = run.faults.size
                assertTrue("$fault lost ${run.sent.size - good} over $faults faults", run.sent.size - good <= faults)
                assertTrue("$fault garbage ${run.delivered.size - good} over $faults faults", run.delivered.size - good <= faults)
                assertEquals("$fault: every fault noticed and recovered", faults, run.resyncs)
            } finally { forced = null }
        }
    }

    /** A heartbeat whose first 8 bytes were lost: its time and type words read as chan 3, len 0x20002. */
    @Test
    fun shiftedHeartbeatWithNonZeroTimeDoesNotSwallowTraffic() {
        val hb = frame(Ch.VIDEO, Wire.dataInner(Msg.VIDEO_HEARTBEAT, 3, null))
        val touch = frame(Ch.TOUCH, Wire.cmdInner(Msg.TOUCH_ACTION, Msgs.touchAction(0, 100, 200)))
        val p = FrameParser()
        val got = ArrayList<Int>()
        val data = hb.copyOfRange(12, hb.size) + touch + hb + touch
        p.feed(data, 0, data.size) { ch, _ -> got.add(ch) }
        assertEquals(listOf(Ch.TOUCH, Ch.VIDEO, Ch.TOUCH), got)
        assertEquals(1, p.resyncs)
        assertEquals(0, p.pending())
    }

    @Test
    fun hourOfHeadUnitTrafficWithFaultsStaysFramed() {
        // One hour at one fault every 30 s, read as the USB stack delivers it (16 KB) and as tiny reads.
        for (readSize in intArrayOf(16384, 512, 13)) check(simulate(seed = 1212L + readSize, seconds = 3600, faultEveryS = 30, readSize = readSize))
    }

    @Test
    fun manySeedsWithDenseFaults() {
        for (seed in 1L..8L) check(simulate(seed, seconds = 900, faultEveryS = 7, readSize = 4096))
    }
}
