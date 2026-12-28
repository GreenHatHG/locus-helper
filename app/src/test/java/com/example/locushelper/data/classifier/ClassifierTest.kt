package com.example.locushelper.data.classifier

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassifierTest {

    // `source` is accepted (and ignored) so call sites can mirror the GeoFile they sit in.
    private fun wpt(name: String, folder: List<String> = emptyList(), source: String = "a.kml") =
        GeoObject.Waypoint(GeoPoint(1.0, 2.0, name = name), folderPath = folder)

    private fun track(name: String, folder: List<String> = emptyList(), source: String = "a.kml") =
        GeoObject.Track(name, listOf(TrackSegment(listOf(GeoPoint(1.0, 2.0)))), folderPath = folder)

    private fun file(
        vararg objects: GeoObject,
        source: String = "a.kml",
        documentName: String? = null,
    ) = GeoFile(source, objects.toList(), documentName = documentName)

    @Test
    fun `gpx track gets own group, waypoints unassigned`() {
        val c = Classifier().classify(
            listOf(
                file(track("轨迹A"), source = "a.gpx"),
                file(wpt("起点"), source = "a.gpx"),
            ),
        )

        assertEquals(1, c.groups.size)
        assertEquals("轨迹A", c.groups[0].name)
        assertEquals(0, c.groups[0].points.size)
        assertEquals(listOf("起点"), c.unassignedPoints.map { it.name })
    }

    @Test
    fun `2bulu style single line folder takes document name over generic folder name`() {
        val c = Classifier().classify(
            listOf(
                file(
                    track("轨迹片段1", folder = listOf("轨迹")),
                    track("轨迹片段2", folder = listOf("轨迹")),
                    documentName = "2025-12-18 07:31南宁红房子",
                    source = "2025-12-18 0731南宁红房子.kmz",
                ),
            ),
        )

        assertEquals(1, c.groups.size)
        assertEquals("2025-12-18 07:31南宁红房子", c.groups[0].name)
    }

    @Test
    fun `multiple line folders keep folder names even with document name`() {
        val c = Classifier().classify(
            listOf(
                file(
                    track("轨迹片段1", folder = listOf("北线")),
                    track("轨迹片段2", folder = listOf("南线")),
                    documentName = "西藏之旅",
                ),
            ),
        )

        assertEquals(2, c.groups.size)
        assertEquals(setOf("北线", "南线"), c.groups.map { it.name }.toSet())
    }

    @Test
    fun `kml folder groups line with its points`() {
        val c = Classifier().classify(
            listOf(
                file(
                    track("轨迹01", folder = listOf("北线", "轨迹01")),
                    wpt("起点", folder = listOf("北线", "轨迹01")),
                    wpt("营地", folder = listOf("北线", "轨迹01")),
                    track("轨迹02", folder = listOf("北线", "轨迹02")),
                ),
            ),
        )

        assertEquals(2, c.groups.size)
        val g1 = c.groups.first { it.name == "轨迹01" }
        assertEquals(listOf("起点", "营地"), g1.points.map { it.name })
        val g2 = c.groups.first { it.name == "轨迹02" }
        assertEquals(0, g2.points.size)
        assertTrue(c.unassignedPoints.isEmpty())
    }

    @Test
    fun `waypoint-only folder rolls up to nearest ancestor with a line`() {
        val c = Classifier().classify(
            listOf(
                file(
                    track("轨迹01", folder = listOf("北线", "轨迹01")),
                    wpt("补水点", folder = listOf("北线", "轨迹01", "补给")),
                ),
            ),
        )

        assertEquals(1, c.groups.size)
        assertEquals(listOf("补水点"), c.groups[0].points.map { it.name })
        assertTrue(c.unassignedPoints.isEmpty())
    }

    @Test
    fun `name matching attaches waypoint when no folder info`() {
        val c = Classifier().classify(
            listOf(
                file(
                    track("轨迹A"),
                    wpt("轨迹A-起点"),
                    wpt("无关点"),
                    source = "a.gpx",
                ),
            ),
        )

        assertEquals(1, c.groups.size)
        assertEquals(listOf("轨迹A-起点"), c.groups[0].points.map { it.name })
        assertEquals(listOf("无关点"), c.unassignedPoints.map { it.name })
    }

    @Test
    fun `associations do not cross files`() {
        val c = Classifier().classify(
            listOf(
                file(track("轨迹A", source = "a.gpx"), source = "a.gpx"),
                file(wpt("轨迹A-起点", source = "b.gpx"), source = "b.gpx"),
            ),
        )

        assertEquals(1, c.groups.size)
        assertEquals(0, c.groups[0].points.size)
        assertEquals(1, c.unassignedPoints.size)
    }

    @Test
    fun `waypoints without any line anywhere stay unassigned`() {
        val c = Classifier().classify(listOf(file(wpt("孤立点"), wpt("孤立点2"))))

        assertTrue(c.groups.isEmpty())
        assertEquals(2, c.unassignedPoints.size)
    }

    @Test
    fun `multi-line folder group is named after the folder`() {
        val c = Classifier().classify(
            listOf(
                file(
                    track("甲", folder = listOf("北线")),
                    track("乙", folder = listOf("北线")),
                ),
            ),
        )

        assertEquals(1, c.groups.size)
        assertEquals("北线", c.groups[0].name)
        assertEquals(2, c.groups[0].lines.size)
    }
}
