package com.muxics.app

import android.content.ContentValues
import android.content.Context
import android.media.*
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

enum class SoundKind(val label: String, val ringType: Int, val dir: String) {
    RINGTONE("Ringtone", RingtoneManager.TYPE_RINGTONE, Environment.DIRECTORY_RINGTONES),
    NOTIFICATION("Notification", RingtoneManager.TYPE_NOTIFICATION, Environment.DIRECTORY_NOTIFICATIONS),
    ALARM("Alarm", RingtoneManager.TYPE_ALARM, Environment.DIRECTORY_ALARMS),
}

/** Cuts a clip out of any audio file the phone can decode, re-encodes it as AAC (.m4a) with short fades, saves it to the system sound library and sets it as default. */
object RingtoneMaker {
    val supported get() = Build.VERSION.SDK_INT >= 29

    fun canWriteSettings(ctx: Context) = Settings.System.canWrite(ctx)

    fun durationMs(f: File): Long = runCatching {
        MediaMetadataRetriever().run { try { setDataSource(f.path); extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLong() ?: 0L } finally { release() } }
    }.getOrDefault(0L)

    /** Decode [startMs, startMs+lenMs) → 16-bit PCM → AAC → MP4 container. Blocking; call off the main thread. */
    fun clip(src: File, startMs: Long, lenMs: Long, out: File) {
        val ex = MediaExtractor().apply { setDataSource(src.path) }
        var dec: MediaCodec? = null; var enc: MediaCodec? = null; var mux: MediaMuxer? = null
        try {
            val ti = (0 until ex.trackCount).first { ex.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            val inFmt = ex.getTrackFormat(ti); ex.selectTrack(ti)
            val startUs = startMs * 1000; val endUs = (startMs + lenMs) * 1000
            ex.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            dec = MediaCodec.createDecoderByType(inFmt.getString(MediaFormat.KEY_MIME)!!).also { it.configure(inFmt, null, null, 0); it.start() }

            var sr = inFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = inFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val pending = ByteBuffer.allocate(4 shl 20).order(ByteOrder.LITTLE_ENDIAN)   // PCM waiting for the encoder (write mode)
            val info = MediaCodec.BufferInfo()
            var inputDone = false; var decDone = false; var encEos = false; var encDone = false
            var muxTrack = -1; var muxStarted = false
            var framesIn = 0L          // PCM frames handed to the encoder (drives timestamps + the length cap)
            var framesKept = 0L        // PCM frames kept after trimming (drives fades)
            var targetFrames = lenMs * sr / 1000
            val deadline = System.currentTimeMillis() + 90_000

            while (!encDone) {
                check(System.currentTimeMillis() < deadline) { "Timed out while creating the clip" }
                var progressed = false
                // 1) compressed samples → decoder
                if (!inputDone) {
                    val i = dec.dequeueInputBuffer(0)
                    if (i >= 0) {
                        val buf = dec.getInputBuffer(i)!!
                        val n = ex.readSampleData(buf, 0)
                        val t = ex.sampleTime
                        if (n < 0 || t > endUs + 200_000) { dec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { dec.queueInputBuffer(i, 0, n, t, 0); ex.advance() }
                        progressed = true
                    }
                }
                // 2) decoded PCM → trim + fade → pending
                if (!decDone) {
                    val o = dec.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val f = dec.outputFormat; sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); targetFrames = lenMs * sr / 1000; progressed = true
                    } else if (o >= 0) {
                        if (enc == null) {
                            val f = dec.outputFormat; sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); targetFrames = lenMs * sr / 1000
                            val ef = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sr, ch).apply {
                                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC); setInteger(MediaFormat.KEY_BIT_RATE, 160_000)
                                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
                            }
                            enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).also { it.configure(ef, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); it.start() }
                            mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
                        }
                        val bytes = ByteArray(info.size)
                        if (info.size > 0) dec.getOutputBuffer(o)!!.also { it.position(info.offset); it.get(bytes) }
                        val frameBytes = 2 * ch
                        var skip = 0
                        val bufStartUs = info.presentationTimeUs
                        if (bufStartUs < startUs) skip = (((startUs - bufStartUs) * sr / 1_000_000).toInt() * frameBytes).coerceIn(0, bytes.size)
                        val fade = (0.4 * sr).toLong()
                        var p = skip
                        while (p + frameBytes <= bytes.size && framesKept < targetFrames && pending.remaining() >= frameBytes) {
                            val idx = framesKept
                            val g = minOf(1.0, idx.toDouble() / fade, (targetFrames - idx).toDouble() / fade).coerceAtLeast(0.0)
                            for (c in 0 until ch) {
                                val s = ((bytes[p].toInt() and 0xFF) or (bytes[p + 1].toInt() shl 8)).toShort()
                                val v = (s * g).toInt().toShort()
                                pending.putShort(v)
                                p += 2
                            }
                            framesKept++
                        }
                        dec.releaseOutputBuffer(o, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) decDone = true
                        progressed = true
                    }
                }
                // 3) pending PCM → encoder
                val e = enc
                if (e != null && !encEos) {
                    val reachedEnd = pending.position() == 0 && (framesKept >= targetFrames || decDone)   // everything wanted has been fed
                    val i = e.dequeueInputBuffer(0)
                    if (i >= 0) {
                        val buf = e.getInputBuffer(i)!!; buf.clear()
                        pending.flip()
                        val n = minOf(buf.capacity(), pending.remaining()).let { it - it % (2 * ch) }
                        if (n > 0) {
                            val tmp = ByteArray(n); pending.get(tmp); buf.put(tmp)
                            e.queueInputBuffer(i, 0, n, framesIn * 1_000_000L / sr, 0); framesIn += n / (2 * ch)
                        } else if (reachedEnd) { e.queueInputBuffer(i, 0, 0, framesIn * 1_000_000L / sr, MediaCodec.BUFFER_FLAG_END_OF_STREAM); encEos = true }
                        else e.queueInputBuffer(i, 0, 0, 0, 0)
                        pending.compact(); progressed = true
                    }
                }
                // 4) encoded AAC → muxer
                if (e != null) {
                    val o = e.dequeueOutputBuffer(info, 0)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { muxTrack = mux!!.addTrack(e.outputFormat); mux!!.start(); muxStarted = true; progressed = true }
                    else if (o >= 0) {
                        val data = e.getOutputBuffer(o)!!
                        if (muxStarted && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) { data.position(info.offset); data.limit(info.offset + info.size); mux!!.writeSampleData(muxTrack, data, info) }
                        e.releaseOutputBuffer(o, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) encDone = true
                        progressed = true
                    }
                }
                if (!progressed) Thread.sleep(3)
            }
        } finally {
            runCatching { dec?.stop() }; runCatching { dec?.release() }
            runCatching { enc?.stop() }; runCatching { enc?.release() }
            runCatching { mux?.stop() }; runCatching { mux?.release() }
            runCatching { ex.release() }
        }
    }

    /** Saves the clip into the shared Ringtones / Notifications / Alarms folder (replacing an earlier clip of the same name) and returns its uri. */
    fun install(ctx: Context, file: File, title: String, kind: SoundKind): Uri {
        check(supported) { "Needs Android 10 or newer" }
        val res = ctx.contentResolver
        val name = title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().take(60) + ".m4a"
        val rel = kind.dir + "/"
        val coll = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        res.query(coll, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.DISPLAY_NAME}=? AND ${MediaStore.Audio.Media.RELATIVE_PATH}=?", arrayOf(name, rel), null)?.use {
            while (it.moveToNext()) runCatching { res.delete(Uri.withAppendedPath(coll, it.getLong(0).toString()), null, null) }
        }
        val v = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name); put(MediaStore.Audio.Media.TITLE, title); put(MediaStore.Audio.Media.MIME_TYPE, "audio/mp4")
            put(MediaStore.Audio.Media.RELATIVE_PATH, rel); put(MediaStore.Audio.Media.IS_PENDING, 1)
            put(MediaStore.Audio.Media.IS_MUSIC, 0)
            put(MediaStore.Audio.Media.IS_RINGTONE, if (kind == SoundKind.RINGTONE) 1 else 0)
            put(MediaStore.Audio.Media.IS_NOTIFICATION, if (kind == SoundKind.NOTIFICATION) 1 else 0)
            put(MediaStore.Audio.Media.IS_ALARM, if (kind == SoundKind.ALARM) 1 else 0)
        }
        val uri = res.insert(coll, v) ?: error("Couldn't save the sound")
        res.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } }
        res.update(uri, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
        return uri
    }

    fun setDefault(ctx: Context, uri: Uri, kind: SoundKind) = RingtoneManager.setActualDefaultRingtoneUri(ctx, kind.ringType, uri)
}
