package com.headswap.desk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CarTelemetryTest {

    @Before
    fun reset() {
        CarTelemetry.reset()
        CarTelemetry.onGearChanged = null
    }

    private fun gps(lat: Int = 39_906_000, lon: Int = 116_397_000, speed: Int = 42, heading: Int = 90_000,
                    used: Int? = 9, visible: Int? = 14) =
        PbWriter().int32(1, 1).int32(2, 30).int32(3, lat).int32(4, lon).int32(5, 50)
            .int32(6, speed).int32(7, heading)
            .apply { used?.let { int32(18, it) }; visible?.let { int32(19, it) } }
            .int32(25, 1_700_000_000)
            .toByteArray()

    @Test
    fun parsesBaiduGps() {
        val g = CarTelemetry.onGps(gps(), nowMs = 1_000L)!!
        assertEquals(39_906_000, g.rawLatitude)
        assertEquals(116_397_000, g.rawLongitude)
        assertEquals(42L, g.speedRaw)
        assertEquals(90_000L, g.headingRaw)
        assertEquals(9, g.satellitesUsed)
        assertEquals(14, g.satellitesVisible)
        assertEquals(1_700_000_000L, g.deviceTimestampRaw)
        assertEquals(g, CarTelemetry.gps)
        assertEquals(1L, CarTelemetry.gpsFrames.get())
    }

    @Test
    fun keepsNegativeCoordinates() {
        val g = CarTelemetry.onGps(gps(lat = -33_868_000, lon = -151_209_000), 0L)!!
        assertEquals(-33_868_000, g.rawLatitude)
        assertEquals(-151_209_000, g.rawLongitude)
    }

    @Test
    fun rejectsGpsWithoutRequiredFields() {
        val noHeading = PbWriter().int32(3, 1).int32(4, 2).int32(6, 3).toByteArray()
        assertNull(CarTelemetry.onGps(noHeading, 0L))
        assertNull(CarTelemetry.onGps(ByteArray(0), 0L))
        assertNull(CarTelemetry.onGps(ByteArray(CarTelemetry.MAX_GPS_BYTES + 1) { 8 }, 0L))
        assertNull(CarTelemetry.onGps(byteArrayOf(0x1F, 0x00), 0L)) // unknown wire type
        assertNull(CarTelemetry.gps)
        assertEquals(4L, CarTelemetry.rejectedFrames.get())
    }

    @Test
    fun outOfRangeOptionalValuesAreDropped() {
        val g = CarTelemetry.onGps(gps(speed = 200_000, heading = 400_000, used = 300, visible = null), 0L)!!
        assertNull(g.speedRaw)
        assertNull(g.headingRaw)
        assertNull(g.satellitesUsed)
        assertNull(g.satellitesVisible)
    }

    @Test
    fun parsesSpeed() {
        assertEquals(87L, CarTelemetry.onSpeed(PbWriter().int32(1, 87).int32(2, 123).toByteArray(), 5L))
        assertEquals(87L, CarTelemetry.speedRaw)
        assertEquals(5L, CarTelemetry.speedAtMs)
        assertEquals(0L, CarTelemetry.onSpeed(PbWriter().int32(1, 0).toByteArray(), 6L))
    }

    @Test
    fun rejectsMalformedSpeed() {
        assertNull(CarTelemetry.onSpeed(PbWriter().int32(2, 5).toByteArray(), 0L))               // no speed
        assertNull(CarTelemetry.onSpeed(PbWriter().int32(1, 5).int32(1, 6).toByteArray(), 0L))  // duplicate
        assertNull(CarTelemetry.onSpeed(PbWriter().int32(1, 5).int32(3, 1).toByteArray(), 0L))  // unknown field
        assertNull(CarTelemetry.onSpeed(PbWriter().string(1, "5").toByteArray(), 0L))           // wrong wire type
        assertNull(CarTelemetry.onSpeed(PbWriter().int32(1, -1).toByteArray(), 0L))             // negative
        assertNull(CarTelemetry.speedRaw)
    }

    @Test
    fun gearReportsOnlyChanges() {
        val seen = ArrayList<CarTelemetry.Gear>()
        CarTelemetry.onGearChanged = { seen += it }
        val reverse = PbWriter().int32(1, 5).toByteArray()
        assertEquals(CarTelemetry.Gear.REVERSE, CarTelemetry.onGear(reverse))
        assertNull(CarTelemetry.onGear(reverse))
        assertEquals(CarTelemetry.Gear.PARK, CarTelemetry.onGear(PbWriter().int32(1, 2).toByteArray()))
        assertNull(CarTelemetry.onGear(PbWriter().int32(1, 9).toByteArray()))
        assertEquals(listOf(CarTelemetry.Gear.REVERSE, CarTelemetry.Gear.PARK), seen)
        assertEquals(CarTelemetry.Gear.PARK, CarTelemetry.gear)
        assertEquals(1L, CarTelemetry.rejectedFrames.get())
    }

    @Test
    fun summaryHasNoCoordinates() {
        assertNull(CarTelemetry.summary())
        CarTelemetry.onGps(gps(), 0L)
        CarTelemetry.onSpeed(PbWriter().int32(1, 60).toByteArray(), 0L)
        CarTelemetry.onGear(PbWriter().int32(1, 3).toByteArray())
        val line = CarTelemetry.summary()!!
        assertEquals("передача D, скорость 60, GPS (9 спутн.)", line)
        assertTrue(!line.contains("39906000") && !line.contains("116397000"))
        CarLifeState.resetSession()
        assertNull(CarTelemetry.summary())
    }

    @Test
    fun newMessagesHaveNamesAndGearSchema() {
        assertEquals("HU_GEAR_INFO", Msg.name(Msg.HU_GEAR_INFO))
        assertEquals("MD_MANUAL_DISCONNECT", Msg.name(Msg.MD_MANUAL_DISCONNECT))
        assertEquals("VEHICLE_BACKGROUND", Msg.name(Msg.VEHICLE_BACKGROUND))
        assertEquals("PAUSE_MEDIA", Msg.name(Msg.PAUSE_MEDIA))
        assertNotNull(Schemas.byType[Msg.HU_GEAR_INFO])
        // Service ids carry the channel in the high 16 bits; 0x8000 marks messages from the head unit.
        for (t in listOf(Msg.HU_GEAR_INFO, Msg.CAR_GPS, Msg.CAR_VELOCITY, Msg.PAUSE_MEDIA, Msg.VEHICLE_BACKGROUND)) {
            assertEquals(Ch.CMD, t ushr 16)
            assertEquals(0x8000, t and 0x8000)
        }
        assertEquals(0, Msg.MD_MANUAL_DISCONNECT and 0x8000)
    }
}
