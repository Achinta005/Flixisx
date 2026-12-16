package com.flixisx.web

import com.muxics.app.*
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.w3c.dom.*
import org.w3c.files.File

private enum class Page(val label: String) {
    HOME("Home"), SEARCH("Search"), LIBRARY("Library"), PLAYLISTS("Playlists"), FAVOURITES("Favourites"),
    WATCHLIST("Watchlist"), UPLOAD("Upload"), SETTINGS("Settings"), YOUTUBE("YouTube")
}

private data class Route(val mode: AppMode = AppMode.MUSIC, val page: Page = Page.HOME, val id: String? = null)

fun main() {
    val root = document.getElementById("app") as HTMLElement
    try {
        Flixisx(root).start()
    } catch (_: Throwable) {
        root.node("p", "status", "Check the Ficxus API origin in config.js.")
    }
}

private class Flixisx(private val root: HTMLElement) {
    private val scope = MainScope()
    private val api = BrowserApi { signedOut("Your session expired. Sign in to continue.") }
    private val library = api.library
    private var route = Route()
    private var registration = false
    private var userScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
    private var tracks = emptyList<Track>()
    private var folders = emptyList<Folder>()
    private var playlists = emptyList<Playlist>()
    private var favouriteTracks = emptyList<Track>()
    private var favouritePlaylists = emptySet<String>()
    private var drives = emptyList<JsonObject>()
    private var youtube: JsonObject? = null
    private var likedOnYouTube = emptyList<Track>()
    private var chosen = emptyMap<String, PlaylistDetail>()
    private var watchlist = mutableSetOf<String>()
    private var progress = mutableMapOf<String, Double>()
    private var loading = false
    private var loaded = false
    private var accountNotice = ""
    private var refreshJob: Job? = null
    private var settingsJob: Job? = null
    private var detailJob: Job? = null
    private var player: BrowserMedia? = null
    private var layout: HTMLElement? = null
    private var panel: HTMLElement? = null
    private var status: HTMLElement? = null
    private var dialog: HTMLDialogElement? = null

    private val modeTracks get() = tracks.filter { it.mode == route.mode }
    private val modeFolders get() = folders.filter { it.mode == route.mode }

    fun start() {
        window.addEventListener("hashchange", { readRoute() })
        route = parseRoute()
        if (api.userId == null) auth() else openLibrary()
    }

    private fun parseRoute(): Route {
        val segments = window.location.hash.removePrefix("#").split('/')
        val mode = if (segments.firstOrNull() == "movies") AppMode.VIDEO else AppMode.MUSIC
        val page = Page.entries.firstOrNull { it.name.lowercase() == segments.getOrNull(1) } ?: Page.HOME
        val id = segments.getOrNull(2)?.takeIf { Regex("[A-Za-z0-9_-]+").matches(it) }
        return Route(mode, page, id)
    }

    private fun navigate(page: Page, id: String? = null, mode: AppMode = route.mode) {
        val prefix = if (mode == AppMode.VIDEO) "movies" else "music"
        window.location.hash = listOfNotNull(prefix, page.name.lowercase(), id).joinToString("/")
        readRoute()
    }

    private fun readRoute() {
        val next = parseRoute()
        if (route == next) return
        route = next
        panel?.scrollTop = 0.0
        if (api.userId != null) {
            detailJob?.cancel()
            draw()
            loadPage()
        }
    }

    private fun auth() {
        root.textContent = ""
        val screen = root.node("main", "signin")
        val card = screen.node("div", "signin-card")
        card.node("div", "brand", "Flixisx")
        card.node("h1", text = if (registration) "Create an account" else "Sign in")
        val form = card.node("form", "form")
        val name = if (registration) form.field("Full name") else null
        name?.autocomplete = "name"
        val email = form.field("Email", "email")
        email.autocomplete = "username"
        val password = form.field("Password", "password")
        password.autocomplete = if (registration) "new-password" else "current-password"
        if (registration) password.minLength = 6
        val message = form.node("p", "status", accountNotice)
        message.setAttribute("role", "status")
        val submit = form.button(if (registration) "Create account" else "Sign in", "primary") {}
        submit.type = "submit"
        val switch = card.button(if (registration) "Back to sign in" else "Create an account", "link") {
            registration = !registration
            accountNotice = ""
            auth()
        }
        form.onsubmit = { event ->
            event.preventDefault()
            submit.disabled = true
            switch.disabled = true
            message.textContent = ""
            scope.launch {
                try {
                    val mail = email.value.trim().lowercase()
                    if (registration) {
                        library.register(name?.value.orEmpty().trim(), mail, password.value)
                        registration = false
                        accountNotice = "Account created. Sign in to continue."
                    }
                    api.signIn(mail, password.value)
                    accountNotice = ""
                    openLibrary()
                } catch (error: Throwable) {
                    if (accountNotice.isNotBlank()) auth() else message.textContent = error.message ?: "Sign-in failed."
                } finally {
                    submit.disabled = false
                    switch.disabled = false
                }
            }
        }
    }

