package com.muxics.app

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

class VideoTarget(
    val connectionId: String,
    val driveFolderId: String,
    val categoryId: String?,
    val sharedDrive: Boolean,
) : java.io.Serializable

enum class UpStatus { Queued, Preparing, Uploading, Finalizing, Done, Failed }

class UploadItem(val uri: Uri, val name: String, size: Long, val mime: String, val folderId: String, val video: VideoTarget? = null) {
    internal val queueId = java.util.UUID.randomUUID().toString()
    var status by mutableStateOf(UpStatus.Queued)
    var error by mutableStateOf<String?>(null)
    var size by mutableLongStateOf(size); private set
    var sentBytes by mutableLongStateOf(0L); private set
    var speed by mutableFloatStateOf(0f); private set
    internal val driveUpload = DriveUploadState()
    private var lastUpdate = 0L

    val active: Boolean get() = status == UpStatus.Preparing || status == UpStatus.Uploading || status == UpStatus.Finalizing
    val progress: Float get() = if (size > 0) (sentBytes.toDouble() / size).toFloat() else 0f
    val etaSec: Int get() = if (speed > 1f) ((size - sentBytes) / speed).toInt().coerceAtLeast(0) else -1

    internal fun update(event: UploadProgress) {
        when (event) {
            is UploadProgress.Transferring -> {
                val now = SystemClock.elapsedRealtime()
                val elapsed = now - lastUpdate
                val delta = event.sent - sentBytes
                if (delta < 0 || (sentBytes == 0L && event.sent == 0L)) speed = 0f
                else if (delta > 0 && lastUpdate != 0L && elapsed > 0) {
                    val current = delta * 1000f / elapsed
                    speed = if (speed > 0f) speed * 0.6f + current * 0.4f else current
                }
                lastUpdate = now
                size = event.total
                sentBytes = event.sent
                status = UpStatus.Uploading
            }
            is UploadProgress.Finalizing -> {
                size = event.total
                sentBytes = event.total
                speed = 0f
                status = UpStatus.Finalizing
            }
        }
    }

    fun resetStats() {
        sentBytes = 0
        speed = 0f
        lastUpdate = 0
    }
}

/** One-line toast with an optional action (Undo / Retry). */
class ToastState {
    var message by mutableStateOf<String?>(null); private set
    var kind by mutableStateOf("info"); private set
    var action by mutableStateOf<Pair<String, () -> Unit>?>(null); private set
    private var job: Job? = null
    fun show(scope: CoroutineScope, msg: String, kind: String = "info", action: Pair<String, () -> Unit>? = null, ms: Long = 4000) {
        job?.cancel(); message = msg; this.kind = kind; this.action = action
        job = scope.launch { delay(ms); message = null; this.cancel() }
    }
    fun dismiss() { job?.cancel(); message = null }
}

class Vm(app: Application) : AndroidViewModel(app) {
    private val muxics = app as MuxicsApp
    val prefs = muxics.prefs
    val api = muxics.api
    val dl = muxics.offline
    internal val youtubeMusic = muxics.youtubeMusic
    val playback = Playback(app, api, dl).apply {
        smartRefill = { cur ->
            val related = radioFor(youtubeMusic, cur)
            if (related.isNotEmpty()) related
            else {
                val query = listOf(cur.artist, cur.title).filter { it.isNotBlank() }.joinToString(" ")
                if (query.isNotBlank()) youtubeMusic.search(query, YouTubeMusicFilter.SONGS).results.filterIsInstance<YouTubeMusicResult.Song>().map { it.track }.filter { it.id != cur.id }
                else emptyList()
            }
        }
    }
    val toast = ToastState()
    var shared by mutableStateOf(SharedLibrary()); private set
    var sharingAvailable by mutableStateOf(false); private set
    var sharingError by mutableStateOf<String?>(null); private set
    var sharingBusy by mutableStateOf(false); private set
    private var sharingJob: Job? = null

    fun refreshSharing(onReady: ((SharedLibrary) -> Unit)? = null) {
        if (!authed) return
        sharingJob?.cancel()
        val account = Session.userId
        sharingJob = viewModelScope.launch {
            sharingBusy = true
            try {
                val fresh = api.library.sharedLibrary()
                ensureActive()
                if (!authed || Session.userId != account) return@launch
                shared = fresh
                sharingAvailable = true
                sharingError = null
                playback.reconcileShared(fresh.tracks)
                onReady?.invoke(fresh)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                if (e is ApiError && e.status == 404) {
                    sharingAvailable = false
                    sharingError = null
                } else sharingError = e.friendly()
                shared = SharedLibrary()
                playback.reconcileShared(emptyList())
            } finally { if (isActive) sharingBusy = false }
        }
    }

    private fun clearSharing() {
        sharingJob?.cancel()
        refreshJob?.cancel()
        driveRefreshJob?.cancel()
        uploadJob?.cancel()
        uploads.clear()
        sharingAvailable = false
        sharingError = null
        sharingBusy = false
        shared = SharedLibrary()
        playback.stop()
        playback.reconcileShared(emptyList())
    }

