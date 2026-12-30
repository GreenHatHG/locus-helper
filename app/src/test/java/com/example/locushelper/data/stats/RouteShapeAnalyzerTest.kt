package com.example.locushelper.data.stats

import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic geometry tests. Grid near (22.88, 108.26): 0.001° lat ~ 111 m,
 * 0.001° lon ~ 103 m at this latitude.
 */
class RouteShapeAnalyzerTest {

    private fun pts(vararg coords: Pair<Double, Double>) =
        coords.map { (latOff, lonOff) -> GeoPoint(22.88 + latOff, 108.26 + lonOff) }

    private fun track(points: List<GeoPoint>) = GeoObject.Track(
        name = "t",
        segments = listOf(TrackSegment(points)),
    )

    /** 1 km square back to the start point. */
    private val squareLoop = pts(
        0.0 to 0.0, 0.0 to 0.01, 0.01 to 0.01, 0.01 to 0.0, 0.0 to 0.0,
    )

    /** ~2.2 km out, ~2.2 km back along the same line. */
    private val outAndBack = pts(0.0 to 0.0, 0.02 to 0.0, 0.0 to 0.0)

    /** ~4.4 km straight line, far-apart endpoints. */
    private val straightThrough = pts(0.0 to 0.0, 0.04 to 0.0)

    @Test
    fun `closed path with no retracing is a loop`() {
        val result = RouteShapeAnalyzer.analyze(listOf(track(squareLoop)))!!
        assertEquals(RouteShape.LOOP, result.shape)
        assertEquals("环线", RouteShapeAnalyzer.displayLabel(result))
        assertTrue(result.reverseOverlapRatio < RouteShapeAnalyzer.OVERLAP_LOOP_MAX)
    }

    @Test
    fun `retraced path is out and back even though endpoints coincide`() {
        val result = RouteShapeAnalyzer.analyze(listOf(track(outAndBack)))!!
        assertEquals(RouteShape.OUT_AND_BACK, result.shape)
        assertEquals("往返", RouteShapeAnalyzer.displayLabel(result))
        assertTrue(result.reverseOverlapRatio >= RouteShapeAnalyzer.OVERLAP_OUTBACK_MIN)
    }