    private fun openLibrary() {
        root.textContent = ""
        val shell = root.node("div", "app-shell")
        layout = shell.node("aside", "sidebar")
        val calls = shell.node("div", "workspace")
        status = calls.node("div", "status top-status")
        status?.setAttribute("role", "status")
        panel = calls.node("main", "panel")
        val playerHost = shell.node("section", "player")
        playerHost.hidden = true
        playerHost.setAttribute("aria-label", "Media player")
        restorePersonal()
        player = BrowserMedia(api, userScope, playerHost, ::saveProgress) { progress[it.id] ?: 0.0 }
        player?.prepare { draw() }
        draw()
        refresh()
        loadPage()
    }

    private fun signedOut(message: String = "") {
        player?.stop()
        userScope.cancel()
        userScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        player = null
        layout = null
        panel = null
        status = null
        dialog = null
        tracks = emptyList()
        folders = emptyList()
        playlists = emptyList()
        favouriteTracks = emptyList()
        favouritePlaylists = emptySet()
        chosen = emptyMap()
        drives = emptyList()
        youtube = null
        likedOnYouTube = emptyList()
        watchlist.clear()
        progress.clear()
        loaded = false
        loading = false
        accountNotice = message
        auth()
    }

    private fun preferenceKey(key: String) = "flixisx.web.$key.${api.base}.${api.userId}"

