package com.muxics.app

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.*
import androidx.media3.common.*
import androidx.media3.datasource.*
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaController
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*
import java.io.IOException

private const val YOUTUBE_AUDIO_SCHEME = "youtube-music"
private const val DIRECT_DRIVE_SCHEME = "flixisx-drive"

/** One ExoPlayer for the whole process; the service wraps it in a MediaSession for notification/lock-screen controls. */
object PlayerHolder {
    @Volatile private var player: ExoPlayer? = null
    @Volatile private var cache: androidx.media3.datasource.cache.SimpleCache? = null
    private var listening: ListeningPlayerListener? = null
    internal var queueOwner: Playback? = null
        private set

    internal fun claimQueue(owner: Playback?) {
        if (queueOwner === owner) return
        queueOwner?.cancelQueueWork()
        queueOwner = owner
    }

    /** 1 GB LRU disk cache: replays and back-seeks of streamed video are instant and cost no Drive bandwidth. */
    private fun cache(app: Context) = cache ?: synchronized(this) {
        cache ?: androidx.media3.datasource.cache.SimpleCache(
            java.io.File(app.cacheDir, "media_cache"), androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor(1L shl 30),
            androidx.media3.database.StandaloneDatabaseProvider(app),
        ).also { cache = it }
    }

    /** Frees the player, its decoder/buffers and the cache handle; the next get() builds a fresh one. */
    fun release() = synchronized(this) {
        claimQueue(null)
        listening?.let { player?.removeListener(it); it.close() }; listening = null
        player?.run { stop(); clearMediaItems(); release() }; player = null
        runCatching { cache?.release() }; cache = null
    }

    internal fun finishListeningForTrackSwitch() {
        listening?.finish(switched = true)
    }

