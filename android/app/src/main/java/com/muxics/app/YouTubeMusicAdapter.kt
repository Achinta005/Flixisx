package com.muxics.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.InfoItem
import org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.util.concurrent.TimeUnit

enum class YouTubeMusicFilter(val label: String) {
    SONGS("Songs"), VIDEOS("Videos"), ALBUMS("Albums"), PLAYLISTS("Playlists"), ARTISTS("Artists"),
}

sealed interface YouTubeMusicResult {
    val key: String

    data class Song(val track: Track) : YouTubeMusicResult {
        override val key get() = track.id
    }

    data class Collection(
        val url: String,
        val title: String,
        val subtitle: String,
        val artwork: String?,
        val type: YouTubeMusicFilter,
    ) : YouTubeMusicResult {
        override val key get() = url
    }
}

internal data class YouTubeMusicPage(
    val results: List<YouTubeMusicResult>,
    val loadMore: (suspend () -> YouTubeMusicPage)? = null,
)

internal interface YouTubeMusicAdapter {
    suspend fun search(query: String, filter: YouTubeMusicFilter): YouTubeMusicPage
    suspend fun collection(result: YouTubeMusicResult.Collection): YouTubeMusicPage
    suspend fun suggestions(query: String): List<String>

    // Called by Media3 on its loader thread. Resolve only when the track is about to be read.
    @Throws(IOException::class)
    fun audioUrl(videoId: String): String
    fun discardAudioUrl(videoId: String)

    /** Downloads the best m4a (AAC) stream for [videoId] into [dest]; returns the file's MIME type. */
    suspend fun downloadAudio(videoId: String, dest: java.io.File, onProgress: (Float) -> Unit): String
}

