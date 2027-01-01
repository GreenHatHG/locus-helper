package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.GeoPoint
import com.example.locushelper.data.model.TrackSegment
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.Reader
import java.time.Instant

/**
 * Parses KML 2.x into the unified IR.
 *
 * Mapping (AGENTS.md): Point Placemark → Waypoint, LineString → Route (the Classifier
 * may reclassify later), gx:Track → Track, MultiGeometry → one object per geometry.
 * Folder nesting is preserved in [GeoObject.folderPath] — it is the first-priority
 * association signal. Unknown elements are reported via warnings, never silently dropped.
 *
 * Note: KML coordinates are lon,lat[,alt] — the reverse of GPX lat/lon attributes.
 */
class KmlParser(private val sourceName: String) {

    private val warnings = mutableListOf<String>()
    private var documentName: String? = null
    private val remoteMediaUrls = mutableListOf<String>()

    fun parse(reader: Reader): GeoFile {
        val parser = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }.newPullParser()
        parser.setInput(reader)

        val objects = mutableListOf<GeoObject>()
        var rootSeen = false

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.depth == 1) {
                if (parser.name == "kml") rootSeen = true
            }
            if (event == XmlPullParser.START_TAG && rootSeen && parser.depth == 2) {
                dispatchContainerChild(parser, objects)
            }
            event = parser.next()
        }
        if (!rootSeen) throw ParseException("not a KML document: missing <kml> root")
        if (remoteMediaUrls.isNotEmpty()) {
            warnings += "${remoteMediaUrls.size} remote media URL(s) in placemark descriptions; " +
                "no local images/videos in the file, so they may not survive the Locus import"
        }
        return GeoFile(
            sourceName = sourceName,
            objects = objects,
            documentName = documentName,
            warnings = warnings.toList(),
            remoteMediaUrls = remoteMediaUrls.toList(),
        )
    }

    /** Children shared by `<kml>` top level and `<Document>`. */
    private fun dispatchContainerChild(parser: XmlPullParser, out: MutableList<GeoObject>) {
        when (parser.name) {
            "Document" -> parseDocument(parser, out)
            "Folder" -> parseFolder(parser, out)
            "Placemark" -> parsePlacemark(parser, out)
            else -> {
                warnings += "ignored <${parser.name}>"
                skipSubtree(parser)
            }
        }
    }

    /** Document <name> may come after its children (like Folder), so collect first. */
    private fun parseDocument(parser: XmlPullParser, out: MutableList<GeoObject>) {
        var name: String? = null
        var trackId: String? = null
        val mine = mutableListOf<GeoObject>()

        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "Document")) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "name" -> name = parser.nextTextOrNull()
                    "ExtendedData" -> trackId = parseDocumentExtendedData(parser) ?: trackId
                    else -> dispatchContainerChild(parser, mine)
                }
            }
            event = parser.next()
        }
        out += if (trackId == null) {
            mine
        } else {
            mine.map { obj ->
                if (obj is GeoObject.Track && obj.trackId == null) obj.copy(trackId = trackId) else obj
            }
        }
        if (documentName == null) documentName = name
    }

    /** 2bulu puts the source track id at Document level: ExtendedData/Data[@name=TrackId]/value. */
    private fun parseDocumentExtendedData(parser: XmlPullParser): String? {
        var trackId: String? = null
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "ExtendedData")) {
            if (event == XmlPullParser.START_TAG && parser.name == "Data" &&
                parser.getAttributeValue(null, "name") == "TrackId"
            ) {
                trackId = readDataValue(parser)
            } else if (event == XmlPullParser.START_TAG) {
                skipSubtree(parser)
            }
            event = parser.next()
        }
        return trackId
    }

    private fun readDataValue(parser: XmlPullParser): String? {
        var value: String? = null
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "Data")) {
            if (event == XmlPullParser.START_TAG && parser.name == "value") {
                value = parser.nextTextOrNull()
            }
            event = parser.next()
        }
        return value?.trim()?.takeIf { it.isNotEmpty() }
    }

    /**
     * A Folder's `<name>` may come after its Placemarks, so children are collected first
     * and the folder name is prepended to their paths when the Folder closes. Nested
     * folders add their own name on top, producing the full path outside-in.
     */
    private fun parseFolder(parser: XmlPullParser, out: MutableList<GeoObject>) {
        var name: String? = null
        val mine = mutableListOf<GeoObject>()

        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "Folder")) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "name" -> name = parser.nextTextOrNull()
                    else -> dispatchContainerChild(parser, mine)
                }
            }
            event = parser.next()
        }
        val folder = name
        out += if (folder == null) mine else mine.map { it.prependedWith(folder) }
    }

    private fun parsePlacemark(parser: XmlPullParser, out: MutableList<GeoObject>) {
        var name: String? = null
        var desc: String? = null
        val geometries = mutableListOf<GeoObject>()

        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "Placemark")) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "name" -> name = parser.nextTextOrNull()
                    "description" -> desc = parser.nextTextOrNull()
                    else -> dispatchGeometryChild(parser, name, desc, geometries)
                }
            }
            event = parser.next()
        }
        desc?.let { collectMediaUrls(it) }
        if (geometries.size > 1) {
            warnings += "Placemark '${name ?: "?"}' contains ${geometries.size} geometries; split into separate objects"
        }
        out += geometries
    }

    private fun parseMultiGeometry(
        parser: XmlPullParser,
        name: String?,
        desc: String?,
        out: MutableList<GeoObject>,
    ) {
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "MultiGeometry")) {
            if (event == XmlPullParser.START_TAG) dispatchGeometryChild(parser, name, desc, out)
            event = parser.next()
        }
    }

    private fun dispatchGeometryChild(
        parser: XmlPullParser,
        name: String?,
        desc: String?,
        out: MutableList<GeoObject>,
    ) {
        when (parser.name) {
            "Point", "LineString", "Track" -> parseGeometry(parser, name, desc)?.let { out += it }
            "MultiGeometry" -> parseMultiGeometry(parser, name, desc, out)
            else -> {
                warnings += "ignored <${parser.name}> in Placemark"
                skipSubtree(parser)
            }
        }
    }

    private fun parseGeometry(parser: XmlPullParser, name: String?, desc: String?): GeoObject? =
        when (parser.name) {
            "Point" -> {
                val tuple = readCoordinatesText(parser, "Point")
                    ?.let { parseCoordinates(it, "Point", parser.lineNumber) }?.firstOrNull()
                if (tuple == null) {
                    warnSkipped("Point", name)
                    null
                } else {
                    GeoObject.Waypoint(
                        GeoPoint(lat = tuple.lat, lon = tuple.lon, ele = tuple.ele, name = name, desc = desc),
                    )
                }
            }
            "LineString" -> {
                val tuples = readCoordinatesText(parser, "LineString")
                    ?.let { parseCoordinates(it, "LineString", parser.lineNumber) }.orEmpty()
                if (tuples.isEmpty()) {
                    warnSkipped("LineString", name)
                    null
                } else {
                    GeoObject.Route(
                        name = name,
                        desc = desc,
                        points = tuples.map { GeoPoint(lat = it.lat, lon = it.lon, ele = it.ele) },
                    )
                }
            }
            "Track" -> parseGxTrack(parser, name, desc)
            else -> null
        }

    /** Reads `<coordinates>` inside a Point/LineString and consumes the geometry's end tag. */
    private fun readCoordinatesText(parser: XmlPullParser, context: String): String? {
        var coords: String? = null
        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == context)) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "coordinates" -> coords = parser.nextTextOrNull()
                    else -> {
                        warnings += "ignored <${parser.name}> in <$context>"
                        skipSubtree(parser)
                    }
                }
            }
            event = parser.next()
        }
        return coords
    }

    /** gx:Track: interleaved `<when>` / `<gx:coord>` pairs become points with timestamps. */
    private fun parseGxTrack(parser: XmlPullParser, name: String?, desc: String?): GeoObject.Track? {
        val whens = mutableListOf<Instant?>()
        val coords = mutableListOf<String>()

        var event = parser.next()
        while (!(event == XmlPullParser.END_TAG && parser.name == "Track")) {
            if (event == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "when" -> whens += parser.nextTextOrNull()?.let { parseWhen(it) }
                    "coord" -> parser.nextTextOrNull()?.let { coords += it }
                    else -> {
                        warnings += "ignored <${parser.name}> in gx:Track"
                        skipSubtree(parser)
                    }
                }
            }
            event = parser.next()
        }
        val points = coords.mapIndexed { i, raw ->
            val tuple = parseGxCoord(raw, parser.lineNumber)
            GeoPoint(lat = tuple.lat, lon = tuple.lon, ele = tuple.ele, time = whens.getOrNull(i))
        }
        if (points.isEmpty()) {
            warnSkipped("gx:Track", name)
            return null
        }
        return GeoObject.Track(name = name, segments = listOf(TrackSegment(points)))
    }

    private data class CoordTuple(val lat: Double, val lon: Double, val ele: Double?)

    /**
     * `<coordinates>` tuples are "lon,lat[,alt]", whitespace-separated when plural.
     * (gx:coord uses space-separated components — see [parseGxCoord].)
     */
    private fun parseCoordinates(raw: String, context: String, lineNo: Int): List<CoordTuple> =
        raw.trim().split(WHITESPACE).filter { it.isNotEmpty() }.map { tuple ->
            val parts = tuple.split(',')
            coordOf(parts, tuple, context, lineNo)
        }

    /** gx:coord components are space-separated: "lon lat [alt]". */
    private fun parseGxCoord(raw: String, lineNo: Int): CoordTuple =
        coordOf(raw.trim().split(WHITESPACE), raw, "gx:coord", lineNo)

    private fun coordOf(parts: List<String>, raw: String, context: String, lineNo: Int): CoordTuple {
        if (parts.size !in 2..3) {
            throw ParseException("<$context> has invalid coordinate '$raw'", lineNo)
        }
        val lon = parts[0].toDoubleOrNull()
            ?: throw ParseException("<$context> has invalid longitude '$raw'", lineNo)
        val lat = parts[1].toDoubleOrNull()
            ?: throw ParseException("<$context> has invalid latitude '$raw'", lineNo)
        return CoordTuple(lat = lat, lon = lon, ele = parts.getOrNull(2)?.toDoubleOrNull())
    }

    private fun parseWhen(raw: String): Instant? =
        runCatching { Instant.parse(raw) }.getOrElse {
            warnings += "unparsable <when> '$raw'; kept as null"
            null
        }

    /**
     * Collects http(s) links from placemark descriptions. 2bulu exports embed photo
     * URLs (often inside CDATA HTML); a file whose media are links only carries no
     * local images, so the UI can remind the user media may not survive the import.
     */
    private fun collectMediaUrls(text: String) {
        URL_REGEX.findAll(text).forEach { remoteMediaUrls += it.value }
    }

    private fun warnSkipped(kind: String, name: String?) {
        warnings += "Placemark '${name ?: "?"}' has <$kind> without coordinates; skipped"
    }

    private fun GeoObject.prependedWith(folder: String): GeoObject = when (this) {
        is GeoObject.Waypoint -> copy(folderPath = listOf(folder) + folderPath)
        is GeoObject.Route -> copy(folderPath = listOf(folder) + folderPath)
        is GeoObject.Track -> copy(folderPath = listOf(folder) + folderPath)
    }

    private fun skipSubtree(parser: XmlPullParser) {
        val startDepth = parser.depth
        var event = parser.eventType
        while (!(event == XmlPullParser.END_TAG && parser.depth == startDepth)) {
            event = parser.next()
        }
    }

    /**
 * Tolerant nextText(): some producers (e.g. 2bulu) put raw HTML child tags
 * (<div>…) inside text elements like <description>, which strict nextText()
 * rejects with "END_TAG expected". Keep reading to the element's END_TAG,
 * collect child text, and warn once about the embedded tags instead of
 * failing the whole file.
 */
    private fun XmlPullParser.nextTextOrNull(): String? {
        val startDepth = depth
        val sb = StringBuilder()
        val embedded = LinkedHashSet<String>()
        try {
            while (true) {
                when (val event = next()) {
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> sb.append(text)
                    XmlPullParser.START_TAG -> embedded += name
                    XmlPullParser.END_TAG -> if (depth == startDepth) break
                }
            }
        } catch (e: java.io.IOException) {
            throw ParseException("malformed XML: ${e.message}", lineNumber)
        }
        if (embedded.isNotEmpty()) {
            warnings += "ignored embedded <${embedded.joinToString("> <")}> markup in text element"
        }
        return sb.toString().trim().takeIf { it.isNotEmpty() }
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        val URL_REGEX = Regex("https?://[\\w./?=&%#+:-]+", RegexOption.IGNORE_CASE)
    }
}
