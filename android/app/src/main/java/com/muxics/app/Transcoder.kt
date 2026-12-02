package com.muxics.app

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/** Offline storage quality. [kbps] = 0 keeps the downloaded file untouched. */
enum class OfflineQuality(val label: String, val sub: String, val kbps: Int) {
    ORIGINAL("Original", "Keep files exactly as uploaded (largest)", 0),
    HIGH("High", "AAC 128 kbps · about 1/10 the size of lossless, near-transparent", 128),
    SAVER("Data saver", "AAC 96 kbps · smallest, still clean for everyday listening", 96);
    /** Estimated on-device size of [tracks] at this quality (songs already below the target stay as they are). */
    fun estimate(tracks: Collection<Track>): Long = tracks.sumOf { t ->
        if (kbps == 0 || t.duration <= 0 || t.size <= 0) t.size
        else minOf(t.size, if (t.size * 8.0 / t.duration / 1000 <= kbps * 1.15) t.size else t.duration * kbps * 125L)
    }
    companion object { fun of(name: String?) = entries.firstOrNull { it.name == name } ?: HIGH }
}

/**
 * Re-encodes a downloaded song to AAC-LC (.m4a container) with the platform codecs (no extra libraries).
 * Streams PCM decoder → encoder in small buffers, so memory use is constant regardless of song length.
 * Songs already at or below the target bitrate (or in an unsupported format) are left untouched,
 * so quality is never lowered for no gain and a transcode failure just keeps the original.
 */
object Transcoder {
    private const val POLL_US = 1_000L
    private const val EOS_POLL_US = 10_000L

    /** @return true when [out] was written; false = keep [input] as is. [onProgress] gets 0f..1f. */
    suspend fun toAac(input: File, out: File, targetKbps: Int, onProgress: (Float) -> Unit): Boolean {
        val ex = MediaExtractor()
        var dec: MediaCodec? = null; var enc: MediaCodec? = null; var mux: MediaMuxer? = null
        var muxStarted = false; var ok = false
        try {
            ex.setDataSource(input.absolutePath)
            // Videos (and anything with a picture) are never touched.
            if ((0 until ex.trackCount).any { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }) return false
            val track = (0 until ex.trackCount).firstOrNull { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return false
            val inFmt = ex.getTrackFormat(track)
            val mime = inFmt.getString(MediaFormat.KEY_MIME) ?: return false
            val durUs = if (inFmt.containsKey(MediaFormat.KEY_DURATION)) inFmt.getLong(MediaFormat.KEY_DURATION) else 0L
            if (durUs <= 0L) return false
            val srcKbps = input.length() * 8_000.0 / durUs
            // Not worth it: already small enough (VBR/ABR overhead gets a 15 % margin).
            if (srcKbps <= targetKbps * 1.15) return false
            ex.selectTrack(track)

            dec = MediaCodec.createDecoderByType(mime).also { it.configure(inFmt, null, null, 0); it.start() }
            val info = MediaCodec.BufferInfo()
            var inDone = false; var decDone = false; var encInDone = false; var encDone = false
            var outTrack = -1
            var encFmtReady = false
            var ptsUs = 0L; var bytesPerSec = 0

            while (!encDone) {
                coroutineContext.ensureActive()
                // Keep the decoder fed before waiting for its next PCM buffer.
                while (!inDone) {
                    val i = dec.dequeueInputBuffer(0)
                    if (i < 0) break
                    coroutineContext.ensureActive()
                    val buf = dec.getInputBuffer(i)!!
                    val n = ex.readSampleData(buf, 0)
                    if (n < 0) {
                        dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inDone = true
                    } else {
                        dec.queueInputBuffer(i, 0, n, ex.sampleTime, 0)
                        ex.advance()
                    }
                }
                // drain decoder → encoder
                if (!decDone && encFmtReady && !encInDone) {
                    val o = dec.dequeueOutputBuffer(info, POLL_US)
                    when {
                        o >= 0 -> {
                            val pcm = dec.getOutputBuffer(o)!!
                            var left = info.size; var off = info.offset
                            val eos = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                            while (left > 0) {
                                val ei = enc!!.dequeueInputBuffer(POLL_US)
                                if (ei < 0) {
                                    // Draining promptly frees encoder output buffers under backpressure.
                                    drainEncoder(enc, mux!!, outTrack, info) { outTrack = it; muxStarted = true }
                                    coroutineContext.ensureActive()
                                    continue
                                }
                                val eb = enc.getInputBuffer(ei)!!
                                val n = minOf(left, eb.capacity())
                                pcm.limit(off + n); pcm.position(off); eb.clear(); eb.put(pcm)
                                enc.queueInputBuffer(ei, 0, n, ptsUs, 0)
                                ptsUs += n * 1_000_000L / bytesPerSec; off += n; left -= n
                            }
                            dec.releaseOutputBuffer(o, false)
                            if (durUs > 0) onProgress((ptsUs.toFloat() / durUs).coerceIn(0f, 1f))
                            if (eos) { decDone = true }
                        }
                        o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {}
                    }
                } else if (!encFmtReady) {
                    val o = dec.dequeueOutputBuffer(info, POLL_US)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = dec.outputFormat
                        val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (ch > 2) return false // multichannel: leave alone
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING) && f.getInteger(MediaFormat.KEY_PCM_ENCODING) != android.media.AudioFormat.ENCODING_PCM_16BIT) return false
                        bytesPerSec = rate * ch * 2
                        val ef = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, ch).apply {
                            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                            setInteger(MediaFormat.KEY_BIT_RATE, targetKbps * 1000)
                            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                        }
                        enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { it.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); it.start() }
                        mux = MediaMuxer(out.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        encFmtReady = true
                    } else if (o >= 0) dec.releaseOutputBuffer(o, false) // data before format (shouldn't happen)
                }
                if (decDone && !encInDone) {
                    val ei = enc!!.dequeueInputBuffer(POLL_US)
                    if (ei >= 0) { enc.queueInputBuffer(ei, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM); encInDone = true }
                }
                if (encFmtReady) {
                    encDone = drainEncoder(enc!!, mux!!, outTrack, info, if (encInDone) EOS_POLL_US else 0L) { outTrack = it; muxStarted = true }
                }
            }
            ok = muxStarted
            onProgress(1f)
            return ok
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            return false
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }
            runCatching { enc?.stop() }; runCatching { enc?.release() }
            runCatching { if (muxStarted) mux?.stop() }; runCatching { mux?.release() }
            runCatching { ex.release() }
            if (!ok) out.delete()
        }
    }

    /** Pull encoded AAC out of [enc] into [mux]. Returns true at end of stream. */
    private inline fun drainEncoder(enc: MediaCodec, mux: MediaMuxer, track: Int, info: MediaCodec.BufferInfo, timeoutUs: Long = 0L, started: (Int) -> Unit): Boolean {
        var t = track
        while (true) {
            val o = enc.dequeueOutputBuffer(info, timeoutUs)
            when {
                o == MediaCodec.INFO_TRY_AGAIN_LATER -> return false
                o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { t = mux.addTrack(enc.outputFormat); mux.start(); started(t) }
                o >= 0 -> {
                    val b = enc.getOutputBuffer(o)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && t >= 0) { b.position(info.offset); b.limit(info.offset + info.size); mux.writeSampleData(t, b, info) }
                    enc.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return true
                }
            }
        }
    }
}
