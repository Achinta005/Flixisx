package com.muxics.app

import android.app.ActivityManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * Local database for offline playback:
 *  downloads – songs fully stored on this device
 *  pins      – which owner ("playlist:<id>", "folder:<id>", "song:<id>", "library") wants a song offline
 *  kv        – cached metadata (playlist track order) so playlists open without the server
 */
class OfflineDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "offline.db", null, 3) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE downloads(song_id TEXT PRIMARY KEY, size INTEGER NOT NULL, lossy INTEGER NOT NULL DEFAULT 0)")
        db.execSQL("CREATE TABLE pins(song_id TEXT NOT NULL, owner TEXT NOT NULL, PRIMARY KEY(song_id, owner))")
        db.execSQL("CREATE INDEX idx_pins_owner ON pins(owner)")
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Some version 2 databases were created without the lossy column.
        val hasLossy = db.rawQuery("PRAGMA table_info(downloads)", null).use { columns ->
            val name = columns.getColumnIndexOrThrow("name")
            generateSequence { if (columns.moveToNext()) columns.getString(name) else null }.any { it == "lossy" }
        }
        if (!hasLossy) db.execSQL("ALTER TABLE downloads ADD COLUMN lossy INTEGER NOT NULL DEFAULT 0")
    }
}

fun ownerOfPlaylist(id: String) = "playlist:$id"
fun ownerOfFolder(id: String) = "folder:$id"
fun ownerOfSong(id: String) = "song:$id"
const val OWNER_LIBRARY = "library"

/**
 * Stores songs in app-private storage (filesDir/offline/<id>.dat + .nomedia) so they never show up in the
 * phone's music library and are removed on uninstall. A file is deleted only when its last pin is released.
 */
class OfflineManager(private val ctx: Context, private val api: Api, private val prefs: Prefs) {
    private val db = OfflineDb(ctx)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val pinChanges = Mutex()
    private val legacyTransfers = Semaphore(2)
    private val device = ctx.getSystemService(ActivityManager::class.java)
    private val cpuCount = Runtime.getRuntime().availableProcessors()
    // Wi-Fi: start 10, up to 12. Mobile data: start 6, up to 7. Low-RAM devices stay conservative.
    private val workerLimit = AdaptiveDownloadLimit(
        if (device.isLowRamDevice) 7 else 12,
        if (device.isLowRamDevice) 6 else 10,
    )
    private fun applyNetworkProfile() {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        val fast = caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        val lowRam = device.isLowRamDevice
        if (fast) workerLimit.setProfile(if (lowRam) 6 else 10, if (lowRam) 7 else 12)
        else workerLimit.setProfile(6, 7)
    }
    private val workerSlotChanged = MutableStateFlow(0)
    private var workerInFlight = 0
    private val encoders = OfflineEncoders(if (device.isLowRamDevice || cpuCount < 4) 1 else 2)
    private val ticketLookup = Mutex()
    private data class MediaTicket(val url: HttpUrl?, val expiresAt: Long)
    private val tickets = HashMap<String, MediaTicket>()
    private var ticketRetryAt = 0L
    val dir = File(ctx.filesDir, "offline").apply { mkdirs() }

    var enabled by mutableStateOf(prefs.offlineEnabled); private set
    var wifiOnly by mutableStateOf(prefs.wifiOnly); private set
    var quality by mutableStateOf(OfflineQuality.of(prefs.offlineQuality)); private set
    private val saved = mutableStateMapOf<String, Long>()
    private var pins = emptyMap<String, Set<String>>()
    private val lossy = mutableStateMapOf<String, Boolean>()
    private val songProgress = mutableStateMapOf<String, Float>()
    val progress: Map<String, Float> get() = songProgress
    private val waiting = mutableStateListOf<String>()
    var failed by mutableStateOf<Set<String>>(emptySet()); private set
    var batchTotal by mutableIntStateOf(0); private set
    var batchDone by mutableIntStateOf(0); private set
    var usageBytes by mutableLongStateOf(0L); private set
    var preparingLibrary by mutableStateOf(false); private set
    var waitingForNetwork by mutableStateOf(false); private set

