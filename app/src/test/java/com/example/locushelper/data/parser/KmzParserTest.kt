package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class KmzParserTest {

    private fun kmz(vararg entries: Pair<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val pointKml =
        """<kml xmlns="http://www.opengis.net/kml/2.2">
            <Placemark><name>起点</name><Point><coordinates>121.0,25.0</coordinates></Point></Placemark>
          </kml>"""

    @Test
    fun `parses main kml inside kmz`() {
        val file = KmzParser("test.kmz").parse(kmz("doc.kml" to pointKml))

        assertEquals(1, file.objects.size)
        val wpt = file.objects[0] as GeoObject.Waypoint
        assertEquals("起点", wpt.name)
        assertEquals(25.0, wpt.point.lat, 1e-9)
        assertTrue(file.warnings.isEmpty())
    }

    @Test
    fun `parses multiple kml entries without duplication`() {
        val other =
            """<kml xmlns="http://www.opengis.net/kml/2.2">
                <Placemark><name>另一文件</name><Point><coordinates>1.0,2.0</coordinates></Point></Placemark>
              </kml>"""
        val file = KmzParser("test.kmz").parse(kmz("doc.kml" to pointKml, "extra/other.kml" to other))

        assertEquals(2, file.objects.size)
        assertEquals(listOf("起点", "另一文件"), file.objects.map { it.name })
    }

    @Test
    fun `parses KMZ from a streaming input`() {
        val file = KmzParser("test.kmz").parse(kmz("doc.kml" to pointKml).inputStream())

        assertEquals(listOf("起点"), file.objects.map { it.name })
    }

    @Test
    fun `non-kml resources are kept as attachments and counted`() {
        val cache = kotlin.io.path.createTempDirectory("kmz-test-").toFile()
        try {
            val file = KmzParser("test.kmz", cache)
                .parse(kmz("doc.kml" to pointKml, "files/icon.png" to "fakepng", "files/img.jpg" to "x"))

            assertEquals(1, file.objects.size)
            assertEquals(listOf("files/icon.png", "files/img.jpg"), file.attachments.keys.toList())
            assertEquals("fakepng", file.attachments["files/icon.png"]!!.readText())
            assertTrue(file.attachments.values.all { it.parentFile == cache })
            assertTrue(file.warnings.single().contains("2 non-KML resource file(s)"))
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun `inner kml warnings carry the entry name`() {
        val badKml =
            """<kml xmlns="http://www.opengis.net/kml/2.2">
                <Placemark><name>无坐标</name><Point><coordinates></coordinates></Point></Placemark>
              </kml>"""
        val file = KmzParser("test.kmz").parse(kmz("doc.kml" to badKml))

        assertEquals(0, file.objects.size)
        assertTrue(file.warnings.single().contains("[doc.kml]"))
    }

    @Test
    fun `kmz without kml entry is rejected`() {
        try {
            KmzParser("test.kmz").parse(kmz("readme.txt" to "hello"))
            fail("expected ParseException")
        } catch (e: ParseException) {
            assertTrue(e.message!!.contains("no .kml file"))
        }
    }

    @Test
    fun `non-kmz bytes are rejected`() {
        try {
            KmzParser("test.kmz").parse("not a zip".toByteArray())
            fail("expected exception")
        } catch (e: Exception) {
            // ZipInputStream throws on non-zip data; message content is JVM-dependent.
        }
    }
}
