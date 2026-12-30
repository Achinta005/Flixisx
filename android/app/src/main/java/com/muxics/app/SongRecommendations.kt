package com.muxics.app

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal const val LIBRARY_SONG_PAGE_SIZE = 20
internal const val MOOD_QUEUE_UPCOMING = 20

internal fun moodQueueSlots(size: Int, currentIndex: Int): Int =
    if (currentIndex in 0 until size) (MOOD_QUEUE_UPCOMING - (size - currentIndex - 1)).coerceAtLeast(0) else 0

private val wordSeparators = Regex("[^\\p{L}\\p{N}]+")
private val versionSuffix = Regex("\\([^)]*\\)|\\[[^]]*]")
private val unknownNames = setOf("unknown", "unknown artist", "unknown album", "various artists", "single", "singles")
private val moodWords = mapOf(
    "calm" to setOf("calm", "chill", "lofi", "sleep", "relax", "soothing", "soft", "acoustic"),
    "upbeat" to setOf("upbeat", "dance", "party", "workout", "energetic", "remix", "club"),
    "melancholic" to setOf("sad", "heartbreak", "melancholy", "ballad", "breakup"),
    "romantic" to setOf("romantic", "love", "romance", "wedding"),
    "devotional" to setOf("devotional", "bhajan", "gospel", "spiritual"),
)
private val styleWords = setOf(
    "acoustic", "alternative", "ambient", "bengali", "blues", "bollywood", "classical", "country",
    "electronic", "folk", "ghazal", "hindi", "indie", "instrumental", "jazz", "lofi", "malayalam",
    "metal", "pop", "punjabi", "rap", "reggae", "rock", "soul", "tamil", "telugu", "urdu",
)

internal fun musicName(value: String): String = value.lowercase().replace(wordSeparators, " ").trim()

private fun knownName(value: String) = musicName(value).takeUnless { it.isEmpty() || it in unknownNames }

internal fun Track.recordingKey(): String {
    val titleKey = musicName(title.replace(versionSuffix, ""))
    return if (titleKey.isEmpty()) id else "$titleKey|${knownName(artist).orEmpty()}"
}

private fun Track.musicWords() = musicName("$title $album").split(' ').toSet()

private fun moodsFor(words: Set<String>) = moodWords.filterValues { aliases -> aliases.any { it in words } }.keys

internal class SongTaste(
    recent: List<Track>,
    favourites: List<Track>,
    library: List<Track>,
    profile: YtTaste?,
    homeKeywords: List<HomeMusicKeyword>,
) {
    private data class Artist(val name: String, val score: Double)

    private val muted = profile?.mutedArtists.orEmpty()
    private val artists = buildMap<String, Artist> {
        fun add(name: String, score: Double) {
            val key = knownName(name) ?: return
            if (key in muted) return
            put(key, Artist(name, (get(key)?.score ?: 0.0) + score))
        }
        profile?.topArtists.orEmpty().forEach { (name, score) -> add(name, score.coerceIn(0.0, 30.0)) }
        recent.take(20).forEachIndexed { i, track -> add(track.artist, if (i < 5) 6.0 else 2.0) }
        favourites.take(30).forEach { add(it.artist, 4.0) }
        profile?.liked.orEmpty().take(30).forEach { add(it.artist, 3.0) }
        library.take(60).forEach { add(it.artist, 1.0) }
    }
    private val styles = (profile?.keywords.orEmpty() + (recent.take(12) + favourites.take(12)).flatMap { it.musicWords() })
        .map(::musicName).filter { it in styleWords || moodWords.values.any { words -> it in words } }.distinct().take(8)
    private val popular = homeKeywords.take(6).map { it.query }

    val queries: List<String> = buildList {
        addAll(artists.values.sortedByDescending { it.score }.take(5).map { "${it.name} songs" })
        addAll(styles.take(3).map { "$it songs" })
        addAll(popular)
        addAll(trendingQueries.take(3))
    }.distinctBy(::musicName)

    fun score(track: Track): Double? {
        val artist = knownName(track.artist)
        if (artist != null && artist in muted) return null
        val words = track.musicWords()
        return (artist?.let { artists[it]?.score } ?: 0.0).coerceAtMost(40.0) / 4 + styles.count { it in words } * 2.0
    }
}

