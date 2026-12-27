package com.example.locushelper.data.export

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import org.xmlpull.v1.XmlPullParserFactory
import org.xmlpull.v1.XmlSerializer
import java.io.File
import java.time.format.DateTimeFormatter

/** Serializes the unified IR back into a GPX 1.1 document. */
class GpxExporter {

    fun export(geoFile: GeoFile, output: File) {
        val serializer = XmlPullParserFactory.newInstance().newSerializer()
        serializer.setOutput(output.writer().buffered())
        serializer.startDocument("UTF-8", null)
        serializer.startTag(NS, "gpx")
        serializer.attribute(NS, "version", "1.1")
        serializer.attribute(NS, "creator", "Locus Helper")
        for (obj in geoFile.objects) {
            when (obj) {
                is GeoObject.Waypoint -> writePoint(serializer, "wpt", obj.point)
                is GeoObject.Route -> {
                    serializer.startTag(NS, "rte")
                    writeNameDesc(serializer, obj.name, obj.desc)
                    for (pt in obj.points) writePoint(serializer, "rtept", pt)
                    serializer.endTag(NS, "rte")
                }
                is GeoObject.Track -> {
                    serializer.startTag(NS, "trk")
                    writeNameDesc(serializer, obj.name, null)
                    for (segment in obj.segments) {
                        serializer.startTag(NS, "trkseg")
                        for (pt in segment.points) writePoint(serializer, "trkpt", pt)
                        serializer.endTag(NS, "trkseg")
                    }
                    serializer.endTag(NS, "trk")
                }
            }
        }
        serializer.endTag(NS, "gpx")
        serializer.endDocument()
        serializer.flush()
    }

    private fun writePoint(serializer: XmlSerializer, tag: String, point: GeoPoint) {
        serializer.startTag(NS, tag)
        serializer.attribute(NS, "lat", point.lat.toString())
        serializer.attribute(NS, "lon", point.lon.toString())
        point.ele?.let { writeText(serializer, "ele", formatNumber(it)) }
        point.time?.let { writeText(serializer, "time", DateTimeFormatter.ISO_INSTANT.format(it)) }
        writeNameDesc(serializer, point.name, point.desc)
        serializer.endTag(NS, tag)
    }

    private fun writeNameDesc(serializer: XmlSerializer, name: String?, desc: String?) {
        name?.let { writeText(serializer, "name", it) }
        desc?.let { writeText(serializer, "desc", it) }
    }

    private fun writeText(serializer: XmlSerializer, tag: String, value: String) {
        serializer.startTag(NS, tag)
        serializer.text(value)
        serializer.endTag(NS, tag)
    }

    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    private companion object {
        const val NS = "http://www.topografix.com/GPX/1/1"
    }
}
