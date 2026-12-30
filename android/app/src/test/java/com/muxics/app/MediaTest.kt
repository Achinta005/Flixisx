package com.muxics.app

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaTest {
    @Test fun createsARealDriveFolderUnderTheSelectedParent() = runBlocking {
        val api = LibraryApi { method, path, body ->
            assertEquals("POST", method)
            assertEquals("drive/connections/account/folders", path)
            assertEquals(readObject("""{"name":"New folder","parent":"parent","location":"shared"}"""), body)
            """{"id":"created","name":"New folder"}"""
        }
        val response = readObject(api.createDriveFolder("account", "parent", "New folder", "shared"))
        assertEquals("created", response.text("id"))
        assertEquals("New folder", response.text("name"))
    }

    @Test fun libraryRequiresVerifiedOwnershipForVideos() {
        val tracks = """[
            {"_id":"song"},
            {"_id":"owned","kind":"video","driveOwnedByMe":true},
            {"_id":"shared","kind":"video","driveOwnedByMe":false},
            {"_id":"old-cache","kind":"video"}
        ]"""
        val expected = listOf("song", "owned")
        assertEquals(expected, parseTracks(tracks).map { it.id })
        assertEquals(expected, parsePlaylistDetail("""{"tracks":$tracks}""").tracks.map { it.id })
    }
}
