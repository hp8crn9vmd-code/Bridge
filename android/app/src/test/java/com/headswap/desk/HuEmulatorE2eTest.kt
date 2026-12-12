package com.headswap.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.TimeUnit

/**
 * The app's real protocol code (FrameParser, ProtocolHandshake, HuAuth, Handshake,
 * Wire, Msgs) against an independent HU implementation - the `tools/headunit-emulator/carlife_hu.py` emulator over TCP, no phone.
 * Session: HU_PROTOCOL_VERSION -> initial burst and MD_INFO -> STATISTIC_INFO / HU_AUTHEN_REQUEST -> signature ->
 * VIDEO_ENCODER_INIT -> INIT_DONE -> START -> frames -> HU touch. The emulator writes the result to JSON (--summary-json).
 * The whole CarLifeSession (MediaCodec, service) is not run here: that is the next step, on a device.
 * No Python - the test is skipped locally; in CI (env CI) that is an error.
 */
class HuEmulatorE2eTest {
    private val root: File? = generateSequence(File(System.getProperty("user.dir") ?: ".").absoluteFile) { it.parentFile }
        .firstOrNull { File(it, "tools/headunit-emulator/carlife_hu.py").isFile }
    private val python: String? = listOf("python3", "python").firstOrNull { cmd ->
        try { ProcessBuilder(cmd, "--version").redirectErrorStream(true).start().waitFor(10, TimeUnit.SECONDS) } catch (_: Exception) { false }
    }
    private val outDir = File(System.getProperty("user.dir"), "build/reports/e2e").also { it.mkdirs() }

    private fun requireEnv() {
        val ok = root != null && python != null
        if (!ok && System.getenv("CI") != null) throw AssertionError("CI: no tools/headunit-emulator or python (root=$root python=$python)")
        assumeTrue("no tools/headunit-emulator/carlife_hu.py or python", ok)
    }

    /** What the phone side saw and how long it took. */
    class Run(val authOk: Boolean, val initW: Int, val initH: Int, val framesSent: Int, val touches: Int,
        val handshakeMs: Long, val initToFirstFrameMs: Long, val touchAfterFrameMs: Long, val summary: String)

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private fun connect(port: Int, deadlineMs: Long): Socket {
        while (true) {
            try {
                return Socket().apply { connect(InetSocketAddress("127.0.0.1", port), 500); tcpNoDelay = true }
            } catch (e: Exception) {
                if (System.currentTimeMillis() > deadlineMs) throw e
                Thread.sleep(50)
            }
        }
    }

    private fun send(out: OutputStream, chan: Int, inner: ByteArray) {
        for (part in Wire.writeSequence(chan, inner)) out.write(part)
        out.flush()
    }

    private fun sendCmd(out: OutputStream, type: Int, body: ByteArray?) = send(out, Ch.CMD, Wire.cmdInner(type, body))