    fun get(ctx: Context): ExoPlayer = player ?: synchronized(this) {
        val app = ctx.applicationContext
        val api = Api(Prefs(app))
        val appHttp = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(Session.client(app))
        val driveHttp = androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(api.directDriveHttp)
        val routedHttp = androidx.media3.datasource.DataSource.Factory {
            val appDs = appHttp.createDataSource()
            val driveDs = driveHttp.createDataSource()
            object : androidx.media3.datasource.DataSource {
                private var active: androidx.media3.datasource.DataSource = appDs
                override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
                    appDs.addTransferListener(transferListener)
                    driveDs.addTransferListener(transferListener)
                }
                override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                    active = if (Api.isDriveMediaHost(dataSpec.uri.host)) driveDs else appDs
                    return active.open(dataSpec)
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int) = active.read(buffer, offset, length)
                override fun getUri() = active.uri
                override fun getResponseHeaders() = active.responseHeaders
                override fun close() = active.close()
            }
        }
        val upstream = androidx.media3.datasource.DefaultDataSource.Factory(app, routedHttp)
        val cached = androidx.media3.datasource.cache.CacheDataSource.Factory().setCache(cache(app)).setUpstreamDataSourceFactory(upstream)
            .setFlags(androidx.media3.datasource.cache.CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Choose the source before opening the cache. A revoked item must never hit disk.
        val routed = DataSource.Factory {
            val normal = cached.createDataSource()
            val shared = appHttp.createDataSource()
            object : DataSource {
                var active: DataSource = normal
                override fun addTransferListener(listener: TransferListener) {
                    normal.addTransferListener(listener)
                    shared.addTransferListener(listener)
                }
                override fun open(spec: DataSpec): Long {
                    active = if (spec.uri.path?.contains("/shared/stream/") == true) shared else normal
                    return active.open(spec)
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int) = active.read(buffer, offset, length)
                override fun getUri() = active.uri
                override fun getResponseHeaders() = active.responseHeaders
                override fun close() = active.close()
            }
        }
        val playbackDataSource = ResolvingDataSource.Factory(routed) { spec ->
            when (spec.uri.scheme) {
                YOUTUBE_AUDIO_SCHEME -> {
                    val videoId = spec.uri.lastPathSegment ?: throw IOException("Missing YouTube track ID")
                    val url = (app as MuxicsApp).youtubeMusic.audioUrl(videoId)
                    spec.withUri(Uri.parse(url))
                }
                DIRECT_DRIVE_SCHEME -> {
                    val trackId = spec.uri.lastPathSegment ?: throw IOException("Missing track ID")
                    val direct = api.resolveDirectDriveBlocking(trackId)
                    if (direct != null && direct.accessToken != null) {
                        val headers = HashMap(spec.httpRequestHeaders)
                        headers["Authorization"] = "Bearer ${direct.accessToken}"
                        spec.buildUpon()
                            .setUri(Uri.parse(direct.url))
                            .setHttpRequestHeaders(headers)
                            .build()
                    } else {
                        spec.withUri(Uri.parse(api.streamUrl(trackId)))
                    }
                }
                else -> spec
            }
        }
        // Deeper buffer than the default (50s ≈ a few MB on a phone) so Drive/network hiccups don't stall video; start fast, resume fast.
        val load = androidx.media3.exoplayer.DefaultLoadControl.Builder()
            .setBufferDurationsMs(30_000, 120_000, 1_500, 3_000)
            .setTargetBufferBytes(48 * 1024 * 1024).setPrioritizeTimeOverSizeThresholds(false).setBackBuffer(30_000, true).build()
        // Hardware decoders first; fall back to the bundled FFmpeg audio decoder for formats the phone can't decode (E-AC3, DTS, TrueHD...).
        val renderers = androidx.media3.exoplayer.DefaultRenderersFactory(app)
            .setExtensionRendererMode(androidx.media3.exoplayer.DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)
        player ?: ExoPlayer.Builder(app, renderers)
            .setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(playbackDataSource))
            .setLoadControl(load)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .setHandleAudioBecomingNoisy(true).build().also {
                // Always the best quality available: no viewport/bitrate-based downscaling of the video track.
                it.trackSelectionParameters = it.trackSelectionParameters.buildUpon()
                    .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE).setMaxVideoBitrate(Int.MAX_VALUE)
                    .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, false).setForceHighestSupportedBitrate(true).build()
                listening = ListeningPlayerListener(api).also { listener -> it.addListener(listener) }
                player = it; AudioOutput.apply(it)
            }
    }
}

