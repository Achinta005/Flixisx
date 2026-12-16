package com.flixisx.web

import com.muxics.app.*
import kotlinx.browser.window
import kotlinx.coroutines.await
import kotlinx.serialization.json.*
import org.w3c.dom.url.URL
import org.w3c.fetch.*
import org.w3c.files.File
import org.w3c.xhr.FormData

internal data class VideoDestination(val connectionId: String, val rootId: String, val category: String)

internal suspend fun BrowserApi.upload(file: File, folderId: String, video: VideoDestination?, status: (String) -> Unit) {
    val size = file.size.toLong()
    if (size <= 0) throw ApiError("Choose a file with media in it.")
    status("Uploading ${file.name}…")
    if (video == null) {
        val form = FormData()
        form.append("folderId", folderId)
        form.append("file", file, file.name)
        form("upload", form)
        return
    }

    val mime = file.type.ifBlank { "video/mp4" }
    val session = readObject(request("POST", "drive/upload/session", buildJsonObject {
        put("connectionId", video.connectionId)
        put("rootId", video.rootId)
        put("category", video.category)
        put("name", file.name)
        put("mimeType", mime)
        put("size", size)
    }))
    val url = runCatching { URL(session.text("url")) }.getOrNull()
    if (url == null || url.protocol != "https:" || url.hostname !in setOf("www.googleapis.com", "content.googleapis.com") ||
        url.port.isNotEmpty() || url.username.isNotEmpty() || url.password.isNotEmpty() ||
        url.pathname != "/upload/drive/v3/files" || !url.searchParams.has("upload_id")) {
        throw ApiError("Ficxus returned an invalid Google Drive upload URL.")
    }
    val trackId = session.text("trackId").ifBlank { throw ApiError("Upload session has no track ID.") }
    val fileId = session.text("fileId").ifBlank { throw ApiError("Upload session has no file ID.") }
    val headers = Headers()
    headers.set("Content-Type", mime)
    val upload = window.fetch(url.href, RequestInit(
        method = "PUT", body = file, headers = headers, credentials = RequestCredentials.OMIT, redirect = RequestRedirect.ERROR,
    )).await()
    if (!upload.ok) throw ApiError("Google Drive rejected the upload (HTTP ${upload.status}).")
    status("Adding ${file.name} to your library…")
    request("POST", "drive/upload/complete", buildJsonObject {
        put("trackId", trackId)
        put("fileId", fileId)
        put("connectionId", video.connectionId)
    })
}
