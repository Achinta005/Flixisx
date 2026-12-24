package com.muxics.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/** The partial file stays private until its full length and, after a resume, its checksum are verified. */
internal class OfflineTransfer(private val file: File) {
    private var expectedSize = -1L
    private var resumable = false

    fun offset(): Long {
        val length = file.length()
        return if (resumable && (expectedSize < 0 || length < expectedSize)) length else 0
    }

    fun restart() {
        resumable = false
        expectedSize = -1L
        file.delete()
    }

    suspend fun write(
        response: Response,
        offset: Long,
        progress: suspend (received: Long, expected: Long) -> Unit,
    ): Boolean {
        val body = response.body ?: throw ApiError("Empty response")
        val append = response.code == 206 && offset > 0
        val checksum = if (append) response.header("X-Flixisx-Content-Sha256") else null
        val total = if (append) parseRange(response.header("Content-Range"), offset) else body.contentLength()
        if (response.code == 206 && (!append || total <= offset ||
                checksum == null || !SHA256.matches(checksum))) {
            if (offset == 0L) throw ApiError("Unexpected partial download")
            restart()
            return false
        }

        expectedSize = total
        var received = if (append) offset else 0L
        var reported = received
        val buffer = ByteArray(128 * 1024)
        val job = currentCoroutineContext()
        body.byteStream().use { input ->
            FileOutputStream(file, append).use { output ->
                resumable = true
                var lastUpdate = 0L
                while (true) {
                    job.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    received += read
                    if (total >= 0 && received > total) {
                        resumable = false
                        throw ApiError("Download exceeded the expected size")
                    }
                    output.write(buffer, 0, read)
                    val now = System.nanoTime()
                    if (now - lastUpdate >= 250_000_000L) {
                        lastUpdate = now
                        reported = received
                        progress(received, total)
                    }
                }
            }
        }
        if (received != reported) progress(received, total)
        if (received == 0L || (total >= 0 && received != total)) throw IOException("Incomplete download")
        if (checksum != null && !matchesChecksum(checksum, buffer)) {
            restart()
            return false
        }
        return true
    }

    private suspend fun matchesChecksum(expected: String, buffer: ByteArray): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val job = currentCoroutineContext()
        file.inputStream().use { input ->
            while (true) {
                job.ensureActive()
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        return actual.equals(expected, ignoreCase = true)
    }

    private fun parseRange(header: String?, offset: Long): Long {
        val range = CONTENT_RANGE.matchEntire(header.orEmpty()) ?: return -1
        val (start, end, total) = range.destructured
        val size = total.toLongOrNull() ?: return -1
        return if (start.toLongOrNull() == offset && end.toLongOrNull() == size - 1) size else -1
    }

    private companion object {
        val CONTENT_RANGE = Regex("bytes (\\d+)-(\\d+)/(\\d+)")
        val SHA256 = Regex("[0-9a-fA-F]{64}")
    }
}
