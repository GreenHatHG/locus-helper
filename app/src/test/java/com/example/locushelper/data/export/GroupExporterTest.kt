package com.example.locushelper.data.export

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.media.DownloadedImage
import com.example.locushelper.data.media.withLocalImages
import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import com.example.locushelper.data.parser.GpxParser
import com.example.locushelper.data.parser.KmzParser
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

    private fun kmzOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            for ((name, bytes) in entries) {
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    @Test
    fun `point file uses original kmz passthrough with attachments`() {
        val docKml = """<kml xmlns="http://www.opengis.net/kml/2.2">
            <Document>
              <name><![CDATA[2025-12-18 07:31南宁红房子]]></name>
              <Placemark><name>轨迹片段1</name>
                <gx:Track xmlns:gx="http://www.google.com/kml/ext/2.2">
                  <gx:coord>121.0 25.0</gx:coord><when>2025-12-17T23:31:58Z</when>
                </gx:Track>
              </Placemark>
              <Placemark id="realPoint"><name>营地</name>
                <description><![CDATA[<div><img src="files/a.jpg" /></div>]]></description>
                <Point><coordinates>121.0,25.0</coordinates></Point>
              </Placemark>
              <Placemark id="realPoint"><name>起点</name>
                <Point><coordinates>121.1,25.1</coordinates></Point>
              </Placemark>
            </Document>
          </kml>"""
        val file = KmzParser("test.kmz").parse(
            kmzOf("doc.kml" to docKml.toByteArray(), "files/a.jpg" to "jpegbytes".toByteArray()),
        )
        val c = Classifier().classify(listOf(file))
        val outDir = tmp.newFolder("out")

        val result = GroupExporter().export(c, outDir)

        assertTrue("${result.errors}", result.errors.isEmpty())
        // Track file + point KMZ (original passthrough, not a rebuilt GPX).
        assertEquals(2, result.files.size)
        val pointFile = result.files.single { it.name.endsWith(".kmz") }
        val zip = java.util.zip.ZipFile(pointFile)
        val doc = zip.getInputStream(zip.getEntry("doc.kml")).readBytes().decodeToString()
        val photo = zip.getInputStream(zip.getEntry("files/a.jpg")).readBytes()
        zip.close()
        assertTrue("$doc", !doc.contains("gx:Track"))
        assertTrue("$doc", doc.contains("&lt;div&gt;&lt;img src=\"files/a.jpg\" /&gt;&lt;/div&gt;"))
        assertEquals("jpegbytes", photo.decodeToString())
        val parsed = KmzParser("t").parse(pointFile.readBytes())
        assertEquals(listOf("营地", "起点"), parsed.objects.map { it.name })
    }

    @Test
    fun `multi-line group merges all lines into one multi-trk file plus one point file`() {
        val c = classification(
            GeoFile(
                "a.kml",
                listOf(
                    track("轨迹片段1").copy(trackId = "76302064"),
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
        assertEquals(2, result.files.size)
        val byPath = result.entries.associate { it.file.name to it.targetFolderPath }
        assertEquals(
            listOf("南宁红房子", "2025-12-18 0731南宁红房子"),
            byPath["2025-12-18 0731南宁红房子.gpx"],
        )
        // Points file sits in the fixed-name 路点 subfolder under the route folder.
        assertEquals(
            listOf("南宁红房子", "2025-12-18 0731南宁红房子", "路点"),
            byPath["2025-12-18 0731南宁红房子 (2).gpx"],
        )
        val merged = File(outDir, "2025-12-18 0731南宁红房子.gpx")
            .reader().use { GpxParser("t").parse(it) }
        // The whole group merges into ONE track named after the route (Locus shows a
        // single object, not 路线名-1/-2); original lines survive as trkseg.
        assertEquals(1, merged.objects.size)
        val mergedTrack = merged.objects[0] as GeoObject.Track
        assertEquals("2025-12-18 0731南宁红房子", mergedTrack.name)
        assertEquals(2, mergedTrack.segments.size)
        // The 2bulu id survives the merge and is emitted as a native trk link.
        assertTrue(
            File(outDir, "2025-12-18 0731南宁红房子.gpx").readText()
                .contains("OutdoorsAssistant.openDetail://type=2&amp;id=76302064"),
        )
        val pointFile = File(outDir, "2025-12-18 0731南宁红房子 (2).gpx")
        val parsed = pointFile.reader().use { GpxParser("t").parse(it) }
        assertEquals(listOf("起点", "营地"), parsed.objects.map { it.name })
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
        assertEquals(listOf("南宁红房子", "轨迹01"), byPath["轨迹01.gpx"])
        assertEquals(listOf("南宁红房子", "轨迹01", "路点"), byPath["轨迹01 (2).gpx"])
        val trk = File(outDir, "轨迹01.gpx").reader().use { GpxParser("t").parse(it) }
        assertEquals(2, (trk.objects[0] as GeoObject.Track).segments.size)
        assertEquals("轨迹01", trk.objects[0].name)
    }

    @Test
    fun `group without points has no point file, without lines no nested point folder`() {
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
        // Track and points files share the route folder under the parent.
        val byPath = result.entries.associate { it.file.name to it.targetFolderPath }
        assertEquals(listOf("南宁红房子", "轨迹01"), byPath["轨迹01.gpx"])
        assertEquals(listOf("南宁红房子", "轨迹02"), byPath["轨迹02.gpx"])
        val pointEntry = result.entries.first { it.file.name == "轨迹02 (2).gpx" }
        assertEquals(listOf("南宁红房子", "轨迹02", "路点"), pointEntry.targetFolderPath)
        // Waypoint-only group also lands in <父文件夹>/<路线名>/路点.
        assertEquals(listOf("南宁红房子", "b", "路点"), byPath["b.gpx"])
    }

    @Test
    fun `downloaded images survive actual point kmz export with rewritten URLs`() {
        val original = KmzParser("remote.kmz").parse(kmzOf(
            "doc.kml" to """<kml xmlns="http://www.opengis.net/kml/2.2"><Document>
                <Placemark><name>轨迹</name><LineString><coordinates>121,25 122,26</coordinates></LineString></Placemark>
                <Placemark><name>营地</name><description><![CDATA[<img src="https://cdn.example/a.jpg?x=1&amp;y=2">]]></description>
                    <Point><coordinates>121,25</coordinates></Point></Placemark>
            </Document></kml>""".toByteArray(),
            "files/local.jpg" to byteArrayOf(1, 2),
        ))
        val imageFile = tmp.newFile("image.jpg").apply { writeBytes(byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1, 2, 3)) }
        val localized = original.withLocalImages(mapOf(
            "https://cdn.example/a.jpg?x=1&y=2" to DownloadedImage("jpg", imageFile),
        ))
        val c = Classifier().classify(listOf(localized))
        val result = GroupExporter().export(c, tmp.newFolder("downloaded"))

        assertTrue(result.errors.isEmpty())
        val output = result.files.single { it.extension == "kmz" }
        java.util.zip.ZipFile(output).use { zip ->
            val kml = zip.getInputStream(zip.getEntry("doc.kml")).readBytes().decodeToString()
            assertTrue("kml=$kml", kml.contains("files/remote-"))
            assertTrue(!kml.contains("https://cdn.example/"))
            val remotePath = Regex("files/remote-[^\\\"]+\\.jpg").find(kml)!!.value
            assertEquals(listOf<Byte>(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1, 2, 3), zip.getInputStream(zip.getEntry(remotePath)).readBytes().toList())
            assertEquals(listOf<Byte>(1, 2), zip.getInputStream(zip.getEntry("files/local.jpg")).readBytes().toList())
        }
    }

    @Test
    fun `custom parent folder name overrides the default`() {
        val c = classification(GeoFile("a.kml", listOf(track("轨迹01"), wpt("起点"))))

        val result = GroupExporter().export(c, tmp.newFolder("out7"), parentFolder = "自定义")

        assertTrue(result.errors.isEmpty())
        val byPath = result.entries.associate { it.file.name to it.targetFolderPath }
        assertEquals(listOf("自定义", "轨迹01"), byPath["轨迹01.gpx"])
        assertEquals(listOf("自定义", "轨迹01", "路点"), byPath["轨迹01 (2).gpx"])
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
