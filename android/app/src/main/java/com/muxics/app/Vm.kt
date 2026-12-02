package com.muxics.app

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

enum class UpStatus { Queued, Uploading, Done, Failed }
class UploadItem(val uri: Uri, val name: String, val size: Long, val mime: String, val folderId: String) {
    var status by mutableStateOf(UpStatus.Queued); var progress by mutableFloatStateOf(0f); var error by mutableStateOf<String?>(null)
    /** Smoothed upload speed in bytes/second (0 while idle). */
    var speed by mutableFloatStateOf(0f)
    internal var lastT = 0L; internal var lastB = 0f
    val sentBytes: Long get() = (progress * size).toLong()
    /** Seconds left at the current speed, or -1 if unknown. */
    val etaSec: Int get() = if (speed > 1f) ((size - sentBytes) / speed).toInt().coerceAtLeast(0) else -1
    fun resetStats() { speed = 0f; lastT = 0L; lastB = 0f }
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
    val prefs = Prefs(app)
    val api = Api(prefs)
    val dl = OfflineManager(app, api, prefs)
    val playback = Playback(app, api, dl)
    val toast = ToastState()

    var tracks by mutableStateOf<List<Track>>(emptyList()); private set
    var allFolders by mutableStateOf<List<Folder>>(emptyList()); private set
    /** Music folders / video categories are kept apart: a video must never show up in Muxics and vice-versa. */
    val folders: List<Folder> get() = allFolders.filter { it.kind != "video" }
    val videoFolders: List<Folder> get() = allFolders.filter { it.kind == "video" }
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
                if (ok.isFailure) return AuthResult(info = "Account created. Check your email to verify it, then sign in.")
                completeLogin(ok.getOrThrow(), mail)
            } else completeLogin(api.login(mail, password), mail)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) { return AuthResult(error = e.friendly()) }
        return AuthResult()
    }

    private fun completeLogin(body: String, mail: String) {
        val d = org.json.JSONObject(body).getJSONObject("data")
        val uid = d.getJSONObject("user").getString("id"); val s = d.getJSONObject("session")
        if (Session.cacheOwner != null && Session.cacheOwner != uid) wipeLocal()
        Session.save(getApplication<Application>(), s.getString("access_token"), s.getString("refresh_token"), uid, mail)
        authed = true
        refresh()
    }

    private fun wipeLocal() {
        prefs.wipeUserData(); dl.clearAll()
        tracks = emptyList(); allFolders = emptyList(); playlists = emptyList(); recent = emptyList(); played = emptyList(); loaded = false
    }

    fun logout() {
        viewModelScope.launch { runCatching { api.logout() } }
        PlayerHolder.get(getApplication<Application>()).run { stop(); clearMediaItems() }
        Session.clear(getApplication<Application>()); authed = false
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
                if (!r.optBoolean("found", true)) say("No Drive folder named \"${driveVideoFolder}\"", "error")
                else if (!quiet) say("Videos synced: +${r.optInt("added")} new, ${r.optInt("removed")} removed", "success")
                refresh(silent = true).join()
            } catch (e: CancellationException) { throw e } catch (e: Exception) { if (!quiet) fail(e) }
            videoSyncing = false
        }
    }

    var appMode by mutableStateOf(AppMode.MUSIC)
    /** Full-screen audio Now Playing; lives here so the Movies mini-player can open it for a song. */
    var showPlayer by mutableStateOf(false)

    // ── profile photo (shared by Music and Movies) ──
    val avatarFile: java.io.File get() = java.io.File(getApplication<Application>().filesDir, "avatar.jpg")
    var avatarV by mutableLongStateOf(prefs.avatarV); private set
    /** The account's photo on Cloudinary (so it also shows on a new phone). */
    var remotePhoto by mutableStateOf<String?>(prefs.cache("photo_url")?.takeIf { it.isNotBlank() }); private set
    private fun updateRemotePhoto(u: String?) { remotePhoto = u; prefs.putCache("photo_url", u ?: "") }
    /** Pick → square-crop → 384px JPEG, kept on the phone and uploaded to the account. */
    fun setAvatar(uri: Uri) {
        viewModelScope.launch {
            val jpeg = withContext(Dispatchers.IO) { runCatching { encodeAvatar(uri) }.getOrNull() }
            if (jpeg == null) { say("Couldn't read that image", "error"); return@launch }
            withContext(Dispatchers.IO) { avatarFile.writeBytes(jpeg) }
            avatarV = System.currentTimeMillis(); prefs.avatarV = avatarV
            runCatching { api.setPhoto("data:image/jpeg;base64," + android.util.Base64.encodeToString(jpeg, android.util.Base64.NO_WRAP)) }
                .onSuccess { updateRemotePhoto(JSONObject(it).optString("photoUrl").takeIf { u -> u.isNotBlank() }); say("Profile photo updated", "success") }.onFailure { say("Saved on this phone, but upload failed", "error") }
        }
    }
    fun removeAvatar() {
        avatarFile.delete(); avatarV = 0L; prefs.avatarV = 0L; updateRemotePhoto(null)
        viewModelScope.launch { runCatching { api.removePhoto() }; say("Profile photo removed") }
    }
    private fun encodeAvatar(uri: Uri): ByteArray {
        val cr = getApplication<Application>().contentResolver
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1; while (bounds.outWidth / (sample * 2) >= 768 && bounds.outHeight / (sample * 2) >= 768) sample *= 2
        var bmp = cr.openInputStream(uri)!!.use { android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) }!!
        val rot = runCatching { cr.openInputStream(uri)!!.use { android.media.ExifInterface(it).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } }.getOrDefault(1)
        val deg = when (rot) { 6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f }
        val side = minOf(bmp.width, bmp.height)
        val m = android.graphics.Matrix().apply { postRotate(deg); val sc = 384f / side; postScale(sc, sc) }
        bmp = android.graphics.Bitmap.createBitmap(bmp, (bmp.width - side) / 2, (bmp.height - side) / 2, side, side, m, true)
        return java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
    }
    var watchlist by mutableStateOf(prefs.watchlist); private set
    fun toggleWatchlist(id: String) { watchlist = if (id in watchlist) watchlist - id else watchlist + id; prefs.watchlist = watchlist }
    var vprogress by mutableStateOf(prefs.vprogress); private set
    fun saveProgress(id: String, frac: Float) { vprogress = vprogress + (id to frac.coerceIn(0f, 1f)); prefs.vprogress = vprogress }
    var driveVideoFolder by mutableStateOf(prefs.driveVideoFolder)
    fun setVideoFolder(n: String) { driveVideoFolder = n; prefs.driveVideoFolder = n }

    var played by mutableStateOf(prefs.played); private set
    private fun markPlayed(t: Track) { played = (listOf(t.id) + played.filter { it != t.id }).take(20); prefs.played = played }

    init {
        Session.onExpired = { authed = false }
        playback.onPlayed = ::markPlayed
        runCatching {
            prefs.cache("tracks")?.let { tracks = parseTracks(it); playback.restore(tracks) }
            prefs.cache("folders")?.let { allFolders = parseFolders(it) }
            prefs.cache("playlists")?.let { playlists = parsePlaylists(it) }
        }
        refresh()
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
                runCatching { JSONObject(api.profile()).let { updateRemotePhoto(if (it.isNull("photoUrl")) null else it.optString("photoUrl").takeIf { u -> u.isNotBlank() }) } }
                offline = false; lastRefresh = SystemClock.elapsedRealtime()
                if (dl.enabled) syncOffline()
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
    fun createFolder(name: String, done: () -> Unit = {}) = viewModelScope.launch {
        runCatching { api.createFolder(name) }.onSuccess { say("Folder \"$name\" created", "success"); refresh(); done() }.onFailure(::fail)
    }
    fun renameFolder(f: Folder, name: String) = viewModelScope.launch {
        runCatching { api.renameFolder(f.id, name) }.onSuccess { say("Renamed to \"$name\"", "success"); refresh() }.onFailure(::fail)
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
    fun removeFromPlaylist(p: Playlist, trackId: String, done: () -> Unit = {}) = viewModelScope.launch {
        runCatching { api.removeFromPlaylist(p.id, trackId) }.onSuccess { say("Removed from ${p.name}", "success"); refresh(); done() }.onFailure(::fail)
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

    // ── offline ──
    /** Cache playlist order for offline use, then make pins follow the server (deleted songs/playlists, new members). */
    private fun syncOffline() = viewModelScope.launch {
        runCatching {
            val orders = HashMap<String, List<String>>()
            runCatching {
                val arr = JSONObject(api.sync()).getJSONArray("playlists")
                for (i in 0 until arr.length()) { val o = arr.getJSONObject(i); val a = o.getJSONArray("trackIds"); orders[o.getString("_id")] = (0 until a.length()).map { a.getString(it) } }
            }.onFailure {
                // Older server without /sync: fetch each playlist.
                for (p in playlists) runCatching { orders[p.id] = parsePlaylistDetail(api.playlist(p.id)).tracks.map { it.id } }
            }
            withContext(Dispatchers.IO) { orders.forEach { (id, l) -> dl.putKv("plo_$id", JSONArray(l).toString()) } }
            reconcileOffline()
        }
    }

    /**
     * Offline mode keeps all MUSIC: drop songs deleted on the server, download any missing song (honours Wi-Fi only).
     * Movies are never auto-downloaded (1-10 GB each); the player's Download button is the explicit opt-in for those.
     */
    private suspend fun reconcileOffline() {
        val everything = tracks.map { it.id }.toSet()          // deletion check must see movies too
        val gone = dl.pins.values.flatten().filter { it !in everything }.toSet()
        if (gone.isNotEmpty()) dl.dropSongs(gone)
        // Undo what an earlier build queued: library-pinned movies (frees their files; movies you downloaded yourself stay).
        dl.release(tracks.filter { it.kind == "video" }.map { it.id }, OWNER_LIBRARY)
        dl.enqueue(tracks.filter { it.kind != "video" }.map { it.id }, OWNER_LIBRARY)
    }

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
    private var pumping = false
    private fun pump() {
        if (pumping) return; pumping = true
        viewModelScope.launch {
            while (true) {
                val item = uploads.firstOrNull { x -> x.status == UpStatus.Queued } ?: break
                item.resetStats(); item.progress = 0f
                item.status = UpStatus.Uploading
                val cr = getApplication<Application>().contentResolver
                runCatching {
                    api.upload(item.folderId, item.name, item.mime, item.size, { cr.openInputStream(item.uri)!! }) { p ->
                        // Called per 32 KB chunk: update the UI ~4x/second and derive a smoothed speed.
                        val now = SystemClock.elapsedRealtime(); val bytes = p * item.size
                        if (item.lastT == 0L) { item.lastT = now; item.lastB = bytes }
                        val dt = now - item.lastT
                        if (p >= 1f || dt >= 250) {
                            if (dt > 0) { val inst = (bytes - item.lastB) * 1000f / dt; item.speed = if (item.speed == 0f) inst else item.speed * 0.6f + inst * 0.4f }
                            item.lastT = now; item.lastB = bytes; item.progress = p
                        }
                    }
                }
                    .onSuccess { _ -> item.status = UpStatus.Done; item.progress = 1f; item.speed = 0f }
                    .onFailure { e -> item.status = UpStatus.Failed; item.error = e.friendly(); item.speed = 0f }
            }
            pumping = false; refresh()
        }
    }
    fun retry(u: UploadItem) { u.status = UpStatus.Queued; u.error = null; u.progress = 0f; u.resetStats(); pump() }
    fun clearFinished() { uploads.removeAll { it.status == UpStatus.Done } }
    fun cancelUpload(u: UploadItem) { if (u.status != UpStatus.Uploading) uploads.remove(u) }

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
