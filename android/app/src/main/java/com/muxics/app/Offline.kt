package com.muxics.app

import android.content.ContentValues
import android.content.Context
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withPermit
import okhttp3.Call
import okhttp3.Request
import java.io.File

/**
 * Local database for offline playback:
 *  downloads – songs fully stored on this device
 *  pins      – which owner ("playlist:<id>", "folder:<id>", "song:<id>", "library") wants a song offline
 *  kv        – cached metadata (playlist track order) so playlists open without the server
 */
class OfflineDb(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "offline.db", null, 2) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE downloads(song_id TEXT PRIMARY KEY, size INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE pins(song_id TEXT NOT NULL, owner TEXT NOT NULL, PRIMARY KEY(song_id, owner))")
        db.execSQL("CREATE INDEX idx_pins_owner ON pins(owner)")
        db.execSQL("CREATE TABLE kv(k TEXT PRIMARY KEY, v TEXT NOT NULL)")
    }
    override fun onUpgrade(db: SQLiteDatabase, o: Int, n: Int) {
        if (o < 2) db.execSQL("ALTER TABLE downloads ADD COLUMN lossy INTEGER NOT NULL DEFAULT 0")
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
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val dir = File(ctx.filesDir, "offline").apply { mkdirs() }

    var enabled by mutableStateOf(prefs.offlineEnabled); private set
    var wifiOnly by mutableStateOf(prefs.wifiOnly); private set
    var quality by mutableStateOf(OfflineQuality.of(prefs.offlineQuality)); private set
    /** One transcode at a time: it is CPU/battery heavy and this keeps memory flat. */
    private val transcodeLock = kotlinx.coroutines.sync.Semaphore(1)
    /** songId -> bytes, for fully downloaded songs. */
    var done by mutableStateOf<Map<String, Long>>(emptyMap()); private set
    /** owner -> pinned song ids. */
    var pins by mutableStateOf<Map<String, Set<String>>>(emptyMap()); private set
    /** Downloaded songs that were compressed on this device (the server still has the original quality). */
    var lossy by mutableStateOf<Set<String>>(emptySet()); private set
    val progress = mutableStateMapOf<String, Float>()
    val waiting = mutableStateListOf<String>()
    var failed by mutableStateOf<Set<String>>(emptySet()); private set
    var batchTotal by mutableIntStateOf(0); private set
    var batchDone by mutableIntStateOf(0); private set
    var usageBytes by mutableLongStateOf(0L); private set

    private val active = HashMap<String, Job>()
    private val calls = HashMap<String, Call>()

    val busy: Boolean get() = active.isNotEmpty() || waiting.isNotEmpty()
    val batchProgress: Float get() {
        if (batchTotal == 0) return 0f
        return ((batchDone + progress.values.sum()) / batchTotal).coerceIn(0f, 1f)
    }

    init {
        scope.launch {
            withContext(Dispatchers.IO) {
                File(dir, ".nomedia").runCatching { if (!exists()) createNewFile() }
                dir.listFiles()?.filter { it.name.endsWith(".part") || it.name.endsWith(".enc") }?.forEach { it.delete() }
                // forget rows whose file vanished
                val w = db.writableDatabase
                val rows = ArrayList<String>()
                w.rawQuery("SELECT song_id FROM downloads", null).use { while (it.moveToNext()) rows += it.getString(0) }
                rows.filter { !File(dir, "$it.dat").exists() }.forEach { w.delete("downloads", "song_id=?", arrayOf(it)) }
            }
            reload(); refreshUsage()
        }
    }

    // ── settings ──
    fun updateEnabled(v: Boolean) { enabled = v; prefs.offlineEnabled = v }
    fun updateWifiOnly(v: Boolean) { wifiOnly = v; prefs.wifiOnly = v }
    /** Applies to songs downloaded from now on; existing files are kept as they are. */
    fun updateQuality(q: OfflineQuality) { quality = q; prefs.offlineQuality = q.name }

    // ── state ──
    private suspend fun reload() {
        val d = withContext(Dispatchers.IO) {
            val r = db.readableDatabase
            val d = HashMap<String, Long>(); val l = HashSet<String>()
            r.rawQuery("SELECT song_id,size,lossy FROM downloads", null).use { while (it.moveToNext()) { d[it.getString(0)] = it.getLong(1); if (it.getInt(2) == 1) l += it.getString(0) } }
            val p = HashMap<String, MutableSet<String>>()
            r.rawQuery("SELECT owner,song_id FROM pins", null).use { while (it.moveToNext()) p.getOrPut(it.getString(0)) { HashSet() }.add(it.getString(1)) }
            Triple(d, p, l)
        }
        done = d.first; pins = d.second; lossy = d.third
    }

    suspend fun refreshUsage() {
        usageBytes = withContext(Dispatchers.IO) { dir.listFiles()?.filter { it.isFile && it.name != ".nomedia" }?.sumOf { it.length() } ?: 0L }
    }

    /** Any usable connection (ignores the Wi-Fi-only download setting). */
    fun isOnline(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork ?: return false) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** File to play: a compressed copy is used only while offline; online we stream the original quality. */
    fun playbackFile(id: String): File? = localFile(id)?.takeIf { id !in lossy || !isOnline() }

    fun localFile(id: String): File? = if (id in done) File(dir, "$id.dat").takeIf { it.exists() } else null
    fun isDone(id: String) = id in done
    fun isWorking(id: String) = id in progress || id in waiting
    fun ownersOf(id: String): List<String> = pins.filterValues { id in it }.keys.toList()

    /** How many of [ids] would stay on the device after [owner] lets go (still pinned by someone else). */
    fun keptByOthers(ids: Collection<String>, owner: String): Int {
        val others = HashSet<String>().also { s -> pins.forEach { (o, v) -> if (o != owner) s += v } }
        return ids.count { it in others }
    }

    fun networkAllowed(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return !(wifiOnly && cm.isActiveNetworkMetered)
    }

    // ── metadata kv ──
    fun putKv(k: String, v: String) {
        db.writableDatabase.insertWithOnConflict("kv", null, ContentValues().apply { put("k", k); put("v", v) }, SQLiteDatabase.CONFLICT_REPLACE)
    }
    fun getKv(k: String): String? =
        db.readableDatabase.rawQuery("SELECT v FROM kv WHERE k=?", arrayOf(k)).use { if (it.moveToFirst()) it.getString(0) else null }

    // ── download / release ──
    /** Pin [ids] to [owner] and download what is missing. [onResult]: songs queued, or -1 if blocked (offline / Wi-Fi only). */
    fun download(ids: Collection<String>, owner: String, onResult: (Int) -> Unit = {}) {
        scope.launch { onResult(enqueue(ids, owner)) }
    }

    suspend fun enqueue(ids: Collection<String>, owner: String): Int {
        if (!networkAllowed()) return -1
        withContext(Dispatchers.IO) {
            val w = db.writableDatabase
            w.beginTransaction()
            try {
                ids.forEach { w.insertWithOnConflict("pins", null, ContentValues().apply { put("song_id", it); put("owner", owner) }, SQLiteDatabase.CONFLICT_IGNORE) }
                w.setTransactionSuccessful()
            } finally { w.endTransaction() }
        }
        val idle = !busy
        var added = 0
        for (id in ids) { if (id in done || id in active || id in waiting) continue; waiting += id; added++ }
        if (idle) { batchTotal = 0; batchDone = 0; failed = emptySet() }
        batchTotal += added
        reload(); pump()
        return added
    }

    fun retryFailed() {
        if (!networkAllowed()) return
        val ids = failed.toList(); failed = emptySet()
        ids.forEach { if (it !in waiting && it !in active) waiting += it }
        batchTotal += ids.size; pump()
    }

    private fun pump() {
        while (active.size < 2 && waiting.isNotEmpty()) {
            val id = waiting.removeAt(0)
            active[id] = scope.launch { runDownload(id) }
        }
    }

    private suspend fun runDownload(id: String) {
        val final = File(dir, "$id.dat"); val tmp = File(dir, "$id.dat.part")
        progress[id] = 0f
        var ok = false; var cancelled = false
        try {
            withContext(Dispatchers.IO) {
                // Server sheds bulk downloads (503/429) when busy or low on memory: wait as told and retry.
                var attempt = 0
                while (true) {
                    ensureActive()
                    val req = Request.Builder().url(api.streamUrl(id)).header("X-Flixisx-Purpose", "download").build()
                    val call = api.http.newCall(req); calls[id] = call
                    val busy = call.execute().use { r ->
                        if (r.code == 503 || r.code == 429) {
                            if (attempt >= 8) throw ApiError("Server busy")
                            val w = (r.header("Retry-After")?.trim()?.toLongOrNull()?.times(1000) ?: (2000L shl minOf(attempt, 4))).coerceIn(1000L, 30_000L)
                            attempt++; return@use w
                        }
                        if (!r.isSuccessful) throw ApiError("HTTP ${r.code}")
                        val body = r.body ?: throw ApiError("Empty response")
                        val total = body.contentLength()
                        val dlShare = if (quality.kbps > 0) 0.7f else 1f
                        body.byteStream().use { input -> tmp.outputStream().use { out ->
                            val buf = ByteArray(32 * 1024); var got = 0L; var n: Int; var last = 0L
                            while (input.read(buf).also { n = it } >= 0) {
                                ensureActive(); out.write(buf, 0, n); got += n
                                if (total > 0) { val now = System.nanoTime(); if (now - last > 250_000_000L) { last = now; progress[id] = (got.toFloat() / total).coerceIn(0f, 1f) * dlShare } }
                            }
                        } }
                        0L
                    }
                    if (busy == 0L) break
                    delay(busy)
                }
                // Compress to AAC to save space (skipped when the song is already small / unsupported).
                val q = quality
                var wasConverted = false
                if (q.kbps > 0) {
                    val enc = File(dir, "$id.dat.enc")
                    val converted = transcodeLock.withPermit {
                        Transcoder.toAac(tmp, enc, q.kbps) { progress[id] = 0.7f + it * 0.3f }
                    }
                    if (converted && enc.length() > 0 && enc.length() < tmp.length()) { tmp.delete(); enc.renameTo(tmp); wasConverted = true } else enc.delete()
                }
                if (!tmp.renameTo(final)) throw ApiError("Couldn't save file")
                db.writableDatabase.insertWithOnConflict("downloads", null, ContentValues().apply { put("song_id", id); put("size", final.length()); put("lossy", if (wasConverted) 1 else 0) }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            ok = true
        } catch (e: Exception) {
            cancelled = !currentCoroutineContext().isActive || e is CancellationException
            tmp.delete()
            if (cancelled && e is CancellationException) { finish(id, ok, cancelled); throw e }
        }
        finish(id, ok, cancelled)
    }

    private suspend fun finish(id: String, ok: Boolean, cancelled: Boolean) = withContext(NonCancellable) {
        calls.remove(id); progress.remove(id); active.remove(id)
        if (!cancelled) { batchDone++; if (!ok) failed = failed + id }
        reload(); refreshUsage(); pump()
    }

    fun remove(ids: Collection<String>, owner: String, onResult: (Int) -> Unit = {}) { scope.launch { onResult(release(ids, owner)) } }

    /** Unpin [ids] from [owner]; delete files nobody else still wants. Returns how many files were deleted. */
    suspend fun release(ids: Collection<String>, owner: String): Int {
        val orphans = withContext(Dispatchers.IO) {
            val w = db.writableDatabase
            ids.filter { id ->
                w.delete("pins", "song_id=? AND owner=?", arrayOf(id, owner))
                DatabaseUtils.queryNumEntries(w, "pins", "song_id=?", arrayOf(id)) == 0L
            }
        }
        deleteSongs(orphans)
        return orphans.size
    }

    /** Songs removed from the server: drop every pin and the file. */
    suspend fun dropSongs(ids: Collection<String>) {
        withContext(Dispatchers.IO) { val w = db.writableDatabase; ids.forEach { w.delete("pins", "song_id=?", arrayOf(it)) } }
        deleteSongs(ids.toList())
    }

    private suspend fun deleteSongs(ids: List<String>) {
        ids.forEach { id -> waiting.remove(id); active[id]?.cancel(); calls[id]?.cancel() }
        withContext(Dispatchers.IO) {
            val w = db.writableDatabase
            ids.forEach { id -> File(dir, "$id.dat").delete(); File(dir, "$id.dat.part").delete(); w.delete("downloads", "song_id=?", arrayOf(id)) }
        }
        reload(); refreshUsage()
    }

    fun cancelAll() {
        waiting.clear(); calls.values.forEach { it.cancel() }; active.values.forEach { it.cancel() }
        batchTotal = 0; batchDone = 0
    }

    /** Settings → Clear cache: remove every offline copy and all pins. Library metadata stays. */
    fun clearAll(onDone: () -> Unit = {}) {
        scope.launch {
            cancelAll()
            withContext(Dispatchers.IO) {
                dir.listFiles()?.filter { it.isFile && it.name != ".nomedia" }?.forEach { it.delete() }
                val w = db.writableDatabase; w.delete("downloads", null, null); w.delete("pins", null, null)
            }
            failed = emptySet(); reload(); refreshUsage(); onDone()
        }
    }
}
