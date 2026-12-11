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

/** A video upload goes to the user's own Google Drive: which Drive, and the category (sub-folder) to put it in. */
class VideoTarget(val connectionId: String, val rootId: String, val category: String)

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

enum class AppMode { MUSIC, VIDEO }

class Vm(app: Application) : AndroidViewModel(app) {
    private val muxics = app as MuxicsApp
    val prefs = muxics.prefs
    val api = muxics.api
    val dl = muxics.offline
    internal val youtubeMusic = muxics.youtubeMusic
    val playback = Playback(app, api, dl)
    val toast = ToastState()

    var tracks by mutableStateOf<List<Track>>(emptyList()); private set
    var allFolders by mutableStateOf<List<Folder>>(emptyList()); private set
    /** Music folders / video categories are kept apart: a video must never show up in Muxics and vice-versa. */
    val folders: List<Folder> get() = allFolders.filter { it.kind != "video" }
    val videoFolders: List<Folder> get() = allFolders.filter { it.kind == "video" }
    /** Top-level video categories; sub-categories are reached from their parent. */
    val topVideoFolders: List<Folder> get() = videoFolders.filter { it.parentId == null || videoFolders.none { p -> p.id == it.parentId } }
    fun childVideoFolders(id: String): List<Folder> = videoFolders.filter { it.parentId == id }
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
        prefs.wipeUserData(); dl.clearAll()
        tracks = emptyList(); allFolders = emptyList(); driveConns = emptyList(); playlists = emptyList(); recent = emptyList(); played = emptyList(); loaded = false
        ytAccount = null; clearYtHistory()
    }

    fun logout() {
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
    val visibleTracks: List<Track> get() = tracks.filter { it.id !in pendingDelete && it.kind != "video" }
    /** Video only (Flixisx). */
    val visibleVideos: List<Track> get() = tracks.filter { it.id !in pendingDelete && it.kind == "video" }
    var videoSyncing by mutableStateOf(false); private set
    /** Re-scan the Drive video folder on the server, then reload the library. */
    fun syncVideos(quiet: Boolean = false) {
        if (videoSyncing) return
        viewModelScope.launch {
            videoSyncing = true
            try {
                val r = JSONObject(api.syncVideos(driveVideoFolder))
                if (driveConns.isEmpty() && !quiet) say("Connect a Google Drive in Settings to load your videos", "info")
                else if (!quiet) say("Videos synced: +${r.optInt("added")} new, ${r.optInt("removed")} removed", "success")
                refresh(silent = true).join()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!quiet) fail(e) }
            videoSyncing = false
        }
    }

    // ── The user's own Google Drives for videos ──
    class DriveRoot(val id: String, val name: String)
    class DriveConn(
        val id: String, val email: String, val roots: List<DriveRoot>, val needsReconnect: Boolean, val videos: Int, val syncing: Boolean,
        val limit: Long?, val usage: Long?, val usageInDrive: Long?, val lastSync: String?, val canUpload: Boolean = false,
    )
    var driveConns by mutableStateOf<List<DriveConn>>(emptyList()); private set
    var driveBusy by mutableStateOf(false); private set
    /** Which tab the Upload page opens on: 0 music, 1 video. */
    var uploadKind by mutableIntStateOf(0)
    fun createDriveCategory(c: DriveConn, rootId: String, name: String, done: (String) -> Unit) = viewModelScope.launch {
        runCatching { api.driveCategory(c.id, rootId, name) }.onSuccess { say("Category \"${name.trim()}\" created", "success"); refresh(silent = true); done(name.trim()) }.onFailure(::fail)
    }
    private fun parseDrives(raw: String): List<DriveConn> {
        val a = org.json.JSONArray(raw)
        return (0 until a.length()).map { a.getJSONObject(it) }.map { o ->
            val q = o.optJSONObject("quota")
            val r = o.optJSONArray("roots")
            val ls = o.optJSONObject("lastSync")
            DriveConn(
                id = o.getString("id"), email = o.optString("email").ifBlank { o.optString("name", "Google Drive") },
                roots = r?.let { x -> (0 until x.length()).map { x.getJSONObject(it) }.map { DriveRoot(it.getString("id"), it.optString("name")) } }.orEmpty(),
                needsReconnect = o.optBoolean("needsReconnect"), canUpload = o.optBoolean("canUpload"), videos = o.optInt("videos"), syncing = o.optBoolean("syncing"),
                limit = q?.takeIf { !it.isNull("limit") }?.optLong("limit"), usage = q?.optLong("usage"), usageInDrive = q?.optLong("usageInDrive"),
                lastSync = ls?.let { if (it.has("error")) "Last sync failed: ${it.optString("error")}" else "+${it.optInt("added")} new · ${it.optInt("removed")} removed" },
            )
        }
    }
    fun refreshDrives() { viewModelScope.launch { runCatching { api.driveList() }.onSuccess { driveConns = parseDrives(it) } } }
    fun driveLinked() { say("Google Drive connected", "success"); refreshDrives() }
    fun unlinkDrive(c: DriveConn) = viewModelScope.launch {
        runCatching { api.driveUnlink(c.id) }.onSuccess { say("Drive disconnected", "success"); refreshDrives(); refresh(silent = true) }.onFailure(::fail)
    }
    fun setDriveRoots(c: DriveConn, roots: List<DriveRoot>) = viewModelScope.launch {
        driveBusy = true
        runCatching {
            val arr = org.json.JSONArray(); roots.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name)) }
            api.driveRoots(c.id, arr)
        }.onSuccess { r ->
            val o = JSONObject(r); say("Videos synced: +${o.optInt("added")} new, ${o.optInt("removed")} removed", "success")
            refreshDrives(); refresh(silent = true).join()
        }.onFailure(::fail)
        driveBusy = false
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
    var driveVideoFolder by mutableStateOf(prefs.driveVideoFolder)
    fun setVideoFolder(n: String) { driveVideoFolder = n; prefs.driveVideoFolder = n }

    var played by mutableStateOf(prefs.played); private set
    /** Everything played, library songs and YouTube songs together, newest first. */
    var recentOrder by mutableStateOf(prefs.recentMix.ifEmpty { prefs.played }); private set
    /** The mixed "Recently played" list shown on both Home and Explore. */
    val recentMix: List<Track> get() = recentOrder.mapNotNull { id ->
        if (id.startsWith("youtube:")) ytHistory.firstOrNull { it.id == id } else tracks.firstOrNull { it.id == id }
    }
    private fun markPlayed(t: Track) {
        recentOrder = (listOf(t.id) + recentOrder.filter { it != t.id }).take(50); prefs.recentMix = recentOrder
        if (t.youtubeVideoId != null) { recordYtPlay(t); return }
        played = (listOf(t.id) + played.filter { it != t.id }).take(20); prefs.played = played; reportPlay(t)
    }

    // Listening behaviour for the server's AI mood playlists: batched, best-effort (a failed send is retried with the next batch).
    private val pendingPlays = ArrayList<Pair<String, Long>>()
    private var playFlush: Job? = null
    private fun reportPlay(t: Track) {
        pendingPlays.add(t.id to System.currentTimeMillis())
        if (playFlush?.isActive == true) return
        playFlush = viewModelScope.launch {
            delay(30_000)
            val batch = pendingPlays.take(100)
            if (batch.isEmpty()) return@launch
            if (runCatching { api.reportPlays(batch) }.isSuccess) pendingPlays.removeAll(batch.toSet())
            else while (pendingPlays.size > 300) pendingPlays.removeAt(0)
        }
    }

    init {
        Session.onExpired = {
            androidx.core.content.ContextCompat.getMainExecutor(app).execute {
                dl.cancelAll()
                authed = false
            }
        }
        playback.onPlayed = ::markPlayed
        playback.onYouTubePlaybackError = { say("Couldn’t play this YouTube track", "error") }
        runCatching {
            prefs.cache("tracks")?.let { tracks = parseTracks(it) }
            prefs.cache("folders")?.let { allFolders = parseFolders(it) }
            prefs.cache("playlists")?.let { playlists = parsePlaylists(it) }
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
        return viewModelScope.launch {
            if (!silent) loading = true
            try {
                val (tr, fo, p) = coroutineScope {
                    val t = async { api.tracks() }; val f = async { api.folders() }; val pl = async { runCatching { api.playlists() } }
                    Triple(t.await(), f.await(), pl.await())
                }
                tracks = parseTracks(tr); playback.restore(tracks); allFolders = parseFolders(fo)
                prefs.putCache("tracks", tr); prefs.putCache("folders", fo)
                p.getOrNull()?.let { playlists = parsePlaylists(it); prefs.putCache("playlists", it) }
                if (p.isFailure && !offline && !silent) say("Playlists unavailable — the server may need updating", "error")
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
    fun createPlaylist(name: String, desc: String, thenAdd: List<String> = emptyList(), done: (Playlist?) -> Unit = {}) = viewModelScope.launch {
        runCatching {
            val p = parsePlaylist(org.json.JSONObject(api.createPlaylist(name, desc)))
            if (thenAdd.isNotEmpty()) api.addToPlaylist(p.id, thenAdd)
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
    /** Videos picked on the phone go straight to the chosen Drive, into the given category folder (created if new). */
    fun enqueueVideoUploads(uris: List<Uri>, connectionId: String, rootId: String, category: String) {
        val cr = getApplication<Application>().contentResolver
        uris.forEach { u ->
            var name = "video"; var size = 0L
            cr.query(u, null, null, null, null)?.use { c -> if (c.moveToFirst()) {
                c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) } } }
            uploads += UploadItem(u, name, size, cr.getType(u)?.takeIf { it.startsWith("video/") } ?: "video/mp4", "", VideoTarget(connectionId, rootId, category.trim()))
        }
        pump()
    }
    private var pumping = false

    private fun pump() {
        if (pumping) return
        pumping = true
        viewModelScope.launch {
            try {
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
            } finally {
                pumping = false
            }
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
    fun refreshYt() { viewModelScope.launch { runCatching { JSONObject(api.ytStatus()) }.onSuccess { ytAccount = if (it.optBoolean("connected")) it.optString("email").ifBlank { it.optString("name", "YouTube") } else null } } }
    fun ytLinked(name: String) { ytAccount = name }
    fun ytUnlink() { viewModelScope.launch { runCatching { api.ytUnlink() }.onSuccess { ytAccount = null; say("YouTube disconnected", "success") }.onFailure(::fail) } }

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
    private var lastUpdateCheck = 0L; private var dismissedFor: String? = null; private var dlJob: Job? = null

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