    /** A stub Annex-B frame: SPS+PPS+IDR on the first, P afterwards. The emulator does not decode video, it only counts. */
    private fun fakeFrame(n: Int): ByteArray {
        val idr = n % 30 == 0
        val head = if (idr) byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0, 0x1F, 0, 0, 0, 1, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte(), 0, 0, 0, 1, 0x65)
            else byteArrayOf(0, 0, 0, 1, 0x41)
        return head + ByteArray(if (idr) 4000 else 600) { (it + n).toByte() }
    }

    /**
     * One session. [frames] frames after START; [waitTouch] - wait for an HU touch (--touch-test), otherwise close the socket
     * right after the frames (like a cable break).
     */
    private fun session(name: String, frames: Int, waitTouch: Boolean, size: String = "1280x720"): Run {
        val port = freePort()
        val summary = File(outDir, "$name.json").also { it.delete() }
        val cmd = mutableListOf(python!!, "carlife_hu.py", "--port", "$port", "--duration", if (waitTouch) "20" else "10",
            "--size", size, "--out", File(outDir, "$name-out").path, "--summary-json", summary.path)
        if (waitTouch) cmd += listOf("--touch-test", "--touch-delay", "0.3")
        val proc = ProcessBuilder(cmd).directory(File(root, "tools/headunit-emulator")).redirectErrorStream(true)
            .redirectOutput(File(outDir, "$name.stdout.txt")).start()
        try {
            val sock = connect(port, System.currentTimeMillis() + 10_000)
            sock.soTimeout = 8_000
            val out = sock.getOutputStream()
            val inp: InputStream = sock.getInputStream()
            val parser = FrameParser()
            val handshake = ProtocolHandshake(true) { DeviceInfo(brand = "Bridge", model = "E2E", sdk = "34", sdkInt = 34) }
            var mdKey = ""
            var authOk = false
            var initW = 0
            var initH = 0
            var sent = 0
            var touches = 0
            val t0 = System.nanoTime()
            var handshakeMs = -1L
            var initAt = 0L
            var firstFrameAt = 0L
            var lastFrameAt = 0L
            var touchMs = -1L
            var started = false
            var done = false
            val buf = ByteArray(64 * 1024)
            while (!done) {
                val n = inp.read(buf)
                if (n < 0) break
                parser.feed(buf, 0, n) { chan, inner ->
                    if (chan == Ch.TOUCH) {
                        val m = Wire.parseCmd(inner)
                        if (m?.type == Msg.TOUCH_ACTION) {
                            touches++
                            if (touchMs < 0) touchMs = (System.nanoTime() - lastFrameAt) / 1_000_000
                            if (touches >= 2) done = true
                        }
                        return@feed
                    }
                    if (chan != Ch.CMD) return@feed
                    val m = Wire.parseCmd(inner) ?: return@feed
                    when (m.type) {
                        Msg.HU_PROTOCOL_VERSION -> handshake.accept(m)?.let { r ->
                            mdKey = r.mdInfoKey
                            r.commands.forEach { sendCmd(out, it.type, it.body) }
                        }
                        Msg.STATISTIC_INFO -> Handshake.onStatisticInfo(true).forEach { sendCmd(out, it.type, it.body) }
                        Msg.HU_AUTHEN_REQUEST -> {
                            val rnd = PbReader.parse(m.body)?.let { PbReader.str(it, 1) } ?: error("HU_AUTHEN_REQUEST without random")
                            sendCmd(out, Msg.MD_AUTHEN_RESPONSE, Msgs.authenResponse(HuAuth.encryptValue(rnd, mdKey)))
                        }
                        Msg.HU_AUTHEN_RESULT -> {
                            authOk = PbReader.parse(m.body)?.let { PbReader.int(it, 1) } == 1
                            handshakeMs = (System.nanoTime() - t0) / 1_000_000
                        }
                        Msg.VIDEO_ENCODER_INIT -> {
                            val f = PbReader.parse(m.body)
                            initW = f?.let { PbReader.int(it, 1) } ?: 0
                            initH = f?.let { PbReader.int(it, 2) } ?: 0
                            initAt = System.nanoTime()
                            sendCmd(out, Msg.VIDEO_ENCODER_INIT_DONE, Msgs.videoEncoderInfo(initW, initH, 30))
                        }
                        Msg.VIDEO_ENCODER_START -> started = true
                    }
                    if (started && sent == 0) {
                        repeat(frames) { i ->
                            send(out, Ch.VIDEO, Wire.dataInner(Msg.VIDEO_DATA, i * 33, fakeFrame(i)))
                            sent++
                            if (i == 0) firstFrameAt = System.nanoTime()
                        }
                        lastFrameAt = System.nanoTime()
                    }
                    // break only once the HU has answered the signature, otherwise the emulator will not have time to check it
                    if (!waitTouch && sent > 0 && handshakeMs >= 0) done = true
                }
            }
            sock.close()
            assertTrue("the emulator did not exit", proc.waitFor(15, TimeUnit.SECONDS))
            val json = if (summary.isFile) summary.readText() else ""
            return Run(authOk, initW, initH, sent, touches, handshakeMs,
                if (firstFrameAt > 0) (firstFrameAt - initAt) / 1_000_000 else -1, touchMs, json)
        } finally {
            proc.destroyForcibly()
        }
    }

    private fun jsonInt(json: String, key: String): Int? = Regex("\"$key\": (\\d+)").find(json)?.groupValues?.get(1)?.toInt()
    private fun jsonStr(json: String, key: String): String? = Regex("\"$key\": \"([^\"]*)\"").find(json)?.groupValues?.get(1)

    @Test fun fullSessionAgainstTheHuEmulator() {
        requireEnv()
        val r = session("session", frames = 60, waitTouch = true)
        assertTrue("HU_AUTHEN_RESULT{true}", r.authOk)
        assertEquals("AUTH OK", jsonStr(r.summary, "auth"))
        assertEquals(1280 to 720, r.initW to r.initH)
        assertEquals("the emulator received every frame", 60, jsonInt(r.summary, "frames"))
        assertEquals("the HU touch DOWN+UP reached the phone", 2, r.touches)
        for (key in listOf("CMD 0x00010002", "CMD 0x00010004", "CMD 0x00010049", "CMD 0x00010008"))
            assertTrue("the emulator did not see $key: ${r.summary}", r.summary.contains("\"$key\""))
        File(outDir, "e2e-metrics.txt").appendText(
            "session: handshake ${r.handshakeMs} ms, INIT->first frame ${r.initToFirstFrameMs} ms, " +
                "last frame->touch ${r.touchAfterFrameMs} ms (touch delay 300 ms), frames ${r.framesSent}\n")
    }

    /** Stage 2: [cycles] connects and breaks in a row, each with authentication and frames. */
    @Test fun repeatedConnectAndDropCycles() {
        requireEnv()
        val cycles = System.getProperty("e2e.cycles")?.toIntOrNull() ?: System.getenv("E2E_CYCLES")?.toIntOrNull() ?: 100
        val times = ArrayList<Long>()
        repeat(cycles) { i ->
            val r = session("cycle", frames = 5, waitTouch = false)
            assertTrue("cycle $i: authentication", r.authOk)
            assertEquals("cycle $i: frames", 5, jsonInt(r.summary, "frames"))
            assertEquals("cycle $i: stop reason", "bridge closed the connection", jsonStr(r.summary, "stop_reason"))
            times += r.handshakeMs
        }
        times.sort()
        File(outDir, "e2e-metrics.txt").appendText(
            "cycles: $cycles, handshake median ${times[times.size / 2]} ms, p95 ${times[(times.size * 95 / 100).coerceAtMost(times.size - 1)]} ms, max ${times.last()} ms\n")
    }
}
