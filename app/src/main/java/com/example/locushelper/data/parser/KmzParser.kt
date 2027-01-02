package com.example.locushelper.data.parser

import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.KmlSource
import java.io.File
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Unwraps a KMZ (ZIP) container and parses every inner .kml through [KmlParser].
 *
 * Per AGENTS.md: the main KML and any other KML files are all parsed (entries are
 * distinct files, so no object is parsed twice); non-KML resources (photos, icons)
 * are kept byte-identical in [GeoFile.attachments] so point exports can re-package
 * them; the count is reported via warnings.
 */
class KmzParser(
    private val sourceName: String,
    private val cacheDir: File? = null,
) {

    fun parse(bytes: ByteArray): GeoFile = parse(bytes.inputStream())

    fun parse(input: InputStream): GeoFile {
        val objects = mutableListOf<GeoObject>()
        val warnings = mutableListOf<String>()
        var documentName: String? = null
        val kmlFiles = linkedMapOf<String, File>()
        val attachments = linkedMapOf<String, File>()

        ZipInputStream(input).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (!entry.isDirectory) {
                    if (entry.name.endsWith(".kml", ignoreCase = true)) {
                        kmlFiles[entry.name] = spoolKml(zip, cacheDir)
                    } else {
                        attachments[entry.name] = spoolResource(zip, cacheDir)
                    }
                }
                zip.closeEntry()
            }
        }
        if (kmlFiles.isEmpty()) throw ParseException("KMZ contains no .kml file")
        val remoteMediaUrls = linkedSetOf<String>()
        for ((entry, file) in kmlFiles) {
            val temporarySource = KmlSource(file, entry, attachments)
            val inner = KmlParser("${sourceName}!/$entry").parse(temporarySource)
            objects += inner.objects
            warnings += inner.warnings.map { "[$entry] $it" }
            remoteMediaUrls += inner.remoteMediaUrls
            if (documentName == null) documentName = inner.documentName
        }
        if (attachments.isNotEmpty()) {
            warnings += "kept ${attachments.size} non-KML resource file(s) as attachments"
        }
        return GeoFile(
            sourceName = sourceName,
            objects = objects,
            documentName = documentName,
            warnings = warnings.toList(),
            attachments = attachments,
            remoteMediaUrls = remoteMediaUrls.toList(),
        )
    }

    private fun spoolResource(input: InputStream, directory: File?): File {
        val file = File.createTempFile("locus-resource-", ".bin", directory)
        try {
            file.outputStream().buffered().use { output -> input.copyTo(output) }
            return file
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }
}