/** Keeps YouTube's search continuations and merges each fetched batch in ranked order. */
internal class RankedSongPages(
    queries: List<String>,
    private val search: suspend (String) -> YouTubeMusicPage,
    private val score: (Track) -> Double?,
) {
    private data class Candidate(val track: Track, val score: Double)
    private data class Cursor(val preference: Double, val load: suspend () -> YouTubeMusicPage)

    private val cursors = ArrayDeque(queries.distinctBy(::musicName).mapIndexed { index, query ->
        Cursor(3.0 / (index + 1)) { search(query) }
    })
    private val waiting = LinkedHashMap<String, Candidate>()
    private val deliveredIds = HashSet<String>()
    private val deliveredRecordings = HashSet<String>()
    val hasMore get() = cursors.isNotEmpty() || waiting.isNotEmpty()

    fun offer(tracks: List<Track>, boost: Double = 0.0) {
        tracks.forEachIndexed { index, track ->
            if (track.kind != "audio" || track.shared || track.id in deliveredIds) return@forEachIndexed
            val key = track.recordingKey()
            if (key in deliveredRecordings) return@forEachIndexed
            val affinity = score(track) ?: return@forEachIndexed
            val candidate = Candidate(track, affinity + boost + 2.0 / (1 + index / 5.0))
            val previous = waiting[key]
            if (previous == null || (track.youtubeVideoId == null && previous.track.youtubeVideoId != null) ||
                ((track.youtubeVideoId == null) == (previous.track.youtubeVideoId == null) && candidate.score > previous.score)
            ) waiting[key] = candidate
        }
    }

    /** Advance each search in turn. Keep failed cursors available for a later retry. */
    suspend fun fetch(): Boolean = coroutineScope {
        val batch = cursors.take(3)
        if (batch.isEmpty()) return@coroutineScope false
        val pages = batch.map { cursor -> async { recommendationRequest { cursor.load() } } }.awaitAll()
        repeat(batch.size) { cursors.removeFirst() }
        batch.zip(pages).forEach { (cursor, page) ->
            if (page == null) {
                cursors.addLast(cursor)
            } else {
                offer(page.results.filterIsInstance<YouTubeMusicResult.Song>().map { it.track }, cursor.preference)
                page.loadMore?.let { cursors.addLast(Cursor(cursor.preference, it)) }
            }
        }
        pages.any { it != null }
    }

    suspend fun next(count: Int, excluded: List<Track> = emptyList()): List<Track> {
        if (count <= 0) return emptyList()
        val excludedIds = excluded.mapTo(HashSet()) { it.id }
        val excludedRecordings = excluded.mapTo(HashSet()) { it.recordingKey() }
        fun discardExcluded() {
            waiting.entries.removeAll { (key, value) ->
                key in excludedRecordings || value.track.id in excludedIds || value.track.id in deliveredIds
            }
        }
        discardExcluded()
        for (attempt in 0 until 3) {
            if (waiting.size >= count || !fetch()) break
            discardExcluded()
        }
        discardExcluded()
        val ids = HashSet<String>()
        val result = waiting.values.sortedByDescending { it.score }.asSequence()
            .map { it.track }.filter { ids.add(it.id) }.take(count).toList()
        result.forEach {
            waiting.remove(it.recordingKey())
            deliveredIds.add(it.id)
            deliveredRecordings.add(it.recordingKey())
        }
        discardExcluded()
        return result
    }
}

/** Keep one mood seed for the whole session, even as the current song changes. */
internal class MoodSongMix(
    private val seed: Track,
    private val library: List<Track>,
    private val search: suspend (String) -> YouTubeMusicPage,
    private val related: suspend (String) -> List<Track>,
) {
    private val artist = knownName(seed.artist)
    private val album = knownName(seed.album)
    private val words = seed.musicWords()
    private val moods = moodsFor(words)
    private val styles = words.intersect(styleWords)
    private val trackQuery = listOf(seed.title, seed.artist.takeIf { artist != null }).filterNotNull().joinToString(" ")
    private val pages = RankedSongPages(buildList {
        if (trackQuery.isNotBlank()) add("$trackQuery similar songs")
        val style = (moods + styles).take(2).joinToString(" ")
        if (artist != null) add(listOf(seed.artist, style, "songs").filter { it.isNotBlank() }.joinToString(" "))
        if (album != null) add("${seed.album} songs")
        if (style.isNotBlank()) add("$style songs")
    }, search, ::affinity)
    private var localSongsAdded = false
    private var relatedSongsAdded = false

    private fun affinity(track: Track): Double? {
        val otherWords = track.musicWords()
        val otherMoods = moodsFor(otherWords)
        val overlap = moods.intersect(otherMoods).size
        if (moods.isNotEmpty() && otherMoods.isNotEmpty() && overlap == 0) return null
        val sameArtist = artist != null && artist == knownName(track.artist)
        val sameAlbum = album != null && album == knownName(track.album)
        return overlap * 12.0 + styles.intersect(otherWords).size * 3.0 +
            (if (sameArtist) 6.0 else 0.0) + (if (sameAlbum) 8.0 else 0.0)
    }

    suspend fun next(count: Int, queued: List<Track>): List<Track> {
        val excluded = listOf(seed) + queued
        if (!localSongsAdded) {
            val excludedKeys = excluded.mapTo(HashSet()) { it.recordingKey() }
            val matching = withContext(Dispatchers.Default) {
                library.filter { it.recordingKey() !in excludedKeys && (affinity(it) ?: 0.0) > 0.0 }
                    .distinctBy { it.recordingKey() }
            }
            pages.offer(matching, boost = 3.0)
            localSongsAdded = true
            if (matching.size >= count) return pages.next(count, excluded)
        }
        if (!relatedSongsAdded) coroutineScope {
            val relatedSongs = async { seedRecommendations() }
            pages.fetch()
            pages.offer(relatedSongs.await(), boost = 8.0)
            relatedSongsAdded = true
        }
        return pages.next(count, excluded)
    }

    private suspend fun seedRecommendations(): List<Track> {
        val videoId = seed.youtubeVideoId ?: if (artist != null) {
            recommendationRequest { search(trackQuery) }?.results.orEmpty()
                .filterIsInstance<YouTubeMusicResult.Song>()
                .firstOrNull { it.track.recordingKey() == seed.recordingKey() }?.track?.youtubeVideoId
        } else null
        return videoId?.let { recommendationRequest { related(it) } }.orEmpty()
    }
}

private suspend fun <T> recommendationRequest(load: suspend () -> T): T? = try {
    load()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}
