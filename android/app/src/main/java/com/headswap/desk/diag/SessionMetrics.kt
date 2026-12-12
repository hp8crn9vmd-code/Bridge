package com.headswap.desk.diag

import java.util.Locale

/**
 * Roadmap item 1.1: one machine-readable line per CarLife session, the baseline for every later acceptance criterion
 * (docs/ROADMAP.md). Pure: the session feeds it samples, it never reads the clock or Android itself.
 *
 * Frame rate is measured over windows of at least [WINDOW_MS] that contained video, so a static desktop (no frames sent)
 * does not count as 0 fps.
 */
class SessionMetrics(
    private val startMs: Long,
    private val batteryStartPct: Int,
    private val cpuStart: List<ProcessCpu> = emptyList(),
) {
    private var windowStartMs = startMs
    private var windowStartFrames = 0L
    private var videoMs = 0L
    private var videoFrames = 0L
    private var minFps = Double.NaN
    private var maxVideoWriteMs = 0L
    private var thermalMax = 0

    @Synchronized fun sample(nowMs: Long, framesSent: Long, videoWriteAgeMs: Long, thermalStatus: Int) {
        if (videoWriteAgeMs > maxVideoWriteMs) maxVideoWriteMs = videoWriteAgeMs
        if (thermalStatus > thermalMax) thermalMax = thermalStatus
        val dt = nowMs - windowStartMs
        if (dt < WINDOW_MS) return
        val frames = framesSent - windowStartFrames
        if (frames > 0) {
            val fps = frames * 1000.0 / dt
            if (minFps.isNaN() || fps < minFps) minFps = fps
            videoMs += dt
            videoFrames += frames
        }
        windowStartMs = nowMs
        windowStartFrames = framesSent
    }

    @Synchronized fun line(
        nowMs: Long, reason: String, transport: String, framesSent: Long, batteryEndPct: Int,
        framingLost: Int, framingRecovered: Int, recoveredUnder1s: Int, videoStalls: Int = 0,
        cpuEnd: List<ProcessCpu> = emptyList(),
    ): String {
        val avgFps = if (videoMs > 0) videoFrames * 1000.0 / videoMs else Double.NaN
        val battery = if (batteryStartPct >= 0 && batteryEndPct >= 0) "$batteryStartPct->$batteryEndPct" else "?"
        return "SESSION METRICS durS=${(nowMs - startMs) / 1000} transport=$transport frames=$framesSent " +
            "avgFps=${num(avgFps)} minFps=${num(minFps)} maxVideoWriteMs=$maxVideoWriteMs " +
            "framingLost=$framingLost framingRecovered=$framingRecovered recoveredUnder1s=$recoveredUnder1s videoStalls=$videoStalls " +
            "thermalMax=$thermalMax batteryPct=$battery cpuPct=${ProcessCpu.usage(cpuStart, cpuEnd, nowMs - startMs)} why=\"${reason.replace('"', '\'')}\""
    }

    /** Western digits whatever the phone's locale: the log is parsed by tools (an Arabic locale printed ٢٣٫٩). */
    private fun num(v: Double) = if (v.isNaN()) "?" else String.format(Locale.ROOT, "%.1f", v)

    companion object {
        const val WINDOW_MS = 5_000L
    }
}