class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    override fun onCreate() {
        super.onCreate()
        // Tapping the notification / OriginOS Atomic Island / lock-screen card opens the app.
        val open = android.app.PendingIntent.getActivity(this, 0,
            android.content.Intent(this, MainActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        // The cover endpoint needs the Bearer token, so artwork must be fetched through the authenticated OkHttp client
        // (media3's default bitmap loader is unauthenticated, which left the notification thumbnail blank).
        val artHttp = androidx.media3.datasource.DefaultDataSource.Factory(this,
            androidx.media3.datasource.okhttp.OkHttpDataSource.Factory(Session.client(this)))
        session = MediaSession.Builder(this, PlayerHolder.get(this)).setSessionActivity(open)
            .setBitmapLoader(SquareBitmapLoader(androidx.media3.datasource.DataSourceBitmapLoader(
                androidx.media3.datasource.DataSourceBitmapLoader.DEFAULT_EXECUTOR_SERVICE.get(), artHttp)))
            .build()
        setMediaNotificationProvider(DefaultMediaNotificationProvider.Builder(this)
            .setChannelId("muxics_playback").setChannelName(R.string.playback_channel).build()
            .apply { setSmallIcon(R.drawable.ic_stat_music) })
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session
    override fun onTaskRemoved(rootIntent: android.content.Intent?) {
        val p = PlayerHolder.get(this)
        // Songs keep playing after the app is swiped away (that's what the media notification is for). Nothing playing, or a movie
        // (video decoding + a 48 MB buffer for no visible picture), stops here and frees the player, buffers and cache.
        val isVideo = p.currentTracks.isTypeSelected(C.TRACK_TYPE_VIDEO) || p.currentMediaItem?.localConfiguration?.mimeType?.startsWith("video") == true
        if (!p.playWhenReady || p.mediaItemCount == 0 || isVideo) { session?.release(); session = null; PlayerHolder.release(); stopSelf() }
    }
    override fun onDestroy() { session?.release(); session = null; super.onDestroy() }
}

/** Compose-observable playback state + queue operations. */
class Playback(private val ctx: Context, private val api: Api, private val offline: OfflineManager) {
    private val player = PlayerHolder.get(ctx)
    private val scope = MainScope()
    private val byId = java.util.concurrent.ConcurrentHashMap<String, Track>()

    var queue by mutableStateOf<List<Track>>(emptyList()); private set
    var index by mutableIntStateOf(0); private set
    var isPlaying by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var shuffle by mutableStateOf(false); private set
    var repeat by mutableIntStateOf(Player.REPEAT_MODE_OFF); private set
    var positionMs by mutableLongStateOf(0L); private set
    var durationMs by mutableLongStateOf(0L); private set
    var sourceLabel by mutableStateOf("")
    /** Called once each time a different song starts playing (used for "Recently played"). */
    var onSharedFailure: () -> Unit = {}
    var onPlayed: (Track) -> Unit = {}
    var onYouTubePlaybackError: () -> Unit = {}
    private var lastReported: String? = null
    private var playJob: Job? = null
    /**
     * Supplies more songs when the queue runs low: YouTube "radio" (songs related to the current one, endlessly) or the
     * remaining pages of a playlist. null = the queue simply ends.
     */
    private var refill: (suspend (Track) -> List<Track>)? = null
    private var moodMix: MoodSongMix? = null
    private var refilling: Job? = null
    val current: Track? get() = queue.getOrNull(index)

    init {
        // Keep the foreground service bound so the media notification shows and playback survives the UI.
        MediaController.Builder(ctx, SessionToken(ctx, ComponentName(ctx, PlaybackService::class.java))).buildAsync()
        player.addListener(object : Player.Listener {
            // A song that can't be loaded (e.g. not downloaded while offline) is skipped instead of stalling the queue.
            override fun onPlayerError(error: PlaybackException) {
                val mediaId = player.currentMediaItem?.mediaId
                val track = mediaId?.let { byId[it] }
                if (track?.shared == true) {
                    onSharedFailure()
                    return
                }
                val videoId = track?.youtubeVideoId
                if (videoId != null) {
                    (ctx.applicationContext as MuxicsApp).youtubeMusic.discardAudioUrl(videoId)
                    android.util.Log.w("MuxicsPlayer", "YouTube playback error for $videoId: ${error.errorCodeName}", error)
                    onYouTubePlaybackError()
                } else {
                    if (mediaId != null && track?.kind == "video") {
                        api.discardDriveSession(mediaId)
                    }
                    android.util.Log.e("MuxicsPlayer", "Playback error: ${error.errorCodeName}", error)
                }
                if (player.hasNextMediaItem()) { player.seekToNextMediaItem(); player.prepare(); player.play() }
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (sleepAtSongEnd && !playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) cancelSleep()
            }
            override fun onEvents(p: Player, events: Player.Events) {
                isPlaying = p.isPlaying; buffering = p.playbackState == Player.STATE_BUFFERING
                shuffle = p.shuffleModeEnabled; repeat = p.repeatMode
                index = p.currentMediaItemIndex.coerceAtLeast(0)
                durationMs = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
                if (events.contains(Player.EVENT_TIMELINE_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) {
                    queue = queuedTracks()
                }
                if (p.isPlaying) current?.let { if (it.id != lastReported) { lastReported = it.id; onPlayed(it) } }
                if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) { preloadAhead(); maybeRefill() }
                if (events.contains(Player.EVENT_PLAYBACK_STATE_CHANGED) && p.playbackState == Player.STATE_ENDED && moodMix != null) maybeRefill()
            }
        })
        scope.launch { while (true) { positionMs = player.currentPosition; delay(500) } }
    }

    /** [art]: embed the cached cover bytes (disk read). Only the song about to play needs them; the rest use the cover URL. */
    private fun item(t: Track, art: Boolean = true): MediaItem {
        byId[t.id] = t
        if (t.youtubeVideoId != null) {
            val saved = java.io.File(ctx.filesDir, "yt_saved/${t.youtubeVideoId}.m4a").takeIf { it.exists() }
            if (saved != null) return MediaItem.Builder().setMediaId(t.id).setUri(Uri.fromFile(saved)).setMimeType("audio/mp4").setTag(t)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist)
                    .setArtworkUri(t.externalArtworkUrl?.let(Uri::parse)).build())
                .build()
            val uri = Uri.Builder().scheme(YOUTUBE_AUDIO_SCHEME).authority("track").appendPath(t.youtubeVideoId).build()
            return MediaItem.Builder().setMediaId(t.id).setUri(uri).setTag(t)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist)
                    .setArtworkUri(t.externalArtworkUrl?.let(Uri::parse)).build())
                .build()
        }
        if (t.shared) return MediaItem.Builder().setMediaId(t.id).setTag(t)
            .setUri(api.sharedStreamUrl(t.id)).setMimeType(t.mimeType)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album).build())
            .build()
        // Prefer the offline copy when the song has been downloaded.
        val local = offline.playbackFile(t.id)
        val uri = when {
            local != null -> Uri.fromFile(local)
            t.kind == "video" -> Uri.Builder().scheme(DIRECT_DRIVE_SCHEME).authority("track").appendPath(t.id).build()
            else -> Uri.parse(api.streamUrl(t.id))
        }
        return MediaItem.Builder().setMediaId(t.id).setUri(uri)
            .setMimeType(t.mimeType.takeIf { local != null || t.kind == "video" })
            .setMediaMetadata(MediaMetadata.Builder().setTitle(t.title).setArtist(t.artist).setAlbumTitle(t.album)
                .apply {
                if (t.hasCover) {
                    // Cover bytes first (cached) so the very first session publish already carries the picture; URL only as a fallback.
                    val bytes = if (art) CoverCache.peek(ctx, t) else null
                    if (bytes != null) setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER) else setArtworkUri(Uri.parse(api.coverUrl(t.id)))
                }
            }.build()).build()
    }

    /** Default sliding-window refill used whenever [play] is called without an explicit refill callback. */
    var smartRefill: (suspend (Track) -> List<Track>)? = null

    fun play(tracks: List<Track>, start: Int = 0, label: String = "", shuffled: Boolean = false, refill: (suspend (Track) -> List<Track>)? = null) {
        startQueue(tracks, start, label, shuffled, if (tracks.any { it.shared }) null else refill ?: smartRefill)
    }

    internal fun playMoodMix(seed: Track, mix: MoodSongMix) {
        startQueue(listOf(seed), 0, "Song mix", false, refill = null, mix = mix)
    }

    private fun startQueue(
        tracks: List<Track>, start: Int, label: String, shuffled: Boolean,
        refill: (suspend (Track) -> List<Track>)?, mix: MoodSongMix? = null,
    ) {
        if (tracks.isEmpty()) return
        PlayerHolder.claimQueue(this)
        cancelQueueWork()
        val startIdx = if (shuffled) (0 until tracks.size).random() else start
        playJob = scope.launch {
            // Make sure the track about to play has its cover bytes before the session first publishes (≤1.5 s, then play anyway).
            tracks.getOrNull(startIdx)?.takeIf { !it.shared && it.youtubeVideoId == null }?.let { first ->
                withTimeoutOrNull(1500) { withContext(Dispatchers.IO) { CoverCache.load(ctx, api, first) } }
            }
            // Building hundreds of items (file checks, cover reads) must not run on the UI thread: that was the lag with big libraries.
            val items = withContext(Dispatchers.Default) { tracks.mapIndexed { i, t -> item(t, art = i == startIdx) } }
            sourceLabel = label
            player.shuffleModeEnabled = shuffled
            PlayerHolder.finishListeningForTrackSwitch()
            player.setMediaItems(items, startIdx, 0L)
            this@Playback.refill = refill
            moodMix = mix
            player.prepare(); player.play()
            preloadAhead()
            maybeRefill()
        }
    }

    /** Keep the queue topped up: when 3 or fewer songs remain, ask [refill] for more (never repeating a queued song). */
    private fun maybeRefill() {
        if (PlayerHolder.queueOwner !== this || refilling?.isActive == true) return
        val mix = moodMix
        if (mix != null) {
            refillMoodMix(mix)
            return
        }
        val supply = refill ?: return
        if (player.mediaItemCount - player.currentMediaItemIndex - 1 > 3) return
        val cur = player.currentMediaItem?.mediaId?.let { byId[it] } ?: return
        refilling = scope.launch {
            val more = try { supply(cur) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() }
            val have = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId }.toHashSet()
            val fresh = more.filter { have.add(it.id) }
            if (fresh.isNotEmpty() && refill === supply) player.addMediaItems(fresh.map { item(it, art = false) })
        }
    }

    private fun queuedTracks(): List<Track> = (0 until player.mediaItemCount).mapNotNull { index ->
        val media = player.getMediaItemAt(index)
        byId[media.mediaId] ?: media.localConfiguration?.tag as? Track
    }

    private fun refillMoodMix(mix: MoodSongMix) {
        if (player.mediaItemCount == 0) return
        val history = player.currentMediaItemIndex - 1
        if (history > 0 && !player.shuffleModeEnabled) player.removeMediaItems(0, history)
        if (moodQueueSpace() == 0) return
        refilling = scope.launch {
            while (moodMix === mix && PlayerHolder.queueOwner === this@Playback) {
                val count = moodQueueSpace()
                if (count == 0) break
                val queued = queuedTracks()
                val more = mix.next(count, queued)
                if (more.isEmpty() || moodMix !== mix || PlayerHolder.queueOwner !== this@Playback) break
                val nextItems = withContext(Dispatchers.Default) { more.map { item(it, art = false) } }
                val latest = queuedTracks()
                val taken = latest.mapTo(HashSet()) { it.recordingKey() }
                val ids = latest.mapTo(HashSet()) { it.id }
                val insert = nextItems.zip(more).filter { (_, track) -> track.id !in ids && taken.add(track.recordingKey()) && ids.add(track.id) }
                    .take(moodQueueSpace()).map { (media, _) -> media }
                if (insert.isEmpty() || moodMix !== mix || PlayerHolder.queueOwner !== this@Playback) break
                val advance = player.playbackState == Player.STATE_ENDED && player.playWhenReady && !player.hasNextMediaItem()
                player.addMediaItems(insert)
                if (advance && player.hasNextMediaItem()) player.seekToNextMediaItem()
                if (more.size < count) break
            }
        }
    }

    private fun moodQueueSpace(): Int = moodQueueSlots(player.mediaItemCount, player.currentMediaItemIndex)

    internal fun cancelQueueWork() {
        playJob?.cancel(); playJob = null
        refilling?.cancel(); refilling = null
        refill = null; moodMix = null
    }

    private val coverTried = HashSet<String>()
    /** Only the next few songs get their cover embedded; doing the whole queue floods the player with timeline updates. */
    private fun preloadAhead() = preloadCovers(queue.drop(index + 1).take(5).filter { coverTried.add(it.id) })

    /** Fetch covers in the background and swap them into their media items (metadata-only update, no re-prepare). */
    private fun preloadCovers(list: List<Track>) = scope.launch {
        for (t in list) {
            if (t.shared || t.youtubeVideoId != null || !t.hasCover || CoverCache.peek(ctx, t) != null) continue
            if (withContext(Dispatchers.IO) { CoverCache.load(ctx, api, t) } == null) continue
            val i = (0 until player.mediaItemCount).firstOrNull { player.getMediaItemAt(it).mediaId == t.id } ?: continue
            if (i != player.currentMediaItemIndex && player.getMediaItemAt(i).mediaMetadata.artworkData == null) player.replaceMediaItem(i, item(t))
        }
    }
    /**
     * The app was swiped away but the service kept playing: a fresh Playback starts with an empty queue, so the mini-player had
     * nothing to show. Re-adopt the live player's queue (and state) by matching its media ids against the loaded library.
     */
    fun restore(all: List<Track>) {
        if (queue.isNotEmpty() || player.mediaItemCount == 0) return
        val lib = all.associateBy { it.id }
        val items = (0 until player.mediaItemCount).mapNotNull {
            val item = player.getMediaItemAt(it)
            lib[item.mediaId] ?: item.localConfiguration?.tag as? Track
        }
        if (items.size != player.mediaItemCount) return
        items.forEach { byId[it.id] = it }
        queue = items
        index = player.currentMediaItemIndex.coerceAtLeast(0)
        sourceLabel = PlayerHolder.queueOwner?.sourceLabel.orEmpty()
            .ifBlank { if (current?.youtubeVideoId != null) "YouTube" else "" }
        isPlaying = player.isPlaying; buffering = player.playbackState == Player.STATE_BUFFERING
        shuffle = player.shuffleModeEnabled; repeat = player.repeatMode
        durationMs = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        lastReported = current?.id
    }
    // ── sleep timer ──
    /** Milliseconds left on the sleep timer; null = off. */
    var sleepLeftMs by mutableStateOf<Long?>(null); private set
    /** True when the timer is "end of this song". */
    var sleepAtSongEnd by mutableStateOf(false); private set
    private var sleepJob: kotlinx.coroutines.Job? = null
    val sleepActive get() = sleepLeftMs != null || sleepAtSongEnd

    fun cancelSleep() {
        sleepJob?.cancel(); sleepJob = null; sleepLeftMs = null; sleepAtSongEnd = false
        player.pauseAtEndOfMediaItems = false; player.volume = 1f
    }
    /** Pause playback after [minutes] (fading out over the last 10 s). */
    fun sleepIn(minutes: Int) {
        cancelSleep()
        val end = android.os.SystemClock.elapsedRealtime() + minutes * 60_000L
        sleepLeftMs = minutes * 60_000L
        sleepJob = scope.launch {
            while (true) {
                val left = end - android.os.SystemClock.elapsedRealtime()
                if (left <= 0) break
                sleepLeftMs = left
                player.volume = if (left < 10_000) (left / 10_000f).coerceIn(0f, 1f) else 1f
                kotlinx.coroutines.delay(500)
            }
            player.pause(); cancelSleep()
        }
    }
    /** Pause when the current song finishes. */
    fun sleepAtEndOfSong() {
        cancelSleep(); sleepAtSongEnd = true; player.pauseAtEndOfMediaItems = true
    }

    /** Underlying ExoPlayer (video surface + track info). */
    val exo get() = player
    fun stop() { PlayerHolder.claimQueue(null); player.stop(); player.clearMediaItems(); queue = emptyList() }
    fun toggle() { if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() } }
    fun next() { if (player.hasNextMediaItem()) player.seekToNextMediaItem() }
    fun prev() { if (player.currentPosition > 3000 || !player.hasPreviousMediaItem()) player.seekTo(0) else player.seekToPreviousMediaItem() }
    fun seekTo(ms: Long) { player.seekTo(ms); positionMs = ms }
    fun toggleShuffle() { player.shuffleModeEnabled = !player.shuffleModeEnabled }
    fun cycleRepeat() { player.repeatMode = when (player.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF } }
    fun jump(i: Int) { player.seekTo(i, 0L); player.play() }

    fun playNext(t: Track) { if (player.mediaItemCount == 0) play(listOf(t)) else { player.addMediaItem(player.currentMediaItemIndex + 1, item(t)); preloadCovers(listOf(t)) } }
    fun enqueue(t: Track) { if (player.mediaItemCount == 0) play(listOf(t)) else { player.addMediaItem(item(t)); preloadCovers(listOf(t)) } }
    fun removeAt(i: Int) { if (i in 0 until player.mediaItemCount) player.removeMediaItem(i) }
    fun move(from: Int, to: Int) { if (from != to && from in 0 until player.mediaItemCount && to in 0 until player.mediaItemCount) player.moveMediaItem(from, to) }
    fun clearUpcoming() { PlayerHolder.claimQueue(null); if (player.mediaItemCount > player.currentMediaItemIndex + 1) player.removeMediaItems(player.currentMediaItemIndex + 1, player.mediaItemCount) }
    /** A track was deleted from the library: drop it from the live queue. */
    fun purge(id: String) { for (i in (0 until player.mediaItemCount).reversed()) if (player.getMediaItemAt(i).mediaId == id) player.removeMediaItem(i) }
    /** A track's metadata changed (edited): refresh the in-memory copy so the UI updates. */
    fun reconcileShared(tracks: List<Track>) {
        val allowed = tracks.associateBy { it.id }
        val gone = byId.values.filter { it.shared && it.id !in allowed }
        if (current?.let { it.shared && it.id !in allowed } == true) player.pause()
        gone.forEach { purge(it.id); byId.remove(it.id) }
        // Update the visible queue once, even for large shared folders.
        queue = queue.map { queued ->
            if (queued.shared) allowed[queued.id]?.also { byId[it.id] = it } ?: queued else queued
        }
    }

    fun refresh(t: Track) { if (byId.containsKey(t.id)) { byId[t.id] = t; queue = queue.map { if (it.id == t.id) t else it } } }
}

