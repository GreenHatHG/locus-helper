package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/**
 * Unwraps a KMZ (ZIP) container and parses every inner .kml through [KmlParser].
 *
 * Per AGENTS.md: the main KML and any other KML files are all parsed (entries are
 * distinct files, so no object is parsed twice); non-KML resources (icons, images)
 * are not decoded but counted and reported via warnings so nothing is silently lost.
 */
class KmzParser(private val sourceName: String) {

    fun parse(bytes: ByteArray): GeoFile {
        val objects = mutableListOf<GeoObject>()
        val warnings = mutableListOf<String>()
        var documentName: String? = null
        var kmlCount = 0
        var resourceCount = 0

        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    if (entry.name.endsWith(".kml", ignoreCase = true)) {
                        kmlCount++
                        val inner = KmlParser("${sourceName}!/${entry.name}")
                            .parse(String(zip.readBytes(), Charsets.UTF_8).reader())
                        objects += inner.objects
                        warnings += inner.warnings.map { "[${entry.name}] $it" }
                        if (documentName == null) documentName = inner.documentName
                    } else {
                        resourceCount++
                    }
                }
                zip.closeEntry()
            }
        }
        if (kmlCount == 0) throw ParseException("KMZ contains no .kml file")
        if (resourceCount > 0) {
            warnings += "skipped $resourceCount non-KML resource file(s) in KMZ"
        }
        return GeoFile(
            sourceName = sourceName,
            objects = objects,
            documentName = documentName,
            warnings = warnings.toList(),
        )
    }
}