    var tracks by mutableStateOf<List<Track>>(emptyList()); private set
    var allFolders by mutableStateOf<List<Folder>>(emptyList()); private set
    /** Music folders / video categories are kept apart: a video must never show up in Muxics and vice-versa. */
    val folders: List<Folder> get() = allFolders.filter { it.kind != "video" }
    val videoFolders: List<Folder> get() = allFolders.filter { it.kind == "video" }
    /** Top-level video categories; sub-categories are reached from their parent. */
    val topVideoFolders: List<Folder> get() = videoFolders.filter { it.parentId == null || videoFolders.none { p -> p.id == it.parentId } }
    fun childVideoFolders(id: String): List<Folder> = videoFolders.filter { it.parentId == id }.sortedBy { it.name.lowercase() }
    fun videoBreadcrumbs(folderId: String): List<Folder> {
        val folders = videoFolders.associateBy { it.id }
        val path = mutableListOf<Folder>()
        var folder = folders[folderId]
        val visited = mutableSetOf<String>()
        while (folder != null && visited.add(folder.id)) {
            path.add(folder)
            folder = folders[folder.parentId]
        }
        return path.asReversed()
    }
    /** A category and everything below it. */
    fun videoFolderTree(id: String): Set<String> { val out = mutableSetOf(id); var added = true; while (added) { added = false; videoFolders.forEach { if (it.parentId in out && out.add(it.id)) added = true } }; return out }
    /** Top-level music folders; sub-folders are reached from their parent. */
    val topFolders: List<Folder> get() = folders.filter { it.parentId == null || folders.none { p -> p.id == it.parentId } }
    fun childFolders(id: String): List<Folder> = folders.filter { it.parentId == id }
    /** "Rock / Classic" style path, used where folders from different levels are listed together. */
    fun folderPath(f: Folder): String {
        val parts = mutableListOf(f.name); var cur = f; var guard = 0
        while (guard++ < 10) { cur = folders.firstOrNull { it.id == cur.parentId } ?: break; parts.add(0, cur.name) }
        return parts.joinToString(" / ")
    }
    var playlists by mutableStateOf<List<Playlist>>(emptyList()); private set
    var loading by mutableStateOf(false); private set
    var offline by mutableStateOf(false); private set
    var loaded by mutableStateOf(false); private set
    val serverUrl = Config.BASE_URL
    var serverResponseMs by mutableStateOf<Long?>(null); private set
    /** False → show the login screen. */
    var authed by mutableStateOf(Session.access != null); private set
    val userEmail: String? get() = Session.email

    class AuthResult(val error: String? = null, val info: String? = null)

    /** Sign in (or register, then sign in). Wipes cached data if a different account was last on this device. */
    suspend fun authenticate(register: Boolean, name: String, email: String, password: String): AuthResult {
        val mail = email.lowercase()
        try {
            if (register) {
                api.register(name, mail, password)
                val ok = runCatching { api.login(mail, password) }
                if (ok.isFailure) return AuthResult(info = "Account created. Sign in to continue.")
                completeLogin(ok.getOrThrow(), mail)
            } else completeLogin(api.login(mail, password), mail)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { return AuthResult(error = e.friendly()) }
        return AuthResult()
    }

    private fun completeLogin(body: String, mail: String) {
        val d = JSONObject(body).getJSONObject("data")
        val uid = d.getJSONObject("user").getString("id"); val s = d.getJSONObject("session")
        if (Session.cacheOwner != null && Session.cacheOwner != uid) wipeLocal()
        Session.save(getApplication<Application>(), s.getString("access_token"), s.getString("refresh_token"), uid, mail)
        authed = true
        refresh(); refreshYt(); refreshDrives()
    }

    /** Everything cached for the previous account: library cache, offline downloads, YouTube history, saved songs. */
    private fun wipeLocal() {
        clearSharing()
        prefs.wipeUserData(); dl.clearAll()
        recentOrder = emptyList()
        vprogress = emptyMap(); prefs.vprogress = emptyMap()
        watchlist = emptySet(); prefs.watchlist = emptySet()
        tracks = emptyList(); allFolders = emptyList(); driveConns = emptyList(); playlists = emptyList(); recent = emptyList(); played = emptyList(); loaded = false
        ytAccount = null; clearYtHistory()
    }

    fun logout() {
        clearSharing()
        dl.cancelAll()
        viewModelScope.launch { runCatching { api.logout() } }
        PlayerHolder.get(getApplication<Application>()).run { stop(); clearMediaItems() }
        Session.clear(getApplication<Application>()); authed = false; ytAccount = null
    }
    private var refreshJob: Job? = null
    val uploads = mutableStateListOf<UploadItem>()
    var recent by mutableStateOf(prefs.recent); private set
    /** Tracks deleted from the UI but not yet from the server (Undo window). */
    private val pendingDelete = HashSet<String>()
    /** Audio only (Muxics). */
    val visibleTracks: List<Track> get() = tracks.filter { it.id !in pendingDelete && it.mode == AppMode.MUSIC }
    /** Video only (Flixisx). */
    val visibleVideos: List<Track> get() = tracks.filter { it.id !in pendingDelete && it.mode == AppMode.VIDEO }
    var videoSyncing by mutableStateOf(false); private set
    /** Re-scan all linked Drives on the server, then reload the library. */
    fun syncVideos(quiet: Boolean = false) {
        if (videoSyncing) return
        viewModelScope.launch {
            videoSyncing = true
            try {
                val r = JSONObject(api.syncVideos())
                if (driveConns.isEmpty() && !quiet) say("Connect a Google Drive in Settings to load your videos", "info")
                else if (!quiet) say("Videos synced: +${r.optInt("added")} new, ${r.optInt("removed")} removed", "success")
                refresh(silent = true).join()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!quiet) fail(e) }
            videoSyncing = false
        }
    }

    // ── The user's own Google Drives for videos ──
    class DriveRoot(val id: String, val name: String)
    suspend fun driveLocations(connectionId: String): List<DriveRoot> = parseDriveFolders(api.driveLocations(connectionId))
    suspend fun driveFolders(connectionId: String, parentId: String, location: String): List<DriveRoot> =
        parseDriveFolders(api.driveFolders(connectionId, parentId, location))

    suspend fun createDriveFolder(connectionId: String, parentId: String, name: String, location: String): DriveRoot? {
        val raw = org.json.JSONObject(api.createDriveFolder(connectionId, parentId, name, location))
        val obj = raw.optJSONObject("folder") ?: raw
        val id = obj.optString("id")
        return if (id.isNotBlank()) DriveRoot(id, obj.optString("name", name)) else null
    }

    private fun parseDriveFolders(raw: String): List<DriveRoot> {
        val folders = org.json.JSONArray(raw)
        return List(folders.length()) { index ->
            val folder = folders.getJSONObject(index)
            DriveRoot(folder.getString("id"), folder.getString("name"))
        }
    }
    class DriveConn(
        val id: String, val email: String, val needsReconnect: Boolean, val videos: Int, val syncing: Boolean,
        val limit: Long?, val usage: Long?, val usageInDrive: Long?, val lastSync: String?, val canUpload: Boolean = false,
    )
    var driveConns by mutableStateOf<List<DriveConn>>(emptyList()); private set
    var driveBusy by mutableStateOf(false); private set
    /** Which tab the Upload page opens on: 0 music, 1 video. */
    var uploadKind by mutableIntStateOf(0)
    fun createVideoCategory(name: String, parentId: String?, done: (Result<String>) -> Unit) = viewModelScope.launch {
        val result = runCatching {
            val category = parseFolders("[${api.createVideoCategory(name, parentId)}]").single()
            allFolders = (allFolders + category).distinctBy { it.id }
            category.id
        }
        done(result)
    }

