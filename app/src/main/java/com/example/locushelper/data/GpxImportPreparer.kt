package com.example.locushelper.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.example.locushelper.data.export.GpxExporter
import com.example.locushelper.data.model.GeoFile
import com.example.locushelper.data.parser.GpxParser
import com.example.locushelper.data.parser.KmlParser
import com.example.locushelper.data.parser.KmzParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.File

/**
 * Prepares SAF-selected files for the accessibility import flow: each Uri is parsed
 * into the IR and re-exported as a real GPX file in the cache. One failing file must
 * never block the others, so every result carries its own success/failure status.
 */
class GpxImportPreparer(private val context: Context) {

    sealed interface FileStatus {
        /** geoFile is the parsed IR; gpxFile is the round-trip export for direct import. */
        data class Parsed(
            val gpxFile: File,
            val geoFile: GeoFile,
            val objectCount: Int,
            val warnings: List<String>,
        ) : FileStatus

        /** File parsed fine but contains no geographic objects; never queued for import. */
        data object Empty : FileStatus

        data class Failed(val message: String) : FileStatus
    }

    data class PreparedFile(val uri: Uri, val displayName: String, val status: FileStatus) {
        val isError: Boolean get() = status is FileStatus.Failed
    }

    suspend fun prepare(uri: Uri): PreparedFile = withContext(Dispatchers.IO) {
        // DisplayName lookup can throw too (revoked grant, dead provider), so it shares
        // the per-file catch: one bad Uri must never take down the whole batch.
        var name = "unknown.gpx"
        val status = try {
            name = queryDisplayName(uri)
            parseAndExport(uri, name)
        } catch (e: Exception) {
            FileStatus.Failed(e.message ?: e.javaClass.simpleName)
        }
        PreparedFile(uri, name, status)
    }

    /**
     * Called when a new file selection starts: cache files from the previous batch are
     * obsolete (the automation service reads paths from prefs, which get overwritten).
     */
    fun clearStaleImports() {
        context.cacheDir.listFiles { f -> f.name.startsWith("import-") }?.forEach { it.delete() }
    }

    private fun parseAndExport(uri: Uri, name: String): FileStatus {
        val content = context.contentResolver.openInputStream(uri)
            ?: return FileStatus.Failed("无法读取文件内容")
        // Read fully as bytes first: KMZ needs the raw container, not a decoded Reader.
        val bytes = content.use { it.readBytes() }
        val geoFile = when {
            name.endsWith(".kmz", ignoreCase = true) -> KmzParser(name).parse(bytes)
            name.endsWith(".kml", ignoreCase = true) ->
                KmlParser(name).parse(ByteArrayInputStream(bytes).reader())
            name.endsWith(".gpx", ignoreCase = true) ->
                GpxParser(name).parse(ByteArrayInputStream(bytes).reader())
            else -> throw IllegalArgumentException("不支持的文件类型（需要 .gpx / .kml / .kmz）")
        }
        if (geoFile.objects.isEmpty()) return FileStatus.Empty
        val out = File(context.cacheDir, "import-${System.nanoTime()}.gpx")
        GpxExporter().export(geoFile, out)
        return FileStatus.Parsed(out, geoFile, geoFile.objects.size, geoFile.warnings)
    }

    private fun queryDisplayName(uri: Uri): String {
        context.contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.let { return it }
            }
        }
        return uri.lastPathSegment ?: "unknown.gpx"
    }
}
