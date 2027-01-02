package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.StringReader
import java.time.Instant

class KmlParserTest {

    private fun parse(kml: String) =
        KmlParser("test.kml").parse(StringReader("""<kml xmlns="http://www.opengis.net/kml/2.2">$kml</kml>"""))

    @Test
    fun `description with raw HTML child tags does not fail and keeps child text`() {
        // 2bulu exports put unescaped <div> blocks inside <description>.
        val file = parse(
            """
            <Placemark><name>轨迹片段1</name>
              <description>
                <div>通过两步路生成</div>
                <div>上传者:小舟0276</div>
              </description>
              <LineString><coordinates>121.0,25.0 121.1,25.1</coordinates></LineString>
            </Placemark>
            <Placemark><name>点</name>
              <description><![CDATA[<div>cdata html</div>]]></description>
              <Point><coordinates>121.5,25.0</coordinates></Point>
            </Placemark>
            """.trimIndent(),
        )

        assertEquals(listOf("轨迹片段1", "点"), file.objects.map { it.name })

        val rte = file.objects[0] as GeoObject.Route
        assertEquals(2, rte.points.size)
        assertTrue(rte.desc!!.contains("通过两步路生成"))
        assertTrue(rte.desc!!.contains("上传者:小舟0276"))
        assertTrue(file.warnings.any { "div" in it })

        val wpt = file.objects[1] as GeoObject.Waypoint
        assertEquals("<div>cdata html</div>", wpt.point.desc)
    }

    @Test
    fun `document name is captured even when it appears after placemarks`() {
        // 2bulu exports put the real title in <Document><name> after the folders.
        val file = parse(
            """
            <Document>
              <Folder><name>标注点</name>
                <Placemark><name>起点</name><Point><coordinates>121.0,25.0</coordinates></Point></Placemark>
              </Folder>
              <Folder><name>轨迹</name>
                <Placemark><name>轨迹片段1</name>
                  <gx:Track xmlns:gx="http://www.google.com/kml/ext/2.2">
                    <when>2026-01-01T00:00:00Z</when><gx:coord>121.0 25.0 10</gx:coord>
                  </gx:Track>
                </Placemark>
              </Folder>
              <name><![CDATA[2025-12-18 07:31南宁红房子]]></name>
            </Document>
            """.trimIndent(),
        )

        assertEquals(2, file.objects.size)
        assertEquals("2025-12-18 07:31南宁红房子", file.documentName)
    }

    @Test
    fun `parses point linestring and gx track into IR`() {
        val file = parse(
            """
            <Document>
              <Placemark><name>起点</name><description>start</description>
                <Point><coordinates>121.5654,25.0330,9.0</coordinates></Point>
              </Placemark>
              <Placemark><name>路线A</name>
                <LineString><coordinates>121.0,25.0,1.0 121.1,25.1</coordinates></LineString>
              </Placemark>
              <Placemark><name>轨迹A</name>
                <gx:Track xmlns:gx="http://www.google.com/kml/ext/2.2">
                  <when>2024-01-01T08:00:00Z</when><gx:coord>2.0 1.0 10.0</gx:coord>
                  <when>2024-01-01T08:01:00Z</when><gx:coord>4.0 3.0</gx:coord>
                </gx:Track>
              </Placemark>
            </Document>
            """.trimIndent(),
        )

        assertEquals(listOf("起点", "路线A", "轨迹A"), file.objects.map { it.name })
        assertTrue(file.warnings.isEmpty())

        val wpt = file.objects[0] as GeoObject.Waypoint
        assertEquals(25.0330, wpt.point.lat, 1e-9)
        assertEquals(121.5654, wpt.point.lon, 1e-9)
        assertEquals(9.0, wpt.point.ele!!, 1e-9)
        assertEquals("start", wpt.point.desc)

        val rte = file.objects[1] as GeoObject.Route
        assertEquals(2, rte.points.size)
        assertEquals(25.0, rte.points[0].lat, 1e-9)
        assertEquals(1.0, rte.points[0].ele!!, 1e-9)
        assertNull(rte.points[1].ele)

        val trk = file.objects[2] as GeoObject.Track
        assertEquals(1, trk.segments.size)
        val points = trk.segments[0].points
        assertEquals(2, points.size)
        assertEquals(3.0, points[1].lat, 1e-9)
        assertEquals(Instant.parse("2024-01-01T08:00:00Z"), points[0].time)
        assertEquals(Instant.parse("2024-01-01T08:01:00Z"), points[1].time)
    }

    @Test
    fun `folder nesting is preserved in folderPath`() {
        val file = parse(
            """
            <Document>
              <Folder><name>北线</name>
                <Folder><name>轨迹01</name>
                  <Placemark><name>起点</name><Point><coordinates>121.0,25.0</coordinates></Point></Placemark>
                </Folder>
              </Folder>
              <Placemark><name>顶层</name><Point><coordinates>122.0,26.0</coordinates></Point></Placemark>
            </Document>
            """.trimIndent(),
        )

        assertEquals(listOf("北线", "轨迹01"), (file.objects[0] as GeoObject.Waypoint).folderPath)
        assertTrue((file.objects[1] as GeoObject.Waypoint).folderPath.isEmpty())
    }

