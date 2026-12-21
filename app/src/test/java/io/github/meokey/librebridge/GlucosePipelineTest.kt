package io.github.meokey.librebridge

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlucosePipelineTest {

    private val zone: ZoneId = ZoneId.of("America/Toronto")
    private val now: Instant = Instant.parse("2026-12-19T20:07:00Z") // 15:07 EST

    @Test
    fun `mock csv parses through the field mapping into 4 points`() {
        val points = MockData.points(now, zone, java.util.Locale.US)
        assertEquals(4, points.size)
        // Aligned down to a 15-minute boundary, ending ~15 min before now.
        assertEquals(Instant.parse("2026-12-19T19:45:00Z"), points.last().time)
        assertEquals(Instant.parse("2026-12-19T19:00:00Z"), points.first().time)
        val gaps = points.zipWithNext { a, b -> b.time.epochSecond - a.time.epochSecond }
        assertTrue(gaps.all { it == 900L })
    }

    @Test
    fun `mock values are obviously fake but within Health Connect range`() {
        val points = MockData.points(now, zone, java.util.Locale.US)
        assertEquals(
            listOf(888.0, 777.0, 666.0),
            points.map { it.mgPerDl }.distinct(),
        )
        // 999 would exceed the 50 mmol/L (~900 mg/dL) cap and poison the batch.
        assertTrue(points.all { it.mgPerDl <= GlucosePipeline.MAX_MG_PER_DL })
    }

    @Test
    fun `mock ids and attribution can never collide with real data`() {
        val csv = MockData.buildCsv(now, zone, java.util.Locale.US)
        val mock = LibreViewCsv.parse(csv, zone, now, GlucosePipeline.Origin.MOCK).points
        val real = LibreViewCsv.parse(csv, zone, now, GlucosePipeline.Origin.LIBRE_CSV).points
        assertTrue(mock.all { it.clientRecordId.startsWith("mock:") })
        assertTrue(real.all { it.clientRecordId.startsWith("libre3:") })
        assertTrue(mock.map { it.clientRecordId }.intersect(real.map { it.clientRecordId }.toSet()).isEmpty())
        assertTrue(mock.all { it.deviceManufacturer == "LibreBridge" && it.deviceModel == "mock" })
        assertTrue(real.all { it.deviceManufacturer == "Abbott" && it.deviceModel == "FreeStyle Libre 3" })
    }

    @Test
    fun `zone offset comes from the device-local csv timestamp`() {
        val points = MockData.points(now, zone, java.util.Locale.US)
        assertTrue(points.all { it.zoneOffset == ZoneOffset.ofHours(-5) }) // EST in December
    }

    @Test
    fun `repeated import is idempotent`() {
        val a = MockData.points(now, zone, java.util.Locale.US)
        val b = MockData.points(now.plusSeconds(300), zone, java.util.Locale.US)
        assertEquals(a, b)
    }

    @Test
    fun `delete ids cover imported mock points and only the mock prefix`() {
        val points = MockData.points(now, zone, java.util.Locale.US)
        val ids = GlucosePipeline.deleteIds("mock", now.epochSecond)
        assertTrue(ids.all { it.startsWith("mock:") })
        assertTrue(ids.containsAll(points.map { it.clientRecordId }))
        // No overlap with real or legacy-synthetic id spaces.
        val realIds = GlucosePipeline.deleteIds("libre3", now.epochSecond).toSet()
        val legacyIds = GlucosePipeline.deleteIds("synthetic", now.epochSecond).toSet()
        assertTrue(ids.intersect(realIds).isEmpty())
        assertTrue(ids.intersect(legacyIds).isEmpty())
    }

    @Test
    fun `invalid entries are dropped, valid ones kept`() {
        val json = """
            {"data":{"graphData":[
              {"FactoryTimestamp":"12/19/2026 7:45:00 PM","Timestamp":"12/19/2026 2:45:00 PM","ValueInMgPerDl":120},
              {"FactoryTimestamp":"12/19/2026 8:30:00 PM","Timestamp":"12/19/2026 3:30:00 PM","ValueInMgPerDl":120},
              {"FactoryTimestamp":"12/19/2026 7:30:00 PM","Timestamp":"12/19/2026 2:30:00 PM","ValueInMgPerDl":0},
              {"FactoryTimestamp":"12/19/2026 7:15:00 PM","Timestamp":"12/19/2026 2:15:00 PM","ValueInMgPerDl":999},
              {"FactoryTimestamp":"not-a-time","Timestamp":"12/19/2026 2:00:00 PM","ValueInMgPerDl":120},
              {"Timestamp":"12/19/2026 1:45:00 PM","ValueInMgPerDl":120}
            ]}}
        """.trimIndent()
        val points = GlucosePipeline.parseAndMap(json, GlucosePipeline.Origin.LIBRE, now)
        // Only the first entry survives: future, LO sentinel, over-range,
        // unparseable, and missing-field entries are all dropped.
        assertEquals(1, points.size)
        assertEquals(120.0, points.single().mgPerDl, 0.0)
        assertEquals(Instant.parse("2026-12-19T19:45:00Z"), points.single().time)
        assertEquals(ZoneOffset.ofHours(-5), points.single().zoneOffset)
    }

    @Test
    fun `empty or malformed payload yields no points`() {
        assertTrue(GlucosePipeline.parseAndMap("{}", GlucosePipeline.Origin.MOCK, now).isEmpty())
        assertTrue(
            GlucosePipeline.parseAndMap(
                """{"data":{"graphData":[]}}""", GlucosePipeline.Origin.MOCK, now,
            ).isEmpty(),
        )
    }

    @Test
    fun `batches respect the 1000 record cap`() {
        val items = (1..2500).toList()
        val batches = GlucosePipeline.batches(items)
        assertEquals(listOf(1000, 1000, 500), batches.map { it.size })
        assertEquals(items, batches.flatten())
    }
}
