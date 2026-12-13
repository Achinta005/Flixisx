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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.io.IOException
import java.util.concurrent.TimeUnit

// ── Models ────────────────────────────────────────────────────────────────
data class Track(
    val id: String, val title: String, val artist: String, val album: String, val duration: Int,
    val folderId: String, val mimeType: String, val size: Long, val hasCover: Boolean,
    /** ISO-8601 upload time from the server; sorts correctly as plain text. */
    val createdAt: String = "",
    val kind: String = "audio", val width: Int = 0, val height: Int = 0,
    /** Poster version (bumps when the server regenerates the poster) so the image cache refreshes. */
    val thumbV: Int = 0,
    val youtubeVideoId: String? = null,
    val externalArtworkUrl: String? = null,
)
data class Folder(
    val id: String, val name: String, val color: String, val trackCount: Int, val kind: String = "audio",
    val parentId: String? = null, val description: String = "", val titleFont: String = "default", val imageUrl: String = "",
)
data class Playlist(
    val id: String, val name: String, val description: String, val trackCount: Int, val totalDuration: Int,
    val coverTrackIds: List<String>,
    /** Artwork URLs of YouTube songs in the playlist (shown when library covers don't fill the mosaic). */
    val coverUrls: List<String> = emptyList(),
)
data class PlaylistDetail(val summary: Playlist, val tracks: List<Track>)

private fun JSONObject.s(k: String, d: String = ""): String = if (isNull(k)) d else optString(k, d)
private fun JSONArray.objs(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

fun parseTrack(o: JSONObject) = Track(
    o.s("_id"), o.s("title", "Untitled"), o.s("artist", "Unknown Artist"), o.s("album", "Unknown Album"),
    o.optInt("duration"), o.s("folderId"), o.s("mimeType", "audio/mpeg"), o.optLong("size"),
    o.optBoolean("hasCover"), o.s("createdAt"), o.s("kind", "audio"), o.optInt("width"), o.optInt("height"), o.optInt("thumbV"),
    // YouTube songs kept inside a playlist come back with their video id and artwork.
    youtubeVideoId = o.s("youtubeVideoId").ifBlank { null }, externalArtworkUrl = o.s("externalArtworkUrl").ifBlank { null },
)
fun parseTracks(raw: String) = JSONArray(raw).objs().map(::parseTrack)
fun parseFolders(raw: String) = JSONArray(raw).objs().map { Folder(it.s("_id"), it.s("name"), it.s("color", "#6D28D9"), it.optInt("trackCount"), it.s("kind", "audio"),
    it.optString("parentId").takeIf { p -> p.isNotBlank() && p != "null" }, it.s("description"), it.s("titleFont", "default"), it.s("imageUrl")) }
fun parsePlaylist(o: JSONObject) = Playlist(
    o.s("_id"), o.s("name"), o.s("description"), o.optInt("trackCount"), o.optInt("totalDuration"),
    o.optJSONArray("coverTrackIds")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
    o.optJSONArray("coverUrls")?.let { a -> (0 until a.length()).map { a.getString(it) }.filter { it.isNotBlank() } } ?: emptyList(),
)
fun parsePlaylists(raw: String) = JSONArray(raw).objs().map(::parsePlaylist)
fun parsePlaylistDetail(raw: String): PlaylistDetail {
    val o = JSONObject(raw)
    return PlaylistDetail(parsePlaylist(o), o.optJSONArray("tracks")?.objs()?.map(::parseTrack) ?: emptyList())
}

fun fmtTime(sec: Long): String { val s = sec.coerceAtLeast(0); return "%d:%02d".format(s / 60, s % 60) }
fun fmtTotal(sec: Int): String = if (sec >= 3600) "${sec / 3600}h ${sec % 3600 / 60}m" else "${sec / 60}m"
fun tracksLabel(n: Int) = if (n == 1) "1 song" else "$n songs"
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
    var driveVideoFolder: String
        get() = sp.getString("drive_video_folder", "Movie Archives")!!
        set(v) = sp.edit().putString("drive_video_folder", v).apply()
    var recent: List<String>
        get() = sp.getString("recent", "")!!.split('\u0001').filter { it.isNotBlank() }
        set(v) = sp.edit().putString("recent", v.take(8).joinToString("\u0001")).apply()
}

