package com.example.locushelper.data.export

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.model.TrackSegment
import com.example.locushelper.data.parser.GpxParser
import com.example.locushelper.data.parser.KmlParser
import com.example.locushelper.data.parser.KmzParser
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.inject.Inject

/**
 * Writes each confirmed group into one shared parent folder:
 *
 * ```
 * <父文件夹>/
 * └── <路线名>/
 *     ├── <路线名>.gpx       ← ALL lines of the group in one multi-trk file
 *     │                        (single line keeps its own name; several lines are
 *     │                         renamed <路线名>-1, <路线名>-2 … inside the file)
 *     └── 路点/               ← fixed-name points subfolder (user-set, round 5)
 *         └── <路线名> (n).kmz ← point file: GPX when the source has no attachments,
 *                               otherwise the ORIGINAL doc.kml (line Placemarks
 *                               stripped) + the original attachment files, because
 *                               GPX cannot carry the photo images
 * ```
 *
 * One file pair per group keeps the Locus import count at two dialogs per group
 * instead of one per line. Every output file is re-parsed as a self-check (§8): a
 * file whose object count does not survive the round trip is reported as an error
 * instead of being passed on silently.
 */
class GroupExporter @Inject constructor() {

    /** One exported file plus the Locus folder path (root → leaf) it should land in. */
    data class ExportEntry(val file: File, val targetFolderPath: List<String>)

    data class ExportResult(
        val files: List<File>,
        val entries: List<ExportEntry>,
        val errors: List<String>,
    )

    fun export(
        classification: Classifier.Classification,
        outputDir: File,
        parentFolder: String = DEFAULT_PARENT_FOLDER,
    ): ExportResult {
        outputDir.mkdirs()
        val parent = sanitizeFolderName(parentFolder)
        val files = mutableListOf<File>()
        val entries = mutableListOf<ExportEntry>()
        val errors = mutableListOf<String>()
        val usedNames = mutableSetOf<String>()

        fun write(targetPath: List<String>, baseName: String, objects: List<GeoObject>) {
            val out = File(outputDir, uniqueFileName(baseName, usedNames, "gpx"))
            GpxExporter().export(GeoFile(sourceName = out.name, objects = objects), out)
            files += out
            entries += ExportEntry(out, targetPath)
            val parsed = runCatching {
                out.reader().use { GpxParser(out.name).parse(it) }
            }.getOrElse { errors += "${out.name}: re-parse failed: ${it.message}"; return }
            if (parsed.objects.size != objects.size) {
                errors += "${out.name}: round trip lost objects " +
                    "(${objects.size} -> ${parsed.objects.size})"
            }
        }

        /**
         * Point file as KMZ from the ORIGINAL doc.kml: only line Placemarks are
         * stripped, everything else (point descriptions, styles, ExtendedData) stays
         * verbatim, so no re-serialization can corrupt the content. Photos travel as
         * the original byte-identical attachment entries, which is what makes Locus
         * render them. If the stripped KML no longer holds exactly the group's
         * points, nothing is written and an error is surfaced — no wrong data.
         */
        fun writePointsKmz(
            targetPath: List<String>,
            baseName: String,
            points: List<GeoObject.Waypoint>,
            rawKml: ByteArray,
            attachments: Map<String, ByteArray>,
        ) {
            val stripped = stripLinePlacemarks(rawKml.decodeToString())
            val strippedCount = runCatching {
                KmlParser("check").parse(stripped.reader()).objects.size
            }.getOrNull()
            if (strippedCount != points.size) {
                errors += "$baseName: stripped original KML holds $strippedCount objects " +
                    "but the group has ${points.size} points; point file not written"
                return
            }
            val out = File(outputDir, uniqueFileName(baseName, usedNames, "kmz"))
            runCatching {
                out.outputStream().use { stream ->
                    ZipOutputStream(stream).use { zip ->
                        zip.putNextEntry(ZipEntry("doc.kml"))
                        zip.write(stripped.toByteArray(Charsets.UTF_8))
                        zip.closeEntry()
                        for ((name, bytes) in attachments) {
                            zip.putNextEntry(ZipEntry(name))
                            zip.write(bytes)
                            zip.closeEntry()
                        }
                    }
                }
            }.getOrElse { errors += "${out.name}: KMZ write failed: ${it.message}"; return }
            files += out
            entries += ExportEntry(out, targetPath)
            val parsed = runCatching {
                KmzParser(out.name).parse(out.readBytes())
            }.getOrElse { errors += "${out.name}: re-parse failed: ${it.message}"; return }
            if (parsed.objects.size != points.size) {
                errors += "${out.name}: round trip lost objects " +
                    "(${points.size} -> ${parsed.objects.size})"
            }
        }

        for (group in classification.groups) {
            val routeName = sanitizeFolderName(group.name)
            if (group.lines.isNotEmpty()) {
                // Locus displays the object name, not the file name; generic source
                // names like 轨迹片段1 must not leak into the library listing. A
                // multi-line group becomes ONE track named after the route (the user
                // wants a single object after the merge, not 路线名-1/-2); original
                // lines survive as trkseg, so no points get fused across lines.
                val merged = if (group.lines.size == 1) {
                    val line = group.lines.first()
                    renameLine(line, sanitizeFolderName(line.name.orEmpty()).ifBlank { routeName })
                } else {
                    GeoObject.Track(
                        routeName,
                        group.lines.flatMap { line ->
                            when (line) {
                                is GeoObject.Track -> line.segments
                                is GeoObject.Route -> listOf(TrackSegment(line.points))
                                is GeoObject.Waypoint -> emptyList()
                            }
                        },
                        trackId = group.lines.filterIsInstance<GeoObject.Track>()
                            .firstNotNullOfOrNull { it.trackId },
                    )
                }
                write(listOf(parent, routeName), routeName, listOf(merged))
            }
            if (group.points.isNotEmpty()) {
                val target = listOf(parent, routeName, POINTS_DIR)
                if (group.rawKml != null && group.attachments.isNotEmpty()) {
                    writePointsKmz(target, routeName, group.points, group.rawKml, group.attachments)
                } else {
                    write(target, routeName, group.points)
                }
            }
        }
        return ExportResult(files = files, entries = entries, errors = errors)
    }

