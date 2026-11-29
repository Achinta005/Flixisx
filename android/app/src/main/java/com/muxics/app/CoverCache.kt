package com.muxics.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import okhttp3.Request
import java.io.File

/**
 * Square, downsized JPEG copies of cover art, kept on disk. The media session needs the picture to be part of the track's
 * metadata from the very first publish (vivo's media card ignores artwork that arrives later from a URL), so covers are
 * fetched through the authenticated client first and attached as bytes.
 */
object CoverCache {
    private fun file(ctx: Context, t: Track) = File(File(ctx.cacheDir, "cover_sq").apply { mkdirs() }, "${t.id}_${t.thumbV}.jpg")

    /** Already cached bytes, or null (never touches the network). */
    fun peek(ctx: Context, t: Track): ByteArray? = file(ctx, t).takeIf { it.length() > 0 }?.readBytes()

    /** Cached bytes, downloading + cropping first if needed. Blocking: call off the main thread. */
    fun load(ctx: Context, api: Api, t: Track): ByteArray? {
        peek(ctx, t)?.let { return it }
        if (!t.hasCover) return null
        return runCatching {
            val bytes = Session.client(ctx).newCall(Request.Builder().url(api.coverUrl(t.id)).build()).execute().use { if (it.isSuccessful) it.body?.bytes() else null }
                ?: return null
            val src = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val side = minOf(src.width, src.height)
            var sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
            if (side > 512) sq = Bitmap.createScaledBitmap(sq, 512, 512, true)
            val out = java.io.ByteArrayOutputStream().also { sq.compress(Bitmap.CompressFormat.JPEG, 88, it) }.toByteArray()
            val f = file(ctx, t); val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeBytes(out); tmp.renameTo(f)
            out
        }.getOrNull()
    }
}