// ── API ───────────────────────────────────────────────────────────────────
class ApiError(message: String, val status: Int? = null) : Exception(message)

class Api(private val prefs: Prefs) {
    val http: OkHttpClient = Session.client(prefs.appCtx)
    private val json = "application/json".toMediaType()
    private val base get() = "${prefs.serverUrl}/api/flixisx"

    fun streamUrl(id: String) = "$base/stream/$id"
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

    fun coverUrl(id: String, v: Int = 0) = "$base/tracks/$id/cover" + if (v > 0) "?v=$v" else ""
    fun artworkUrl(track: Track): String? =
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

    suspend fun playlistYoutubeAdd(id: String, tracks: List<Track>) = call("POST", "playlists/$id/youtube", JSONObject().put("items", JSONArray(tracks.mapNotNull { t ->
        t.youtubeVideoId?.let { JSONObject().put("videoId", it).put("title", t.title).put("artist", t.artist).put("thumbnail", t.externalArtworkUrl ?: "").put("duration", t.duration) }
    })))
    suspend fun playlistYoutubeRemove(id: String, videoId: String) = call("DELETE", "playlists/$id/youtube/$videoId")
    /** More library songs like this playlist (server side), for the auto-queue once it has all been played. */
    suspend fun playlistNext(id: String, limit: Int = 8) = call("GET", "playlists/$id/next?limit=$limit")
    suspend fun login(email: String, password: String) = call("POST", "auth/login", JSONObject().put("email", email).put("password", password))
    suspend fun register(name: String, email: String, password: String) =
        call("POST", "auth/register", JSONObject().put("fullName", name).put("email", email).put("password", password))
    suspend fun logout() = call("POST", "auth/logout")

    // The linked Google/YouTube account belongs to the signed-in Flixisx account (the server knows who is asking).
    suspend fun ytStatus() = call("GET", "youtube/status")
    suspend fun ytLink(serverAuthCode: String) = call("POST", "youtube/link", JSONObject().put("serverAuthCode", serverAuthCode))
    suspend fun ytTaste(refresh: Boolean = false) = call("GET", if (refresh) "youtube/taste?refresh=1" else "youtube/taste")
    suspend fun ytUnlink() = call("DELETE", "youtube/link")

    // The user's own Google Drive(s) for videos (separate from the server's storage; read-only).
    suspend fun driveList() = call("GET", "drive/connections")
    suspend fun driveLink(serverAuthCode: String) = call("POST", "drive/link", JSONObject().put("serverAuthCode", serverAuthCode))
    suspend fun driveUnlink(id: String) = call("DELETE", "drive/connections/$id")
    suspend fun driveFolders(id: String, parent: String) = call("GET", "drive/connections/$id/folders?parent=${java.net.URLEncoder.encode(parent, "UTF-8")}")
    suspend fun driveRoots(id: String, roots: org.json.JSONArray) = call("PUT", "drive/connections/$id/roots", JSONObject().put("roots", roots))
    suspend fun driveCategory(id: String, rootId: String, name: String) = call("POST", "drive/connections/$id/categories", JSONObject().put("rootId", rootId).put("name", name))
    suspend fun driveSync(id: String) = call("POST", "drive/connections/$id/sync")
    suspend fun driveSyncAll() = call("POST", "drive/sync")

