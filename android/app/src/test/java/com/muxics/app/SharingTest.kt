package com.muxics.app

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class SharingTest {
    private val user = """{"id":"alex","name":"Alex","handle":"fx-1"}"""

    @Test fun directoryAndPermissionContract() = runBlocking {
        val paths = mutableListOf<String>()
        val target = ShareTarget("folder", "child", "Music")
        val api = LibraryApi { method, path, body ->
            paths += "$method $path"
            when (method) {
                "GET" -> """{"users":[$user],"nextCursor":"alex"}"""
                "PUT" -> {
                    val submitted = body!!.getValue("recipients").jsonArray
                    assertEquals(mapOf("alex" to "viewer", "ben" to "editor"), submitted.associate {
                        it.jsonObject.text("userId") to it.jsonObject.text("role")
                    })
                    """{"grants":[{"user":$user,"sourceId":"parent","sourceName":"Parent","role":"editor"},
                        {"user":$user,"sourceId":"child","sourceName":"Music","role":"viewer"}]}"""
                }
                else -> """{"grants":[]}"""
            }
        }
        val page = api.directory("A & B", null)
        assertEquals("fx-1", page.users.single().handle)
        assertEquals("alex", page.nextCursor)
        val access = api.share(target, mapOf("alex" to "viewer", "ben" to "editor"))
        assertEquals("editor", access.remainingRole("alex", "child"))
        assertTrue(api.revoke(target, "alex").isEmpty())
        assertEquals(listOf("GET users?search=A%20%26%20B&cursor=", "PUT shares/folder/child/recipients",
            "DELETE shares/folder/child/recipients/alex"), paths)
    }

    @Test fun incomingPagesKeepRolesAndConstrainMoves() = runBlocking {
        val api = LibraryApi { _, path, _ ->
            if (path.endsWith("cursor=")) """{"folders":[
                {"_id":"root","name":"Root","owner":$user,"role":"editor","editRoots":["root"]},
                {"_id":"child","name":"Child","owner":$user,"role":"editor","editRoots":["root"]},
                {"_id":"other","name":"Other","owner":$user,"role":"editor","editRoots":["other"]}],
                "tracks":[],"nextCursor":"next"}"""
            else """{"folders":[],"tracks":[{"_id":"music","folderId":"child","source":"shared","owner":$user,"role":"editor"}],"nextCursor":null}"""
        }
        val library = api.sharedLibrary()
        val song = library.tracks.single()
        assertTrue(song.shared)
        assertEquals("editor", song.shareRole)
        assertEquals("root", library.destinations(song).single().id)
        assertFalse(parseTracks("""[{"_id":"private"}]""").single().shared)
    }
}
