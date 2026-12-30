package com.muxics.app

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

fun fmtSize(b: Long): String = if (b >= 1_000_000_000) "%.1f GB".format(b / 1e9) else "%.1f MB".format(b / 1e6)

// ── Prefs (server URL + offline cache of the library) ────────────────────────
class Prefs(ctx: Context) {
    val appCtx: Context = ctx.applicationContext
    private val sp = ctx.applicationContext.getSharedPreferences("muxics", Context.MODE_PRIVATE)
    val serverUrl: String get() = Config.BASE_URL
    fun cache(k: String): String? = sp.getString("c_$k", null)
    fun putCache(k: String, v: String) = sp.edit().putString("c_$k", v).apply()
    /** Forget everything cached for the previous account (library cache, recents, recently played). */
    fun wipeUserData() {
        val e = sp.edit()
        sp.all.keys.filter { it.startsWith("c_") || it == "played" || it == "recent" || it == "recent_mix" }.forEach { e.remove(it) }
        e.apply()
    }
    var offlineEnabled: Boolean
        get() = sp.getBoolean("offline_enabled", false)
        set(v) = sp.edit().putBoolean("offline_enabled", v).apply()
    var wifiOnly: Boolean
        get() = sp.getBoolean("download_wifi_only", true)
        set(v) = sp.edit().putBoolean("download_wifi_only", v).apply()
    /** "off", "full" (whole music library) or "selective" (chosen playlists/folders). */
    var offlineMode: String
        get() = sp.getString("offline_mode", null) ?: if (offlineEnabled) "full" else "off"
        set(v) = sp.edit().putString("offline_mode", v).putBoolean("offline_enabled", v == "full").apply()
    /** Track ids, most recently played first. */
    /** Library and YouTube plays interleaved, newest first (track ids; YouTube ones are "youtube:<id>"). */
    var recentMix: List<String>
        get() = sp.getString("recent_mix", "")!!.split(',').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("recent_mix", v.take(50).joinToString(",")).apply()
    var played: List<String>
        get() = sp.getString("played", "")!!.split(',').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("played", v.take(20).joinToString(",")).apply()
    /** Flixisx: saved video ids. */
    var watchlist: Set<String>
        get() = sp.getString("watchlist", "")!!.split(',').filter { it.isNotBlank() }.toSet()
        set(v) = sp.edit().putString("watchlist", v.joinToString(",")).apply()
    /** Flixisx: watched fraction per video id, stored as "id:0.42,id:0.9". */
    var vprogress: Map<String, Float>
        get() = sp.getString("vprogress", "")!!.split(',').mapNotNull { it.split(':').let { p -> if (p.size == 2) p[1].toFloatOrNull()?.let { f -> p[0] to f } else null } }.toMap()
        set(v) = sp.edit().putString("vprogress", v.entries.joinToString(",") { "${it.key}:${it.value}" }).apply()
    var recent: List<String>
        get() = sp.getString("recent", "")!!.split('\u0001').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("recent", v.take(8).joinToString("\u0001")).apply()
    /** Back/forward skip interval (5, 10, or 15 seconds) for music and video playback. */
    var skipSeconds: Int
        get() = sp.getInt("skip_seconds", 10).let { if (it == 5 || it == 15) it else 10 }
        set(v) = sp.edit().putInt("skip_seconds", if (v == 5 || v == 15) v else 10).apply()
}

// ── API ───────────────────────────────────────────────────────────────────
class Api(private val prefs: Prefs) {
    val http: OkHttpClient = Session.client(prefs.appCtx)
    private val json = "application/json".toMediaType()
    private val base get() = "${prefs.serverUrl}$FLIXISX_API_PATH"
    val library = LibraryApi { method, path, body -> call(method, path, body?.let { JSONObject(it.toString()) }) }

    fun sharedStreamUrl(id: String) = "$base/shared/${streamPath(id)}"
    fun streamUrl(id: String) = "$base/${streamPath(id)}"