    private fun restorePersonal() {
        watchlist = runCatching {
            readArray(window.localStorage.getItem(preferenceKey("watchlist")) ?: "[]").strings().toMutableSet()
        }.getOrDefault(mutableSetOf())
        progress = runCatching {
            readObject(window.localStorage.getItem(preferenceKey("progress")) ?: "{}")
                .mapNotNull { (id, value) -> (value as? JsonPrimitive)?.doubleOrNull?.takeIf { it.isFinite() && it > 0 }?.let { id to it } }
                .toMap().toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    private fun toggleWatchlist(track: Track) {
        if (!watchlist.remove(track.id)) watchlist.add(track.id)
        val value = buildJsonArray { watchlist.forEach { add(it) } }.toString()
        runCatching { window.localStorage.setItem(preferenceKey("watchlist"), value) }
        draw()
    }

    private fun saveProgress(track: Track, time: Double) {
        if (track.mode != AppMode.VIDEO || api.userId == null || !time.isFinite()) return
        if (time > 0) progress[track.id] = time else progress.remove(track.id)
        val value = buildJsonObject { progress.forEach { (id, seconds) -> put(id, seconds) } }.toString()
        runCatching { window.localStorage.setItem(preferenceKey("progress"), value) }
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = userScope.launch {
            loading = true
            draw()
            try {
                coroutineScope {
                    val newTracks = async { parseTracks(library.tracks()) }
                    val newFolders = async { parseFolders(library.folders()) }
                    val newPlaylists = async { parsePlaylists(library.playlists()) }
                    val fav = async { readObject(library.favourites()) }
                    tracks = newTracks.await()
                    folders = newFolders.await()
                    playlists = newPlaylists.await()
                    val favourites = fav.await()
                    favouriteTracks = favourites.array("songs").orEmpty().map { parseTrack(it.jsonObject) }
                    favouritePlaylists = favourites.array("playlistIds")?.strings().orEmpty().toSet()
                    loaded = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Throwable) {
                announce(error.message ?: "Could not load your library.")
            } finally {
                loading = false
                draw()
            }
        }
    }

    private fun loadPage() {
        val current = route
        val id = current.id
        if (current.page == Page.PLAYLISTS && id != null) {
            detailJob = action {
                val detail = parsePlaylistDetail(library.playlist(id))
                chosen = chosen + (id to detail)
                if (route == current) draw()
            }
        }
        if (current.page in listOf(Page.SETTINGS, Page.UPLOAD, Page.YOUTUBE)) {
            settingsJob?.cancel()
            settingsJob = action {
                when (current.page) {
                    Page.YOUTUBE -> {
                        youtube = readObject(library.youtubeStatus())
                        if (youtube?.flag("connected") == true) {
                            val taste = readObject(library.youtubeTaste())
                            likedOnYouTube = taste.array("liked").orEmpty().mapNotNull { item ->
                                val media = item as? JsonObject ?: return@mapNotNull null
                                val video = media.text("id").ifBlank { return@mapNotNull null }
                                Track("youtube:$video", media.text("title", "YouTube"), media.text("artist", "YouTube"), "", media.int("duration"),
                                    "", "", 0, false, youtubeVideoId = video, externalArtworkUrl = media.text("thumbnail"))
                            }
                        }
                    }
                    Page.SETTINGS, Page.UPLOAD -> drives = readArray(library.driveList()).map { it.jsonObject }
                    else -> Unit
                }
                if (route == current) draw()
            }
        }
    }

    private fun announce(message: String) {
        status?.textContent = message
    }

    private fun action(button: HTMLButtonElement? = null, block: suspend () -> Unit): Job = userScope.launch {
        button?.disabled = true
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            announce(error.message ?: "The action could not be completed.")
        } finally {
            button?.disabled = false
        }
    }

    private fun draw() {
        val sidebar = layout ?: return
        val main = panel ?: return
        sidebar.textContent = ""
        sidebar.button("Flixisx", "brand") { navigate(Page.HOME) }
        val switcher = sidebar.node("div", "switcher")
        for (mode in AppMode.entries) {
            switcher.button(mode.label, if (mode == route.mode) "active" else "") { navigate(Page.HOME, mode = mode) }
                .setAttribute("aria-pressed", (mode == route.mode).toString())
        }
        val nav = sidebar.node("nav", "nav")
        nav.setAttribute("aria-label", "Main navigation")
        val pages = listOf(Page.HOME, Page.SEARCH, Page.LIBRARY) +
            (if (route.mode == AppMode.MUSIC) listOf(Page.PLAYLISTS, Page.FAVOURITES, Page.YOUTUBE) else listOf(Page.WATCHLIST)) +
            listOf(Page.UPLOAD, Page.SETTINGS)
        for (page in pages) {
            nav.button(page.label, if (page == route.page) "active" else "") { navigate(page) }.apply {
                if (page == route.page) setAttribute("aria-current", "page")
            }
        }
        main.textContent = ""
        when (route.page) {
            Page.HOME -> home(main)
            Page.SEARCH -> search(main)
            Page.LIBRARY -> browse(main)
            Page.PLAYLISTS -> playlists(main)
            Page.FAVOURITES -> {
                main.node("h1", text = "Favourites")
                playlistCards(main, playlists.filter { it.id in favouritePlaylists })
                mediaRows(main, favouriteTracks)
            }
            Page.WATCHLIST -> {
                main.node("h1", text = "Watchlist")
                mediaRows(main, modeTracks.filter { it.id in watchlist })
            }
            Page.UPLOAD -> uploads(main)
            Page.SETTINGS -> settings(main)
            Page.YOUTUBE -> youtube(main)
        }
    }

    private fun home(main: HTMLElement) {
        val recent = modeTracks.sortedByDescending { it.createdAt }
        val featured = recent.firstOrNull()
        val hero = main.node("section", "hero")
        player?.let { featurePlayer -> featured?.let(featurePlayer::artwork) }?.let { link -> image(hero, link, "hero-image") }
        val copy = hero.node("div", "hero-copy")
        copy.node("p", "eyebrow", if (route.mode == AppMode.MUSIC) "Your music" else "Your movies")
        copy.node("h1", text = featured?.title ?: route.mode.label)
        if (featured != null) {
            if (route.mode == AppMode.MUSIC) copy.node("p", text = featured.artist)
            copy.button("Play", "primary") { player?.play(recent, featured) }
        } else copy.button(if (route.mode == AppMode.MUSIC) "Upload music" else "Open library", "primary") {
            navigate(if (route.mode == AppMode.MUSIC) Page.UPLOAD else Page.LIBRARY)
        }
        if (route.mode == AppMode.VIDEO) {
            val started = modeTracks.filter { (progress[it.id] ?: 0.0) > 0.0 }
            if (started.isNotEmpty()) {
                main.node("h2", text = "Continue watching")
                mediaCards(main, started)
            }
        }
        main.node("h2", text = "Recently added")
        mediaCards(main, recent.take(12))
        if (route.mode == AppMode.MUSIC && playlists.isNotEmpty()) {
            main.node("h2", text = "Playlists")
            playlistCards(main, playlists.take(8))
        }
    }

    private fun search(main: HTMLElement) {
        main.node("h1", text = "Search")
        val input = main.field(if (route.mode == AppMode.MUSIC) "Search songs, artists and albums" else "Search movies", "search", searchText)
        input.required = false
        val results = main.node("section", "search-results")
        val update = {
            searchText = input.value
            val query = searchText.trim()
            results.textContent = ""
            val matches = if (query.isEmpty()) modeTracks else modeTracks.filter { it.matchesMediaQuery(query) }
            mediaRows(results, matches, "No media matches your search.")
            if (route.mode == AppMode.MUSIC && query.isNotEmpty()) {
                results.external("Search on YouTube Music", "https://music.youtube.com/search?q=${pathSegment(query)}", "link")
            }
        }
        input.oninput = { update() }
        update()
    }

    private var searchText = ""

    private fun browse(main: HTMLElement) {
        val current = modeFolders.firstOrNull { it.id == route.id }
        main.node("h1", text = current?.name ?: "Library")
        if (current != null) {
            main.button("Back to folders", "link") { navigate(Page.LIBRARY, current.parentId) }
            if (current.description.isNotBlank()) main.node("p", text = current.description)
        }
        val toolbar = main.node("div", "toolbar")
        toolbar.button("Refresh", "secondary") { refresh() }
        if (route.mode == AppMode.MUSIC) {
            toolbar.button("New folder", "secondary") { folderForm(current?.id) }
            if (current != null) toolbar.button("Edit folder", "link") { folderForm(current.parentId, current) }
        }
        val children = modeFolders.filter { it.parentId == current?.id || current == null && modeFolders.none { parent -> parent.id == it.parentId } }
        if (children.isNotEmpty()) {
            val grid = main.node("div", "tile-grid")
            for (folder in children) {
                val card = grid.button(folder.name, "folder-card") { navigate(Page.LIBRARY, folder.id) }
                card.node("span", text = if (route.mode == AppMode.MUSIC) tracksLabel(folder.trackCount) else "${folder.trackCount} videos")
            }
        }
        main.node("h2", text = if (route.mode == AppMode.MUSIC) "Songs" else "Movies")
        val list = if (current == null) modeTracks else modeTracks.filter { it.folderId == current.id }
        mediaRows(main, list)
    }

    private fun playlists(main: HTMLElement) {
        val id = route.id
        val detail = chosen[id]
        if (id == null) {
            main.node("h1", text = "Playlists")
            main.button("New playlist", "primary") { playlistForm() }
            playlistCards(main, playlists)
            if (playlists.isEmpty()) empty(main, "Create a playlist to organize your music.")
            return
        }
        main.button("Back to playlists", "link") { navigate(Page.PLAYLISTS) }
        main.node("h1", text = detail?.summary?.name ?: playlists.firstOrNull { it.id == id }?.name ?: "Playlist")
        if (detail == null) return
        if (detail.summary.description.isNotBlank()) main.node("p", text = detail.summary.description)
        val toolbar = main.node("div", "toolbar")
        if (detail.tracks.isNotEmpty()) toolbar.button("Play all", "primary") { player?.play(detail.tracks, detail.tracks.first()) }
        toolbar.button("Add songs", "secondary") { addSongs(detail) }
        toolbar.button("Rename", "link") { playlistForm(detail.summary) }
        toolbar.button(if (id in favouritePlaylists) "Remove favourite" else "Favourite", "link") {
            action {
                library.toggleFavourite("playlist", id, detail.summary.name, "", "", 0, "")
                refresh()
            }
        }
        toolbar.button("Delete playlist", "link") {
            if (window.confirm("Delete the playlist “${detail.summary.name}”?")) action {
                library.deletePlaylist(id)
                chosen = chosen - id
                navigate(Page.PLAYLISTS)
                refresh()
            }
        }
        mediaRows(main, detail.tracks, "Add songs to this playlist.", detail)
    }

    private fun playlistCards(parent: HTMLElement, items: List<Playlist>) {
        if (items.isEmpty()) return
        val grid = parent.node("div", "tile-grid")
        for (playlist in items) {
            val card = grid.button(playlist.name, "folder-card") { navigate(Page.PLAYLISTS, playlist.id, AppMode.MUSIC) }
            card.node("span", text = tracksLabel(playlist.trackCount))
        }
    }

    private fun mediaCards(parent: HTMLElement, items: List<Track>) {
        if (items.isEmpty()) {
            empty(parent)
            return
        }
        val grid = parent.node("div", "tile-grid")
        for (track in items) {
            val card = grid.button("", "media-card " + if (track.mode == AppMode.VIDEO) "movie" else "") { player?.play(items, track) }
            artwork(card, track)
            card.node("strong", text = track.title)
            if (track.mode == AppMode.MUSIC) card.node("span", text = track.artist)
        }
    }

    private fun mediaRows(parent: HTMLElement, items: List<Track>, message: String = "Your library is empty.", detail: PlaylistDetail? = null) {
        if (items.isEmpty()) {
            empty(parent, message)
            return
        }
        val list = parent.node("div", "track-list")
        for ((index, track) in items.withIndex()) {
            val row = list.node("div", "track-row")
            val play = row.button("", "track-play") { player?.play(items, track) }
            artwork(play, track)
            val metadata = play.node("span", "track-copy")
            metadata.node("strong", text = track.title)
            if (track.mode == AppMode.MUSIC) metadata.node("span", text = track.artist)
            row.node("span", "duration", if (track.duration > 0) fmtTime(track.duration.toLong()) else "")
            row.button("Options", "link") { trackOptions(track, detail, index) }.setAttribute("aria-label", "Options for ${track.title}")
        }
    }

    private fun artwork(parent: HTMLElement, track: Track) {
        val cover = parent.node("span", "artwork")
        cover.setAttribute("aria-hidden", "true")
        cover.node("span", text = if (track.mode == AppMode.MUSIC) "♫" else "▶")
        player?.artwork(track)?.let { image(cover, it, "cover-image") }
    }

    private fun image(parent: HTMLElement, url: String, style: String) {
        (parent.node("img", style) as HTMLImageElement).apply {
            alt = ""
            setAttribute("loading", "lazy")
            addEventListener("error", { remove() })
            src = url
        }
    }

    private fun empty(parent: HTMLElement, message: String = "Your library is empty.") {
        parent.node("p", "empty", if (loading && !loaded) "Loading your library…" else message)
    }

    private fun dialog(title: String, content: (HTMLDialogElement) -> Unit) {
        dialog?.close()
        val sheet = root.node("dialog", "dialog") as HTMLDialogElement
        dialog = sheet
        sheet.addEventListener("close", {
            sheet.remove()
            if (dialog == sheet) dialog = null
        })
        val header = sheet.node("div", "dialog-heading")
        header.node("h2", text = title)
        header.button("Close", "link") { sheet.close() }
        content(sheet)
        sheet.showModal()
    }

    private fun submit(form: HTMLElement, sheet: HTMLDialogElement, label: String, perform: suspend () -> Unit) {
        val feedback = form.node("p", "status")
        feedback.setAttribute("role", "status")
        val save = form.button(label, "primary") {}
        save.type = "submit"
        form.onsubmit = { event ->
            event.preventDefault()
            action(save) {
                feedback.textContent = ""
                try {
                    perform()
                    sheet.close()
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    feedback.textContent = error.message ?: "Could not save changes."
                }
            }
        }
    }

    private fun playlistForm(playlist: Playlist? = null) = dialog(if (playlist == null) "New playlist" else "Rename playlist") { sheet ->
        val form = sheet.node("form", "form")
        val name = form.field("Name", value = playlist?.name.orEmpty())
        val description = if (playlist == null) form.field("Description").apply { required = false } else null
        submit(form, sheet, "Save") {
            val value = name.value.trim().ifBlank { throw ApiError("Enter a playlist name.") }
            if (playlist == null) {
                val added = parsePlaylist(readObject(library.createPlaylist(value, description?.value.orEmpty())))
                navigate(Page.PLAYLISTS, added.id)
            } else {
                library.renamePlaylist(playlist.id, value)
                loadPage()
            }
            refresh()
        }
    }

    private fun folderForm(parentId: String?, folder: Folder? = null) = dialog(if (folder == null) "New folder" else "Edit folder") { sheet ->
        val form = sheet.node("form", "form")
        val name = form.field("Name", value = folder?.name.orEmpty())
        val description = form.field("Description", value = folder?.description.orEmpty()).apply { required = false }
        submit(form, sheet, "Save") {
            val value = name.value.trim().ifBlank { throw ApiError("Enter a folder name.") }
            if (folder == null) library.createFolder(value, parentId, description.value.trim(), "default")
            else library.updateFolder(folder.id, value, description.value.trim(), folder.titleFont)
            refresh()
        }
    }

    private fun addSongs(detail: PlaylistDetail) = dialog("Add songs to ${detail.summary.name}") { sheet ->
        val form = sheet.node("form", "form")
        val present = detail.tracks.map { it.id }.toSet()
        val available = tracks.filter { it.mode == AppMode.MUSIC && it.id !in present }
        if (available.isEmpty()) form.node("p", "empty", "There are no more library songs to add.")
        val choices = form.node("div", "choices")
        val checks = available.map { track ->
            val label = choices.node("label", "checkbox")
            val input = label.node("input") as HTMLInputElement
            input.type = "checkbox"
            label.node("span", text = "${track.title} · ${track.artist}")
            track.id to input
        }
        submit(form, sheet, "Add selected songs") {
            val ids = checks.filter { it.second.checked }.map { it.first }
            if (ids.isEmpty()) throw ApiError("Select at least one song.")
            library.addToPlaylist(detail.summary.id, ids)
            loadPage()
            refresh()
        }
    }

    private fun trackOptions(track: Track, detail: PlaylistDetail?, index: Int) = dialog(track.title) { sheet ->
        val options = sheet.node("div", "option-list")
        if (track.mode == AppMode.VIDEO) {
            options.button(if (track.id in watchlist) "Remove from watchlist" else "Add to watchlist", "secondary") {
                toggleWatchlist(track)
                sheet.close()
            }
        } else {
            options.button(if (favouriteTracks.any { it.id == track.id }) "Remove favourite" else "Add to favourites", "secondary") {
                sheet.close()
                action {
                    val video = track.youtubeVideoId
                    library.toggleFavourite(if (video == null) "song" else "yt_song", video ?: track.id,
                        track.title, track.artist, track.externalArtworkUrl.orEmpty(), track.duration, "")
                    refresh()
                }
            }
            options.button("Add to playlist", "secondary") {
                dialog("Add “${track.title}” to a playlist") { add ->
                    val form = add.node("form", "form")
                    val select = select(form, "Playlist", playlists.map { it.id to it.name })
                    submit(form, add, "Add") {
                        val id = select.value.ifBlank { throw ApiError("Create a playlist first.") }
                        if (track.youtubeVideoId == null) library.addToPlaylist(id, listOf(track.id))
                        else library.playlistYoutubeAdd(id, listOf(track))
                        loadPage()
                        refresh()
                    }
                }
            }
        }
        if (detail != null) {
            fun move(delta: Int) {
                sheet.close()
                action {
                    val order = detail.tracks.toMutableList()
                    order.add(index + delta, order.removeAt(index))
                    library.reorderPlaylist(detail.summary.id, order.map { it.id })
                    loadPage()
                }
            }
            options.button("Move up in playlist", "link") { move(-1) }.disabled = index == 0
            options.button("Move down in playlist", "link") { move(1) }.disabled = index == detail.tracks.lastIndex
            options.button("Remove from playlist", "link") {
                sheet.close()
                action {
                    val video = track.youtubeVideoId
                    if (video == null) library.removeFromPlaylist(detail.summary.id, track.id)
                    else library.playlistYoutubeRemove(detail.summary.id, video)
                    loadPage()
                    refresh()
                }
            }
        }
        if (track.youtubeVideoId == null) options.button("Edit details", "link") {
            dialog("Edit details") { edit ->
                val form = edit.node("form", "form")
                val title = form.field("Title", value = track.title)
                val artist = form.field("Artist", value = track.artist).apply { required = false }
                val album = form.field("Album", value = track.album).apply { required = false }
                submit(form, edit, "Save") {
                    val value = title.value.trim().ifBlank { throw ApiError("Enter a title.") }
                    library.editTrack(track.id, value, artist.value.trim(), album.value.trim())
                    loadPage()
                    refresh()
                }
            }
        }
    }

    private fun select(parent: HTMLElement, label: String, values: List<Pair<String, String>>): HTMLSelectElement {
        val wrapper = parent.node("label", "field")
        wrapper.node("span", text = label)
        return (wrapper.node("select") as HTMLSelectElement).apply {
            required = true
            (node("option", text = "Choose…") as HTMLOptionElement).value = ""
            for ((id, name) in values) (node("option", text = name) as HTMLOptionElement).value = id
        }
    }

    private fun uploads(main: HTMLElement) {
        val video = route.mode == AppMode.VIDEO
        main.node("h1", text = if (video) "Upload movies" else "Upload music")
        val form = main.node("form", "form collection-form")
        val destinations = mutableListOf<Pair<String, VideoDestination>>()
        for (drive in drives.filter { it.flag("canUpload") && !it.flag("needsReconnect") }) {
            for (root in drive.array("roots").orEmpty()) {
                val record = root.jsonObject
                val label = "${record.text("name")} · ${drive.text("email", "Google Drive")}"
                destinations.add(label to VideoDestination(drive.text("id"), record.text("id"), ""))
            }
        }
        if (video && destinations.isEmpty()) {
            form.node("p", "empty", "Choose a folder on a linked Google Drive with upload access to add movies.")
            form.button("Open Settings", "secondary") { navigate(Page.SETTINGS) }
            return
        }
        if (!video && modeFolders.isEmpty()) {
            form.button("Create a music folder", "secondary") { folderForm(null) }
            return
        }
        val options = if (video) destinations.mapIndexed { index, item -> index.toString() to item.first }
            else modeFolders.map { it.id to it.name }
        val destination = select(form, if (video) "Google Drive folder" else "Music folder", options)
        val category = if (video) form.field("Category").apply { required = false } else null
        val picker = form.field(if (video) "Video files" else "Audio files", "file")
        picker.accept = if (video) "video/*" else "audio/*"
        picker.multiple = true
        val feedback = form.node("p", "status")
        feedback.setAttribute("role", "status")
        val upload = form.button("Upload files", "primary") {}
        upload.type = "submit"
        form.onsubmit = { event ->
            event.preventDefault()
            val selection = picker.files?.let { files -> (0 until files.length).mapNotNull { files.item(it) } }.orEmpty()
            val folderId = destination.value
            val target = if (video) destinations[folderId.toInt()].second.copy(category = category?.value.orEmpty().trim()) else null
            action(upload) {
                val failures = mutableListOf<String>()
                for (file: File in selection) {
                    try {
                        api.upload(file, folderId, target) { feedback.textContent = it }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        failures.add("${file.name}: ${error.message ?: "Upload failed"}")
                    }
                }
                val summary = if (failures.isEmpty()) "Uploaded ${selection.size} files." else failures.joinToString("\n")
                announce(summary)
                if (selection.size > failures.size) refresh()
            }
        }
    }

    private fun settings(main: HTMLElement) {
        main.node("h1", text = "Settings")
        main.node("h2", text = "Account")
        val user = main.node("div", "settings-row")
        user.node("span", text = api.email)
        user.button("Sign out", "secondary") {
            scope.launch {
                try {
                    withTimeout(3_000) { api.signOut() }
                } finally {
                    signedOut()
                }
            }
        }
        main.node("h2", text = "Google Drive")
        if (drives.isEmpty()) main.node("p", "empty", "Connect Google Drive in the Flixisx Android app to see your movies here.")
        for (drive in drives) {
            val row = main.node("div", "settings-row")
            val info = row.node("div")
            val label = drive.text("email").ifBlank { drive.text("name", "Google Drive") }
            info.node("strong", text = label)
            val roots = drive.array("roots").orEmpty().map { it.jsonObject.text("name") }
            val description = if (drive.flag("needsReconnect")) "Reconnect this Drive in the Flixisx Android app."
                else roots.joinToString(", ").ifBlank { "Choose a folder to sync." }
            info.node("span", text = description)
            val controls = row.node("div", "toolbar")
            val id = drive.text("id")
            if (!drive.flag("needsReconnect")) {
                controls.button("Choose folders", "secondary") { driveFolders(id, drive) }
                lateinit var sync: HTMLButtonElement
                sync = controls.button("Sync", "secondary") {
                    action(sync) {
                        library.driveSync(id)
                        announce("Google Drive synced.")
                        refresh()
                        loadPage()
                    }
                }
            }
            controls.button("Disconnect", "link") {
                if (window.confirm("Disconnect $label from Flixisx?")) action {
                    library.driveUnlink(id)
                    refresh()
                    loadPage()
                }
            }
        }
    }

    private fun driveFolders(id: String, drive: JsonObject) = dialog("Choose Google Drive folders") { sheet ->
        val selected = drive.array("roots").orEmpty().associate {
            val root = it.jsonObject
            root.text("id") to root.text("name")
        }.toMutableMap()
        val form = sheet.node("form", "form")
        val body = form.node("div", "choices")
        val count = form.node("p", "status")
        var browsing: Job? = null
        sheet.addEventListener("close", { browsing?.cancel() })
        fun browse(parent: String, back: List<String>) {
            browsing?.cancel()
            browsing = action {
                body.textContent = "Loading folders…"
                val items = readArray(api.request("GET", "drive/connections/${pathSegment(id)}/folders?parent=${pathSegment(parent)}"))
                body.textContent = ""
                if (back.isNotEmpty()) body.button("Back", "link") { browse(back.last(), back.dropLast(1)) }
                for (item in items) {
                    val folder = item.jsonObject
                    val key = folder.text("id")
                    val name = folder.text("name")
                    val row = body.node("div", "settings-row")
                    val box = row.node("label", "checkbox")
                    val check = box.node("input") as HTMLInputElement
                    check.type = "checkbox"
                    check.checked = key in selected
                    box.node("span", text = name)
                    check.onchange = {
                        if (check.checked) selected[key] = name else selected.remove(key)
                        count.textContent = "${selected.size} selected"
                    }
                    row.button("Open", "link") { browse(key, back + parent) }
                }
                if (items.isEmpty()) body.node("p", text = "No subfolders.")
                count.textContent = "${selected.size} selected"
            }
        }
        browse("root", emptyList())
        submit(form, sheet, "Save folders") {
            val roots = buildJsonObject { putJsonArray("roots") {
                for ((key, name) in selected) addJsonObject { put("id", key); put("name", name) }
            } }
            api.request("PUT", "drive/connections/${pathSegment(id)}/roots", roots)
            loadPage()
            refresh()
        }
    }

    private fun youtube(main: HTMLElement) {
        main.node("h1", text = "YouTube")
        val form = main.node("form", "form collection-form")
        val input = form.field("Search YouTube Music", "search")
        form.button("Open YouTube Music results", "secondary") {}.type = "submit"
        form.onsubmit = { event ->
            event.preventDefault()
            val query = input.value.trim()
            if (query.isNotBlank()) window.open("https://music.youtube.com/search?q=${pathSegment(query)}", "_blank", "noopener,noreferrer")
        }
        if (youtube?.flag("connected") == true) {
            main.node("h2", text = "Liked on YouTube")
            mediaRows(main, likedOnYouTube, "No liked tracks have been imported from YouTube.")
        } else if (youtube != null) {
            main.node("p", "empty", "Link YouTube in the Flixisx Android app to see your likes here.")
        }
    }
}
