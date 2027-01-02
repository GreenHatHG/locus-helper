package com.example.locushelper.data.export

import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PointKmzValidationTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `checks a KMZ with more than 40 MiB of resources`() {
        val paths = (1..6).map { "files/photo-$it.jpg" }.toSet()
        val chunk = ByteArray(16 * 1024) { it.toByte() }
        val file = kmz {
            for (path in paths) {
                putNextEntry(ZipEntry(path))
                repeat(512) { write(chunk) }
                closeEntry()
            }
            writeKml()
        }

        validatePointKmz(file, 1, paths)
    }

    @Test
    fun `rejects a missing resource`() {
        val file = kmz { writeKml() }

        val error = assertThrows(IllegalStateException::class.java) {
            validatePointKmz(file, 1, setOf("files/missing.jpg"))
        }
        assertTrue(error.message.orEmpty().contains("missing files/missing.jpg"))
    }

    @Test
    fun `rejects a changed waypoint count`() {
        val file = kmz { writeKml() }

        val error = assertThrows(IllegalStateException::class.java) {
            validatePointKmz(file, 2, emptySet())
        }
        assertTrue(error.message.orEmpty().contains("changed the waypoint count"))
    }

    @Test
    fun `rejects a corrupt resource even when its entry is present`() {
        val path = "files/photo.jpg"
        val image = byteArrayOf(1, 2, 3)
        val file = kmz {
            putNextEntry(ZipEntry(path).apply {
                method = ZipEntry.STORED
                size = image.size.toLong()
                crc = CRC32().apply { update(image) }.value
            })
            write(image)
            closeEntry()
            writeKml()
        }
        RandomAccessFile(file, "rw").use { zip ->
            zip.seek(26L)
            val nameLength = zip.readUnsignedByte() + 256 * zip.readUnsignedByte()
            val extraLength = zip.readUnsignedByte() + 256 * zip.readUnsignedByte()
            zip.seek(30L + nameLength + extraLength)
            zip.writeByte(0)
        }

        val error = assertThrows(IllegalStateException::class.java) {
            validatePointKmz(file, 1, setOf(path))
        }
        assertTrue(error.message.orEmpty().contains("CRC check: $path"))
    }

    private fun kmz(write: ZipOutputStream.() -> Unit): File = tmp.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use(write)
    }

    private fun ZipOutputStream.writeKml() {
        putNextEntry(ZipEntry("doc.kml"))
        write("""<kml xmlns="http://www.opengis.net/kml/2.2"><Placemark>
            <Point><coordinates>121,25</coordinates></Point></Placemark></kml>""".toByteArray())
        closeEntry()
    }
}
