package com.muxics.app

import kotlinx.serialization.json.*

data class Track(
    val id: String, val title: String, val artist: String, val album: String, val duration: Int,
    val folderId: String, val mimeType: String, val size: Long, val hasCover: Boolean,
    /** ISO-8601 upload time, sortable as text. */
    val createdAt: String = "",
    val kind: String = "audio", val width: Int = 0, val height: Int = 0,
    val thumbV: Int = 0,
    val youtubeVideoId: String? = null,
    val externalArtworkUrl: String? = null,
    val shareOwner: ShareUser? = null,
    val shareRole: String? = null,
    val driveOwnedByMe: Boolean = false,
)

val Track.shared get() = shareOwner != null

data class Folder(
    val id: String, val name: String, val color: String, val trackCount: Int, val kind: String = "audio",
    val parentId: String? = null, val description: String = "", val titleFont: String = "default", val imageUrl: String = "",
)

data class Playlist(
    val id: String, val name: String, val description: String, val trackCount: Int, val totalDuration: Int,
    val coverTrackIds: List<String>,
    val coverUrls: List<String> = emptyList(),
)

data class PlaylistDetail(val summary: Playlist, val tracks: List<Track>)

enum class AppMode(val label: String) { MUSIC("Music"), VIDEO("Movies") }

val Track.mode: AppMode get() = if (kind == "video") AppMode.VIDEO else AppMode.MUSIC
val Folder.mode: AppMode get() = if (kind == "video") AppMode.VIDEO else AppMode.MUSIC

fun Track.matchesMediaQuery(query: String): Boolean {
    val needle = query.lowercase()
    return title.lowercase().contains(needle) || artist.lowercase().contains(needle) || album.lowercase().contains(needle)
}

fun readObject(raw: String): JsonObject = Json.parseToJsonElement(raw).jsonObject
fun readArray(raw: String): JsonArray = Json.parseToJsonElement(raw).jsonArray

fun JsonObject.text(key: String, default: String = ""): String = when (val value = this[key]) {
    null, JsonNull -> default
    is JsonPrimitive -> value.content
    else -> value.toString()
}

fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray
fun JsonObject.int(key: String): Int = text(key).let { it.toIntOrNull() ?: it.toDoubleOrNull()?.toInt() ?: 0 }
fun JsonObject.long(key: String): Long = text(key).let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() ?: 0L }
fun JsonObject.flag(key: String): Boolean = text(key).equals("true", ignoreCase = true)
fun JsonArray.strings(): List<String> = map { (it as? JsonPrimitive)?.content ?: it.toString() }

fun parseTrack(o: JsonObject) = Track(
    o.text("_id"), o.text("title", "Untitled"), o.text("artist", "Unknown Artist"), o.text("album", "Unknown Album"),
    o.int("duration"), o.text("folderId"), o.text("mimeType", "audio/mpeg"), o.long("size"),
    o.flag("hasCover"), o.text("createdAt"), o.text("kind", "audio"), o.int("width"), o.int("height"), o.int("thumbV"),
    shareOwner = o.obj("owner")?.shareUser()?.takeIf { o.text("source") == "shared" },
    shareRole = o.text("role").ifBlank { null },
    youtubeVideoId = o.text("youtubeVideoId").ifBlank { null }, externalArtworkUrl = o.text("externalArtworkUrl").ifBlank { null },
    driveOwnedByMe = o["driveOwnedByMe"] == JsonPrimitive(true),
)

private fun parseLibraryTracks(items: List<JsonElement>): List<Track> =
    items.map { parseTrack(it.jsonObject) }.filter { it.mode == AppMode.MUSIC || it.driveOwnedByMe }

fun parseTracks(raw: String) = parseLibraryTracks(readArray(raw))

fun parseFolders(raw: String) = readArray(raw).map { item ->
    val folder = item.jsonObject
    Folder(
        folder.text("_id"), folder.text("name"), folder.text("color", "#6D28D9"), folder.int("trackCount"), folder.text("kind", "audio"),
        folder.text("parentId").takeIf { it.isNotBlank() && it != "null" }, folder.text("description"),
        folder.text("titleFont", "default"), folder.text("imageUrl"),
    )
}

fun parsePlaylist(o: JsonObject) = Playlist(
    o.text("_id"), o.text("name"), o.text("description"), o.int("trackCount"), o.int("totalDuration"),
    o.array("coverTrackIds")?.strings().orEmpty(), o.array("coverUrls")?.strings().orEmpty().filter { it.isNotBlank() },
)

fun parsePlaylists(raw: String) = readArray(raw).map { parsePlaylist(it.jsonObject) }

fun parsePlaylistDetail(raw: String): PlaylistDetail {
    val playlist = readObject(raw)
    return PlaylistDetail(parsePlaylist(playlist), parseLibraryTracks(playlist.array("tracks").orEmpty()))
}

fun fmtTime(sec: Long): String {
    val duration = sec.coerceAtLeast(0)
    return "${duration / 60}:${(duration % 60).toString().padStart(2, '0')}"
}

fun fmtTotal(sec: Int): String = if (sec >= 3600) "${sec / 3600}h ${sec % 3600 / 60}m" else "${sec / 60}m"
fun tracksLabel(n: Int) = if (n == 1) "1 song" else "$n songs"
