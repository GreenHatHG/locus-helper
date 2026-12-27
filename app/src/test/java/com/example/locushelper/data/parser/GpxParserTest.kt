package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.StringReader
import java.time.Instant

class GpxParserTest {

    private fun parse(gpx: String) = GpxParser("test.gpx").parse(StringReader(gpx))

    @Test
    fun `parses waypoints route and track into IR`() {
        val file = parse(
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="t" xmlns="http://www.topografix.com/GPX/1/1">
              <wpt lat="25.0330" lon="121.5654"><ele>9.0</ele><time>2024-01-01T08:00:00Z</time>
                <name>起点</name><desc>start here</desc></wpt>
              <rte><name>路线A</name><rtept lat="25.0" lon="121.0"><ele>1.0</ele></rtept>
                <rtept lat="25.1" lon="121.1"/></rte>
              <trk><name>轨迹A</name>
                <trkseg><trkpt lat="1.0" lon="2.0"><ele>10.0</ele></trkpt></trkseg>
                <trkseg><trkpt lat="3.0" lon="4.0"/><trkpt lat="5.0" lon="6.0"/></trkseg>
              </trk>
            </gpx>
            """.trimIndent(),
        )

        assertEquals(listOf("起点", "路线A", "轨迹A"), file.objects.map { it.name })
        val wpt = file.objects[0] as GeoObject.Waypoint
        assertEquals(25.0330, wpt.point.lat, 1e-9)
        assertEquals(9.0, wpt.point.ele!!, 1e-9)
        assertEquals(Instant.parse("2024-01-01T08:00:00Z"), wpt.point.time)
        assertEquals("start here", wpt.point.desc)

        val rte = file.objects[1] as GeoObject.Route
        assertEquals(2, rte.points.size)
        assertEquals(1.0, rte.points[0].ele!!, 1e-9)
        assertNull(rte.points[1].ele)

        val trk = file.objects[2] as GeoObject.Track
        assertEquals(2, trk.segments.size)
        assertEquals(1, trk.segments[0].points.size)
        assertEquals(2, trk.segments[1].points.size)
    }

    @Test
    fun `trkpt and rtept are not treated as waypoints`() {
        val file = parse(
            """
            <gpx xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkseg><trkpt lat="1.0" lon="2.0"/></trkseg></trk>
              <rte><rtept lat="3.0" lon="4.0"/></rte>
            </gpx>
            """.trimIndent(),
        )
        assertEquals(2, file.objects.size)
        assertTrue(file.objects[0] is GeoObject.Track)
        assertTrue(file.objects[1] is GeoObject.Route)
    }

    @Test
    fun `unknown top-level element becomes warning, not an object`() {
        val file = parse(
            """
            <gpx xmlns="http://www.topografix.com/GPX/1/1">
              <author><name>someone</name></author>
              <wpt lat="1.0" lon="2.0"><name>p</name></wpt>
            </gpx>
            """.trimIndent(),
        )
        assertEquals(1, file.objects.size)
        assertTrue(file.warnings.any { it.contains("author") })
    }

    @Test
    fun `trkpt directly under trk is kept as implicit segment with warning`() {
        val file = parse(
            """
            <gpx xmlns="http://www.topografix.com/GPX/1/1">
              <trk><trkpt lat="1.0" lon="2.0"/><trkpt lat="3.0" lon="4.0"/></trk>
            </gpx>
            """.trimIndent(),
        )
        val trk = file.objects.single() as GeoObject.Track
        assertEquals(1, trk.segments.size)
        assertEquals(2, trk.segments[0].points.size)
        assertTrue(file.warnings.any { it.contains("implicit segment") })
    }

    @Test
    fun `bad latitude throws ParseException with line number`() {
        val gpx = "<gpx xmlns=\"http://www.topografix.com/GPX/1/1\">\n" +
            "  <wpt lat=\"abc\" lon=\"2.0\"/>\n</gpx>"
        val e = runCatching { parse(gpx) }.exceptionOrNull()
        assertTrue("expected ParseException, got $e", e is ParseException)
        assertEquals(2, (e as ParseException).lineNumber)
    }

    @Test
    fun `non-numeric elevation and bad time become warnings with null fields`() {
        val file = parse(
            """
            <gpx xmlns="http://www.topografix.com/GPX/1/1">
              <wpt lat="1.0" lon="2.0"><ele>high</ele><time>yesterday</time></wpt>
            </gpx>
            """.trimIndent(),
        )
        val wpt = file.objects.single() as GeoObject.Waypoint
        assertNull(wpt.point.ele)
        assertNull(wpt.point.time)
        assertEquals(2, file.warnings.size)
    }

    @Test
    fun `non-gpx root throws ParseException`() {
        val e = runCatching { parse("<kml/>") }.exceptionOrNull()
        assertTrue(e is ParseException)
        assertTrue((e as ParseException).message!!.contains("not a GPX"))
    }

    @Test
    fun `gpx 1_0 without namespace still parses`() {
        val file = parse(
            """
            <gpx version="1.0" creator="t">
              <wpt lat="1.0" lon="2.0"><name>old</name></wpt>
            </gpx>
            """.trimIndent(),
        )
        assertEquals("old", file.objects.single().name)
    }
}
