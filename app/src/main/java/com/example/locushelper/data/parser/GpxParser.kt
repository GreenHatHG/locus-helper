package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.Reader
import java.time.Instant

class ParseException(message: String, val lineNumber: Int = -1) : Exception("$message (line $lineNumber)")

/**
 * Parses GPX 1.0/1.1 into the unified IR.
 *
 * Rules from AGENTS.md: wpt → Waypoint, rte → Route, trk → Track; trkpt/rtept are NOT
 * independent waypoints; trkseg boundaries are preserved; unrecognized data is kept out
 * of the object list but reported via warnings, never silently dropped.
 */
class GpxParser(private val sourceName: String) {

    private val warnings = mutableListOf<String>()

    fun parse(reader: Reader): GeoFile {
        val parser = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }.newPullParser()
        parser.setInput(reader)

        val objects = mutableListOf<GeoObject>()
        var rootSeen = false
        var inRoot = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                if (!inRoot && parser.depth == 1 && parser.name == "gpx") {
                    inRoot = true
                    rootSeen = true
                    event = parser.next()
                    continue
                }
            }
            if (event == XmlPullParser.START_TAG && inRoot && parser.depth == 2) {
                when (parser.name) {
                    "wpt" -> objects += GeoObject.Waypoint(parsePoint(parser, context = "wpt"))
                    "rte" -> objects += parseRoute(parser)
                    "trk" -> objects += parseTrack(parser)
                    "metadata", "extensions", "bounds" -> skipSubtree(parser)
                    else -> {
                        warnings += "ignored top-level element <${parser.name}>"
                        skipSubtree(parser)
                    }
                }
            }
            event = parser.next()
        }
        if (!rootSeen) throw ParseException("not a GPX document: missing <gpx> root")
        return GeoFile(sourceName = sourceName, objects = objects, warnings = warnings.toList())
    }

    private fun parsePoint(parser: XmlPullParser, context: String): GeoPoint {
        val lat = parser.attrDouble("lat", context)
        val lon = parser.attrDouble("lon", context)
        var ele: Double? = null
        var time: Instant? = null
        var name: String? = null
        var desc: String? = null

        var event = parser.eventType
        while (!(event == XmlPullParser.END_TAG && parser.name == context)) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "ele" -> ele = parser.textAsDouble(context, "ele")
                    "time" -> time = parser.textAsInstant(context)
                    "name" -> name = parser.nextTextOrNull()
                    "desc" -> desc = parser.nextTextOrNull()
                }
            }
            event = parser.next()
        }
        return GeoPoint(lat = lat, lon = lon, ele = ele, time = time, name = name, desc = desc)
    }

    private fun parseRoute(parser: XmlPullParser): GeoObject.Route {
        var name: String? = null
        var desc: String? = null
        val points = mutableListOf<GeoPoint>()

        var event = parser.eventType
        while (!(event == XmlPullParser.END_TAG && parser.name == "rte")) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "name" -> name = parser.nextTextOrNull()
                    "desc" -> desc = parser.nextTextOrNull()
                    "rtept" -> points += parsePoint(parser, context = "rtept")
                    "extensions" -> skipSubtree(parser)
                }
            }
            event = parser.next()
        }
        return GeoObject.Route(name = name, desc = desc, points = points.toList())
    }

    private fun parseTrack(parser: XmlPullParser): GeoObject.Track {
        var name: String? = null
        val segments = mutableListOf<TrackSegment>()
        // Some producers put <trkpt> directly under <trk>; keep them as an implicit segment.
        var looseSegment: MutableList<GeoPoint>? = null

        var event = parser.eventType
        while (!(event == XmlPullParser.END_TAG && parser.name == "trk")) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "name" -> name = parser.nextTextOrNull()
                    "trkseg" -> segments += TrackSegment(parseSegment(parser))
                    "trkpt" -> {
                        val seg = looseSegment ?: mutableListOf<GeoPoint>().also {
                            looseSegment = it
                            warnings += "<trkpt> directly under <trk>; kept as implicit segment"
                        }
                        seg += parsePoint(parser, context = "trkpt")
                    }
                    "extensions" -> skipSubtree(parser)
                }
            }
            event = parser.next()
        }
        looseSegment?.let { segments += TrackSegment(it.toList()) }
        return GeoObject.Track(name = name, segments = segments.toList())
    }

    private fun parseSegment(parser: XmlPullParser): List<GeoPoint> {
        val points = mutableListOf<GeoPoint>()
        var event = parser.eventType
        while (!(event == XmlPullParser.END_TAG && parser.name == "trkseg")) {
            if (event == XmlPullParser.START_TAG && parser.name == "trkpt") {
                points += parsePoint(parser, context = "trkpt")
            }
            event = parser.next()
        }
        return points.toList()
    }

    private fun skipSubtree(parser: XmlPullParser) {
        val startDepth = parser.depth
        var event = parser.eventType
        while (!(event == XmlPullParser.END_TAG && parser.depth == startDepth)) {
            event = parser.next()
        }
    }

    private fun XmlPullParser.attrDouble(attr: String, context: String): Double =
        attrValue(attr)?.toDoubleOrNull()
            ?: throw ParseException("<$context> has invalid or missing $attr", lineNumber)

    private fun XmlPullParser.attrValue(attr: String): String? = getAttributeValue(null, attr)

    private fun XmlPullParser.textAsDouble(context: String, tag: String): Double? =
        nextTextOrNull()?.trim()?.toDoubleOrNull().also {
            if (it == null) warnings += "<$context> has non-numeric <$tag>; kept as null"
        }

    private fun XmlPullParser.textAsInstant(context: String): Instant? =
        nextTextOrNull()?.trim()?.let { raw ->
            runCatching { Instant.parse(raw) }.getOrElse {
                warnings += "<$context> has unparsable time '$raw'; kept as null"
                null
            }
        }

    private fun XmlPullParser.nextTextOrNull(): String? = try {
        nextText()?.trim()?.takeIf { it.isNotEmpty() }
    } catch (e: java.io.IOException) {
        throw ParseException("malformed XML: ${e.message}", lineNumber)
    }
}
