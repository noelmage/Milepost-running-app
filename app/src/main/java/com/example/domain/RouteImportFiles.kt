package com.example.domain

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

internal const val MAX_IMPORT_BYTES = 5 * 1024 * 1024
private const val MAX_KMZ_ENTRIES_CHECKED = 50

internal fun readKmlFromKmz(archiveBytes: ByteArray, cacheDirectory: File): Result<ByteArray> {
    val tooLarge = "The KML route inside the KMZ exceeds the 5 MB size limit."
    return try {
        val archiveFile = File.createTempFile("route-", ".kmz", cacheDirectory)
        try {
            archiveFile.writeBytes(archiveBytes)
            ZipFile(archiveFile).use { archive ->
                // Inspect the entry names without decompressing any of their contents.
                val route = archive.entries().asSequence().take(MAX_KMZ_ENTRIES_CHECKED)
                    .firstOrNull { !it.isDirectory && it.name.endsWith(".kml", ignoreCase = true) }
                    ?: return Result.failure(IllegalArgumentException("KMZ archive did not contain a readable KML map."))

                if (route.size > MAX_IMPORT_BYTES) {
                    return Result.failure(IllegalArgumentException(tooLarge))
                }
                val routeBytes = archive.getInputStream(route).use { readBoundedBytes(it, MAX_IMPORT_BYTES) }
                    ?: return Result.failure(IllegalArgumentException(tooLarge))
                Result.success(routeBytes)
            }
        } finally {
            archiveFile.delete()
        }
    } catch (e: IOException) {
        Result.failure(IllegalArgumentException("Could not read the KMZ archive.", e))
    }
}

internal fun readBoundedBytes(stream: InputStream, maxBytes: Int): ByteArray? {
    val buffer = ByteArrayOutputStream()
    val chunk = ByteArray(8192)
    while (true) {
        val remaining = maxBytes - buffer.size()
        val read = stream.read(chunk, 0, minOf(chunk.size, remaining + 1))
        if (read == -1) return buffer.toByteArray()
        if (read > remaining) return null
        buffer.write(chunk, 0, read)
    }
}
