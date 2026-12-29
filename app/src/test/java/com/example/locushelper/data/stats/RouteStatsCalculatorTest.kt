package com.example.locushelper.data.stats

import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RouteStatsCalculatorTest {

    /** Two points ~1112 m apart (0.01° latitude). */
    private val pair = listOf(
        GeoPoint(lat = 22.88, lon = 108.26),
        GeoPoint(lat = 22.89, lon = 108.26),
    )

    @Test
    fun `distance sums haversine over consecutive points`() {
        val stats = RouteStatsCalculator.calculate(
            listOf(GeoObject.Track(name = "t", segments = listOf(TrackSegment(pair)))),
        )
        assertEquals(1112.0, stats.distanceMeters!!, 5.0)
    }

    @Test
    fun `duration is last minus first timestamp per segment, summed over lines`() {
        val t0 = Instant.parse("2026-01-01T08:00:00Z")
        val track = GeoObject.Track(
            name = "t",
            segments = listOf(
                TrackSegment(
                    listOf(
                        GeoPoint(22.0, 108.0, time = t0),
                        GeoPoint(22.01, 108.0, time = t0.plusSeconds(3600)),
                    ),
                ),
            ),
        )
        val route = GeoObject.Route(
            name = "r",
            points = listOf(
                GeoPoint(23.0, 108.0, time = t0),
                GeoPoint(23.01, 108.0, time = t0.plusSeconds(60)),
            ),
        )
        val stats = RouteStatsCalculator.calculate(listOf(track, route))
        assertEquals(3660L, stats.durationSeconds)
    }

    @Test
    fun `gain uses threshold - small jitter ignored, real climbs counted from valley`() {
        // 100 -> 102 (noise, ignored) -> 99 (valley) -> 130 (climb 31) -> 129 (below, ignored)
        val eles = listOf(100.0, 102.0, 99.0, 130.0, 129.0)
        val points = eles.mapIndexed { i, ele -> GeoPoint(22.0 + i * 0.001, 108.0, ele = ele) }
        val stats = RouteStatsCalculator.calculate(
            listOf(GeoObject.Track(name = "t", segments = listOf(TrackSegment(points)))),
        )
        assertEquals(31.0, stats.elevationGainMeters!!, 0.01)
    }

    @Test
    fun `loss mirrors gain - counted from ridge, jitter ignored`() {
        // 500 -> 470 (down 30) -> 472 (small rise, ridge anchor) -> 430 (down 42) -> 431 (noise)
        val eles = listOf(500.0, 470.0, 472.0, 430.0, 431.0)
        val points = eles.mapIndexed { i, ele -> GeoPoint(22.0 + i * 0.001, 108.0, ele = ele) }
        val stats = RouteStatsCalculator.calculate(
            listOf(GeoObject.Track(name = "t", segments = listOf(TrackSegment(points)))),
        )
        assertEquals(72.0, stats.elevationLossMeters!!, 0.01)
        assertEquals(0.0, stats.elevationGainMeters ?: 0.0, 0.01)
    }

    @Test
    fun `missing time or ele yields null fields`() {
        val stats = RouteStatsCalculator.calculate(
            listOf(GeoObject.Track(name = "t", segments = listOf(TrackSegment(pair)))),
        )
        assertNull(stats.durationSeconds)
        assertNull(stats.elevationGainMeters)
        assertNull(stats.elevationLossMeters)
    }

    @Test
    fun `waypoint-only group has no stats`() {
        val stats = RouteStatsCalculator.calculate(
            listOf(GeoObject.Waypoint(GeoPoint(22.0, 108.0))),
        )
        assertNull(stats.distanceMeters)
        assertNull(stats.durationSeconds)
        assertNull(stats.elevationGainMeters)
    }

    @Test
    fun `formatting - meters under 1 km, km above, duration in Chinese units`() {
        assertEquals("850 m", RouteStatsCalculator.formatDistance(850.4))
        assertEquals("12.4 km", RouteStatsCalculator.formatDistance(12395.0))
        assertEquals("不足 1 分钟", RouteStatsCalculator.formatDuration(30))
        assertEquals("38分钟", RouteStatsCalculator.formatDuration(38 * 60 + 20))
        assertEquals("4小时47分", RouteStatsCalculator.formatDuration(4 * 3600 + 47 * 60))
        assertEquals("4小时", RouteStatsCalculator.formatDuration(4 * 3600))
    }
}
