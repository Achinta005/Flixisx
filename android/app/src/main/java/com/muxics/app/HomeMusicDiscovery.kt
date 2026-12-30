package com.muxics.app

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject

internal data class HomeMusicKeyword(val title: String, val query: String)

internal data class HomeMusicPage(val results: YouTubeMusicPage, val preview: List<Track>)

internal data class HomeMusicShelf(val keyword: HomeMusicKeyword, val preview: List<Track>)

private const val HOME_PREVIEW_SIZE = 10
private const val HOME_KEYWORD_COUNT = 6
private val defaultHomeKeywords = listOf(
    HomeMusicKeyword("Popular Songs This Week", "top songs this week"),
    HomeMusicKeyword("Viral This Week", "viral songs this week"),
    HomeMusicKeyword("New Releases", "new music this week"),
    HomeMusicKeyword("Bollywood Hits", "top bollywood songs this week"),
    HomeMusicKeyword("Pop Hits", "biggest pop hits right now"),
    HomeMusicKeyword("Indie Picks", "popular indie songs this week"),
    HomeMusicKeyword("Acoustic Favourites", "popular acoustic songs right now"),
)

internal data class HomeMusicSections(
    val suggested: HomeMusicShelf?,
    val trending: HomeMusicShelf?,
    val discovery: List<HomeMusicShelf>,
    val loading: Boolean,
)

private fun parseHomeKeywords(json: String): List<HomeMusicKeyword> {
    val rows = JSONObject(json).optJSONArray("sections") ?: return emptyList()
    return (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val title = row.optString("title").trim()
        val query = row.optString("query").trim()
        if (title.isBlank() || query.isBlank()) null else HomeMusicKeyword(title, query)
    }.distinctBy { it.query.lowercase() }.take(HOME_KEYWORD_COUNT)
}

internal suspend fun loadHomeKeyword(source: YouTubeMusicAdapter, query: String): YouTubeMusicPage {
    return fillHomePreview(source.search(query, YouTubeMusicFilter.SONGS))
}

internal suspend fun fillHomePreview(firstPage: YouTubeMusicPage): YouTubeMusicPage {
    var page = firstPage
    var songs = page.results.filterIsInstance<YouTubeMusicResult.Song>().distinctBy { it.key }
    // Keep the continuation and all songs in the pages we used for the preview.
    repeat(3) {
        val next = page.loadMore
        if (songs.size >= HOME_PREVIEW_SIZE || next == null) return page.copy(results = songs)
        page = try {
            next()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return page.copy(results = songs)
        }
        songs = (songs + page.results.filterIsInstance<YouTubeMusicResult.Song>()).distinctBy { it.key }
    }
    return page.copy(results = songs)
}

@Composable
internal fun rememberHomeMusicSections(nav: Nav, retry: Int): HomeMusicSections {
    val vm = LocalVm.current
    val account = vm.ytAccount to vm.ytFeedEpoch
    LaunchedEffect(account, retry) {
        if (nav.homeMusicKeywordsFor == account) return@LaunchedEffect
        try {
            nav.homeMusicKeywords = parseHomeKeywords(vm.api.homeMusicKeywords())
            nav.homeMusicKeywordsFor = account
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The default searches are available with older servers and when this request fails.
        }
    }

    val trending = remember(nav.ytTrending) { HomeMusicKeyword("Trending now", nav.ytTrending) }
    val remote = nav.homeMusicKeywords.takeIf { nav.homeMusicKeywordsFor == account }.orEmpty()
    val candidates = remember(remote, trending) {
        (remote + defaultHomeKeywords).distinctBy { it.query.lowercase() }
            .filterNot { it.query.equals(trending.query, ignoreCase = true) }
    }
    var loading by remember(candidates, retry) { mutableStateOf(true) }
    LaunchedEffect(candidates, retry) {
        val preferred = candidates.take(HOME_KEYWORD_COUNT)
        val permits = Semaphore(3)
        suspend fun load(keywords: List<HomeMusicKeyword>) = coroutineScope {
            val loaded = keywords.filterNot { it.query in nav.homeMusicPages }.map { keyword ->
                async {
                    permits.withPermit {
                        try {
                            val page = loadHomeKeyword(vm.youtubeMusic, keyword.query)
                            val preview = page.results.filterIsInstance<YouTubeMusicResult.Song>()
                                .take(HOME_PREVIEW_SIZE).map { it.track }
                            if (preview.isEmpty()) null else keyword.query to HomeMusicPage(page, preview)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            }.awaitAll().filterNotNull()
            if (loaded.isNotEmpty()) nav.homeMusicPages = nav.homeMusicPages + loaded
        }
        loading = true
        load(listOf(preferred.first(), trending))
        load(preferred.drop(1))
        if (preferred.any { it.query !in nav.homeMusicPages }) load(candidates.drop(HOME_KEYWORD_COUNT))
        loading = false
    }
    val pages = nav.homeMusicPages
    val incoming = remember(candidates, trending, pages, loading) {
        val visible = candidates.mapNotNull { keyword ->
            pages[keyword.query]?.let { HomeMusicShelf(keyword, it.preview) }
        }.take(HOME_KEYWORD_COUNT)
        HomeMusicSections(
            visible.firstOrNull(),
            pages[trending.query]?.let { HomeMusicShelf(trending, it.preview) },
            visible.drop(1),
            loading,
        )
    }
    var displayed by remember { mutableStateOf(incoming) }
    LaunchedEffect(incoming) {
        // Keep the visible list stable during drags and flings, including when defaults give way to personalized results.
        snapshotFlow { nav.homeMusicList.isScrollInProgress }.first { !it }
        displayed = incoming
    }
    return displayed
}

internal fun LazyListScope.homeKeywordRail(
    shelf: HomeMusicShelf,
    nav: Nav,
    vm: Vm,
    more: (Track) -> Unit,
    title: String = shelf.keyword.title,
    key: String = "keyword-${shelf.keyword.query}",
) {
    songRail(key, title, shelf.preview, vm, more, "See all") {
        nav.go(Route.HomeMusicResults(shelf.keyword.title, shelf.keyword.query))
    }
}

@Composable
internal fun HomeMusicResultsScreen(route: Route.HomeMusicResults, nav: Nav) {
    val vm = LocalVm.current
    Column(Modifier.fillMaxSize()) {
        TopBar(route.title, { nav.back() })
        YouTubeMusicResults(
            initialPage = nav.homeMusicPages[route.query]?.results,
            load = { loadHomeKeyword(vm.youtubeMusic, route.query) },
            onCollection = { nav.go(Route.YouTubeCollection(it)) },
            bottomPadding = 120,
        )
    }
}