    private var librarySync: Job? = null
    private var pendingEnqueues = 0
    private var queueGeneration = 0
    private val active = HashMap<String, Job>()
    private val calls = HashMap<String, Call>()
    private val interruptedCalls = HashSet<Call>()
    private var localSaves by mutableIntStateOf(0)

    val savingLocally: Boolean get() = localSaves > 0
    val finishingLocally: Boolean get() = savingLocally && localSaves == progress.size && waiting.isEmpty()

    val busy: Boolean get() = progress.isNotEmpty() || waiting.isNotEmpty()
    val hasWork: Boolean get() = busy || preparingLibrary || pendingEnqueues > 0
    val batchProgress: Float get() {
        if (batchTotal == 0) return 0f
        return ((batchDone + progress.values.sum()) / batchTotal).coerceIn(0f, 1f)
    }

    private val initialized = scope.launch {
        val existing = withContext(Dispatchers.IO) {
            File(dir, ".nomedia").runCatching { if (!exists()) createNewFile() }
            dir.listFiles()?.filter { it.name.endsWith(".part") || it.name.endsWith(".enc") }?.forEach { it.delete() }
            val w = db.writableDatabase
            val rows = mutableMapOf<String, Long>()
            val compressed = mutableSetOf<String>()
            val missing = mutableListOf<String>()
            w.rawQuery("SELECT song_id,size,lossy FROM downloads", null).use { r ->
                while (r.moveToNext()) {
                    val id = r.getString(0)
                    if (!File(dir, "$id.dat").isFile) {
                        missing += id
                    } else {
                        rows[id] = r.getLong(1)
                        if (r.getInt(2) == 1) compressed += id
                    }
                }
            }
            missing.forEach { w.delete("downloads", "song_id=?", arrayOf(it)) }
            Triple(rows, compressed, readPins())
        }
        saved.putAll(existing.first)
        existing.second.forEach { lossy[it] = true }
        pins = existing.third
        usageBytes = saved.values.sum()
    }

    fun updateEnabled(v: Boolean) {
        enabled = v
        prefs.offlineEnabled = v
        if (v) syncLibrary() else cancelAll()
    }

    fun updateWifiOnly(v: Boolean) {
        wifiOnly = v
        prefs.wifiOnly = v
        checkNetwork()
    }

    /** Applies to songs downloaded from now on; existing files are kept as they are. */
    fun updateQuality(q: OfflineQuality) { quality = q; prefs.offlineQuality = q.name }

    private fun readPins(): Map<String, Set<String>> {
        val result = HashMap<String, MutableSet<String>>()
        db.readableDatabase.rawQuery("SELECT owner,song_id FROM pins", null).use {
            while (it.moveToNext()) result.getOrPut(it.getString(0)) { HashSet() }.add(it.getString(1))
        }
        return result
    }

    /** Any usable connection (ignores the Wi-Fi-only download setting). */
    fun isOnline(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** File to play: a compressed copy is used only while offline; online we stream the original quality. */
    fun playbackFile(id: String): File? = localFile(id)?.takeIf { id !in lossy || !isOnline() }

    fun localFile(id: String): File? = if (id in saved) File(dir, "$id.dat").takeIf { it.exists() } else null
    fun isDone(id: String) = id in saved
    fun isWorking(id: String) = id in progress || id in waiting
    fun ownersOf(id: String): List<String> = pins.filterValues { id in it }.keys.toList()

    /** How many of [ids] would stay on the device after [owner] lets go (still pinned by someone else). */
    fun keptByOthers(ids: Collection<String>, owner: String): Int {
        val others = HashSet<String>().also { s -> pins.forEach { (o, v) -> if (o != owner) s += v } }
        return ids.count { it in others }
    }

    fun networkAllowed(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            (!wifiOnly || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))
    }

    internal fun checkNetwork() {
        waitingForNetwork = busy && !networkAllowed()
        if (waitingForNetwork) {
            calls.values.forEach { call ->
                interruptedCalls.add(call)
                call.cancel()
            }
        }
        if (!waitingForNetwork && busy) {
            updateWorkerLimit {
                applyNetworkProfile()
                workerLimit.observe(
                    SystemClock.elapsedRealtime(),
                    hasDemand = workerInFlight >= workerLimit.limit,
                    encoderBacklog = localSaves > encoders.capacity,
                )
            }
        }
        pump()
    }

