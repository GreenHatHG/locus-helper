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
        // Locus's own GPX reader rejects prefixed elements (n0:wpt) as "no importable
        // content" (verified on 4.37.1.1). XmlSerializer's namespace handling always
        // emits a prefix, so write namespace-less tags and emit xmlns literally,
        // producing the default-namespace form <gpx xmlns="...">.
        serializer.startTag(null, "gpx")
        serializer.attribute(null, "xmlns", NS)
        serializer.attribute(null, "version", "1.1")
        serializer.attribute(null, "creator", "Locus Helper")
        for (obj in geoFile.objects) {
            when (obj) {
                is GeoObject.Waypoint -> writePoint(serializer, "wpt", obj.point)
                is GeoObject.Route -> {
                    serializer.startTag(null, "rte")
                    writeNameDesc(serializer, obj.name, obj.desc)
                    for (pt in obj.points) writePoint(serializer, "rtept", pt)
                    serializer.endTag(null, "rte")
                }
                is GeoObject.Track -> {
                    serializer.startTag(null, "trk")
                    writeNameDesc(serializer, obj.name, null)
                    obj.trackId?.let { writeTrackLink(serializer, it) }
                    for (segment in obj.segments) {
                        serializer.startTag(null, "trkseg")
                        for (pt in segment.points) writePoint(serializer, "trkpt", pt)
                        serializer.endTag(null, "trkseg")
                    }
                    serializer.endTag(null, "trk")
                }
            }
        }
        serializer.endTag(null, "gpx")
        serializer.endDocument()
        serializer.flush()
    }

    /** 2bulu source link on the track. Custom schemes in <desc> HTML die in Locus's
     *  WebView (ERR_UNKNOWN_URL_SCHEME), but a native <trk><link> opens the app —
     *  verified by the user on Locus 4.37.1.1 (2026-12-29). */
    private fun writeTrackLink(serializer: XmlSerializer, trackId: String) {
        serializer.startTag(null, "link")
        serializer.attribute(null, "href", "$TWOBLU_SCHEME$trackId")
        serializer.startTag(null, "text")
        serializer.text(TRACK_LINK_TEXT)
        serializer.endTag(null, "text")
        serializer.endTag(null, "link")
    }

    private fun writePoint(serializer: XmlSerializer, tag: String, point: GeoPoint) {
        serializer.startTag(null, tag)
        serializer.attribute(null, "lat", point.lat.toString())
        serializer.attribute(null, "lon", point.lon.toString())
        point.ele?.let { writeText(serializer, "ele", formatNumber(it)) }
        point.time?.let { writeText(serializer, "time", DateTimeFormatter.ISO_INSTANT.format(it)) }
        writeNameDesc(serializer, point.name, point.desc)
        serializer.endTag(null, tag)
    }

    private fun writeNameDesc(serializer: XmlSerializer, name: String?, desc: String?) {
        name?.let { writeText(serializer, "name", it) }
        desc?.let { writeText(serializer, "desc", it) }
    }

    private fun writeText(serializer: XmlSerializer, tag: String, value: String) {
        serializer.startTag(null, tag)
        serializer.text(value)
        serializer.endTag(null, tag)
    }

    private fun formatNumber(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()

    private companion object {
        const val NS = "http://www.topografix.com/GPX/1/1"
        const val TWOBLU_SCHEME = "OutdoorsAssistant.openDetail://type=2&id="
        const val TRACK_LINK_TEXT = "打开两步路原始轨迹"
    }
}
