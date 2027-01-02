package com.example.locushelper.data.model

import java.io.File
import java.time.Instant

data class LocalImage(val path: String, val file: File)
data class DownloadedMedia(val path: String, val file: File)
data class KmlSource(
    val file: File,
    val entry: String? = null,
    val resources: Map<String, ByteArray> = emptyMap(),
)
data class KmlPointRef(val source: KmlSource, val placemark: Int, val point: Int)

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
    val folderPath: List<String> get() = emptyList()
    data class Waypoint(
        val point: GeoPoint,
        override val folderPath: List<String> = emptyList(),
        val downloadedImages: Map<String, LocalImage> = emptyMap(),
        val kml: KmlPointRef? = null,
    ) : GeoObject { override val name get() = point.name }
    data class Route(
        override val name: String?,
        val desc: String? = null,
        val points: List<GeoPoint>,
        override val folderPath: List<String> = emptyList(),
    ) : GeoObject
    data class Track(
        override val name: String?,
        val segments: List<TrackSegment>,
        override val folderPath: List<String> = emptyList(),
        val trackId: String? = null,
    ) : GeoObject
}

data class TrackSegment(val points: List<GeoPoint>)
data class GeoFile(
    val sourceName: String,
    val objects: List<GeoObject>,
    val documentName: String? = null,
    val warnings: List<String> = emptyList(),
    val attachments: Map<String, ByteArray> = emptyMap(),
    val remoteMediaUrls: List<String> = emptyList(),
)
