package com.headswap.desk

import com.headswap.desk.aa.AaBridgeCore
import com.headswap.desk.aa.NaviField6
import com.headswap.desk.link.CarTransport
import com.headswap.desk.link.TransportCaps
import com.headswap.desk.link.VideoWrite
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Session-level checks for the CarLife messages ported from FT. */
class CarLifeSessionFtParityTest {
    private class Peer(private val reportWrites: Boolean) : CarTransport {
        override val caps = TransportCaps.USB_AOA
        override val label = "test HU"
        override val rxBytes = 0L
        override val queuedVideoBytes = 0L
        override val queuedVideoFrames = 0
        override val drainBytesPerSec = 0.0
        override fun queueSize(chan: Int) = 0
        @Volatile var closed = false
        override fun close() { closed = true }
        lateinit var sink: (Int, ByteArray) -> Unit
        lateinit var written: (Int, ByteArray) -> Unit
        val sent = CopyOnWriteArrayList<Int>()

        override fun start(sink: (Int, ByteArray) -> Unit, onWritten: (Int, ByteArray) -> Unit, onClosed: (String) -> Unit) {
            this.sink = sink
            written = onWritten
        }
        override fun sendVideoFragment(inner: ByteArray, frame: VideoWrite, last: Boolean) {}
        override fun send(chan: Int, inner: ByteArray) {
            if (chan != Ch.CMD) return
            val m = Wire.parseCmd(inner) ?: return
            if (closed) return
            sent += m.type
            if (reportWrites) written(chan, inner)
        }
        fun hu(type: Int, body: ByteArray? = null) = sink(Ch.CMD, Wire.cmdInner(type, body))
    }

    private fun session(peer: Peer) = CarLifeSession(peer, SessionConfig(naviField6 = NaviField6.TIME),
        AaBridgeCore(log = { _, _ -> }), onClosed = {})

    @Before fun reset() {
        CarTelemetry.reset()
        fillBuildStubs()
    }

    /** android.jar stubs leave android.os.Build fields null on the JVM; MD_INFO needs them for the handshake. */
    private fun fillBuildStubs() {
        val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = unsafeField.get(null)
        val u = unsafe.javaClass
        val base = u.getMethod("staticFieldBase", java.lang.reflect.Field::class.java)
        val offset = u.getMethod("staticFieldOffset", java.lang.reflect.Field::class.java)
        val put = u.getMethod("putObject", Any::class.java, Long::class.javaPrimitiveType, Any::class.java)
        for (cls in listOf(android.os.Build::class.java, android.os.Build.VERSION::class.java)) {
            for (f in cls.declaredFields) {
                if (!java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                f.isAccessible = true
                val value: Any = when (f.type) {
                    String::class.java -> "test"
                    Array<String>::class.java -> arrayOf("arm64-v8a")
                    else -> continue
                }
                if (f.get(null) == null) put.invoke(unsafe, base.invoke(unsafe, f), offset.invoke(unsafe, f), value)
            }
        }
    }

    @Test fun vehicleDataReachesTelemetry() {
        val peer = Peer(reportWrites = true)
        val s = session(peer)
        try {
            s.start()
            peer.hu(Msg.CAR_GPS, PbWriter().int32(3, 10).int32(4, 20).int32(6, 30).int32(7, 40).toByteArray())
            peer.hu(Msg.CAR_VELOCITY, PbWriter().int32(1, 55).toByteArray())
            peer.hu(Msg.HU_GEAR_INFO, PbWriter().int32(1, 5).toByteArray())
            assertEquals(10, CarTelemetry.gps!!.rawLatitude)
            assertEquals(55L, CarTelemetry.speedRaw)
            assertEquals(CarTelemetry.Gear.REVERSE, CarTelemetry.gear)
            // Unhandled-before messages must not disturb the session.
            peer.hu(Msg.PAUSE_MEDIA)
            peer.hu(Msg.VEHICLE_BACKGROUND)
            peer.hu(Msg.LAUNCH_MODE_MAP)
            assertTrue(!peer.closed)
        } finally { s.close("test") }
    }

    @Test fun userStopSaysGoodbyeAfterHandshake() {
        val peer = Peer(reportWrites = true)
        val s = session(peer)
        s.start()
        peer.hu(Msg.HU_PROTOCOL_VERSION, Msgs.protocolVersion(1, 0))
        assertTrue(peer.sent.contains(Msg.PROTOCOL_VERSION_MATCH_STATUS))
        val t0 = System.nanoTime()
        s.closeByUser("test stop")
        assertTrue("goodbye must not wait for the timeout once written",
            System.nanoTime() - t0 < CarLifeSession.GOODBYE_WAIT_MS * 1_000_000L)
        assertEquals(Msg.MD_MANUAL_DISCONNECT, peer.sent.last())
        assertTrue(peer.closed)
    }

    @Test fun userStopWaitsBoundedWhenWriteNeverCompletes() {
        val peer = Peer(reportWrites = false)
        val s = session(peer)
        s.start()
        peer.hu(Msg.HU_PROTOCOL_VERSION, Msgs.protocolVersion(1, 0))
        val t0 = System.nanoTime()
        s.closeByUser("test stop")
        val ms = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("waited $ms ms", ms in (CarLifeSession.GOODBYE_WAIT_MS - 20)..(CarLifeSession.GOODBYE_WAIT_MS + 1_000))
        assertTrue(peer.closed)
    }

    @Test fun noGoodbyeBeforeHandshakeOrOnPlainClose() {
        val early = Peer(reportWrites = true)
        val a = session(early)
        a.start()
        a.closeByUser("stop before handshake")
        assertTrue(Msg.MD_MANUAL_DISCONNECT !in early.sent)

        val plain = Peer(reportWrites = true)
        val b = session(plain)
        b.start()
        plain.hu(Msg.HU_PROTOCOL_VERSION, Msgs.protocolVersion(1, 0))
        b.close("recovery restart")
        assertTrue(Msg.MD_MANUAL_DISCONNECT !in plain.sent)
    }
}