    suspend fun tracks() = call("GET", "tracks")
    suspend fun folders() = call("GET", "folders")
    suspend fun playlists() = call("GET", "playlists")
    suspend fun playlist(id: String) = call("GET", "playlists/$id")
    /** Older servers ignore the filter and return the full snapshot, which also includes playlist orders. */
    suspend fun playlistOrders() = call("GET", "sync?playlistOrdersOnly=1")
    /** Flixisx: import/refresh videos from the Drive video folder. Returns {added, updated, removed, ...}. */
    suspend fun syncVideos(folder: String) = call("POST", "video/sync", JSONObject().put("folder", folder))

    suspend fun createFolder(name: String, parentId: String? = null, description: String = "", titleFont: String = "default") =
        call("POST", "folders", JSONObject().put("name", name).put("description", description).put("titleFont", titleFont).apply { if (parentId != null) put("parentId", parentId) })
    suspend fun updateFolder(id: String, name: String, description: String, titleFont: String) =
        call("PATCH", "folders/$id", JSONObject().put("name", name).put("description", description).put("titleFont", titleFont))
    suspend fun folderImage(id: String, bytes: ByteArray, mime: String) = withContext(Dispatchers.IO) {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("image", "cover", bytes.toRequestBody(mime.toMediaType())).build()
        http.newCall(Request.Builder().url("$base/folders/$id/image").post(body).build()).execute().use { check(it) }
    }
    suspend fun removeFolderImage(id: String) = call("DELETE", "folders/$id/image")
    suspend fun deleteFolder(id: String) = call("DELETE", "folders/$id")
    suspend fun createPlaylist(name: String, desc: String) =
        call("POST", "playlists", JSONObject().put("name", name).put("description", desc))
    suspend fun renamePlaylist(id: String, name: String) = call("PATCH", "playlists/$id", JSONObject().put("name", name))
    suspend fun deletePlaylist(id: String) = call("DELETE", "playlists/$id")
    suspend fun addToPlaylist(id: String, trackIds: List<String>) =
        call("POST", "playlists/$id/tracks", JSONObject().put("trackIds", JSONArray(trackIds)))
    suspend fun removeFromPlaylist(id: String, trackId: String) = call("DELETE", "playlists/$id/tracks/$trackId")
    suspend fun reorderPlaylist(id: String, trackIds: List<String>) =
        call("PATCH", "playlists/$id/order", JSONObject().put("trackIds", JSONArray(trackIds)))

    suspend fun favourites() = call("GET", "favourites")
    suspend fun toggleFavourite(
        kind: String,
        itemId: String,
        title: String = "",
        subtitle: String = "",
        artwork: String = "",
        duration: Int = 0,
        url: String = "",
    ) = call(
        "POST",
        "favourites/toggle",
        JSONObject()
            .put("kind", kind)
            .put("itemId", itemId)
            .put("title", title)
            .put("subtitle", subtitle)
            .put("artwork", artwork)
            .put("duration", duration)
            .put("url", url),
    )

    suspend fun deleteTrack(id: String) = call("DELETE", "tracks/$id")
    suspend fun copyTrack(id: String, folderId: String) = call("POST", "tracks/$id/copy", JSONObject().put("targetFolderId", folderId))
    suspend fun moveTrack(id: String, folderId: String) = call("PATCH", "tracks/$id/move", JSONObject().put("targetFolderId", folderId))
    suspend fun editTrack(id: String, title: String, artist: String, album: String) =
        call("PATCH", "tracks/$id", JSONObject().put("title", title).put("artist", artist).put("album", album))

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
            if (bytes <= 0) throw ApiError("The audio file is empty")
            val progress = UploadProgressReporter(bytes, publish)
            val contentType = mime.substringBefore(';').trim().ifBlank { "application/octet-stream" }
            if (state.session?.size != bytes) state.reset()
            val resume = state.session != null
            val session = state.session ?: try {
                val body = if (video != null) JSONObject().put("connectionId", video.connectionId).put("rootId", video.rootId).put("category", video.category).put("name", name)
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
