package com.example.locushelper.data.parser

import java.io.File
import java.io.InputStream

internal fun spoolKml(input: InputStream, directory: File? = null): File {
    val file = File.createTempFile("locus-kml-", ".kml", directory)
    try {
        file.outputStream().buffered().use { output ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
        }
        return file
    } catch (error: Exception) {
        file.delete()
        throw error
    }
}