    @Test
    fun `straight line with far endpoints is a through`() {
        val result = RouteShapeAnalyzer.analyze(listOf(track(straightThrough)))!!
        assertEquals(RouteShape.THROUGH, result.shape)
        assertEquals("穿越", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `real-scale through like 南宁红房子 is not a loop`() {
        // ~25 km wandering path whose endpoints stay ~2 km apart (measured from the
        // actual KMZ: D=2092 m, L=25.7 km). Layer 1 alone must decide through.
        val wander = buildList {
            var lat = 0.0
            var lon = 0.0
            var step = 0.0
            for (i in 0 until 220) {
                add(lat to lon)
                step += 0.0004
                when (i % 4) {
                    0 -> lat += step; 1 -> lon += step; 2 -> lat -= step * 0.9; else -> lon -= step * 0.9
                }
            }
        }
        val result = RouteShapeAnalyzer.analyze(listOf(track(pts(*wander.toTypedArray()))))!!
        assertEquals(RouteShape.THROUGH, result.shape)
        assertTrue(result.closureGapMeters > RouteShapeAnalyzer.closureThreshold(result.pathLengthMeters))
    }

    @Test
    fun `lollipop with partial retracing is mixed and leans loop`() {
        // Out 2 km, back 1 km (1 km retraced), then a different path home -> O ~ 0.3.
        val lollipop = pts(
            0.0 to 0.0, 0.02 to 0.0, 0.01 to 0.0,
            0.01 to 0.01, 0.0 to 0.01, 0.0 to 0.0,
        )
        val result = RouteShapeAnalyzer.analyze(listOf(track(lollipop)))!!
        assertEquals(RouteShape.MIXED, result.shape)
        assertEquals("疑似环线", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `closed with heavy retracing leans out and back`() {
        // Out 2.2 km, back 1.3 km (retrace ~55% of L), different arc home.
        val lollipop = pts(
            0.0 to 0.0, 0.02 to 0.0, 0.008 to 0.0,
            0.008 to 0.002, 0.0 to 0.002, 0.0 to 0.0,
        )
        val result = RouteShapeAnalyzer.analyze(listOf(track(lollipop)))!!
        assertEquals(RouteShape.MIXED, result.shape)
        assertEquals("疑似往返", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `through with a repeated side trip stays through when overlap is high`() {
        // Up 2 km, back down (retrace), then off to the side -> endpoints far apart.
        val lollipop = pts(0.0 to 0.0, 0.02 to 0.0, 0.0 to 0.0, 0.0 to 0.02)
        val result = RouteShapeAnalyzer.analyze(listOf(track(lollipop)))!!
        assertEquals(RouteShape.THROUGH, result.shape)
        assertEquals("穿越", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `unjoinable fragments are mixed, judged on the longest path`() {
        val group = listOf(
            track(squareLoop),
            track(pts(5.0 to 5.0, 5.02 to 5.0)), // far away, gap >> 200 m
        )
        val result = RouteShapeAnalyzer.analyze(group)!!
        assertEquals(RouteShape.MIXED, result.shape)
        assertTrue(result.isFragmented)
        // The longest fragment itself closes, so the label leans loop.
        assertEquals("疑似环线", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `segments with a small gap are joined into one path`() {
        val gapped = listOf(
            track(pts(0.0 to 0.0, 0.02 to 0.0)),
            track(pts(0.0201 to 0.0, 0.0 to 0.0)), // ~11 m gap, retraces the line back
        )
        val result = RouteShapeAnalyzer.analyze(gapped)!!
        assertEquals(RouteShape.OUT_AND_BACK, result.shape)
        assertTrue(!result.isFragmented)
    }

    @Test
    fun `route objects are analyzed like tracks`() {
        val route = GeoObject.Route(name = "r", points = squareLoop)
        assertEquals(RouteShape.LOOP, RouteShapeAnalyzer.analyze(listOf(route))!!.shape)
    }

    @Test
    fun `long route with small relative gap is quasi closed, shown as 疑似环线`() {
        // 南宁红房子 scale: L ~ 25 km, endpoints ~2 km apart (8%), route passes
        // within ~1 km of the start shortly after departure then never returns.
        val quasi = pts(
            0.0 to 0.0, 0.0 to 0.07, 0.04 to 0.07,
            0.04 to 0.01, 0.0085 to 0.01, 0.0 to 0.020,
        )
        val result = RouteShapeAnalyzer.analyze(listOf(track(quasi)))!!
        assertEquals(RouteShape.QUASI_CLOSED, result.shape)
        assertEquals("疑似环线", RouteShapeAnalyzer.displayLabel(result))
        assertTrue(result.closureGapMeters > RouteShapeAnalyzer.closureThreshold(result.pathLengthMeters))
    }

    @Test
    fun `quasi closed with heavy retracing leans out and back`() {
        // Out 2.2 km, back but stop ~330 m short of the start: gap is small relative
        // to L (quasi) but 90% retraced -> the label must follow the overlap evidence.
        val truncated = pts(0.0 to 0.0, 0.02 to 0.0, 0.003 to 0.0)
        val result = RouteShapeAnalyzer.analyze(listOf(track(truncated)))!!
        assertEquals(RouteShape.QUASI_CLOSED, result.shape)
        assertEquals("疑似往返", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `gap above the 3 km absolute cap stays through even when relatively small`() {
        // L ~ 50 km, D ~ 4 km (8%): relative test passes but absolute cap wins.
        val capped = pts(0.0 to 0.0, 0.207 to 0.0, 0.207 to 0.039, 0.0 to 0.039)
        val result = RouteShapeAnalyzer.analyze(listOf(track(capped)))!!
        assertEquals(RouteShape.THROUGH, result.shape)
        assertEquals("穿越", RouteShapeAnalyzer.displayLabel(result))
    }

    @Test
    fun `no line data yields null`() {
        assertNull(RouteShapeAnalyzer.analyze(emptyList()))
        val wpt = GeoObject.Waypoint(GeoPoint(22.88, 108.26, name = "p"))
        assertNull(RouteShapeAnalyzer.analyze(listOf(wpt)))
    }

    @Test
    fun `two point line is a through, not a crash`() {
        val result = RouteShapeAnalyzer.analyze(listOf(track(pts(0.0 to 0.0, 0.01 to 0.0))))
        assertNotNull(result)
        assertEquals(RouteShape.THROUGH, result!!.shape)
    }
}