/** Centre-crops 16:9 covers to a square (capped at 1024px) so the square notification / lock-screen / island slot shows the art instead of a squeezed or tiny letterboxed image. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class SquareBitmapLoader(private val inner: androidx.media3.common.util.BitmapLoader) : androidx.media3.common.util.BitmapLoader {
    private fun square(b: android.graphics.Bitmap): android.graphics.Bitmap {
        val side = minOf(b.width, b.height)
        if (side == 0) return b
        val sq = android.graphics.Bitmap.createBitmap(b, (b.width - side) / 2, (b.height - side) / 2, side, side)
        return if (side > 1024) android.graphics.Bitmap.createScaledBitmap(sq, 1024, 1024, true) else sq
    }
    private fun wrap(f: com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap>) =
        com.google.common.util.concurrent.Futures.transform(f, { b: android.graphics.Bitmap -> square(b) }, com.google.common.util.concurrent.MoreExecutors.directExecutor())
    override fun supportsMimeType(mimeType: String) = inner.supportsMimeType(mimeType)
    // Decode cover bytes synchronously and hand back an already-completed future: media3 only includes the bitmap in the FIRST
    // session metadata publish when the future is done at that moment (otherwise it publishes without art, then again with it,
    // and vivo's media card ignores the second update).
    override fun decodeBitmap(data: ByteArray): com.google.common.util.concurrent.ListenableFuture<android.graphics.Bitmap> =
        android.graphics.BitmapFactory.decodeByteArray(data, 0, data.size)
            ?.let { com.google.common.util.concurrent.Futures.immediateFuture(square(it)) }
            ?: wrap(inner.decodeBitmap(data))
    override fun loadBitmap(uri: Uri) = wrap(inner.loadBitmap(uri))
}
