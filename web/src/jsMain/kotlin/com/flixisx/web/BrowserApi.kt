package com.flixisx.web

import com.muxics.app.*
import kotlinx.browser.window
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import org.w3c.dom.url.URL
import org.w3c.fetch.*

private const val sessionKey = "flixisx.web.session"

private data class Login(val userId: String, val email: String, val access: String, val refresh: String)

internal class BrowserApi(private val onExpired: () -> Unit) {
    val base: String = run {
        val config = window.asDynamic().flixisxConfig
        val origin = URL((config?.apiOrigin as? String) ?: "https://server.achinta.me")
        require(origin.protocol == "https:" || origin.protocol == "http:" && origin.hostname in listOf("localhost", "127.0.0.1", "[::1]"))
        require(origin.username.isBlank() && origin.password.isBlank())
        origin.origin + FLIXISX_API_PATH + "/"
    }
    private val refreshLock = Mutex()
    private var login: Login? = restore()
    private var generation = 0
    val userId get() = login?.userId
    val email get() = login?.email.orEmpty()
    val library = LibraryApi { method, path, body -> request(method, path, body) }

    suspend fun signIn(email: String, password: String) {
        val data = readObject(library.login(email, password)).obj("data") ?: throw ApiError("Unexpected sign-in response")
        val id = data.obj("user")?.text("id").orEmpty()
        val tokens = data.obj("session") ?: throw ApiError("Sign-in did not return a session")
        val access = tokens.text("access_token")
        val refresh = tokens.text("refresh_token")
        if (id.isBlank() || access.isBlank() || refresh.isBlank()) throw ApiError("Sign-in did not return a session")
        generation++
        save(Login(id, email, access, refresh))
    }

    suspend fun signOut() {
        val access = login?.access
        clear()
        if (access != null) checked(send("POST", "auth/logout", null, access))
    }

    suspend fun request(method: String, path: String, body: JsonObject? = null): String =
        authenticated(method, path, body?.toString(), if (body != null) "application/json" else null)

    suspend fun form(path: String, body: dynamic): String = authenticated("POST", path, body, null)

    private suspend fun authenticated(method: String, path: String, body: dynamic, contentType: String?): String {
        val public = path == "auth/login" || path == "auth/register"
        if (public) return checked(send(method, path, body, null, contentType))
        val access = login?.access ?: throw ApiError("Please sign in", 401)
        val started = generation
        var result = send(method, path, body, access, contentType)
        if (result.status.toInt() == 401 && started == generation) {
            val renewed = mediaToken(access) ?: throw ApiError("Please sign in again", 401)
            result = send(method, path, body, renewed, contentType)
        }
        if (started != generation) throw CancellationException("The Flixisx account changed")
        return checked(result)
    }

    suspend fun mediaToken(rejected: String?): String? = refreshLock.withLock {
        val current = login ?: return@withLock null
        if (rejected == null || current.access != rejected) return@withLock current.access
        val started = generation
        val body = buildJsonObject { put("refresh_token", current.refresh) }.toString()
        val response = send("POST", "auth/refresh", body, null, "application/json")
        if (started != generation) return@withLock null
        if (response.status.toInt() in listOf(401, 403)) {
            clear()
            onExpired()
            return@withLock null
        }
        val tokens = readObject(checked(response)).obj("data")?.obj("session")
        val access = tokens?.text("access_token").orEmpty()
        if (started != generation) return@withLock null
        if (access.isBlank()) throw ApiError("The server did not renew the session")
        save(current.copy(access = access, refresh = tokens?.text("refresh_token").orEmpty().ifBlank { current.refresh }))
        access
    }

    private suspend fun send(method: String, path: String, body: dynamic, token: String?, type: String? = null): Response {
        val headers = Headers()
        headers.set("Accept", "application/json")
        type?.let { headers.set("Content-Type", it) }
        token?.let { headers.set("Authorization", "Bearer $it") }
        try {
            return window.fetch(base + path, RequestInit(
                method = method, body = body, headers = headers, credentials = RequestCredentials.OMIT,
                cache = RequestCache.NO_STORE, redirect = RequestRedirect.ERROR,
            )).await()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Throwable) {
            throw ApiError("Could not reach Ficxus. Check your connection and the web origin configuration.")
        }
    }

    private suspend fun checked(response: Response): String {
        val raw = response.text().await()
        if (response.ok) return raw
        val code = response.status.toInt()
        val parsed = runCatching { readObject(raw) }.getOrNull()
        val reason = parsed?.array("message")?.strings()?.joinToString(". ") ?: parsed?.text("message")
        throw ApiError(reason?.takeIf { it.isNotBlank() } ?: "Ficxus returned HTTP $code", code)
    }

    private fun restore(): Login? = runCatching {
        val raw = window.sessionStorage.getItem(sessionKey + base) ?: return@runCatching null
        val saved = readObject(raw)
        Login(saved.text("id"), saved.text("email"), saved.text("access"), saved.text("refresh"))
            .takeIf { it.userId.isNotEmpty() && it.access.isNotEmpty() && it.refresh.isNotEmpty() }
    }.getOrNull()

    private fun save(updated: Login) {
        login = updated
        runCatching {
            val record = buildJsonObject {
                put("id", updated.userId)
                put("email", updated.email)
                put("access", updated.access)
                put("refresh", updated.refresh)
            }
            window.sessionStorage.setItem(sessionKey + base, record.toString())
        }
    }

    private fun clear() {
        generation++
        login = null
        runCatching { window.sessionStorage.removeItem(sessionKey + base) }
    }
}