    var videoBatchBusy by mutableStateOf(false); private set

    fun deleteVideoCategories(ids: List<String>, done: (Set<String>, String?) -> Unit) = updateVideoBatch(
        ids, "Categories deleted", done,
        request = { id ->
            require(videoFolders.any { it.id == id }) { "Category not found" }
            api.deleteFolder(id)
        },
        applyChanges = { removed ->
            val deletedIds = removed.flatMapTo(mutableSetOf(), ::videoFolderTree)
            allFolders = allFolders.filterNot { it.id in deletedIds }
            tracks = tracks.map { track ->
                if (track.mode == AppMode.VIDEO && track.folderId in deletedIds) track.copy(folderId = "") else track
            }
        },
    )

    fun categorizeVideos(ids: List<String>, folderId: String?, done: (Set<String>, String?) -> Unit) = updateVideoBatch(
        ids, "Video categories updated", done,
        request = { api.categorizeVideo(it, folderId) },
        applyChanges = { changed ->
            tracks = tracks.map { if (it.id in changed) it.copy(folderId = folderId.orEmpty()) else it }
        },
    )

    fun omitVideos(ids: List<String>, done: (Set<String>, String?) -> Unit) = updateVideoBatch(
        ids, "Videos omitted", done,
        request = { api.omitVideo(it) },
        applyChanges = ::removeOmittedVideos,
    )

