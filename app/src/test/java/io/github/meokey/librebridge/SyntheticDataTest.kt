package io.github.meokey.librebridge

import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyntheticDataTest {

    private val zone: ZoneId = ZoneId.of("America/Toronto")
    private val now: Instant = Instant.parse("2026-12-19T15:07:00Z") // 10:07 EST

    @Test
    fun `synthetic 3h is 12 points ending about 15 minutes ago`() {
        val points = SyntheticData.syntheticLast3Hours(now, zone)
        assertEquals(12, points.size)
        // Aligned down to a 15-minute boundary, ~15 min before now.
        assertEquals(Instant.parse("2026-12-19T14:45:00Z"), points.last().time)
        assertEquals(Instant.parse("2026-12-19T12:00:00Z"), points.first().time)
        val gaps = points.zipWithNext { a, b -> b.time.epochSecond - a.time.epochSecond }
        assertTrue(gaps.all { it == 900L })
    }

    @Test
    fun `values are plausible and deterministic`() {
        val a = SyntheticData.syntheticLast3Hours(now, zone)
        val b = SyntheticData.syntheticLast3Hours(now.plusSeconds(300), zone)
        assertTrue(a.all { it.mgPerDl in 90.0..180.0 })
        // Same aligned window within the quarter hour: identical points and
        // ids, so a second tap upserts instead of duplicating.
        assertEquals(a, b)
        assertEquals(a.map { it.clientRecordId }, b.map { it.clientRecordId })
        assertEquals(12, a.map { it.clientRecordId }.toSet().size)
    }

    @Test
    fun `zone offset is the offset at measurement time`() {
        val points = SyntheticData.syntheticLast3Hours(now, zone)
        assertTrue(points.all { it.zoneOffset == ZoneOffset.ofHours(-5) }) // EST in December
    }

    @Test
    fun `filter drops future and out-of-range points`() {
        val base = SyntheticData.Point(now, ZoneOffset.UTC, 120.0)
        val points = listOf(
            base,
            base.copy(time = now.plusSeconds(60)), // future
            base.copy(mgPerDl = 0.0), // LO sentinel
            base.copy(mgPerDl = 901.0), // above Health Connect range
            base.copy(mgPerDl = 900.0), // boundary, kept
        )
        val kept = SyntheticData.filterValid(points, now)
        assertEquals(listOf(120.0, 900.0), kept.map { it.mgPerDl })
    }

    @Test
    fun `batches respect the 1000 record cap`() {
        val items = (1..2500).toList()
        val batches = SyntheticData.batches(items)
        assertEquals(listOf(1000, 1000, 500), batches.map { it.size })
        assertEquals(items, batches.flatten())
    }
}
