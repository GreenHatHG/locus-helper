package com.example.locushelper.data.model

import java.time.Instant

/** Unified intermediate representation (IR) shared by all parsers and future exporters. */
data class GeoPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val time: Instant? = null,
    val name: String? = null,
    val desc: String? = null,
)

sealed interface GeoObject {
    val name: String?

    /** Enclosing KML Folder names, outermost first. Empty for GPX sources. */
    val folderPath: List<String> get() = emptyList()

    data class Waypoint(
        val point: GeoPoint,
        override val folderPath: List<String> = emptyList(),
    ) : GeoObject {
        override val name: String? get() = point.name
    }

    /** GPX `<rte>`: planned route made of route points. */
    data class Route(
        override val name: String?,
        val desc: String? = null,
        val points: List<GeoPoint>,
        override val folderPath: List<String> = emptyList(),
    ) : GeoObject

    /** GPX `<trk>`: recorded track. Segments are preserved, never merged. */
    data class Track(
        override val name: String?,
        val segments: List<TrackSegment>,
        override val folderPath: List<String> = emptyList(),
        /** 2bulu track id from KML Document-level ExtendedData; drives the trk link. */
        val trackId: String? = null,
    ) : GeoObject
}

data class TrackSegment(val points: List<GeoPoint>)

data class GeoFile(
    val sourceName: String,
    val objects: List<GeoObject>,
    /** KML `<Document><name>`; the real track/route title for producers like 2bulu. */
    val documentName: String? = null,
    /** Non-fatal issues (unknown elements, unparsable fields). Content is kept, problem is reported. */
    val warnings: List<String> = emptyList(),
    /** Non-KML resource entries of a KMZ (photos etc.), entry name → bytes. Kept so
     *  point exports can re-package them; empty for GPX sources. */
    val attachments: Map<String, ByteArray> = emptyMap(),
    /** Original bytes of the (single) inner doc.kml of a KMZ. Point exports prefer
     *  passing this through verbatim over re-serializing the IR; null otherwise. */
    val rawKml: ByteArray? = null,
    /** Remote http(s) media links found in placemark descriptions (e.g. 2bulu photo
     *  URLs). Non-empty means the file carries no local image/video, so media may
     *  not survive the import into Locus. */
    val remoteMediaUrls: List<String> = emptyList(),
)
