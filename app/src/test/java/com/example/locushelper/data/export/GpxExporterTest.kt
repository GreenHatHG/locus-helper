package com.example.locushelper.data.export

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import com.example.locushelper.data.parser.GpxParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.StringReader
import java.time.Instant

class GpxExporterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun roundTrip(file: GeoFile): GeoFile {
        val out = tmp.newFile("out.gpx")
        GpxExporter().export(file, out)
        return GpxParser(file.sourceName).parse(out.reader())
    }

    @Test
    fun `track with 2bulu id gets a native trk link`() {
        val source = GeoFile(
            sourceName = "test.gpx",
            objects = listOf(
                GeoObject.Track(
                    "轨迹A",
                    listOf(TrackSegment(listOf(GeoPoint(1.0, 2.0)))),
                    trackId = "76302064",
                ),
            ),
        )
        val out = tmp.newFile("out.gpx")
        GpxExporter().export(source, out)
        val text = out.reader().readText()

        assertTrue(text.contains(
            "<link href=\"OutdoorsAssistant.openDetail://type=2&amp;id=76302064\">"))
        assertTrue(text.contains("<text>打开两步路原始轨迹</text>"))
    }

    @Test
    fun `track without 2bulu id gets no link`() {
        val source = GeoFile(
            sourceName = "test.gpx",
            objects = listOf(
                GeoObject.Track("轨迹A", listOf(TrackSegment(listOf(GeoPoint(1.0, 2.0))))),
            ),
        )
        val out = tmp.newFile("out.gpx")
        GpxExporter().export(source, out)

        assertTrue(!out.reader().readText().contains("<link"))
    }

    @Test
    fun `exported file reparses to the same IR`() {
        val source = GeoFile(
            sourceName = "test.gpx",
            objects = listOf(
                GeoObject.Waypoint(
                    GeoPoint(25.0330, 121.5654, ele = 9.0, time = Instant.parse("2024-01-01T08:00:00Z"),
                        name = "起点", desc = "start <here> & now"),
                ),
                GeoObject.Route(
                    name = "路线A", desc = "planned",
                    points = listOf(
                        GeoPoint(25.0, 121.0, ele = 1.0, name = "r1"),
                        GeoPoint(25.1, 121.1),
                    ),
                ),
                GeoObject.Track(
                    name = "轨迹A",
                    segments = listOf(
                        TrackSegment(listOf(GeoPoint(1.0, 2.0, ele = 10.0, time = Instant.parse("2024-01-01T09:00:00Z")))),
                        TrackSegment(listOf(GeoPoint(3.0, 4.0), GeoPoint(5.0, 6.0))),
                    ),
                ),
            ),
        )

        val reparsed = roundTrip(source)

        assertEquals(source.objects.size, reparsed.objects.size)
        val wpt = reparsed.objects[0] as GeoObject.Waypoint
        assertEquals("起点", wpt.point.name)
        assertEquals("start <here> & now", wpt.point.desc)
        assertEquals(9.0, wpt.point.ele!!, 1e-9)
        assertEquals(Instant.parse("2024-01-01T08:00:00Z"), wpt.point.time)

        val rte = reparsed.objects[1] as GeoObject.Route
        assertEquals("planned", rte.desc)
        assertEquals(2, rte.points.size)
        assertEquals(1.0, rte.points[0].ele!!, 1e-9)
        assertNull(rte.points[1].name)

        val trk = reparsed.objects[2] as GeoObject.Track
        assertEquals(2, trk.segments.size)
        assertEquals(listOf(1.0, 3.0, 5.0), trk.segments.flatMap { s -> s.points.map { it.lat } })
        assertTrue(trk.segments[1].points.all { it.ele == null })
    }
}
