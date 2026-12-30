package com.muxics.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SongRecommendationsTest {
    private fun song(id: String, title: String, artist: String, album: String = "Singles", youtube: Boolean = true) =
        Track(id, title, artist, album, 180, "", "audio/mpeg", 0, false, youtubeVideoId = id.takeIf { youtube })

    private fun page(vararg songs: Track, next: (suspend () -> YouTubeMusicPage)? = null) =
        YouTubeMusicPage(songs.map { YouTubeMusicResult.Song(it) }, next)

    @Test fun recommendationsRankListeningTasteAndAdvanceSearchCursors() = runBlocking {
        val familiar = song("yt1", "Quiet acoustic night", "Favourite Artist")
        val unrelated = song("yt2", "Unrelated single", "Other Artist")
        val continuation = song("yt3", "Late night acoustic", "Favourite Artist")
        val muted = song("yt4", "Acoustic single", "Muted Artist")
        val owned = familiar.copy(id = "uploaded-1", youtubeVideoId = null)
        val taste = SongTaste(
            recent = listOf(familiar), favourites = listOf(familiar), library = listOf(owned),
            profile = YtTaste(emptyList(), emptyList(), mapOf("Favourite Artist" to 16.0), listOf("acoustic"), setOf("muted artist")),
            homeKeywords = emptyList(),
        )
        val recommendations = RankedSongPages(listOf("acoustic songs"), {
            page(unrelated, familiar, muted, next = { page(continuation, unrelated) })
        }, taste::score)

        assertEquals(listOf(continuation, unrelated), recommendations.next(2, listOf(owned)))
        assertFalse(recommendations.hasMore)
        assertEquals(emptyList<Track>(), recommendations.next(20, listOf(owned)))
    }

    @Test fun moodQueueStartsWithTwentyAndRefillsFromTheSameMoodWithoutDuplicates() = runBlocking {
        val seed = song("seed", "Acoustic night", "Anchor Artist")
        val quiet = (1..23).map { song("quiet-$it", "Acoustic tune $it", "Similar Artist") }
        val loud = song("loud", "Club dance remix", "Anchor Artist")
        var relatedCalls = 0
        val radio = MoodSongMix(seed, listOf(loud), search = { page(loud) }, related = {
            assertEquals("seed", it)
            relatedCalls++
            listOf(seed, loud) + quiet + quiet[0].copy(id = "same-recording", youtubeVideoId = "same-recording")
        })

        val first = radio.next(moodQueueSlots(1, 0), listOf(seed))
        assertEquals(MOOD_QUEUE_UPCOMING, first.size)
        assertTrue(first.all { it in quiet })
        assertEquals(0, moodQueueSlots(21, 0))
        assertEquals(1, moodQueueSlots(21, 1))
        val appended = radio.next(moodQueueSlots(21, 1), listOf(seed) + first)
        assertEquals(1, appended.size)
        assertTrue(appended.single() in quiet)
        assertFalse(appended.single() in first)
        assertEquals(1, relatedCalls)
    }

    @Test fun localMoodMixDoesNotQueueUnrelatedUploadsWhenSearchIsUnavailable() = runBlocking {
        val seed = song("seed", "Acoustic night", "Anchor Artist", youtube = false)
        val matching = song("matching", "Acoustic morning", "Other Artist", youtube = false)
        val unrelated = song("unrelated", "Other recording", "Unknown Artist", youtube = false)
        val radio = MoodSongMix(seed, listOf(seed, matching, unrelated), { error("Offline") }, { emptyList() })

        assertEquals(listOf(matching), radio.next(20, listOf(seed)))
        assertEquals(emptyList<Track>(), radio.next(1, listOf(seed, matching)))
    }
}