    fun putKv(k: String, v: String) {
        db.writableDatabase.insertWithOnConflict("kv", null, ContentValues().apply { put("k", k); put("v", v) }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getKv(k: String): String? =
        db.readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { if (it.moveToFirst()) it.getString(0) else null }

    /** Start from the settings toggle, or reuse the tracks an ordinary library refresh already fetched. */
    fun syncLibrary(tracks: List<Track>? = null) {
        if (!enabled || librarySync?.isActive == true) return
        preparingLibrary = true
        if (tracks == null || tracks.any { it.kind != "video" && it.id !in saved && !isWorking(it.id) }) {
            startDownloadService()
        }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                var fresh = true
                val library = tracks ?: try {
                    parseTracks(api.tracks())
                } catch (e: IOException) {
                    fresh = false
                    prefs.cache("tracks")?.let(::parseTracks) ?: throw e
                }
                initialized.join()
                pinChanges.withLock {
                    if (fresh) {
                        val currentIds = library.mapTo(HashSet()) { it.id }
                        val removed = pins.values.flatten().filter { it !in currentIds }.toSet()
                        unpin(removed, null)
                        val libraryVideos = library.filter { it.kind == "video" && it.id in pins[OWNER_LIBRARY].orEmpty() }
                        unpin(libraryVideos.map { it.id }, OWNER_LIBRARY)
                    }
                    enqueue(library.filter { it.kind != "video" }.map { it.id }, OWNER_LIBRARY, queueGeneration)
                }
                // Playlist metadata does not need to delay the first song transfer.
                if (fresh) cachePlaylistOrder()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("OfflineManager", "Could not sync the offline library", e)
            } finally {
                if (librarySync === currentCoroutineContext().job) preparingLibrary = false
            }
        }
        librarySync = job
        job.start()
    }