    data class DriveStreamSession(
        val mode: String,
        val url: String,
        val accessToken: String?,
        val expiresAtSec: Long?,
    ) {
        fun isValidDirectDrive(): Boolean {
            if (mode != "direct-drive") return false
            val token = accessToken?.trim().orEmpty()
            if (token.isEmpty()) return false
            val parsed = url.toHttpUrlOrNull() ?: return false
            return parsed.isHttps &&
                parsed.port == 443 &&
                parsed.username.isEmpty() &&
                parsed.password.isEmpty() &&
                isDriveMediaHost(parsed.host)
        }

        fun isExpiringSoon(): Boolean {
            val exp = expiresAtSec ?: return false
            val nowSec = System.currentTimeMillis() / 1000L
            return exp > 0L && exp <= nowSec + 30L
        }
    }

    /** Clean HTTP client for Google Drive direct streaming — never sends Flixisx login tokens to Google. */
    internal val directDriveHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    fun discardDriveSession(id: String) {
        driveSessions.remove(id)
    }

    /** Called by Media3 on its loader thread. Returns a valid direct-drive session or null to fall back to proxy. */
    fun resolveDirectDriveBlocking(id: String): DriveStreamSession? {
        driveSessions[id]?.takeIf { it.isValidDirectDrive() && !it.isExpiringSoon() }?.let { return it }
        return try {
            val req = Request.Builder()
                .url("$base/stream/$id/session")
                .post("{}".toRequestBody(json))
                .build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val raw = resp.body?.string() ?: return null
                val o = JSONObject(raw)
                val rawExp = o.opt("expiresAt")?.toString()?.toLongOrNull()
                val expSec = rawExp?.let { if (it > 10_000_000_000L) it / 1000L else it }
                val session = DriveStreamSession(
                    mode = o.optString("mode"),
                    url = o.optString("url"),
                    accessToken = o.optString("accessToken").ifBlank { null },
                    expiresAtSec = expSec,
                )
                if (session.isValidDirectDrive()) {
                    driveSessions[id] = session
                    session
                } else {
                    null
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val driveSessions = java.util.concurrent.ConcurrentHashMap<String, DriveStreamSession>()

        internal fun isDriveMediaHost(host: String?): Boolean = host in setOf(
            "www.googleapis.com",
            "content.googleapis.com",
            "drive.googleapis.com",
            "drive.google.com",
            "drive.usercontent.google.com",
        )
    }

    // Signed media URLs already authorize the request. Keep the app's login out of it.
    internal val workerMediaHttp: OkHttpClient by lazy {
        http.newBuilder().apply {
            interceptors().clear()
            authenticator(Authenticator.NONE)
            followRedirects(false)
        }.build()
    }

    internal suspend fun offlineTickets(ids: List<String>) =
        JSONObject(call("POST", "stream/tickets", JSONObject().put("ids", JSONArray(ids))))

    fun coverUrl(id: String, v: Int = 0) = "$base/${coverPath(id, v)}"
    fun artworkUrl(track: Track): Any? =
        if (track.shared) {
            if (!track.hasCover) null else coil.request.ImageRequest.Builder(prefs.appCtx)
                .data("$base/shared/${coverPath(track.id)}")
                .diskCachePolicy(coil.request.CachePolicy.DISABLED)
                .memoryCachePolicy(coil.request.CachePolicy.DISABLED).build()
        } else
        track.externalArtworkUrl ?: if (track.hasCover && track.youtubeVideoId == null) coverUrl(track.id, track.thumbV) else null

    private suspend fun call(method: String, path: String, body: JSONObject? = null, headers: Map<String, String> = emptyMap()): String = withContext(Dispatchers.IO) {
        val rb = if (method == "GET" || method == "DELETE" && body == null) null else (body?.toString() ?: "{}").toRequestBody(json)
        // Only GETs are retried on 429: they are safe to repeat. Writes surface the error instead of risking a double action.
        var attempt = 0
        while (true) {
            val r = http.newCall(Request.Builder().url("$base/$path").method(method, rb).apply { headers.forEach { (k, v) -> header(k, v) } }.build()).execute()
            if (r.code == 429 && method == "GET" && attempt < 3) { val w = retryDelayMs(r, attempt++); r.close(); delay(w); continue }
            return@withContext r.use { check(it) }
        }
        @Suppress("UNREACHABLE_CODE") ""
    }

    /** Server told us to slow down (HTTP 429): honour Retry-After (seconds) if present, else back off 2s, 4s, 8s. */
    private fun retryDelayMs(r: Response, attempt: Int): Long =
        (r.header("Retry-After")?.trim()?.toLongOrNull()?.times(1000) ?: (2000L shl attempt)).coerceIn(1000L, 30_000L)

    private fun check(r: Response): String {
        val s = r.body?.string().orEmpty()
        if (!r.isSuccessful) {
            val msg = runCatching { JSONObject(s).optString("message") }.getOrNull()?.takeIf { it.isNotBlank() }
            throw ApiError(msg ?: when (r.code) { 404 -> "Not found on the server (is it updated?)"; 429 -> "Server is busy, try again in a moment"; else -> "Server error (${r.code})" }, r.code)
        }
        return s
    }

    suspend fun playlistYoutubeAdd(id: String, tracks: List<Track>) = library.playlistYoutubeAdd(id, tracks)
    suspend fun playlistYoutubeRemove(id: String, videoId: String) = library.playlistYoutubeRemove(id, videoId)
    /** More library songs like this playlist (server side), for the auto-queue once it has all been played. */
    suspend fun playlistNext(id: String, limit: Int = 8) = call("GET", "playlists/$id/next?limit=$limit")
    suspend fun login(email: String, password: String) = library.login(email, password)
    suspend fun register(name: String, email: String, password: String) = library.register(name, email, password)
    suspend fun logout() = library.logout()

    suspend fun ytStatus() = library.youtubeStatus()
    suspend fun ytLink(serverAuthCode: String) = call("POST", "youtube/link", JSONObject().put("serverAuthCode", serverAuthCode))
    suspend fun ytTaste(refresh: Boolean = false) = library.youtubeTaste(refresh)
    suspend fun ytUnlink() = library.youtubeUnlink()
    suspend fun unifiedTaste(refresh: Boolean = false) = library.unifiedTaste(refresh)
    suspend fun homeMusicKeywords() = library.homeMusicKeywords()
    internal suspend fun recordListening(report: ListeningReport): String {
        val t = report.track
        val body = JSONObject()
            .put("ownerId", report.ownerId)
            .put("eventId", report.eventId)
            .put("id", t.id)
            .put("source", if (t.youtubeVideoId != null) "youtube" else "library")
            .put("youtubeVideoId", t.youtubeVideoId.orEmpty())
            .put("title", t.title)
            .put("artist", t.artist)
            .put("album", t.album)
            .put("artwork", t.externalArtworkUrl.orEmpty())
            .put("duration", report.durationSeconds)
            .put("listenedSeconds", report.listenedSeconds)
            .put("completionRatio", report.completionRatio)
        return call("POST", if (report.skipped) "taste/skip" else "taste/play", body)
    }
    suspend fun recordTasteSkip(artist: String = "", title: String = "") = library.recordTasteSkip(artist, title)
    suspend fun recordTasteSearch(query: String) = library.recordTasteSearch(query)
    suspend fun updateTasteControls(
        pinnedArtists: List<String>? = null,
        mutedArtists: List<String>? = null,
        clearHistory: Boolean? = null,
    ) = library.updateTasteControls(pinnedArtists, mutedArtists, clearHistory)

    suspend fun driveList() = library.driveList()
    suspend fun driveLink(serverAuthCode: String) = call("POST", "drive/link", JSONObject().put("serverAuthCode", serverAuthCode))
    suspend fun driveUnlink(id: String) = library.driveUnlink(id)
    suspend fun driveLocations(id: String) = call("GET", "drive/connections/$id/locations")
    suspend fun driveFolders(id: String, parent: String, location: String) = call(
        "GET", "drive/connections/$id/folders?parent=${java.net.URLEncoder.encode(parent, "UTF-8")}&location=${java.net.URLEncoder.encode(location, "UTF-8")}",
    )
    suspend fun createDriveFolder(id: String, parent: String, name: String, location: String) = call(
        "POST", "drive/connections/$id/folders",
        JSONObject().put("name", name).put("parent", parent).put("location", location),
    )
    suspend fun createVideoCategory(name: String, parentId: String?) = call("POST", "folders",
        JSONObject().put("name", name).put("kind", "video").put("parentId", parentId))
    suspend fun categorizeVideo(id: String, folderId: String?) = call("PATCH", "videos/$id/category",
        JSONObject().put("folderId", folderId ?: JSONObject.NULL))
    suspend fun omitVideo(id: String) = call("PUT", "videos/$id/omit", JSONObject())
    suspend fun driveSync(id: String) = library.driveSync(id)
    suspend fun driveSyncAll() = library.driveSyncAll()

    suspend fun tracks() = library.tracks()
    suspend fun folders() = library.folders()
    suspend fun playlists() = library.playlists()
    suspend fun playlist(id: String) = library.playlist(id)
    suspend fun playlistOrders() = library.playlistOrders()
    /** Flixisx: import/refresh videos from the Drive video folder. Returns {added, updated, removed, ...}. */
    suspend fun syncVideos() = call("POST", "video/sync", JSONObject())

    suspend fun createFolder(name: String, parentId: String? = null, description: String = "", titleFont: String = "default") =
        library.createFolder(name, parentId, description, titleFont)
    suspend fun updateFolder(id: String, name: String, description: String, titleFont: String) =
        library.updateFolder(id, name, description, titleFont)
    suspend fun folderImage(id: String, bytes: ByteArray, mime: String) = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("image", "cover", bytes.toRequestBody(mime.toMediaType())).build()
        http.newCall(Request.Builder().url("$base/folders/$id/image").post(body).build()).execute().use { check(it) }
    }
    suspend fun removeFolderImage(id: String) = library.removeFolderImage(id)
    suspend fun deleteFolder(id: String) = library.deleteFolder(id)
    suspend fun createPlaylist(name: String, desc: String) = library.createPlaylist(name, desc)
    suspend fun renamePlaylist(id: String, name: String) = library.renamePlaylist(id, name)
    suspend fun deletePlaylist(id: String) = library.deletePlaylist(id)
    suspend fun addToPlaylist(id: String, trackIds: List<String>) = library.addToPlaylist(id, trackIds)
    suspend fun removeFromPlaylist(id: String, trackId: String) = library.removeFromPlaylist(id, trackId)
    suspend fun reorderPlaylist(id: String, trackIds: List<String>) = library.reorderPlaylist(id, trackIds)

    suspend fun favourites() = library.favourites()
    suspend fun toggleFavourite(
        kind: String,
        itemId: String,
        title: String = "",
        subtitle: String = "",
        artwork: String = "",
        duration: Int = 0,
        url: String = "",
    ) = library.toggleFavourite(kind, itemId, title, subtitle, artwork, duration, url)

    suspend fun deleteTrack(id: String) = library.deleteTrack(id)
    suspend fun renameTrack(t: Track, title: String) = call(
        "PATCH", "tracks/${java.net.URLEncoder.encode(t.id, "UTF-8")}",
        JSONObject().put("title", title.trim()).put("artist", t.artist).put("album", t.album),
    )
    suspend fun copyTrack(id: String, folderId: String) = library.copyTrack(id, folderId)
    suspend fun moveTrack(id: String, folderId: String) = library.moveTrack(id, folderId)
    suspend fun editTrack(id: String, title: String, artist: String, album: String) = library.editTrack(id, title, artist, album)

    internal fun upload(
        folderId: String, name: String, mime: String, size: Long, state: DriveUploadState,
        video: VideoTarget? = null, open: () -> InputStream,
    ): Flow<UploadProgress> = channelFlow {
        uploadFile(folderId, name, mime, size, state, open, video) { trySend(it) }
    }.buffer(Channel.CONFLATED).flowOn(Dispatchers.IO)

    private suspend fun uploadFile(
        folderId: String, name: String, mime: String, size: Long, state: DriveUploadState,
        open: () -> InputStream, video: VideoTarget?, publish: (UploadProgress) -> Unit,
    ) {
        state.requireOwner()
        val staged = if (size <= 0) File.createTempFile("drive-upload-", ".audio", prefs.appCtx.cacheDir) else null
        try {
            if (staged != null) open().use { input -> staged.outputStream().use { input.copyTo(it) } }
            val source: () -> InputStream = if (staged == null) open else { { staged.inputStream() } }
            val bytes = staged?.length() ?: size
            if (bytes <= 0) throw ApiError(if (video == null) "The audio file is empty" else "The video file is empty")
            val progress = UploadProgressReporter(bytes, publish)
            val contentType = mime.substringBefore(';').trim().ifBlank { "application/octet-stream" }
            if (state.session?.size != bytes) state.reset()
            val resume = state.session != null
            val session = state.session ?: try {
                val body = if (video != null) JSONObject().put("connectionId", video.connectionId).put("driveFolderId", video.driveFolderId).put("categoryId", video.categoryId).put("name", name)
                    .put("mimeType", contentType).put("size", bytes)
                else JSONObject().put("folderId", folderId).put("name", name).put("mimeType", contentType).put("size", bytes)
                DriveUploadSession(JSONObject(call("POST", if (video != null) "drive/upload/session" else "upload/session", body)), bytes)
                    .also { state.session = it }
            } catch (e: ApiError) {
                if (video != null || e.status != 404 || e.message?.startsWith("Cannot POST ") != true) throw e
                uploadViaServer(folderId, name, contentType, bytes, source, progress)
                return
            }
            if (!state.uploaded) {
                try {
                    session.send(contentType.toMediaType(), resume, source, progress, state::requireOwner)
                    state.uploaded = true
                } catch (e: DriveSessionExpired) {
                    // A lost final response can leave a complete file even after the session URI expires.
                    state.requireOwner()
                    try {
                        progress.finalizing()
                        call("POST", if (video != null) "drive/upload/complete" else "upload/complete", session.completion)
                        state.reset()
                        return
                    } catch (failure: ApiError) {
                        if (failure.status != 404) throw failure
                        state.reset()
                        throw ApiError(e.message ?: "Google Drive upload expired")
                    }
                }
            }
            state.requireOwner()
            progress.finalizing()
            call("POST", if (video != null) "drive/upload/complete" else "upload/complete", session.completion)
            state.reset()
        } finally {
            staged?.delete()
        }
    }

    /** Compatibility with servers that predate direct uploads. */
    private suspend fun uploadViaServer(
        folderId: String, name: String, mime: String, size: Long, open: () -> InputStream,
        progress: UploadProgressReporter,
    ) {
        var attempt = 0
        while (true) {
            progress.transferred(0, confirmed = true)
            val fileBody = object : RequestBody() {
                override fun contentType() = mime.toMediaType()
                override fun contentLength() = size
                override fun writeTo(sink: BufferedSink) {
                    open().use { input ->
                        val buffer = ByteArray(32 * 1024)
                        var sent = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            sink.write(buffer, 0, count)
                            sent += count
                            progress.transferred(sent)
                        }
                    }
                    progress.finalizing()
                }
            }
            val body = MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("folderId", folderId).addFormDataPart("file", name, fileBody).build()
            val wait = http.newCall(Request.Builder().url("$base/upload").post(body).build()).execute().use { response ->
                if (response.code == 429 && attempt < 4) retryDelayMs(response, attempt++) else {
                    check(response)
                    return
                }
            }
            progress.transferred(0, confirmed = true)
            delay(wait)
        }
    }

}

fun Throwable.friendly(): String = when (this) {
    is ApiError -> message ?: "Server error"
    is IOException -> "Can't reach the server — check your connection"
    else -> message ?: "Something went wrong"
}
