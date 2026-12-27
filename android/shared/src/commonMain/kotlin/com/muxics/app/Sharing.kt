package com.muxics.app

import kotlinx.serialization.json.*

data class ShareUser(val id: String, val name: String, val handle: String)
data class DirectoryPage(val users: List<ShareUser>, val nextCursor: String?)
data class ShareTarget(val kind: String, val id: String, val name: String)
data class Grant(val user: ShareUser, val role: String, val sourceId: String, val sourceName: String)
data class SharedFolder(
    val id: String, val name: String, val parentId: String?, val owner: ShareUser,
    val role: String, val editRoots: List<String>,
)
data class SharedLibrary(val folders: List<SharedFolder> = emptyList(), val tracks: List<Track> = emptyList()) {
    fun destinations(track: Track): List<SharedFolder> {
        val from = folders.firstOrNull { it.id == track.folderId } ?: return emptyList()
        return folders.filter { it.id != from.id && it.owner.id == from.owner.id && it.editRoots.any(from.editRoots::contains) }
    }
}

fun JsonObject.shareUser() = ShareUser(text("id"), text("name"), text("handle"))
fun parseGrants(raw: String) = readObject(raw).array("grants").orEmpty().map {
    val g = it.jsonObject
    Grant(g.getValue("user").jsonObject.shareUser(), g.text("role"), g.text("sourceId"), g.text("sourceName"))
}
fun List<Grant>.remainingRole(userId: String, targetId: String): String? =
    filter { it.user.id == userId && it.sourceId != targetId }.maxByOrNull { if (it.role == "editor") 1 else 0 }?.role
