/*
 * Field layouts and validation adapted from FT (Copyright 2026 OneAboveAll1964, https://github.com/OneAboveAll1964),
 * revision 9a01b9e, licensed under the Apache License, Version 2.0. See FT-LICENSE.txt and FT-NOTICE.txt.
 */
package com.headswap.desk

import java.util.concurrent.atomic.AtomicLong

/**
 * Vehicle data that the head unit streams over the CarLife CMD channel: GPS (`CAR_GPS`), speed (`CAR_VELOCITY`)
 * and gear (`HU_GEAR_INFO`). Field layouts follow Baidu's CarlifeCarGpsProto, CarlifeCarSpeedProto and
 * CarlifeGearInfo, as used by FT.
 *
 * Coordinates stay raw int32 values: their scale and datum are OEM-specific and cannot be inferred from the
 * protobuf descriptor alone. Nothing here is written to logs or files, because a car position is personal data.
 */
object CarTelemetry {
    /** One validated `CarlifeCarGpsProto` sample. */
    data class Gps(
        val rawLatitude: Int,
        val rawLongitude: Int,
        val speedRaw: Long?,
        val headingRaw: Long?,
        val satellitesUsed: Int?,
        val satellitesVisible: Int?,
        val deviceTimestampRaw: Long?,
        val receivedAtMs: Long,
    )

    /** Gear codes of CarlifeGearInfo.gear. */
    enum class Gear(val code: Int, val label: String) {
        NEUTRAL(1, "N"), PARK(2, "P"), DRIVE(3, "D"), LOW(4, "L"), REVERSE(5, "R");

        companion object {
            fun of(code: Int): Gear? = entries.firstOrNull { it.code == code }
        }
    }

    const val MAX_GPS_BYTES = 512
    const val MAX_SPEED_BYTES = 64
    private const val MAX_SPEED = 100_000L
    private const val MAX_HEADING = 360_000L

    @Volatile var gps: Gps? = null
        private set
    @Volatile var speedRaw: Long? = null
        private set
    @Volatile var speedAtMs: Long = 0L
        private set
    @Volatile var gear: Gear? = null
        private set

    val gpsFrames = AtomicLong()
    val speedFrames = AtomicLong()
    val gearFrames = AtomicLong()
    val rejectedFrames = AtomicLong()

    /** Notified on the session reader thread when the reported gear actually changes. */
    @Volatile var onGearChanged: ((Gear) -> Unit)? = null

    fun reset() {
        gps = null
        speedRaw = null
        speedAtMs = 0L
        gear = null
        gpsFrames.set(0)
        speedFrames.set(0)
        gearFrames.set(0)
        rejectedFrames.set(0)
    }

    /** Parses `CarlifeCarGpsProto`. Required: latitude (3), longitude (4), speed (6), heading (7). */
    fun onGps(payload: ByteArray, nowMs: Long): Gps? {
        gpsFrames.incrementAndGet()
        val parsed = parseGps(payload, nowMs) ?: return reject()
        gps = parsed
        return parsed
    }

    /** Parses `CarlifeCarSpeedProto`: field 1 speed, field 2 timestamp; anything else is rejected. */
    fun onSpeed(payload: ByteArray, nowMs: Long): Long? {
        speedFrames.incrementAndGet()
        val speed = parseSpeed(payload) ?: return reject()
        speedRaw = speed
        speedAtMs = nowMs
        return speed
    }

    /** Parses `CarlifeGearInfo`. Returns the gear when it changed, null when unchanged or invalid. */
    fun onGear(payload: ByteArray): Gear? {
        gearFrames.incrementAndGet()
        val g = parseGear(payload) ?: return reject()
        if (g == gear) return null
        gear = g
        onGearChanged?.let { listener -> runCatching { listener(g) }.onFailure { AppLog.e("CarTelemetry gear listener", it) } }
        return g
    }

    internal fun parseGps(payload: ByteArray, nowMs: Long): Gps? {
        if (payload.isEmpty() || payload.size > MAX_GPS_BYTES) return null
        val f = PbReader.parse(payload) ?: return null
        val lat = varint(f, 3) ?: return null
        val lon = varint(f, 4) ?: return null
        val speed = varint(f, 6) ?: return null
        val heading = varint(f, 7) ?: return null
        return Gps(
            rawLatitude = lat.toInt(),
            rawLongitude = lon.toInt(),
            speedRaw = speed.takeIf { it in 0..MAX_SPEED },
            headingRaw = heading.takeIf { it in 0..MAX_HEADING },
            satellitesUsed = varint(f, 18)?.takeIf { it in 0..255L }?.toInt(),
            satellitesVisible = varint(f, 19)?.takeIf { it in 0..255L }?.toInt(),
            deviceTimestampRaw = varint(f, 25)?.takeIf { it > 0L },
            receivedAtMs = nowMs,
        )
    }

    internal fun parseSpeed(payload: ByteArray): Long? {
        if (payload.isEmpty() || payload.size > MAX_SPEED_BYTES) return null
        val f = PbReader.parse(payload) ?: return null
        if (f.any { (it.number != 1 && it.number != 2) || it.wire != 0 }) return null
        if (f.count { it.number == 1 } != 1 || f.count { it.number == 2 } > 1) return null
        return varint(f, 1)?.takeIf { it in 0..MAX_SPEED }
    }

    internal fun parseGear(payload: ByteArray): Gear? {
        if (payload.isEmpty() || payload.size > MAX_SPEED_BYTES) return null
        val f = PbReader.parse(payload) ?: return null
        val code = varint(f, 1) ?: return null
        return Gear.of(code.toInt())
    }

    /** One status line without coordinates; null when the head unit sent no vehicle data this session. */
    fun summary(): String? {
        val parts = ArrayList<String>(4)
        gear?.let { parts += "передача ${it.label}" }
        speedRaw?.let { parts += "скорость $it" }
        gps?.let { g ->
            parts += "GPS" + (g.satellitesUsed?.let { " ($it спутн.)" } ?: "")
        }
        if (parts.isEmpty()) return null
        return parts.joinToString(", ")
    }

    private fun varint(f: List<PbField>, number: Int): Long? =
        f.firstOrNull { it.number == number && it.wire == 0 }?.num

    private fun <T> reject(): T? {
        rejectedFrames.incrementAndGet()
        return null
    }
}
