package com.muxics.app

import kotlinx.serialization.json.*

const val FLIXISX_API_PATH = "/api/flixisx"

class ApiError(message: String, val status: Int? = null) : Exception(message)

fun pathSegment(value: String): String = buildString {
    val hex = "0123456789ABCDEF"
    for (byte in value.encodeToByteArray()) {
        val n = byte.toInt() and 255
        val ch = n.toChar()
        if (ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch in "-._~") append(ch)
        else append('%').append(hex[n / 16]).append(hex[n % 16])
    }
}

fun streamPath(id: String) = "stream/${pathSegment(id)}"
fun coverPath(id: String, version: Int = 0) = "tracks/${pathSegment(id)}/cover" + if (version > 0) "?v=$version" else ""

private fun fields(vararg entries: Pair<String, String>): JsonObject = buildJsonObject {
    entries.forEach { (key, value) -> put(key, value) }
}

private fun ids(key: String, values: List<String>): JsonObject = buildJsonObject {
    putJsonArray(key) { values.forEach { add(it) } }
}

/** The Ficxus contract. Each target supplies its authenticated HTTP transport. */
class LibraryApi(private val request: suspend (method: String, path: String, body: JsonObject?) -> String) {
    private fun sharePath(target: ShareTarget) = "shares/${target.kind}/${pathSegment(target.id)}"
    suspend fun directory(query: String, cursor: String?): DirectoryPage {
        val page = readObject(request("GET", "users?search=${pathSegment(query)}&cursor=${pathSegment(cursor.orEmpty())}", null))
        return DirectoryPage(page.getValue("users").jsonArray.map { it.jsonObject.shareUser() }, page.text("nextCursor").ifBlank { null })
    }
    suspend fun grants(target: ShareTarget) = parseGrants(request("GET", sharePath(target), null))
    suspend fun share(target: ShareTarget, roles: Map<String, String>) = parseGrants(
        request("PUT", "${sharePath(target)}/recipients", buildJsonObject {
            putJsonArray("recipients") { roles.forEach { (id, role) -> add(fields("userId" to id, "role" to role)) } }
        })
    )
    suspend fun revoke(target: ShareTarget, id: String) = parseGrants(
        request("DELETE", "${sharePath(target)}/recipients/${pathSegment(id)}", null)
    )
    suspend fun sharedLibrary(): SharedLibrary {
        val folders = mutableListOf<SharedFolder>()
        val tracks = mutableListOf<Track>()
        var cursor = ""
        do {
            val page = readObject(request("GET", "shared-with-me?cursor=${pathSegment(cursor)}", null))
            page.getValue("folders").jsonArray.forEach {
                val f = it.jsonObject
                folders += SharedFolder(f.text("_id"), f.text("name"), f.text("parentId").ifBlank { null },
                    f.getValue("owner").jsonObject.shareUser(), f.text("role"), f.array("editRoots")?.strings().orEmpty())
            }
            tracks += page.getValue("tracks").jsonArray.map { parseTrack(it.jsonObject) }.filter { it.shared }
            cursor = page.text("nextCursor")
        } while (cursor.isNotEmpty())
        return SharedLibrary(folders, tracks)
    }
    suspend fun newSharedFolder(id: String, name: String) =
        request("POST", "shared/folders", fields("parentId" to id, "name" to name))
    suspend fun editShared(t: Track, title: String, artist: String, album: String) =
        request("PATCH", "shared/tracks/${pathSegment(t.id)}", if (t.kind == "video") fields("title" to title)
            else fields("title" to title, "artist" to artist, "album" to album))
    suspend fun moveShared(id: String, to: String) =
        request("PATCH", "shared/tracks/${pathSegment(id)}/move", fields("targetFolderId" to to))

    suspend fun login(email: String, password: String) = request("POST", "auth/login", fields("email" to email, "password" to password))
    suspend fun register(name: String, email: String, password: String) =
        request("POST", "auth/register", fields("fullName" to name, "email" to email, "password" to password))
    suspend fun logout() = request("POST", "auth/logout", null)
    suspend fun tracks() = request("GET", "tracks", null)
    suspend fun folders() = request("GET", "folders", null)
    suspend fun playlists() = request("GET", "playlists", null)
    suspend fun playlist(id: String) = request("GET", "playlists/${pathSegment(id)}", null)
    suspend fun playlistOrders() = request("GET", "sync?playlistOrdersOnly=1", null)
    suspend fun createPlaylist(name: String, description: String) = request("POST", "playlists", fields("name" to name, "description" to description))
    suspend fun renamePlaylist(id: String, name: String) = request("PATCH", "playlists/${pathSegment(id)}", fields("name" to name))
    suspend fun deletePlaylist(id: String) = request("DELETE", "playlists/${pathSegment(id)}", null)
    suspend fun addToPlaylist(id: String, trackIds: List<String>) = request("POST", "playlists/${pathSegment(id)}/tracks", ids("trackIds", trackIds))
    suspend fun removeFromPlaylist(id: String, trackId: String) = request("DELETE", "playlists/${pathSegment(id)}/tracks/${pathSegment(trackId)}", null)
    suspend fun reorderPlaylist(id: String, trackIds: List<String>) = request("PATCH", "playlists/${pathSegment(id)}/order", ids("trackIds", trackIds))
    suspend fun playlistYoutubeAdd(id: String, tracks: List<Track>) = request(
        "POST", "playlists/${pathSegment(id)}/youtube", buildJsonObject {
            putJsonArray("items") {
                for (track in tracks) {
                    val videoId = track.youtubeVideoId ?: continue
                    addJsonObject {
                        put("videoId", videoId)
                        put("title", track.title)
                        put("artist", track.artist)
                        put("thumbnail", track.externalArtworkUrl.orEmpty())
                        put("duration", track.duration)
                    }
                }
            }
        },
    )
    suspend fun playlistYoutubeRemove(id: String, videoId: String) = request("DELETE", "playlists/${pathSegment(id)}/youtube/${pathSegment(videoId)}", null)

