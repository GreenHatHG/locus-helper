package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Unwraps a KMZ (ZIP) container and parses every inner .kml through [KmlParser].
 *
 * Per AGENTS.md: the main KML and any other KML files are all parsed (entries are
 * distinct files, so no object is parsed twice); non-KML resources (photos, icons)
 * are kept byte-identical in [GeoFile.attachments] so point exports can re-package
 * them; the count is reported via warnings.
 */
class KmzParser(private val sourceName: String) {

    fun parse(bytes: ByteArray): GeoFile {
        val objects = mutableListOf<GeoObject>()
        val warnings = mutableListOf<String>()
        var documentName: String? = null
        var kmlCount = 0
        var firstKmlBytes: ByteArray? = null
        val attachments = mutableMapOf<String, ByteArray>()
        val remoteMediaUrls = mutableListOf<String>()

        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    if (entry.name.endsWith(".kml", ignoreCase = true)) {
                        kmlCount++
                        val kmlBytes = zip.readBytes()
                        if (firstKmlBytes == null) firstKmlBytes = kmlBytes
                        val inner = KmlParser("${sourceName}!/${entry.name}")
                            .parse(String(kmlBytes, Charsets.UTF_8).reader())
                        objects += inner.objects
                        warnings += inner.warnings.map { "[${entry.name}] $it" }
                        remoteMediaUrls += inner.remoteMediaUrls
                        if (documentName == null) documentName = inner.documentName
                    } else {
                        attachments[entry.name] = zip.readBytes()
                    }
                }
                zip.closeEntry()
            }
        }
        if (kmlCount == 0) throw ParseException("KMZ contains no .kml file")
        if (attachments.isNotEmpty()) {
            warnings += "kept ${attachments.size} non-KML resource file(s) as attachments"
        }
        val remoteMedia = remoteMediaUrls.distinct()
        if (remoteMedia.isNotEmpty() && attachments.isEmpty()) {
            warnings += "${remoteMedia.size} placemark(s) reference remote media URL(s) only; " +
                "the file carries no local images/videos, so they may not survive the Locus import"
        }
        return GeoFile(
            sourceName = sourceName,
            objects = objects,
            documentName = documentName,
            warnings = warnings.toList(),
            attachments = attachments,
            rawKml = if (kmlCount == 1) firstKmlBytes else null,
            remoteMediaUrls = remoteMedia,
        )
    }
}
