package com.muxics.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMusicDiscoveryTest {
    private fun song(id: Int): YouTubeMusicResult.Song = YouTubeMusicResult.Song(
        Track(id.toString(), "Song $id", "Artist", "Album", 120, "", "audio/mpeg", 0, false),
    )

    @Test fun previewKeepsSearchOrderAndTheNextCursor() = runBlocking {
        val remaining = YouTubeMusicPage(listOf(song(13)))
        val first = YouTubeMusicPage((1..6).map(::song)) {
            YouTubeMusicPage((5..12).map(::song)) { remaining }
        }

        val page = fillHomePreview(first)

        assertEquals((1..12).map(Int::toString), page.results.map { it.key })
        assertSame(remaining, page.loadMore?.invoke())
    }

    @Test fun aFailedContinuationLeavesThePreviewAndAllowsRetry() = runBlocking {
        var attempts = 0
        val first = YouTubeMusicPage(listOf(song(1))) {
            if (++attempts == 1) error("Search temporarily unavailable")
            YouTubeMusicPage(listOf(song(2)))
        }

        val page = fillHomePreview(first)

        assertEquals(listOf("1"), page.results.map { it.key })
        assertEquals(listOf("2"), page.loadMore?.invoke()?.results?.map { it.key })
    }

    @Test fun keywordsRequestHasAnEmptyBody() = runBlocking {
        var called = false
        val api = LibraryApi { method, path, body ->
            called = true
            assertEquals("GET", method)
            assertEquals("taste/home-keywords", path)
            assertEquals(null, body)
            """{"sections":[]}"""
        }

        assertEquals("""{"sections":[]}""", api.homeMusicKeywords())
        assertTrue(called)
    }
}