    suspend fun createFolder(name: String, parentId: String?, description: String, titleFont: String) = request(
        "POST", "folders", buildJsonObject {
            put("name", name)
            put("description", description)
            put("titleFont", titleFont)
            parentId?.let { put("parentId", it) }
        },
    )
    suspend fun updateFolder(id: String, name: String, description: String, titleFont: String) = request(
        "PATCH", "folders/${pathSegment(id)}", fields("name" to name, "description" to description, "titleFont" to titleFont),
    )
    suspend fun deleteFolder(id: String) = request("DELETE", "folders/${pathSegment(id)}", null)
    suspend fun removeFolderImage(id: String) = request("DELETE", "folders/${pathSegment(id)}/image", null)
    suspend fun deleteTrack(id: String) = request("DELETE", "tracks/${pathSegment(id)}", null)
    suspend fun copyTrack(id: String, folderId: String) = request("POST", "tracks/${pathSegment(id)}/copy", fields("targetFolderId" to folderId))
    suspend fun moveTrack(id: String, folderId: String) = request("PATCH", "tracks/${pathSegment(id)}/move", fields("targetFolderId" to folderId))
    suspend fun editTrack(id: String, title: String, artist: String, album: String) = request(
        "PATCH", "tracks/${pathSegment(id)}", fields("title" to title, "artist" to artist, "album" to album),
    )

    suspend fun favourites() = request("GET", "favourites", null)
    suspend fun toggleFavourite(kind: String, itemId: String, title: String, subtitle: String, artwork: String, duration: Int, url: String) =
        request("POST", "favourites/toggle", buildJsonObject {
            put("kind", kind)
            put("itemId", itemId)
            put("title", title)
            put("subtitle", subtitle)
            put("artwork", artwork)
            put("duration", duration)
            put("url", url)
        })

    suspend fun driveList() = request("GET", "drive/connections", null)
    suspend fun createDriveFolder(id: String, parent: String, name: String, location: String) =
        request("POST", "drive/connections/${pathSegment(id)}/folders", fields("name" to name, "parent" to parent, "location" to location))
    suspend fun driveSyncAll() = request("POST", "drive/sync", null)
    suspend fun driveSync(id: String) = request("POST", "drive/connections/${pathSegment(id)}/sync", null)
    suspend fun driveUnlink(id: String) = request("DELETE", "drive/connections/${pathSegment(id)}", null)
    suspend fun youtubeStatus() = request("GET", "youtube/status", null)
    suspend fun youtubeTaste(refresh: Boolean = false) = request("GET", if (refresh) "youtube/taste?refresh=1" else "youtube/taste", null)
    suspend fun youtubeUnlink() = request("DELETE", "youtube/link", null)
    suspend fun unifiedTaste(refresh: Boolean = false) = request("GET", if (refresh) "taste?refresh=1" else "taste", null)
    suspend fun homeMusicKeywords() = request("GET", "taste/home-keywords", null)
    suspend fun recordTastePlay(
        id: String,
        source: String,
        youtubeVideoId: String = "",
        title: String,
        artist: String = "",
        album: String = "",
        artwork: String = "",
        duration: Int = 0,
    ) = request("POST", "taste/play", buildJsonObject {
        put("id", id)
        put("source", source)
        put("youtubeVideoId", youtubeVideoId)
        put("title", title)
        put("artist", artist)
        put("album", album)
        put("artwork", artwork)
        put("duration", duration)
    })
    suspend fun recordTasteSkip(artist: String = "", title: String = "") =
        request("POST", "taste/skip", fields("artist" to artist, "title" to title))
    suspend fun recordTasteSearch(query: String) =
        request("POST", "taste/search", fields("query" to query))
    suspend fun updateTasteControls(
        pinnedArtists: List<String>? = null,
        mutedArtists: List<String>? = null,
        clearHistory: Boolean? = null,
    ) = request("PATCH", "taste/controls", buildJsonObject {
        if (pinnedArtists != null) putJsonArray("pinnedArtists") { pinnedArtists.forEach { add(it) } }
        if (mutedArtists != null) putJsonArray("mutedArtists") { mutedArtists.forEach { add(it) } }
        if (clearHistory != null) put("clearHistory", clearHistory)
    })
}
