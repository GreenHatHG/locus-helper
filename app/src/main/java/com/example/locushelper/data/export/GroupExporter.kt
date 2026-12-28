package com.example.locushelper.data.export

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.parser.GpxParser
import java.io.File
import javax.inject.Inject

/**
 * Writes one independent GPX per route group (AGENTS.md §6) plus one GPX holding the
 * unassigned waypoints. Every output file is re-parsed as a self-check (§8): a file
 * whose object count does not survive the round trip is reported as an error instead
 * of being passed on silently.
 */
class GroupExporter @Inject constructor() {

    /** One exported file plus the Locus route folder it should be imported into. */
    data class ExportEntry(val file: File, val targetFolder: String, val unassigned: Boolean)

    data class ExportResult(
        val files: List<File>,
        val entries: List<ExportEntry>,
        val errors: List<String>,
    )

    fun export(classification: Classifier.Classification, outputDir: File): ExportResult {
        outputDir.mkdirs()
        val files = mutableListOf<File>()
        val entries = mutableListOf<ExportEntry>()
        val errors = mutableListOf<String>()
        val usedNames = mutableSetOf<String>()

        fun writeGroup(name: String, objects: List<GeoObject>, unassigned: Boolean): File? {
            if (objects.isEmpty()) return null
            val out = File(outputDir, uniqueFileName(name, usedNames))
            GpxExporter().export(GeoFile(sourceName = out.name, objects = objects), out)
            files += out
            entries += ExportEntry(out, sanitizeFolderName(name), unassigned)
            val parsed = runCatching {
                out.reader().use { GpxParser(out.name).parse(it) }
            }.getOrElse { errors += "${out.name}: re-parse failed: ${it.message}"; return null }
            if (parsed.objects.size != objects.size) {
                errors += "${out.name}: round trip lost objects " +
                    "(${objects.size} -> ${parsed.objects.size})"
            }
            return out
        }

        for (group in classification.groups) {
            writeGroup(group.name, group.lines + group.points, unassigned = false)
        }
        writeGroup(UNASSIGNED_NAME, classification.unassignedPoints, unassigned = true)
        return ExportResult(files = files, entries = entries, errors = errors)
    }

    /** The Locus folder name must be a single clean line: newlines would corrupt the
     *  newline-joined route_folders mapping handed to the automation service. */
    private fun sanitizeFolderName(raw: String): String =
        raw.replace(ILLEGAL, "_").trim().ifBlank { "未命名路线" }

    /** Sanitizes the name for use as a file name and resolves collisions with " (n)". */
    private fun uniqueFileName(raw: String, used: MutableSet<String>): String {
        val base = raw.trim().ifEmpty { "未命名路线" }
            .replace(ILLEGAL, "_")
            .take(80)
        var candidate = "$base.gpx"
        var n = 2
        while (!used.add(candidate)) {
            candidate = "$base ($n).gpx"
            n++
        }
        return candidate
    }

    private companion object {
        val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")
        const val UNASSIGNED_NAME = "未分配地点"
    }
}
