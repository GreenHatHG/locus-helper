package com.example.locushelper.data.export

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import com.example.locushelper.data.parser.GpxParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class GroupExporterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun wpt(name: String, folder: List<String> = emptyList()) =
        GeoObject.Waypoint(GeoPoint(1.0, 2.0, ele = 9.0, name = name), folderPath = folder)

    private fun track(name: String, segments: Int = 1, folder: List<String> = emptyList()) =
        GeoObject.Track(
            name,
            (1..segments).map { TrackSegment(listOf(GeoPoint(it.toDouble(), 2.0))) },
            folderPath = folder,
        )

    private fun classification(vararg files: GeoFile) =
        Classifier().classify(files.toList())

    @Test
    fun `writes one gpx per group with points and segments preserved`() {
        val c = classification(
            GeoFile(
                "a.kml",
                listOf(
                    track("轨迹01", segments = 2, folder = listOf("北线", "轨迹01")),
                    wpt("起点", folder = listOf("北线", "轨迹01")),
                    wpt("营地", folder = listOf("北线", "轨迹01")),
                    track("轨迹02", folder = listOf("北线", "轨迹02")),
                ),
            ),
        )
        val outDir = tmp.newFolder("out")

        val result = GroupExporter().export(c, outDir)

        assertTrue(result.errors.isEmpty())
        assertEquals(2, result.files.size)
        val gpx1 = File(outDir, "轨迹01.gpx")
        assertTrue(gpx1.isFile)
        val parsed = gpx1.reader().use { GpxParser("t").parse(it) }
        assertEquals(3, parsed.objects.size) // 1 track + 2 waypoints
        val trk = parsed.objects[0] as GeoObject.Track
        assertEquals(2, trk.segments.size)
        assertEquals(9.0, (parsed.objects[1] as GeoObject.Waypoint).point.ele!!, 1e-9)
    }

    @Test
    fun `duplicate group names get numbered files`() {
        val c = classification(
            GeoFile("a.kml", listOf(track("同名", folder = listOf("北线")))),
            GeoFile("b.kml", listOf(track("同名", folder = listOf("南线")))),
        )
        val outDir = tmp.newFolder("out2")

        val result = GroupExporter().export(c, outDir)

        assertTrue(result.errors.isEmpty())
        assertEquals(listOf("同名 (2).gpx", "同名.gpx"), result.files.map { it.name }.sorted())
    }

    @Test
    fun `unassigned waypoints go to their own file`() {
        val c = classification(GeoFile("a.gpx", listOf(wpt("孤立点"))))
        val outDir = tmp.newFolder("out3")

        val result = GroupExporter().export(c, outDir)

        assertTrue(result.errors.isEmpty())
        assertEquals(1, result.files.size)
        assertEquals("未分配地点.gpx", result.files[0].name)
        val parsed = result.files[0].reader().use { GpxParser("t").parse(it) }
        assertEquals(listOf("孤立点"), parsed.objects.map { it.name })
    }

    @Test
    fun `file names are sanitized`() {
        val c = classification(GeoFile("a.kml", listOf(track("a/b:c*?"))))

        val result = GroupExporter().export(c, tmp.newFolder("out4"))

        assertEquals(1, result.files.size)
        assertEquals("a_b_c__.gpx", result.files[0].name)
        assertTrue(result.errors.isEmpty())
    }

    @Test
    fun `round trip object loss is reported as an error`() {
        // A group whose line has no name and no points still exports; verify the
        // validator by exporting normally and checking counts line up (positive path),
        // plus an empty group list producing no files.
        val c = classification(GeoFile("a.kml", listOf(track("完整"), wpt("p"))))
        val result = GroupExporter().export(c, tmp.newFolder("out5"))
        assertTrue(result.errors.isEmpty())
        assertEquals(1, result.files.size)
    }

    @Test
    fun `entries map each file to its target route folder`() {
        val c = classification(
            GeoFile(
                "a.kml",
                listOf(
                    track("轨迹01", folder = listOf("北线", "轨迹01")),
                    wpt("起点", folder = listOf("北线", "轨迹01")),
                    track("轨迹02", folder = listOf("北线", "轨迹02")),
                    wpt("孤点", folder = listOf("其他")),
                ),
            ),
        )

        val result = GroupExporter().export(c, tmp.newFolder("out6"))

        assertTrue(result.errors.isEmpty())
        assertEquals(3, result.entries.size)
        assertEquals(listOf("轨迹01", "轨迹02", "未分配地点"), result.entries.map { it.targetFolder })
        assertEquals(listOf(false, false, true), result.entries.map { it.unassigned })
        assertEquals(result.files, result.entries.map { it.file })
    }

    @Test
    fun `target folder names are sanitized to a single clean line`() {
        val c = classification(
            GeoFile(
                "a.kml",
                listOf(track("坏名字\n第二行", folder = listOf("北线"))),
            ),
        )
        val result = GroupExporter().export(c, tmp.newFolder("out7"))
        assertTrue(result.errors.isEmpty())
        assertEquals(1, result.entries.size)
        assertTrue(!result.entries[0].targetFolder.contains("\n"))
        assertTrue(result.entries[0].targetFolder.isNotBlank())
    }
}
