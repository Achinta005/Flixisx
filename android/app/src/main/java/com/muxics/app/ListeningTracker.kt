package com.muxics.app

import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class ListeningReport(
    val ownerId: String,
    val track: Track,
    val eventId: String,
    val durationSeconds: Int,
    val listenedSeconds: Double,
    val completionRatio: Double?,
    val skipped: Boolean,
)

/** Measures active playback time. Seeking changes position without adding listening time. */
internal class ListeningTracker(private val report: (ListeningReport) -> Unit) {
    private class Listen(val ownerId: String, val track: Track) {
        val eventId: String = UUID.randomUUID().toString()
        var durationMs = track.duration.toLong() * 1000
        var activeSince: Long? = null
        var speed = 1f
        var listenedMs = 0L
        var playedMs = 0.0

        fun sample(now: Long) {
            val since = activeSince ?: return
            val elapsed = (now - since).coerceAtLeast(0)
            listenedMs += elapsed
            playedMs += elapsed * speed.toDouble()
        }
    }

    private var current: Listen? = null

    fun observe(ownerId: String?, track: Track?, playing: Boolean, durationMs: Long, speed: Float, now: Long) {
        if (current?.ownerId != ownerId || current?.track?.id != track?.id) finish(now)
        if (ownerId.isNullOrBlank() || track?.kind != "audio") return
        val listen = current ?: if (playing) Listen(ownerId, track).also { current = it } else return
        listen.sample(now)
        if (durationMs > 0) listen.durationMs = durationMs
        listen.activeSince = now.takeIf { playing }
        listen.speed = speed
    }

    fun finish(now: Long, switched: Boolean = false) {
        val listen = current ?: return
        current = null
        listen.sample(now)
        if (listen.listenedMs <= 0) return
        val completion = listen.durationMs.takeIf { it > 0 }?.let { (listen.playedMs / it).coerceIn(0.0, 1.0) }
        val reachedHalf = completion != null && completion >= 0.5
        val skipped = switched && listen.listenedMs < 30_000 && !reachedHalf
        if (!skipped && listen.listenedMs < 2_000 && !reachedHalf) return
        report(ListeningReport(
            listen.ownerId, listen.track, listen.eventId, ((listen.durationMs + 500) / 1000).toInt(),
            listen.listenedMs / 1000.0, completion, skipped,
        ))
    }
}

/** One listener for the shared player, including playback controlled from the media notification. */
internal class ListeningPlayerListener(private val api: Api) : Player.Listener {
    private val reports = Channel<ListeningReport>(100, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val tracker = ListeningTracker { reports.trySend(it) }

    init {
        MainScope().launch {
            for (report in reports) {
                send(report)
            }
        }
    }

    private suspend fun send(report: ListeningReport) {
        repeat(2) { attempt ->
            if (report.ownerId != Session.userId) return
            try {
                api.recordListening(report)
                return
            } catch (error: ApiError) {
                if ((error.status ?: 0) !in 500..599) return
            } catch (_: IOException) {
                // A transient connection failure can retry with the same event ID.
            }
            if (attempt == 0) delay(1_000)
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        finish(switched = reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
    }

    override fun onPlayerError(error: PlaybackException) = finish()

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) finish()
    }

    override fun onEvents(player: Player, events: Player.Events) {
        if (player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE) {
            finish()
            return
        }
        val track = player.currentMediaItem?.localConfiguration?.tag as? Track
        tracker.observe(Session.userId, track, player.isPlaying, player.duration, player.playbackParameters.speed, SystemClock.elapsedRealtime())
    }

    fun finish(switched: Boolean = false) = tracker.finish(SystemClock.elapsedRealtime(), switched)

    fun close() {
        finish()
        reports.close()
    }
}