    private fun renameLine(line: GeoObject, name: String): GeoObject = when (line) {
        is GeoObject.Track -> line.copy(name = name)
        is GeoObject.Route -> line.copy(name = name)
        is GeoObject.Waypoint -> line
    }

    /** The Locus folder name must be a single clean line: newlines would corrupt the
     *  newline-joined route_folders mapping handed to the automation service. */
    private fun sanitizeFolderName(raw: String): String =
        raw.replace(ILLEGAL, "_").trim().ifBlank { "未命名路线" }

    /** Removes line Placemarks (gx:Track / LineString) from the original KML so the
     *  point KMZ carries only points; 2bulu line Placemarks are plain <Placemark>
     *  while point Placemarks carry an id attribute. The caller verifies the result
     *  by re-parsing, so an unexpected structure surfaces as an error, not bad data. */
    private fun stripLinePlacemarks(kml: String): String {
        val sb = StringBuilder(kml.length)
        var last = 0
        for (m in PLACEMARKS.findAll(kml)) {
            if (LINE_TAGS.any { m.value.contains(it) }) {
                sb.append(kml, last, m.range.first)
                last = m.range.last + 1
            }
        }
        sb.append(kml, last, kml.length)
        return sb.toString()
    }

    /** Sanitizes the name for use as a file name and resolves collisions with " (n)". */
    private fun uniqueFileName(raw: String, used: MutableSet<String>, ext: String): String {
        val base = raw.trim().ifEmpty { "未命名路线" }
            .replace(ILLEGAL, "_")
            .take(80)
        var candidate = "$base.$ext"
        var n = 2
        while (!used.add(candidate)) {
            candidate = "$base ($n).$ext"
            n++
        }
        return candidate
    }

    companion object {
        const val DEFAULT_PARENT_FOLDER = "南宁红房子"
        // Fixed name chosen by the user (2026-12-29 round 5); not derived from the route.
        const val POINTS_DIR = "路点"
        val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
        val PLACEMARKS = Regex("<Placemark[^>]*>.*?</Placemark>", RegexOption.DOT_MATCHES_ALL)
        val LINE_TAGS = listOf("<gx:Track", "<LineString", "<Track>")
    }
}
