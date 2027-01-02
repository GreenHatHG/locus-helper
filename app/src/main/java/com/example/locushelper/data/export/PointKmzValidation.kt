package com.example.locushelper.data.export

import com.example.locushelper.data.model.GeoObject
import com.example.locushelper.data.parser.KmlParser
import java.io.File
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

internal fun validatePointKmz(file: File, waypointCount: Int, resourcePaths: Set<String>) {
    ZipFile(file).use { zip ->
        fun readEntry(path: String, read: (CheckedInputStream, Long) -> Unit) {
            val entry = zip.getEntry(path)?.takeUnless { it.isDirectory }
                ?: error("point KMZ is missing $path")
            val crc = CRC32()
            CheckedInputStream(zip.getInputStream(entry), crc).use { read(it, entry.size) }
            check(crc.value == entry.crc) { "point KMZ entry failed CRC check: $path" }
        }

        readEntry("doc.kml") { input, _ ->
            val objects = input.reader(Charsets.UTF_8).use { KmlParser(file.name).parse(it).objects }
            check(objects.size == waypointCount && objects.all { it is GeoObject.Waypoint }) {
                "point KMZ round trip changed the waypoint count"
            }
        }

        val buffer = ByteArray(16 * 1024)
        for (path in resourcePaths) {
            readEntry(path) { input, size ->
                var bytesRead = 0L
                var count = input.read(buffer)
                while (count != -1) {
                    bytesRead += count
                    count = input.read(buffer)
                }
                check(bytesRead == size) { "point KMZ entry has the wrong size: $path" }
            }
        }
        check(zip.size() == resourcePaths.size + 1) { "point KMZ contains unexpected entries" }
    }
}