    private suspend fun cachePlaylistOrder() {
        val orders = HashMap<String, List<String>>()
        try {
            val playlists = JSONObject(api.playlistOrders()).getJSONArray("playlists")
            for (i in 0 until playlists.length()) {
                val playlist = playlists.getJSONObject(i)
                val tracks = playlist.getJSONArray("trackIds")
                orders[playlist.getString("_id")] = List(tracks.length()) { tracks.getString(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            for (playlist in parsePlaylists(api.playlists())) {
                try {
                    orders[playlist.id] = parsePlaylistDetail(api.playlist(playlist.id)).tracks.map { it.id }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("OfflineManager", "Could not cache playlist order", e)
                }
            }
        }
        withContext(Dispatchers.IO) {
            orders.forEach { (id, ids) -> putKv("plo_$id", JSONArray(ids).toString()) }
        }
    }

    private fun startDownloadService() {
        try {
            ctx.startForegroundService(Intent(ctx, OfflineDownloadService::class.java))
        } catch (e: IllegalStateException) {
            Log.w("OfflineManager", "Could not start the offline download service", e)
        }
    }

    /** Pin [ids] to [owner] and download what is missing. [onResult] gets the queued count, or -1 if blocked. */
    fun download(ids: Collection<String>, owner: String, onResult: (Int) -> Unit = {}) {
        if (!networkAllowed()) {
            onResult(-1)
            return
        }
        val generation = queueGeneration
        pendingEnqueues++
        startDownloadService()
        scope.launch {
            try {
                initialized.join()
                val added = pinChanges.withLock {
                    enqueue(ids, owner, generation)
                }
                onResult(added)
            } finally {
                pendingEnqueues--
            }
        }
    }

    private suspend fun enqueue(ids: Collection<String>, owner: String, generation: Int): Int {
        if (ids.isEmpty() || generation != queueGeneration) return 0
        val newPins = ids.toSet() - pins[owner].orEmpty()
        if (newPins.isNotEmpty()) {
            // Keep the in-memory and committed pin sets in sync when Offline mode is toggled mid-write.
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    val w = db.writableDatabase
                    w.beginTransaction()
                    try {
                        newPins.forEach {
                            w.insertWithOnConflict("pins", null, ContentValues().apply {
                                put("song_id", it); put("owner", owner)
                            }, SQLiteDatabase.CONFLICT_IGNORE)
                        }
                        w.setTransactionSuccessful()
                    } finally { w.endTransaction() }
                }
                pins = pins + (owner to (pins[owner].orEmpty() + newPins))
            }
        }
        // A new batch can arrive while jobs from the previous batch are cleaning up.
        active.values.filter { it.isCancelled }.joinAll()
        if (generation != queueGeneration) return 0
        val queued = waiting.toHashSet()
        val added = ids.distinct().filter { it !in saved && it !in active && it !in queued }
        if (added.isEmpty()) return 0
        addToBatch(added)
        return added.size
    }

    fun retryFailed() {
        if (failed.isEmpty()) return
        val ids = failed.filter { it !in saved && !isWorking(it) }
        if (ids.isEmpty()) return
        addToBatch(ids)
        startDownloadService()
    }

    private fun addToBatch(ids: List<String>) {
        if (!busy) {
            updateWorkerLimit { applyNetworkProfile(); workerLimit.reset() }
            batchTotal = 0
            batchDone = 0
            failed = emptySet()
        } else {
            val retrying = failed.intersect(ids.toSet())
            batchDone -= retrying.size
            batchTotal -= retrying.size
            failed = failed - retrying
        }
        waiting.addAll(ids)
        batchTotal += ids.size
        checkNetwork()
    }

    private fun pump() {
        if (waiting.isEmpty() || waitingForNetwork) return
        // Keep room for encoding while the Worker fills its current transfer window.
        while (active.size < workerLimit.limit + encoders.capacity && waiting.isNotEmpty()) {
            val id = waiting.removeAt(0)
            songProgress[id] = 0f
            val job = scope.launch(start = CoroutineStart.LAZY) { runDownload(id, quality) }
            active[id] = job
            job.start()
        }
    }

    private suspend fun mediaTicket(id: String): HttpUrl? = ticketLookup.withLock {
        val now = SystemClock.elapsedRealtime()
        tickets[id]?.takeIf { it.expiresAt > now }?.let { return@withLock it.url }
        if (ticketRetryAt > now) return@withLock null

        val ids = (sequenceOf(id) + active.keys.asSequence() + waiting.asSequence())
            .distinct().filter { (tickets[it]?.expiresAt ?: 0L) <= now }.take(32).toList()
        val response = try {
            api.offlineTickets(ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ApiError) {
            ticketRetryAt = now + if (e.status == 404) 30 * 60_000 else 60_000
            return@withLock null
        } catch (_: Exception) {
            ticketRetryAt = now + 60_000
            return@withLock null
        }
        val expires = (response.optLong("expiresIn").coerceIn(0, 900) - 30) * 1_000
        if (expires <= 0) {
            ticketRetryAt = now + 60_000
            return@withLock null
        }
        val urls = response.optJSONObject("tickets")
        for (track in ids) {
            val url = urls?.optString(track)?.toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
                    it.encodedPath == "/__gateway/flixisx-media" && it.queryParameter("ticket") != null
            }
            tickets[track] = MediaTicket(url, now + expires)
        }
        tickets[id]?.url
    }

    private inline fun updateWorkerLimit(change: () -> Unit) {
        val before = workerLimit.limit
        change()
        if (before != workerLimit.limit) workerSlotChanged.value++
    }

    private suspend fun <T> withWorkerSlot(transfer: suspend () -> T): T {
        while (workerInFlight >= workerLimit.limit) {
            val revision = workerSlotChanged.value
            workerSlotChanged.first { it != revision }
        }
        currentCoroutineContext().ensureActive()
        workerInFlight++
        try {
            return transfer()
        } finally {
            workerInFlight--
            workerSlotChanged.value++
        }
    }

    private suspend fun transfer(id: String, tmp: File, downloadShare: Float) {
        val partial = OfflineTransfer(tmp)
        if (!transferRoute(id, partial, downloadShare, useWorker = true)) {
            legacyTransfers.withPermit { transferRoute(id, partial, downloadShare, useWorker = false) }
        }
        songProgress[id] = downloadShare
    }

    private suspend fun transferRoute(
        id: String, partial: OfflineTransfer, downloadShare: Float, useWorker: Boolean,
    ): Boolean {
        var busyAttempts = 0
        var networkAttempts = 0
        var restartAttempts = 0
        while (true) {
            while (!networkAllowed()) delay(1000)
            val ticket = if (useWorker) mediaTicket(id) ?: return false else null
            val fetch: suspend () -> Long = fetch@{
                if (!networkAllowed()) return@fetch 1_000
                val offset = partial.offset()
                val request = Request.Builder().url(ticket?.toString() ?: api.streamUrl(id))
                    .header("X-Flixisx-Purpose", "download")
                    .header("Accept-Encoding", "identity")
                    .apply {
                        if (offset > 0) {
                            header("Range", "bytes=$offset-")
                            header("X-Flixisx-Resume", "1")
                        }
                    }.build()
                val call = (if (ticket == null) api.http else api.workerMediaHttp).newCall(request)
                calls[id] = call
                try {
                    withContext(Dispatchers.IO) {
                        call.execute().use { response ->
                            if (ticket != null && response.code in setOf(401, 403, 404)) return@use -1L
                            if (response.code == 503 || response.code == 429) {
                                if (ticket != null) withContext(Dispatchers.Main) {
                                    updateWorkerLimit { workerLimit.congested(SystemClock.elapsedRealtime()) }
                                }
                                if (busyAttempts >= 8) throw ApiError("Server busy")
                                val wait = response.header("Retry-After")?.trim()?.toLongOrNull()?.coerceIn(1, 30)
                                val fallback = 2000L shl minOf(busyAttempts++, 4)
                                return@use ((wait?.times(1000) ?: fallback).coerceAtMost(30_000))
                            }
                            if (response.code == 502 || response.code == 504) throw IOException("Media gateway unavailable")
                            val saved = if (offset > 0 && (response.code == 412 || response.code == 416)) {
                                partial.restart()
                                false
                            } else {
                                if (!response.isSuccessful) throw ApiError("HTTP ${response.code}")
                                var reported = if (response.code == 206) offset else 0L
                                partial.write(response, offset) { received, total ->
                                    val bytes = received - reported
                                    reported = received
                                    withContext(Dispatchers.Main) {
                                        if (ticket != null) workerLimit.downloaded(bytes)
                                        if (total > 0) {
                                            val fraction = (received.toFloat() / total).coerceIn(0f, 1f)
                                            songProgress[id] = fraction * downloadShare
                                        }
                                    }
                                }
                            }
                            if (saved) 0L else {
                                if (++restartAttempts > 1) throw ApiError("Could not verify the resumed download")
                                1L
                            }
                        }
                    }
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    if (call in interruptedCalls || !networkAllowed()) return@fetch 1_000L
                    if (ticket != null) updateWorkerLimit { workerLimit.congested(SystemClock.elapsedRealtime()) }
                    if (networkAttempts >= 3) throw e
                    1000L shl networkAttempts++
                } finally {
                    calls.remove(id)
                    interruptedCalls.remove(call)
                }
            }
            val retryAfter = if (useWorker) withWorkerSlot(fetch) else fetch()
            if (retryAfter <= 0) return retryAfter == 0L
            delay(retryAfter)
        }
    }

    private suspend fun runDownload(id: String, q: OfflineQuality) {
        val final = File(dir, "$id.dat")
        val tmp = File(dir, "$id.dat.part")
        val encoded = File(dir, "$id.dat.enc")
        var savedFile = false
        var localSave = false
        try {
            val downloadShare = if (q.kbps > 0) 0.7f else 1f
            transfer(id, tmp, downloadShare)
            localSave = true
            localSaves++
            val compressed = q.kbps > 0 && withContext(Dispatchers.IO) {
                var last = 0L
                Transcoder.toAac(tmp, encoded, q.kbps, encoders) {
                    val now = System.nanoTime()
                    if (now - last >= 250_000_000L) {
                        last = now
                        songProgress[id] = downloadShare + it * (1f - downloadShare)
                    }
                } && encoded.length() in 1 until tmp.length()
            }
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                val size = withContext(Dispatchers.IO) {
                    val source = if (compressed) encoded else tmp
                    if (!source.renameTo(final)) throw ApiError("Couldn't save file")
                    try {
                        db.writableDatabase.replaceOrThrow("downloads", null, ContentValues().apply {
                            put("song_id", id); put("size", final.length()); put("lossy", if (compressed) 1 else 0)
                        })
                    } catch (e: Exception) {
                        final.delete()
                        throw e
                    }
                    final.length()
                }
                if (compressed) lossy[id] = true
                usageBytes += size - (saved.put(id, size) ?: 0L)
                savedFile = true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("OfflineManager", "Offline download failed", e)
        } finally {
            val job = currentCoroutineContext().job
            withContext(NonCancellable) {
                withContext(Dispatchers.IO) {
                    tmp.delete()
                    encoded.delete()
                }
                songProgress.remove(id)
                active.remove(id)
                if (localSave) localSaves--
                if (job.isActive) {
                    batchDone++
                    if (!savedFile) failed = failed + id
                }
                checkNetwork()
            }
        }
    }

    fun remove(ids: Collection<String>, owner: String, onResult: (Int) -> Unit = {}) {
        scope.launch {
            initialized.join()
            onResult(pinChanges.withLock { unpin(ids, owner) })
        }
    }

    /** Remove the requested pins, then remove any files without an owner. */
    private suspend fun unpin(ids: Collection<String>, owner: String?): Int {
        if (ids.isEmpty()) return 0
        return withContext(NonCancellable) {
            val orphans = withContext(Dispatchers.IO) {
                val w = db.writableDatabase
                ids.filter { id ->
                    if (owner == null) w.delete("pins", "song_id=?", arrayOf(id))
                    else w.delete("pins", "song_id=? AND owner=?", arrayOf(id, owner))
                    DatabaseUtils.queryNumEntries(w, "pins", "song_id=?", arrayOf(id)) == 0L
                }
            }
            val jobs = orphans.mapNotNull { active[it] }
            val removedPending = orphans.count { waiting.remove(it) } + jobs.count { it.isActive }
            batchTotal = (batchTotal - removedPending).coerceAtLeast(0)
            jobs.forEach { it.cancel() }
            orphans.forEach { calls[it]?.cancel() }
            jobs.joinAll()
            pins = withContext(Dispatchers.IO) {
                val w = db.writableDatabase
                orphans.forEach { id ->
                    File(dir, "$id.dat").delete()
                    w.delete("downloads", "song_id=?", arrayOf(id))
                }
                readPins()
            }
            orphans.forEach { id ->
                usageBytes -= saved.remove(id) ?: 0L
                lossy.remove(id)
            }
            failed = failed - orphans.toSet()
            orphans.size
        }
    }

    fun cancelAll() {
        queueGeneration++
        updateWorkerLimit { workerLimit.reset() }
        tickets.clear()
        ticketRetryAt = 0
        librarySync?.cancel()
        waiting.clear()
        active.values.toList().forEach { it.cancel() }
        calls.values.forEach { it.cancel() }
        batchTotal = 0
        batchDone = 0
        failed = emptySet()
        waitingForNetwork = false
    }

    /** Settings → Clear cache: remove every offline copy and all pins. Library metadata stays. */
    fun clearAll(onDone: () -> Unit = {}) {
        cancelAll()
        scope.launch {
            initialized.join()
            pinChanges.withLock {
                active.values.toList().joinAll()
                withContext(Dispatchers.IO) {
                    dir.listFiles()?.filter { it.isFile && it.name != ".nomedia" }?.forEach { it.delete() }
                    val w = db.writableDatabase
                    w.delete("downloads", null, null)
                    w.delete("pins", null, null)
                }
                saved.clear()
                lossy.clear()
                pins = emptyMap()
                usageBytes = 0
            }
            onDone()
        }
    }
}