    private fun updateVideoBatch(
        ids: List<String>,
        successMessage: String,
        done: (Set<String>, String?) -> Unit,
        request: suspend (String) -> Unit,
        applyChanges: (Set<String>) -> Unit,
    ) = viewModelScope.launch {
        if (videoBatchBusy) return@launch done(emptySet(), "A video or category update is already in progress")
        videoBatchBusy = true
        try {
            val changed = mutableSetOf<String>()
            var firstError: String? = null
            val targets = ids.distinct()
            for (id in targets) {
                try {
                    request(id)
                    changed.add(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (firstError == null) firstError = e.friendly()
                }
            }
            if (changed.isNotEmpty()) applyChanges(changed)
            val error = firstError?.let {
                if (changed.isEmpty()) it else "Completed ${changed.size} of ${targets.size}. $it"
            }
            if (error == null && changed.isNotEmpty()) say(successMessage, "success")
            refresh(silent = true)
            done(changed, error)
        } finally {
            videoBatchBusy = false
        }
    }

    fun categorizeVideo(video: Track, folderId: String?, done: (Result<Unit>) -> Unit) = viewModelScope.launch {
        val result = runCatching {
            api.categorizeVideo(video.id, folderId)
            tracks = tracks.map { if (it.id == video.id) it.copy(folderId = folderId.orEmpty()) else it }
            say(if (folderId == null) "Category removed" else "Category saved", "success")
        }
        done(result)
        if (result.isSuccess) refresh(silent = true)
    }

    fun omitVideo(video: Track, onDone: () -> Unit = {}) = viewModelScope.launch {
        try {
            api.omitVideo(video.id)
            removeOmittedVideos(setOf(video.id))
            say("Video omitted", "success")
            onDone()
            refresh(silent = true)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { fail(e) }
    }

    private fun removeOmittedVideos(ids: Set<String>) {
        tracks = tracks.filterNot { it.id in ids }
        if (watchlist.any { it in ids }) {
            watchlist = watchlist - ids
            prefs.watchlist = watchlist
        }
        if (playback.current?.id in ids) playback.stop()
    }

    private fun parseDrives(raw: String): List<DriveConn> {
        val a = org.json.JSONArray(raw)
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val q = o.optJSONObject("quota")
            val ls = o.optJSONObject("lastSync")
            DriveConn(
                id = o.getString("id"), email = o.optString("email").ifBlank { o.optString("name", "Google Drive") },
                needsReconnect = o.optBoolean("needsReconnect"), canUpload = o.optBoolean("canUpload"), videos = o.optInt("videos"), syncing = o.optBoolean("syncing"),
                limit = q?.takeIf { !it.isNull("limit") }?.optLong("limit"), usage = q?.optLong("usage"), usageInDrive = q?.optLong("usageInDrive"),
                lastSync = ls?.let { if (it.has("error")) "Last sync failed: ${it.optString("error")}" else "+${it.optInt("added")} new · ${it.optInt("removed")} removed" },
            )
        }
    }
    private var driveRefreshJob: Job? = null
    fun refreshDrives() {
        driveRefreshJob?.cancel()
        driveRefreshJob = viewModelScope.launch {
            var wasSyncing = false
            repeat(120) {
                val fresh = try { parseDrives(api.driveList()) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { return@launch }
                driveConns = fresh
                if (fresh.none { it.syncing }) {
                    if (wasSyncing) refresh(silent = true)
                    return@launch
                }
                wasSyncing = true
                delay(2500)
            }
        }
    }

    fun driveLinked(raw: String? = null) {
        val conn = raw?.let { runCatching { parseDrives("[$it]").firstOrNull() }.getOrNull() }
        if (conn != null) driveConns = driveConns.filterNot { it.id == conn.id } + conn
        say(if (conn?.syncing == true) "Drive connected. Finding videos…" else "Google Drive connected", "success")
        refresh(silent = true)
        refreshDrives()
    }

    fun unlinkDrive(c: DriveConn) = viewModelScope.launch {
        runCatching { api.driveUnlink(c.id) }.onSuccess { say("Drive disconnected", "success"); refreshDrives(); refresh(silent = true) }.onFailure(::fail)
    }

    fun syncDrive(c: DriveConn) = viewModelScope.launch {
        driveBusy = true
        runCatching { api.driveSync(c.id) }.onSuccess { r ->
            val o = JSONObject(r); say("Videos synced: +${o.optInt("added")} new, ${o.optInt("removed")} removed", "success")
            refreshDrives(); refresh(silent = true).join()
        }.onFailure(::fail)
        driveBusy = false
    }

    var appMode by mutableStateOf(AppMode.MUSIC)
    /** Full-screen audio Now Playing; lives here so the Movies mini-player can open it for a song. */
    var showPlayer by mutableStateOf(false)

    var watchlist by mutableStateOf(prefs.watchlist); private set
    fun toggleWatchlist(id: String) { watchlist = if (id in watchlist) watchlist - id else watchlist + id; prefs.watchlist = watchlist }
    var vprogress by mutableStateOf(prefs.vprogress); private set
    fun saveProgress(id: String, frac: Float) { vprogress = vprogress + (id to frac.coerceIn(0f, 1f)); prefs.vprogress = vprogress }

    var played by mutableStateOf(prefs.played); private set
    var skipSeconds by mutableStateOf(prefs.skipSeconds); private set
    fun updateSkipSeconds(seconds: Int) {
        val next = if (seconds == 5 || seconds == 15) seconds else 10
        skipSeconds = next
        prefs.skipSeconds = next
    }
    /** Everything played, library songs and YouTube songs together, newest first. */
    var recentOrder by mutableStateOf(prefs.recentMix.ifEmpty { prefs.played }); private set
    /** The mixed "Recently played" list shown on both Home and Explore. */
    val recentMix: List<Track> get() = recentOrder.mapNotNull { id ->
        if (id.startsWith("youtube:")) ytHistory.firstOrNull { it.id == id } else tracks.firstOrNull { it.id == id }
    }
    private fun markPlayed(t: Track) {
        recentOrder = (listOf(t.id) + recentOrder.filter { it != t.id }).take(50); prefs.recentMix = recentOrder
        if (t.kind == "audio") {
            viewModelScope.launch { runCatching { api.recordTastePlay(t) } }
        }
        if (t.youtubeVideoId != null) { recordYtPlay(t); return }
        played = (listOf(t.id) + played.filter { it != t.id }).take(20); prefs.played = played
    }

    init {
        Session.onExpired = {
            androidx.core.content.ContextCompat.getMainExecutor(app).execute {
                dl.cancelAll()
                clearSharing()
                authed = false
            }
        }
        playback.onPlayed = ::markPlayed
        playback.onSharedFailure = { refreshSharing(); say("Shared playback unavailable", "error") }
        viewModelScope.launch {
            while (isActive) {
                delay(20_000)
                if (!sharingBusy && playback.queue.any { it.shared }) refreshSharing()
            }
        }
        playback.onYouTubePlaybackError = { say("Couldn’t play this YouTube track", "error") }
        runCatching {
            prefs.cache("tracks")?.let { tracks = parseTracks(it) }
            prefs.cache("folders")?.let { allFolders = parseFolders(it) }
            prefs.cache("playlists")?.let { playlists = parsePlaylists(it) }
            prefs.cache("favourites")?.let { applyFavouritesJson(it) }
        }
        playback.restore(tracks)
        refresh(); if (authed) { refreshYt(); refreshDrives() }
    }

    fun say(msg: String, kind: String = "info", action: Pair<String, () -> Unit>? = null) = toast.show(viewModelScope, msg, kind, action)
    private fun fail(e: Throwable) = say(e.friendly(), "error")

    /**
     * Re-fetch tracks/folders/playlists. `silent` = background refresh for navigation/resume:
     * no loading flag and no error toasts, the current data just updates in place when it arrives.
     * A newer refresh replaces an in-flight one so the latest server state always wins.
     */
    fun refresh(silent: Boolean = false): Job {
        refreshJob?.cancel()
        if (!authed) return viewModelScope.launch { }
        refreshSharing()
        return viewModelScope.launch {
            if (!silent) loading = true
            try {
                val (tr, fo, p, fav) = coroutineScope {
                    val t = async { api.tracks() }
                    val f = async {
                        val start = SystemClock.elapsedRealtime()
                        api.folders().also { serverResponseMs = SystemClock.elapsedRealtime() - start }
                    }
                    val pl = async { runCatching { api.playlists() } }
                    val fv = async { runCatching { api.favourites() } }
                    listOf(t.await(), f.await(), pl.await(), fv.await())
                }
                @Suppress("UNCHECKED_CAST") val pRes = p as Result<String>
                @Suppress("UNCHECKED_CAST") val fvRes = fav as Result<String>
                val trStr = tr as String; val foStr = fo as String
                tracks = parseTracks(trStr); playback.restore(tracks); allFolders = parseFolders(foStr)
                prefs.putCache("tracks", trStr); prefs.putCache("folders", foStr)
                pRes.getOrNull()?.let { playlists = parsePlaylists(it); prefs.putCache("playlists", it) }
                fvRes.getOrNull()?.let { applyFavouritesJson(it); prefs.putCache("favourites", it) }
                if (pRes.isFailure && !offline && !silent) say("Playlists unavailable — the server may need updating", "error")
                dl.syncLibrary(tracks)
                offline = false; lastRefresh = SystemClock.elapsedRealtime()
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { offline = true; if (!silent && (loaded || tracks.isEmpty())) fail(e) }
            loading = false; loaded = true
        }.also { refreshJob = it }
    }

    private var lastRefresh = 0L
    /** Background refresh that skips the network if data was fetched in the last 30 s — keeps tab switching instant. */
    fun refreshIfStale() { if (SystemClock.elapsedRealtime() - lastRefresh > 30_000) refresh(silent = true) }

    fun trackById(id: String) = tracks.firstOrNull { it.id == id }

    // ── search history ──
    fun remember(q: String) { val t = q.trim(); if (t.length < 2) return; recent = (listOf(t) + recent.filter { !it.equals(t, true) }).take(8); prefs.recent = recent }
    fun clearRecent() { recent = emptyList(); prefs.recent = emptyList() }

    // ── folders ──
    fun createFolder(name: String, parentId: String? = null, description: String = "", font: String = "default", done: () -> Unit = {}) = viewModelScope.launch {
        runCatching { api.createFolder(name, parentId, description, font) }.onSuccess { say("Folder \"$name\" created", "success"); refresh(); done() }.onFailure(::fail)
    }
    fun updateFolder(f: Folder, name: String, description: String, font: String, newImage: Uri? = null, removeImage: Boolean = false) = viewModelScope.launch {
        runCatching {
            api.updateFolder(f.id, name, description, font)
            val app = getApplication<Application>()
            if (newImage != null) {
                val bytes = withContext(Dispatchers.IO) { app.contentResolver.openInputStream(newImage)?.use { it.readBytes() } } ?: error("Can't read that picture")
                api.folderImage(f.id, bytes, app.contentResolver.getType(newImage) ?: "image/jpeg")
            } else if (removeImage && f.imageUrl.isNotBlank()) api.removeFolderImage(f.id)
        }.onSuccess { say("Folder updated", "success"); refresh() }.onFailure(::fail)
    }
    fun deleteFolder(f: Folder) = viewModelScope.launch {
        runCatching { api.deleteFolder(f.id) }.onSuccess { say("Folder \"${f.name}\" deleted", "success"); tracks.filter { it.folderId == f.id }.forEach { playback.purge(it.id) }; refresh() }.onFailure(::fail)
    }

    // ── playlists ──
    fun createPlaylist(name: String, desc: String, thenAdd: List<Track> = emptyList(), done: (Playlist?) -> Unit = {}) = viewModelScope.launch {
        runCatching {
            val p = parsePlaylist(readObject(api.createPlaylist(name, desc)))
            val (yt, lib) = thenAdd.partition { it.youtubeVideoId != null }
            if (lib.isNotEmpty()) api.addToPlaylist(p.id, lib.map { it.id })
            if (yt.isNotEmpty()) api.playlistYoutubeAdd(p.id, yt)
            p
        }.onSuccess { say("Playlist \"$name\" created", "success"); refresh(); done(it) }.onFailure { fail(it); done(null) }
    }
    fun renamePlaylist(p: Playlist, name: String) = viewModelScope.launch {
        runCatching { api.renamePlaylist(p.id, name) }.onSuccess { say("Renamed to \"$name\"", "success"); refresh() }.onFailure(::fail)
    }
    fun deletePlaylist(p: Playlist, done: () -> Unit = {}) = viewModelScope.launch {
        runCatching { api.deletePlaylist(p.id) }.onSuccess { say("Playlist \"${p.name}\" deleted", "success"); refresh(); done() }.onFailure(::fail)
    }
    fun addToPlaylist(p: Playlist, ids: List<String>, done: () -> Unit = {}) = viewModelScope.launch {
        runCatching { api.addToPlaylist(p.id, ids) }.onSuccess {
            val added = org.json.JSONObject(it).optInt("added", ids.size)
            say(if (added == 0) "Already in ${p.name}" else "Added to ${p.name}", "success"); refresh(); done()
        }.onFailure(::fail)
    }
    /** Library songs and YouTube songs may be mixed; each goes to its own endpoint. */
    fun addTracksToPlaylist(p: Playlist, picked: List<Track>, done: () -> Unit = {}) = viewModelScope.launch {
        runCatching {
            val (yt, lib) = picked.partition { it.youtubeVideoId != null }
            var added = 0
            if (lib.isNotEmpty()) added += org.json.JSONObject(api.addToPlaylist(p.id, lib.map { it.id })).optInt("added", lib.size)
            if (yt.isNotEmpty()) added += org.json.JSONObject(api.playlistYoutubeAdd(p.id, yt)).optInt("added", yt.size)
            added
        }.onSuccess { added -> say(if (added == 0) "Already in ${p.name}" else "Added to ${p.name}", "success"); refresh(); done() }.onFailure(::fail)
    }
    fun removeFromPlaylist(p: Playlist, trackId: String, done: () -> Unit = {}) = viewModelScope.launch {
        runCatching { if (trackId.startsWith("youtube:")) api.playlistYoutubeRemove(p.id, trackId.removePrefix("youtube:")) else api.removeFromPlaylist(p.id, trackId) }.onSuccess { say("Removed from ${p.name}", "success"); refresh(); done() }.onFailure(::fail)
    }
    suspend fun playlistDetail(id: String): Result<PlaylistDetail> = runCatching {
        parsePlaylistDetail(api.playlist(id)).also { d -> if (dl.enabled) withContext(Dispatchers.IO) { dl.putKv("plo_$id", JSONArray(d.tracks.map { it.id }).toString()) } }
    }.recoverCatching { e ->
        // Server unreachable: rebuild the playlist from the cached track order + cached library.
        val summary = playlists.firstOrNull { it.id == id } ?: throw e
        val order = withContext(Dispatchers.IO) { dl.getKv("plo_$id") } ?: throw e
        val ids = JSONArray(order); val byId = tracks.associateBy { it.id }
        PlaylistDetail(summary, (0 until ids.length()).mapNotNull { byId[ids.getString(it)] })
    }
    suspend fun reorder(p: Playlist, ids: List<String>) { runCatching { api.reorderPlaylist(p.id, ids) }.onFailure(::fail) }

    // ── tracks ──
    /** Hide immediately, delete on the server after the Undo window. */
    fun renameTrack(t: Track, title: String, done: (Result<Unit>) -> Unit = {}) = viewModelScope.launch {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return@launch
        runCatching { api.renameTrack(t, trimmed) }
            .onSuccess {
                tracks = tracks.map { if (it.id == t.id) it.copy(title = trimmed) else it }
                say(if (t.mode == AppMode.VIDEO) "Video renamed" else "Song renamed", "success")
                done(Result.success(Unit))
            }
            .onFailure { done(Result.failure(it)) }
    }
    fun deleteTrack(t: Track) {
        pendingDelete += t.id; playback.purge(t.id)
        toast.show(viewModelScope, "\"${t.title}\" deleted", "success", "Undo" to { pendingDelete -= t.id }, ms = 5000)
        viewModelScope.launch {
            delay(5200)
            if (t.id in pendingDelete) runCatching { api.deleteTrack(t.id) }.onSuccess { pendingDelete -= t.id; refresh() }.onFailure { pendingDelete -= t.id; fail(it) }
        }
    }
    fun moveTrack(t: Track, to: Folder) = viewModelScope.launch {
        runCatching { api.moveTrack(t.id, to.id) }.onSuccess { say("Moved to ${to.name}", "success"); refresh() }.onFailure(::fail)
    }
    /** Move or copy several songs into [to]; reports how many succeeded. */
    fun moveCopyTracks(tracks: List<Track>, to: Folder, copy: Boolean, done: () -> Unit = {}) = viewModelScope.launch {
        var ok = 0; var last: Throwable? = null
        for (t in tracks) runCatching { if (copy) api.copyTrack(t.id, to.id) else api.moveTrack(t.id, to.id) }.onSuccess { ok++ }.onFailure { last = it }
        if (ok > 0) say("${if (copy) "Copied" else "Moved"} ${tracksLabel(ok)} to ${to.name}", "success")
        last?.let(::fail)
        refresh(); done()
    }
    fun editTrack(t: Track, title: String, artist: String, album: String, done: () -> Unit) = viewModelScope.launch {
        runCatching { api.editTrack(t.id, title, artist, album) }.onSuccess {
            playback.refresh(t.copy(title = title, artist = artist, album = album)); say("Track updated", "success"); refresh(); done()
        }.onFailure(::fail)
    }

    // ── upload ──
    fun enqueueUploads(uris: List<Uri>, folderId: String) {
        val cr = getApplication<Application>().contentResolver
        uris.forEach { u ->
            var name = "track"; var size = 0L
            cr.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) } } }
            uploads += UploadItem(u, name, size, cr.getType(u) ?: "audio/mpeg", folderId)
        }
        pump()
    }
    fun enqueueVideoUploads(uris: List<Uri>, target: VideoTarget) {
        val cr = getApplication<Application>().contentResolver
        val batch = uris.map { uri ->
            var name = "video"
            var size = 0L
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let {
                        name = cursor.getString(it) ?: name
                    }
                    cursor.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = cursor.getLong(it) }
                }
            }
            UploadItem(uri, name, size, cr.getType(uri)?.takeIf { it.startsWith("video/") } ?: "video/mp4", "", target)
        }
        val drive = driveConns.firstOrNull { it.id == target.connectionId }
        val limit = drive?.limit
        val used = drive?.usage
        if (!target.sharedDrive && limit != null && used != null && batch.sumOf { it.size } > (limit - used).coerceAtLeast(0)) {
            say("These videos exceed the available space in ${drive.email}", "error")
            return
        }
        uploads.addAll(batch)
        pump()
    }
    private var uploadJob: Job? = null

    private fun pump() {
        if (uploadJob?.isActive == true) return
        uploadJob = viewModelScope.launch {
            val cr = getApplication<Application>().contentResolver
            while (true) {
                val item = uploads.firstOrNull { it.status == UpStatus.Queued } ?: break
                item.resetStats()
                item.status = UpStatus.Preparing
                try {
                    api.upload(item.folderId, item.name, item.mime, item.size, item.driveUpload, item.video) {
                        cr.openInputStream(item.uri) ?: throw java.io.IOException("Could not open the file")
                    }.collect(item::update)
                    item.status = UpStatus.Done
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    item.error = e.friendly()
                    item.status = UpStatus.Failed
                }
            }
            refresh(); refreshDrives()
        }
    }

    fun retry(u: UploadItem) {
        u.status = UpStatus.Queued
        u.error = null
        u.resetStats()
        pump()
    }

    // ── YouTube downloads ──
    /** Songs saved from YouTube: file lives in filesDir/yt_saved so they play (and list) with no network. */
    val ytSaved = mutableStateListOf<Track>()
    private val ytDir get() = java.io.File(getApplication<Application>().filesDir, "yt_saved").apply { mkdirs() }
    fun isYtSaved(videoId: String?) = videoId != null && ytSaved.any { it.youtubeVideoId == videoId }

    // ── Linked YouTube account (belongs to the signed-in Flixisx account; the server stores it) ──
    /** Email/name of the linked Google account, null when none. */
    var ytAccount by mutableStateOf<String?>(null)
        private set
    var ytFeedEpoch by mutableIntStateOf(0)
        private set
    fun refreshYt() { viewModelScope.launch { runCatching { JSONObject(api.ytStatus()) }.onSuccess { ytAccount = if (it.optBoolean("connected")) it.optString("email").ifBlank { it.optString("name", "YouTube") } else null } } }
    fun ytLinked(name: String) { ytAccount = name; ytFeedEpoch++ }
    fun ytUnlink() { viewModelScope.launch { runCatching { api.ytUnlink() }.onSuccess { ytAccount = null; ytFeedEpoch++; say("YouTube disconnected", "success") }.onFailure(::fail) } }

    // ── Favourites (songs, YouTube songs, playlists, YouTube channels) ──
    val favSongs = mutableStateListOf<Track>()
    val favPlaylistIds = mutableStateListOf<String>()
    val favChannels = mutableStateListOf<YouTubeMusicResult.Collection>()

    private fun applyFavouritesJson(raw: String) {
        val o = JSONObject(raw)
        val songs = o.optJSONArray("songs")?.let { parseTracks(it.toString()) }.orEmpty()
        val pls = o.optJSONArray("playlistIds")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val chs = o.optJSONArray("channels")?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }.map { c ->
                YouTubeMusicResult.Collection(
                    url = c.optString("url"),
                    title = c.optString("title"),
                    subtitle = "Favourite channel",
                    artwork = c.optString("artwork").ifBlank { null },
                    type = YouTubeMusicFilter.CHANNELS,
                )
            }
        }.orEmpty()
        favSongs.clear(); favSongs.addAll(songs)
        favPlaylistIds.clear(); favPlaylistIds.addAll(pls)
        favChannels.clear(); favChannels.addAll(chs)
    }

    fun isFavSong(t: Track) = favSongs.any { it.id == t.id }
    fun isFavPlaylist(id: String) = favPlaylistIds.contains(id)
    fun isFavChannel(url: String) = favChannels.any { it.url == url }

    fun toggleFavSong(t: Track) {
        val was = isFavSong(t)
        if (was) favSongs.removeAll { it.id == t.id } else favSongs.add(0, t)
        say(if (was) "Removed from Favourites" else "Added to Favourites", "success")
        viewModelScope.launch {
            val isYt = t.youtubeVideoId != null
            runCatching {
                api.toggleFavourite(
                    kind = if (isYt) "yt_song" else "song",
                    itemId = t.youtubeVideoId ?: t.id,
                    title = t.title,
                    subtitle = t.artist,
                    artwork = t.externalArtworkUrl.orEmpty(),
                    duration = t.duration,
                )
            }.onFailure {
                if (was) favSongs.add(0, t) else favSongs.removeAll { it.id == t.id }
                fail(it)
            }
        }
    }

    fun toggleFavPlaylist(p: Playlist) {
        val was = isFavPlaylist(p.id)
        if (was) favPlaylistIds.remove(p.id) else favPlaylistIds.add(0, p.id)
        say(if (was) "Removed from Favourites" else "Added to Favourites", "success")
        viewModelScope.launch {
            runCatching { api.toggleFavourite(kind = "playlist", itemId = p.id, title = p.name) }
                .onFailure {
                    if (was) favPlaylistIds.add(0, p.id) else favPlaylistIds.remove(p.id)
                    fail(it)
                }
        }
    }

    fun toggleFavChannel(c: YouTubeMusicResult.Collection) {
        val was = isFavChannel(c.url)
        if (was) favChannels.removeAll { it.url == c.url } else favChannels.add(0, c)
        say(if (was) "Removed channel from Favourites" else "Channel added to Favourites", "success")
        viewModelScope.launch {
            runCatching {
                api.toggleFavourite(
                    kind = "yt_channel",
                    itemId = c.url,
                    title = c.title,
                    subtitle = "YouTube Channel",
                    artwork = c.artwork.orEmpty(),
                    url = c.url,
                )
            }.onFailure {
                if (was) favChannels.add(0, c) else favChannels.removeAll { it.url == c.url }
                fail(it)
            }
        }
    }

    // ── YouTube play history (this phone only) ──
    /** Most recent first; feeds "Recently played" and the suggestions on the Explore home. */
    val ytHistory = mutableStateListOf<Track>()
    private val ytHistoryFile get() = java.io.File(getApplication<Application>().filesDir, "yt_history.json")

    private fun loadYtHistory() = runCatching {
        val f = ytHistoryFile
        if (!f.exists()) return@runCatching
        val arr = org.json.JSONArray(f.readText())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.getString("id")
            ytHistory += Track(
                id = "youtube:$id", title = o.getString("title"), artist = o.optString("artist"), album = o.optString("album"), duration = o.optInt("duration"),
                folderId = "", mimeType = "", size = 0, hasCover = true, youtubeVideoId = id, externalArtworkUrl = o.optString("art").ifBlank { null },
            )
        }
    }

    private fun recordYtPlay(t: Track) {
        val id = t.youtubeVideoId ?: return
        ytHistory.removeAll { it.youtubeVideoId == id }
        ytHistory.add(0, t)
        while (ytHistory.size > 50) ytHistory.removeAt(ytHistory.size - 1)
        runCatching {
            val arr = org.json.JSONArray()
            ytHistory.forEach { arr.put(org.json.JSONObject().put("id", it.youtubeVideoId).put("title", it.title).put("artist", it.artist).put("album", it.album).put("duration", it.duration).put("art", it.externalArtworkUrl ?: "")) }
            ytHistoryFile.writeText(arr.toString())
        }
    }

    // Declared after the lists they fill, so they are ready when this runs.
    init { loadYtSaved(); loadYtHistory() }

    fun clearYtHistory() { ytHistory.clear(); runCatching { ytHistoryFile.delete() } }

    private fun loadYtSaved() = runCatching {
        val f = java.io.File(ytDir, "index.json")
        if (!f.exists()) return@runCatching
        val arr = org.json.JSONArray(f.readText())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.getString("id")
            if (!java.io.File(ytDir, "$id.m4a").exists()) continue
            ytSaved += Track(
                id = "youtube:$id", title = o.getString("title"), artist = o.optString("artist"), album = o.optString("album"), duration = o.optInt("duration"),
                folderId = "", mimeType = "audio/mp4", size = 0, hasCover = true, youtubeVideoId = id, externalArtworkUrl = o.optString("art").ifBlank { null },
            )
        }
    }

    private fun persistYtSaved() = runCatching {
        val arr = org.json.JSONArray()
        ytSaved.forEach { arr.put(org.json.JSONObject().put("id", it.youtubeVideoId).put("title", it.title).put("artist", it.artist).put("album", it.album).put("duration", it.duration).put("art", it.externalArtworkUrl ?: "")) }
        java.io.File(ytDir, "index.json").writeText(arr.toString())
    }

    fun removeYtSaved(t: Track) {
        val id = t.youtubeVideoId ?: return
        java.io.File(ytDir, "$id.m4a").delete(); java.io.File(ytDir, "$id.jpg").delete()
        ytSaved.removeAll { it.youtubeVideoId == id }
        persistYtSaved()
        say("Removed from saved songs")
    }

    private suspend fun keepYtCopy(t: Track, src: java.io.File) = withContext(Dispatchers.IO) {
        val id = t.youtubeVideoId!!
        src.copyTo(java.io.File(ytDir, "$id.m4a"), overwrite = true)
        val art = t.externalArtworkUrl?.let { url ->
            runCatching {
                val out = java.io.File(ytDir, "$id.jpg")
                java.net.URL(url).openStream().use { i -> out.outputStream().use { i.copyTo(it) } }
                Uri.fromFile(out).toString()
            }.getOrNull()
        } ?: t.externalArtworkUrl
        ytSaved.removeAll { it.youtubeVideoId == id }
        ytSaved.add(0, t.copy(externalArtworkUrl = art, artist = ytArtist(t), album = ytAlbum(t), mimeType = "audio/mp4"))
        persistYtSaved()
    }

    /** videoId → 0..1 while a YouTube song is being fetched (save or upload). */
    val ytBusy = mutableStateMapOf<String, Float>()

    private fun ytArtist(t: Track) = t.artist.removeSuffix(" - Topic").trim().ifBlank { "Unknown artist" }
    private fun ytAlbum(t: Track) = t.album.ifBlank { t.title }

    private fun ytFileName(t: Track) = (listOf(t.artist, t.title).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { "track" })
        .replace(Regex("[\\\\/:*?\"<>|]"), "_").take(120) + ".m4a"

    private suspend fun fetchYoutube(t: Track): java.io.File {
        val id = t.youtubeVideoId ?: throw java.io.IOException("Not a YouTube track")
        val dir = java.io.File(getApplication<Application>().cacheDir, "yt").apply { mkdirs() }
        val f = java.io.File(dir, "$id.m4a")
        youtubeMusic.downloadAudio(id, f) { ytBusy[id] = it }
        withContext(Dispatchers.IO) {
            val jpeg = t.externalArtworkUrl?.let { url -> runCatching {
                val bytes = java.net.URL(url).openStream().use { it.readBytes() }
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
            }.getOrNull() }
            Mp4Tagger.tag(f, t.title, ytArtist(t), ytAlbum(t), jpeg)
        }
        return f
    }

    fun saveYoutubeToPhone(t: Track) {
        val id = t.youtubeVideoId ?: return
        if (ytBusy.containsKey(id)) return
        ytBusy[id] = 0f
        say("Downloading “${t.title}”…")
        viewModelScope.launch {
            try {
                val f = fetchYoutube(t)
                val app = getApplication<Application>()
                val name = ytFileName(t)
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    val values = android.content.ContentValues().apply {
                        put(android.provider.MediaStore.Audio.Media.DISPLAY_NAME, name)
                        put(android.provider.MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
                        put(android.provider.MediaStore.Audio.Media.TITLE, t.title)
                        put(android.provider.MediaStore.Audio.Media.ARTIST, ytArtist(t))
                        put(android.provider.MediaStore.Audio.Media.ALBUM, ytAlbum(t))
                        put(android.provider.MediaStore.Audio.Media.RELATIVE_PATH, "Music/Flixisx")
                        put(android.provider.MediaStore.Audio.Media.IS_PENDING, 1)
                    }
                    val uri = app.contentResolver.insert(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                        ?: throw java.io.IOException("Could not create the file")
                    app.contentResolver.openOutputStream(uri)!!.use { out -> f.inputStream().use { it.copyTo(out) } }
                    app.contentResolver.update(uri, android.content.ContentValues().apply { put(android.provider.MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                } else {
                    val dir = app.getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC) ?: app.filesDir
                    f.copyTo(java.io.File(dir, name), overwrite = true)
                }
                keepYtCopy(t, f)
                f.delete()
                say(if (android.os.Build.VERSION.SDK_INT >= 29) "Saved to Music/Flixisx" else "Saved to the app's Music folder", "success")
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { say("Download failed: ${e.friendly()}", "error")
            } finally { ytBusy.remove(id) }
        }
    }

    fun uploadYoutubeToFolder(t: Track, folderId: String) {
        val id = t.youtubeVideoId ?: return
        if (ytBusy.containsKey(id)) return
        ytBusy[id] = 0f
        say("Fetching “${t.title}” to upload…")
        viewModelScope.launch {
            try {
                val f = fetchYoutube(t)
                val named = java.io.File(f.parentFile, ytFileName(t)).also { f.renameTo(it) }
                uploads += UploadItem(Uri.fromFile(named), named.name, named.length(), "audio/mp4", folderId)
                pump()
                say("Added to the upload queue", "success")
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { say("Download failed: ${e.friendly()}", "error")
            } finally { ytBusy.remove(id) }
        }
    }

    fun clearFinished() { uploads.removeAll { it.status == UpStatus.Done } }
    fun cancelUpload(u: UploadItem) { if (!u.active) uploads.remove(u) }

    // ── In-app updates (GitHub Releases) ─────────────────────────────────────────────
    var update by mutableStateOf<UpdateInfo?>(null); private set
    /** -1 = not downloading, 0..1 = downloading. */
    var updateProgress by mutableFloatStateOf(-1f); private set
    var updateFile by mutableStateOf<java.io.File?>(null); private set
    var updateError by mutableStateOf<String?>(null); private set
    var updateChecking by mutableStateOf(false); private set
    /** The "update available" popup; closing it leaves the update resumable from Settings. */
    var updateDialog by mutableStateOf(false)
    private var lastUpdateCheck by mutableLongStateOf(0L)
    val hasCheckedForUpdates get() = lastUpdateCheck != 0L
    private var dismissedFor: String? = null; private var dlJob: Job? = null

    /** Silent checks (app resume) run at most every 6 h; Settings → "Check for updates" passes manual = true. */
    fun checkUpdate(manual: Boolean = false) {
        if (updateChecking || (!manual && SystemClock.elapsedRealtime() - lastUpdateCheck < 6 * 3600_000L && lastUpdateCheck != 0L)) return
        updateChecking = true; if (manual) updateError = null
        viewModelScope.launch {
            runCatching { Updater.check() }
                .onSuccess { u ->
                    lastUpdateCheck = SystemClock.elapsedRealtime()
                    if (u == null) { if (manual) say("You're on the latest version", "info") }
                    else if (u.version != update?.version) {
                        update = u; updateFile = Updater.downloaded(getApplication(), u)
                        if (manual || dismissedFor != u.version) updateDialog = true
                    } else if (manual) updateDialog = true
                }
                .onFailure { if (manual) say("Couldn't check for updates", "error") }
            updateChecking = false
        }
    }
    fun dismissUpdate() { updateDialog = false; dismissedFor = update?.version }
    fun downloadUpdate() {
        val u = update ?: return
        if (dlJob?.isActive == true) return
        updateError = null; updateProgress = 0f
        dlJob = viewModelScope.launch {
            runCatching { Updater.download(getApplication(), u) { updateProgress = it } }
                .onSuccess { updateFile = it; updateProgress = -1f; installUpdate() }
                .onFailure { updateProgress = -1f; if (it !is CancellationException) updateError = it.message ?: "Download failed" }
        }
    }
    fun installUpdate() { updateFile?.let { runCatching { Updater.install(getApplication(), it) } } }

    override fun onCleared() { super.onCleared() }
}
