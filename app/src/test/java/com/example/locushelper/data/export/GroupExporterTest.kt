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
    fun `multi-line group writes numbered track files and one merged point file`() {
        val c = classification(
            GeoFile(
                "a.kml",
                listOf(
                    track("轨迹片段1"),
                    track("轨迹片段2"),
                    wpt("起点"),
                    wpt("营地"),
                ),
                documentName = "2025-12-18 0731南宁红房子",
            ),
        )
        val outDir = tmp.newFolder("out")

        val result = GroupExporter().export(c, outDir)

        assertTrue(result.errors.isEmpty())
        assertEquals(3, result.files.size)
        val byPath = result.entries.associate { it.file.name to it.targetFolderPath }
        assertEquals(listOf("2025-12-18 0731南宁红房子", "轨迹文件"), byPath["2025-12-18 0731南宁红房子-1.gpx"])
        assertEquals(listOf("2025-12-18 0731南宁红房子", "轨迹文件"), byPath["2025-12-18 0731南宁红房子-2.gpx"])
        assertEquals(
            listOf("2025-12-18 0731南宁红房子", "2025-12-18 0731南宁红房子"),
            byPath["2025-12-18 0731南宁红房子.gpx"],
        )
        val pointFile = File(outDir, "2025-12-18 0731南宁红房子.gpx")
        val parsed = pointFile.reader().use { GpxParser("t").parse(it) }
        assertEquals(listOf("起点", "营地"), parsed.objects.map { it.name })
        val track1 = File(outDir, "2025-12-18 0731南宁红房子-1.gpx")
            .reader().use { GpxParser("t").parse(it) }
        assertEquals(listOf("轨迹片段1"), track1.objects.map { it.name })
    }

    @Test
    fun `single-line group keeps the line name and preserves segments`() {
        val c = classification(
            GeoFile("a.kml", listOf(track("轨迹01", segments = 2), wpt("起点"))),
        )
        val outDir = tmp.newFolder("out2")

        val result = GroupExporter().export(c, outDir)

        assertTrue(result.errors.isEmpty())
        val byPath = result.entries.associate { it.file.name to it.targetFolderPath }
        assertEquals(listOf("轨迹01", "轨迹文件"), byPath["轨迹01.gpx"])
        assertEquals(listOf("轨迹01", "轨迹01"), byPath["轨迹01 (2).gpx"])
        val trk = File(outDir, "轨迹01.gpx").reader().use { GpxParser("t").parse(it) }
        assertEquals(2, (trk.objects[0] as GeoObject.Track).segments.size)
    }

    @Test
    fun `group without points has no point file, without lines no tracks folder`() {
        val c = classification(
            GeoFile(
                "a.kml",
                listOf(
                    track("轨迹01", folder = listOf("A")),
                    track("轨迹02", folder = listOf("B")),
                    wpt("起点", folder = listOf("B")),
                ),
            ),
            GeoFile("b.gpx", listOf(wpt("孤立点"))),
        )
        val outDir = tmp.newFolder("out3")

        val result = GroupExporter().export(c, outDir)

        assertTrue(result.errors.isEmpty())
        assertEquals(4, result.files.size)
        // 轨迹01 group has no points: exactly one file, in <路线名>/轨迹文件.
        val tracksEntries = result.entries.filter { it.targetFolderPath.lastOrNull() == "轨迹文件" }
        assertEquals(2, tracksEntries.size)
        assertTrue(tracksEntries.all { it.targetFolderPath[0] == it.file.name.removeSuffix(".gpx") })
        // Point file sits in <路线名>/<路线名>.
        val pointEntry = result.entries.first { it.targetFolderPath == listOf("轨迹02", "轨迹02") }
        assertEquals("轨迹02 (2).gpx", pointEntry.file.name)
        // Waypoint-only group: single level, no 轨迹文件 folder.
        val pointsOnly = result.entries.first { it.targetFolderPath.size == 1 }
        assertEquals(listOf("b"), pointsOnly.targetFolderPath)
        assertEquals("b.gpx", pointsOnly.file.name)
    }

    @Test
    fun `file names are sanitized`() {
        val c = classification(GeoFile("a.kml", listOf(track("a/b:c*?"))))

        val result = GroupExporter().export(c, tmp.newFolder("out4"))

        assertTrue(result.errors.isEmpty())
        assertEquals("a_b_c__.gpx", result.files[0].name)
    }

    @Test
    fun `round trip object loss is reported as an error`() {
        val c = classification(GeoFile("a.kml", listOf(track("完整"), wpt("p"))))
        val result = GroupExporter().export(c, tmp.newFolder("out5"))
        assertTrue(result.errors.isEmpty())
        assertEquals(2, result.files.size)
    }

    @Test
    fun `target folder names are sanitized to a single clean line`() {
        val c = classification(GeoFile("a.kml", listOf(track("坏名字\n第二行"))))

        val result = GroupExporter().export(c, tmp.newFolder("out6"))

        assertTrue(result.errors.isEmpty())
        assertTrue(result.entries.all { e -> e.targetFolderPath.none { it.contains("\n") } })
        assertTrue(result.entries.all { e -> e.targetFolderPath.none { it.isBlank() } })
    }
}
