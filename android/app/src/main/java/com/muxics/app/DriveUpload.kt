package com.muxics.app

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.TimeUnit

internal class DriveUploadState {
    private val ownerId = Session.userId

    fun requireOwner() {
        if (ownerId == null || ownerId != Session.userId) throw ApiError("Sign in to the account that started this upload")
    }

    var session: DriveUploadSession? = null
    var uploaded = false

    fun reset() {
        session = null
        uploaded = false
    }
}

internal class DriveSessionExpired : IOException("Google Drive upload expired. Retry to start a new upload.")

internal class DriveUploadSession(response: JSONObject, val size: Long) {
    private val url: HttpUrl = response.getString("url").toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.host in GOOGLE_HOSTS && it.port == 443 && it.username.isEmpty() &&
            it.password.isEmpty() && it.encodedPath == "/upload/drive/v3/files" && it.queryParameter("upload_id") != null
    } ?: throw ApiError("Invalid Google Drive upload URL")
    val completion: JSONObject = JSONObject()
        .put("fileId", response.getString("fileId"))
        .put("trackId", response.getString("trackId"))
        .also { j -> response.optString("connectionId").takeIf { it.isNotBlank() }?.let { j.put("connectionId", it) } }

    suspend fun send(
        mime: MediaType, resume: Boolean, open: () -> InputStream, progress: UploadProgressReporter,
        requireOwner: () -> Unit,
    ) {
        var offset = if (resume) confirmedOffset() else 0L
        progress.transferred(offset, confirmed = true)
        if (offset == size) return
        val job = currentCoroutineContext()
        DataInputStream(open().buffered()).use { input ->
            var skipped = 0L
            while (skipped < offset) {
                job.ensureActive()
                val n = input.skip(offset - skipped)
                if (n > 0) skipped += n else {
                    if (input.read() < 0) throw IOException("Audio file changed during upload")
                    skipped++
                }
            }
            val chunk = ByteArray(minOf(CHUNK_SIZE.toLong(), size - offset).toInt())
            while (offset < size) {
                job.ensureActive()
                val length = minOf(chunk.size.toLong(), size - offset).toInt()
                input.readFully(chunk, 0, length)
                val end = offset + length
                if (end == size && input.read() != -1) throw ApiError("Audio file changed during upload")
                var next = offset
                var stalls = 0
                while (next < end) {
                    job.ensureActive()
                    requireOwner()
                    val start = next
                    val body = object : RequestBody() {
                        override fun contentType() = mime
                        override fun contentLength() = end - start
                        override fun writeTo(sink: BufferedSink) {
                            var sent = start
                            while (sent < end) {
                                job.ensureActive()
                                val n = minOf(64 * 1024L, end - sent).toInt()
                                sink.write(chunk, (sent - offset).toInt(), n)
                                sent += n
                                progress.transferred(sent)
                            }
                        }
                    }
                    val accepted = request("bytes $start-${end - 1}/$size", body) ?: confirmedOffset()
                    if (accepted !in start..end) throw ApiError("Google Drive reported an unexpected upload range")
                    if (accepted == start && ++stalls >= 3) throw ApiError("Google Drive upload made no progress")
                    if (accepted > start) stalls = 0
                    progress.transferred(accepted, confirmed = accepted < end)
                    next = accepted
                }
                offset = end
            }
        }
    }

    private suspend fun confirmedOffset(): Long {
        repeat(3) { attempt ->
            request("bytes */$size", ByteArray(0).toRequestBody())?.let { return it }
            delay(1_000L shl attempt)
        }
        throw ApiError("Could not resume the Google Drive upload")
    }

    /** The Drive client carries no Ficxus credentials and never follows redirects. */
    private fun request(range: String, body: RequestBody): Long? {
        val response = try {
            client.newCall(Request.Builder().url(url).header("Content-Range", range).put(body).build()).execute()
        } catch (_: IOException) {
            return null
        }
        return response.use {
            when (it.code) {
                200, 201 -> size
                308 -> {
                    val header = it.header("Range") ?: return@use 0L
                    val last = Regex("bytes=0-(\\d+)").matchEntire(header)?.groupValues?.get(1)?.toLongOrNull()
                    if (last == null || last >= size - 1) throw ApiError("Google Drive reported an invalid upload range")
                    last + 1
                }
                404, 410 -> throw DriveSessionExpired()
                408, 429, in 500..599 -> null
                else -> throw ApiError("Google Drive rejected the upload (HTTP ${it.code})")
            }
        }
    }

    private companion object {
        const val CHUNK_SIZE = 4 * 1024 * 1024
        val GOOGLE_HOSTS = setOf("www.googleapis.com", "content.googleapis.com")
        val client = OkHttpClient.Builder().followRedirects(false).retryOnConnectionFailure(false)
            .connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS)
            .build()
    }
}
