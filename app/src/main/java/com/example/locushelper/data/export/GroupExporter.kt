package com.example.locushelper.data.export

import com.example.locushelper.data.classifier.Classifier
import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.parser.GpxParser
import java.io.File
import javax.inject.Inject

/**
 * Writes each confirmed group as the two-level Locus folder plan:
 *
 * ```
 * <路线名>/
 * ├── 轨迹文件/                ← one GPX per line object
 * │   ├── <路线名>-1.gpx       ← several lines: <路线名>-1, <路线名>-2 …
 * │   └── <轨迹名>.gpx         ← exactly one line: its own name from the source file
 * └── <路线名>/
 *     └── <路线名>.gpx         ← every waypoint of the group in one file
 * ```
 *
 * A group without line objects (pure waypoint file) exports just the waypoint file at
 * the top level; a group without waypoints has no second level. Every output file is
 * re-parsed as a self-check (§8): a file whose object count does not survive the round
 * trip is reported as an error instead of being passed on silently.
 */
class GroupExporter @Inject constructor() {

    /** One exported file plus the Locus folder path (root → leaf) it should land in. */
    data class ExportEntry(val file: File, val targetFolderPath: List<String>)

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

        fun write(targetPath: List<String>, baseName: String, objects: List<GeoObject>) {
            val out = File(outputDir, uniqueFileName(baseName, usedNames))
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

        for (group in classification.groups) {
            val routeName = sanitizeFolderName(group.name)
            group.lines.forEachIndexed { i, line ->
                val base = if (group.lines.size == 1) {
                    sanitizeFolderName(line.name.orEmpty()).ifBlank { routeName }
                } else {
                    "$routeName-${i + 1}"
                }
                write(listOf(routeName, TRACKS_DIR), base, listOf(line))
            }
            if (group.points.isNotEmpty()) {
                val targetPath =
                    if (group.lines.isEmpty()) listOf(routeName) else listOf(routeName, routeName)
                write(targetPath, routeName, group.points)
            }
        }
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
        const val TRACKS_DIR = "轨迹文件"
    }
}
