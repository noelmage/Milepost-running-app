package com.example.domain

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class RouteImportFilesTest {
    @get:Rule
    val cache = TemporaryFolder()

    @Test
    fun `selects the first KML file and removes the temporary archive`() {
        val route = "<kml><Document><name>Race route</name></Document></kml>".toByteArray()
        val archive = kmz(
            "description.txt" to "Course overview".toByteArray(),
            "routes/race.KML" to route,
            "other.kml" to "<kml/>".toByteArray()
        )

        assertArrayEquals(route, readKmlFromKmz(archive, cache.root).getOrThrow())
        assertEquals(0, cache.root.listFiles()!!.size)
    }

    @Test
    fun `rejects KML above the expanded byte limit`() {
        val archive = kmz("route.kml" to ByteArray(MAX_IMPORT_BYTES + 1))

        val failure = readKmlFromKmz(archive, cache.root).exceptionOrNull()

        assertEquals("The KML route inside the KMZ exceeds the 5 MB size limit.", failure?.message)
        assertEquals(0, cache.root.listFiles()!!.size)
    }

    @Test
    fun `rejects an invalid archive and removes its temporary file`() {
        val failure = readKmlFromKmz("Invalid KMZ file.".toByteArray(), cache.root).exceptionOrNull()

        assertEquals("Could not read the KMZ archive.", failure?.message)
        assertEquals(0, cache.root.listFiles()!!.size)
    }

    @Test
    fun `bounded reader accepts the limit and rejects one byte more`() {
        val withinLimit = byteArrayOf(1, 2, 3)
        val overLimit = byteArrayOf(1, 2, 3, 4)

        assertArrayEquals(withinLimit, readBoundedBytes(withinLimit.inputStream(), 3))
        assertNull(readBoundedBytes(overLimit.inputStream(), 3))
    }

    private fun kmz(vararg entries: Pair<String, ByteArray>): ByteArray {
        val buffer = ByteArrayOutputStream()
        ZipOutputStream(buffer).use { archive ->
            for ((path, contents) in entries) {
                archive.putNextEntry(ZipEntry(path))
                archive.write(contents)
                archive.closeEntry()
            }
        }
        return buffer.toByteArray()
    }
}
