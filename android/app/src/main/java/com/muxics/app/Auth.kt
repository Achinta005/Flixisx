package com.muxics.app

import android.app.Application
import android.content.Context
import coil.ImageLoader
import coil.ImageLoaderFactory
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** The single OkHttp client used for API calls, ExoPlayer streaming and Coil covers. No accounts: the library is shared. */
object Session {
    private var client: OkHttpClient? = null

    fun client(ctx: Context): OkHttpClient = client ?: synchronized(this) {
        client ?: OkHttpClient.Builder()
            .callTimeout(0, TimeUnit.SECONDS).connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS)
            .build().also { client = it }
    }
}

class MuxicsApp : Application(), ImageLoaderFactory {
    val prefs by lazy { Prefs(this) }
    val api by lazy { Api(prefs) }
    val offline by lazy { OfflineManager(this, api, prefs) }
    internal val youtubeMusic: YouTubeMusicAdapter by lazy { NewPipeYouTubeMusicAdapter(Session.client(this)) }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this).okHttpClient(Session.client(this)).crossfade(true)
        // Posters/covers never change for a given URL (the server versions them): keep up to 256 MB on disk and ignore HTTP cache headers.
        .memoryCache { coil.memory.MemoryCache.Builder(this).maxSizePercent(0.20).build() }
        .diskCache { coil.disk.DiskCache.Builder().directory(java.io.File(cacheDir, "image_cache")).maxSizeBytes(256L * 1024 * 1024).build() }
        .respectCacheHeaders(false).build()
}
