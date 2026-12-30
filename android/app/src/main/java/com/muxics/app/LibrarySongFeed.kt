package com.muxics.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.filterNotNull

internal class LibrarySongFeed(private val pages: RankedSongPages) {
    var songs by mutableStateOf(emptyList<Track>())
        private set
    var loading by mutableStateOf(false)
        private set
    var hasMore by mutableStateOf(true)
        private set
    var needsRetry by mutableStateOf(false)
        private set

    suspend fun next(excluded: List<Track>) {
        loading = true
        try {
            val batch = pages.next(LIBRARY_SONG_PAGE_SIZE, excluded)
            songs = songs + batch
            hasMore = pages.hasMore
            needsRetry = batch.isEmpty() && hasMore
        } finally {
            loading = false
        }
    }

    fun retry() { needsRetry = false }
}

@Composable
internal fun rememberLibrarySongFeed(nav: Nav, owned: List<Track>, selecting: Boolean): LibrarySongFeed? {
    val vm = LocalVm.current
    val account = vm.ytAccount to vm.ytFeedEpoch
    val profile = rememberYtTaste(nav)
    val profileReady = nav.ytTasteFor == account
    val currentOwned by rememberUpdatedState(owned)
    LaunchedEffect(account, profileReady) {
        if (!profileReady || nav.librarySongFeedFor == account) return@LaunchedEffect
        val keywords = nav.homeMusicKeywords.takeIf { nav.homeMusicKeywordsFor == account }.orEmpty()
        val taste = SongTaste(vm.recentMix, vm.favSongs.toList(), currentOwned, profile, keywords)
        val pages = RankedSongPages(taste.queries, { vm.youtubeMusic.search(it, YouTubeMusicFilter.SONGS) }, taste::score)
        pages.offer(profile?.liked.orEmpty(), boost = 2.0)
        nav.librarySongFeed = LibrarySongFeed(pages)
        nav.librarySongFeedFor = account
    }
    val feed = nav.librarySongFeed.takeIf { nav.librarySongFeedFor == account }
    LaunchedEffect(feed, selecting) {
        if (feed == null || selecting) return@LaunchedEffect
        snapshotFlow {
            val layout = nav.songsList.layoutInfo
            val last = layout.visibleItemsInfo.lastOrNull()?.index ?: -1
            val nearEnd = last >= layout.totalItemsCount - layout.visibleItemsInfo.size.coerceAtLeast(6)
            feed.songs.size.takeIf { feed.hasMore && !feed.needsRetry && (it == 0 || nearEnd) }
        }.filterNotNull().collect { feed.next(currentOwned) }
    }
    return feed
}