/** Owns the extractor's request, catalog and stream handling. The rest of the app uses app models. */
internal class NewPipeYouTubeMusicAdapter(private val client: OkHttpClient) : YouTubeMusicAdapter {
    private val service by lazy {
        val extractorClient = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).build()
        NewPipe.init(OkHttpDownloader(extractorClient))
        ServiceList.YouTube
    }
    private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
    private val streams = android.util.LruCache<String, ResolvedAudio>(32)

    override suspend fun search(query: String, filter: YouTubeMusicFilter): YouTubeMusicPage =
        withContext(Dispatchers.IO) {
            val extractor = service.getSearchExtractor(query, listOf(filter.extractorFilter), "")
            extractor.fetchPage()
            val first = extractor.initialPage
            page(first.items, first.nextPage, filter, extractor::getPage)
        }

    override suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        service.suggestionExtractor.suggestionList(query).filter { it.isNotBlank() }.take(8)
    }

    override suspend fun collection(result: YouTubeMusicResult.Collection): YouTubeMusicPage {
        if (result.type == YouTubeMusicFilter.ARTISTS) return search(result.title, YouTubeMusicFilter.SONGS)
        return withContext(Dispatchers.IO) {
            val extractor = service.getPlaylistExtractor(result.url)
            extractor.fetchPage()
            val first = extractor.initialPage
            page(first.items, first.nextPage, YouTubeMusicFilter.SONGS, extractor::getPage)
        }
    }

    private fun page(
        items: List<InfoItem>,
        next: Page?,
        filter: YouTubeMusicFilter,
        fetch: (Page) -> InfoItemsPage<out InfoItem>,
    ): YouTubeMusicPage {
        val results = items.mapNotNull { it.toResult(filter) }.distinctBy { it.key }
        val continuation = next?.takeIf(Page::isValid)
        return YouTubeMusicPage(results, continuation?.let { cursor ->
            {
                withContext(Dispatchers.IO) {
                    val more = fetch(cursor)
                    page(more.items, more.nextPage, filter, fetch)
                }
            }
        })
    }

    private fun InfoItem.toResult(filter: YouTubeMusicFilter): YouTubeMusicResult? {
        val title = name?.takeIf { it.isNotBlank() } ?: return null
        val sourceUrl = url ?: return null
        val artwork = thumbnails.lastOrNull { it.url.startsWith("https://") }?.url?.let(::sharperArt)
        return when (this) {
            is StreamInfoItem -> {
                if (streamType != StreamType.VIDEO_STREAM && streamType != StreamType.AUDIO_STREAM) return null
                val id = sourceUrl.toHttpUrlOrNull()?.queryParameter("v")
                    ?.takeIf(videoIdPattern::matches) ?: return null
                YouTubeMusicResult.Song(Track(
                    id = "youtube:$id", title = title, artist = uploaderName.orEmpty(), album = "",
                    duration = duration.coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
                    folderId = "", mimeType = "", size = 0, hasCover = artwork != null,
                    youtubeVideoId = id, externalArtworkUrl = artwork,
                ))
            }
            is PlaylistInfoItem -> YouTubeMusicResult.Collection(sourceUrl, title, uploaderName.orEmpty(), artwork, filter)
            is ChannelInfoItem -> YouTubeMusicResult.Collection(sourceUrl, title, "Artist", artwork, filter)
            else -> null
        }
    }

    override fun audioUrl(videoId: String): String {
        if (!videoIdPattern.matches(videoId)) throw IOException("Invalid YouTube track ID")
        val now = System.currentTimeMillis()
        streams.get(videoId)?.takeIf { it.refreshAfterMs > now }?.let { return it.url }
        val url = try {
            val extractor = service.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
            extractor.fetchPage()
            extractor.audioStreams
                .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .sortedByDescending { it.averageBitrate }
                .firstNotNullOfOrNull { it.content.toHttpUrlOrNull()?.takeIf(HttpUrl::isYouTubeMedia) }
                ?: throw IOException("No playable audio for this track")
        } catch (e: Exception) {
            throw IOException("YouTube audio is unavailable", e)
        }
        val expiresMs = url.queryParameter("expire")?.toLongOrNull()?.let { it * 1000L - 60_000L }
        val refreshAfterMs = minOf(expiresMs ?: Long.MAX_VALUE, System.currentTimeMillis() + 15 * 60_000L)
        val resolved = ResolvedAudio(url.toString(), refreshAfterMs)
        streams.put(videoId, resolved)
        return resolved.url
    }

    override suspend fun downloadAudio(videoId: String, dest: java.io.File, onProgress: (Float) -> Unit): String =
        withContext(Dispatchers.IO) {
            if (!videoIdPattern.matches(videoId)) throw IOException("Invalid YouTube track ID")
            val extractor = service.getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
            extractor.fetchPage()
            val candidates = extractor.audioStreams
                .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
                .filter { it.content.toHttpUrlOrNull()?.isYouTubeMedia() == true }
            // m4a (AAC) first, best bitrate; fall back to whatever progressive audio exists.
            val stream = candidates.filter { it.format == org.schabi.newpipe.extractor.MediaFormat.M4A }.maxByOrNull { it.averageBitrate }
                ?: throw IOException("No m4a audio is available for this track")
            val http = client.newBuilder().callTimeout(0, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
            val chunk = 9_000_000L
            var start = 0L
            var total = -1L
            dest.outputStream().use { out ->
                while (total < 0 || start < total) {
                    val end = start + chunk - 1
                    val req = okhttp3.Request.Builder().url(stream.content).header("Range", "bytes=$start-$end")
                        .header("User-Agent", "Mozilla/5.0 (Android 14; Mobile; rv:128.0) Gecko/128.0 Firefox/128.0").build()
                    http.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) throw IOException("YouTube refused the download (${resp.code})")
                        if (total < 0) total = resp.header("Content-Range")?.substringAfter('/')?.toLongOrNull() ?: resp.body!!.contentLength()
                        val body = resp.body ?: throw IOException("Empty response")
                        val buf = ByteArray(64 * 1024)
                        body.byteStream().use { input ->
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                start += n
                                if (total > 0) onProgress((start.toFloat() / total).coerceIn(0f, 1f))
                            }
                        }
                    }
                }
            }
            "audio/mp4"
        }

    override fun discardAudioUrl(videoId: String) {
        streams.remove(videoId)
    }

    private data class ResolvedAudio(val url: String, val refreshAfterMs: Long)

    private class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: Request): Response {
            val target = okhttp3.Request.Builder()
                .url(request.url())
                .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
            request.headers().forEach { (name, values) -> values.forEach { target.addHeader(name, it) } }
            return client.newCall(target.build()).execute().use { response ->
                if (response.code == 429) throw ReCaptchaException("YouTube is rate limiting requests", request.url())
                Response(response.code, response.message, response.headers.toMultimap(),
                    response.body?.string(), response.request.url.toString())
            }
        }
    }
}

private val YouTubeMusicFilter.extractorFilter: String
    get() = when (this) {
        YouTubeMusicFilter.SONGS -> YoutubeSearchQueryHandlerFactory.MUSIC_SONGS
        YouTubeMusicFilter.VIDEOS -> YoutubeSearchQueryHandlerFactory.MUSIC_VIDEOS
        YouTubeMusicFilter.ALBUMS -> YoutubeSearchQueryHandlerFactory.MUSIC_ALBUMS
        YouTubeMusicFilter.PLAYLISTS -> YoutubeSearchQueryHandlerFactory.MUSIC_PLAYLISTS
        YouTubeMusicFilter.ARTISTS -> YoutubeSearchQueryHandlerFactory.MUSIC_ARTISTS
    }

private fun HttpUrl.isYouTubeMedia() =
    isHttps && (host == "googlevideo.com" || host.endsWith(".googlevideo.com"))

/** Google-hosted thumbnails accept a size suffix; ask for a larger JPEG so covers aren't blurry. */
private fun sharperArt(url: String): String =
    if ("googleusercontent.com" in url || "ggpht.com" in url) url.replace(Regex("=[wsh]\\d.*$"), "=w544-h544-l90-rj") else url