    @Test
    fun `placemark name before folder name still gets folder path`() {
        val file = parse(
            """
            <Folder>
              <Placemark><name>先出现的点</name><Point><coordinates>1.0,2.0</coordinates></Point></Placemark>
              <name>晚命名的文件夹</name>
            </Folder>
            """.trimIndent(),
        )

        assertEquals(1, file.objects.size)
        assertEquals(listOf("晚命名的文件夹"), (file.objects[0] as GeoObject.Waypoint).folderPath)
    }

    @Test
    fun `multiGeometry is split into separate objects with a warning`() {
        val file = parse(
            """
            <Placemark><name>组合</name>
              <MultiGeometry>
                <Point><coordinates>1.0,2.0</coordinates></Point>
                <LineString><coordinates>1.0,2.0 3.0,4.0</coordinates></LineString>
              </MultiGeometry>
            </Placemark>
            """.trimIndent(),
        )

        assertEquals(2, file.objects.size)
        assertTrue(file.objects[0] is GeoObject.Waypoint)
        assertTrue(file.objects[1] is GeoObject.Route)
        assertTrue(file.warnings.single().contains("2 geometries"))
    }

    @Test
    fun `unknown elements produce warnings and are skipped`() {
        val file = parse(
            """
            <Document>
              <Style id="s"><LineStyle><color>ff0000ff</color></LineStyle></Style>
              <Placemark><name>带样式</name><styleUrl>#s</styleUrl>
                <ExtendedData><Data name="x"><value>1</value></Data></ExtendedData>
                <Point><coordinates>1.0,2.0</coordinates></Point>
              </Placemark>
            </Document>
            """.trimIndent(),
        )

        assertEquals(1, file.objects.size)
        assertEquals(3, file.warnings.size)
    }

    @Test
    fun `non-kml document and invalid coordinates are rejected`() {
        try {
            KmlParser("t").parse(StringReader("<gpx><wpt/></gpx>"))
            fail("expected ParseException")
        } catch (e: ParseException) {
            assertTrue(e.message!!.contains("not a KML document"))
        }
        try {
            parse("<Placemark><Point><coordinates>not-a-coord</coordinates></Point></Placemark>")
            fail("expected ParseException")
        } catch (e: ParseException) {
            assertTrue(e.message!!.contains("invalid coordinate"))
        }
    }
}

private const val TWOBLU_DOC = """
    <Document id="TbuluKmlVersion2">
      <name><![CDATA[2025-12-18 07:31南宁红房子]]></name>
      <ExtendedData>
        <Data name="TrackId"><value>76302064</value></Data>
        <Data name="TrackTypeId"><value>8</value></Data>
      </ExtendedData>
      <Placemark><name>轨迹片段1</name>
        <gx:Track xmlns:gx="http://www.google.com/kml/ext/2.2">
          <gx:coord>121.0 25.0 10.0</gx:coord><when>2025-12-17T23:31:58Z</when>
        </gx:Track>
      </Placemark>
    </Document>
"""

class KmlTwoBuluTest {

    private fun parse(kml: String) =
        KmlParser("test.kml").parse(StringReader("""<kml xmlns="http://www.opengis.net/kml/2.2">$kml</kml>"""))

    @Test
    fun `document-level TrackId is attached to track objects`() {
        val file = parse(TWOBLU_DOC)

        val track = file.objects.single() as GeoObject.Track
        assertEquals("76302064", track.trackId)
        assertEquals("2025-12-18 07:31南宁红房子", file.documentName)
    }

    @Test
    fun `kml without ExtendedData leaves trackId null`() {
        val file = parse(
            """
            <Document>
              <Placemark><name>轨迹片段1</name>
                <gx:Track xmlns:gx="http://www.google.com/kml/ext/2.2">
                  <gx:coord>121.0 25.0</gx:coord><when>2025-12-17T23:31:58Z</when>
                </gx:Track>
              </Placemark>
            </Document>
            """.trimIndent(),
        )

        val track = file.objects.single() as GeoObject.Track
        assertNull(track.trackId)
    }

    @Test
    fun `remote media URLs in descriptions are detected with a warning`() {
        // 2bulu KMZ: photos are only https links in CDATA HTML, no local files.
        val file = parse(
            """
            <Placemark><name>点</name>
              <description><![CDATA[<div><a href=""><img src="https://down-files.2bulu.com/f/dn1?downParams=abc" /></a></div>]]></description>
              <Point><coordinates>121.5,25.0</coordinates></Point>
            </Placemark>
            """.trimIndent(),
        )

        assertEquals(
            listOf("https://down-files.2bulu.com/f/dn1?downParams=abc"),
            file.remoteMediaUrls,
        )
        assertTrue(file.warnings.none { "remote media URL" in it })
    }

    @Test
    fun `plain description without URLs leaves remoteMediaUrls empty`() {
        val file = parse(
            """
            <Placemark><name>点</name>
              <description><![CDATA[<div>没有图片</div>]]></description>
              <Point><coordinates>121.5,25.0</coordinates></Point>
            </Placemark>
            """.trimIndent(),
        )

        assertTrue(file.remoteMediaUrls.isEmpty())
    }
}
