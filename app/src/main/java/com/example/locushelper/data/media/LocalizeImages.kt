package com.example.locushelper.data.media

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject.Waypoint
import com.example.locushelper.data.model.LocalImage

internal fun GeoFile.withLocalImages(downloads: Map<String, DownloadedImage>): GeoFile {
    val accepted = remoteMediaUrls.mapNotNull { url ->
        val image = downloads[url] ?: return@mapNotNull null
        url to LocalImage("files/remote-${urlKey(url)}.${image.extension}", image.file)
    }.toMap()
    if (accepted.isEmpty()) return this
    return copy(
        objects = objects.map { obj ->
            if (obj !is Waypoint) return@map obj
            val matching = HtmlImages.urls(obj.point.desc.orEmpty()).mapNotNull { url -> accepted[url]?.let { url to it } }
            if (matching.isEmpty()) obj else obj.copy(downloadedImages = obj.downloadedImages + matching)
        },
        remoteMediaUrls = remoteMediaUrls - accepted.keys,
    )
}
