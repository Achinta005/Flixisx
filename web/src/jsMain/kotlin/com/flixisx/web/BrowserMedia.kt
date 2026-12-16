package com.flixisx.web

import com.muxics.app.*
import kotlinx.browser.window
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.w3c.dom.*
import org.w3c.dom.url.URL
import kotlin.js.Promise

internal class BrowserMedia(
    private val api: BrowserApi,
    private val scope: CoroutineScope,
    private val host: HTMLElement,
    private val onProgress: (Track, Double) -> Unit,
    private val resumeAt: (Track) -> Double,
) {
    private val workers = window.navigator.asDynamic().serviceWorker
    private val ready = scope.async(start = CoroutineStart.LAZY) { registerWorker() }
    private var job: Job? = null
    private var element: HTMLMediaElement? = null
    private var queue = emptyList<Track>()
    private var index = -1
    private var repeat = false

    private suspend fun registerWorker(): Boolean {
        if (window.asDynamic().isSecureContext != true || workers == null) return false
        workers.addEventListener("message", { event: dynamic ->
            if (event.data?.type == "flixisx-media-session" && event.source == workers.controller && event.ports.length == 1) {
                scope.launch {
                    val port = event.ports[0]
                    try {
                        val token = api.mediaToken(event.data.rejectedToken as? String)
                        val grant = js("({})")
                        grant.base = api.base
                        grant.token = token
                        port.postMessage(grant)
                    } catch (_: Throwable) {
                        port.postMessage(null)
                    } finally {
                        port.close()
                    }
                }
            }
        })
        return try {
            (workers.register("media-worker.js") as Promise<dynamic>).await()
            withTimeoutOrNull(8_000) {
                while (workers.controller == null) delay(50)
                true
            } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    fun prepare(onReady: () -> Unit) {
        scope.launch { if (ready.await()) onReady() }
    }

    fun artwork(track: Track): String? {
        track.externalArtworkUrl?.let { return it.takeIf { url -> url.startsWith("https://") } }
        return if (track.hasCover && ready.isCompleted && workers?.controller != null) "media/${coverPath(track.id, track.thumbV)}" else null
    }

    fun play(tracks: List<Track>, selected: Track) {
        queue = tracks
        index = tracks.indexOfFirst { it.id == selected.id }
        if (index >= 0) open()
    }

    fun stop() {
        job?.cancel()
        disposeElement()
        host.hidden = true
        host.textContent = ""
        queue = emptyList()
        index = -1
    }

    private fun disposeElement() {
        element?.apply {
            ontimeupdate = null
            onended = null
            onerror = null
            pause()
            removeAttribute("src")
            load()
        }
        element = null
    }

    private fun step(delta: Int) {
        val next = index + delta
        if (next in queue.indices) {
            index = next
            open()
        }
    }

    private fun open() {
        val track = queue[index]
        job?.cancel()
        disposeElement()
        host.textContent = ""
        host.hidden = false
        host.classList.toggle("video-player", track.mode == AppMode.VIDEO || track.youtubeVideoId != null)
        val header = host.node("div", "player-head")
        val details = header.node("div", "player-title")
        details.node("strong", text = track.title)
        if (track.mode == AppMode.MUSIC) details.node("span", text = track.artist)
        header.button("Previous", "link") { step(-1) }.disabled = index == 0
        header.button("Next", "link") { step(1) }.disabled = index == queue.lastIndex
        header.button("Close", "link") { stop() }
        val status = host.node("div", "player-status")
        status.setAttribute("role", "status")
        val youtube = track.youtubeVideoId
        if (youtube != null) {
            if (Regex("[A-Za-z0-9_-]{11}").matches(youtube)) {
                (host.node("iframe") as HTMLIFrameElement).apply {
                    title = track.title
                    src = "https://www.youtube-nocookie.com/embed/$youtube?autoplay=1"
                    setAttribute("allow", "autoplay; encrypted-media; picture-in-picture")
                    setAttribute("allowfullscreen", "")
                    setAttribute("referrerpolicy", "strict-origin-when-cross-origin")
                }
                host.external("Open on YouTube", "https://www.youtube.com/watch?v=$youtube", "link")
            } else status.textContent = "This YouTube item has an invalid video ID."
            return
        }
        val media = host.node(if (track.mode == AppMode.VIDEO) "video" else "audio") as HTMLMediaElement
        element = media
        media.controls = true
        media.setAttribute("controlslist", "nodownload")
        media.setAttribute("playsinline", "")
        media.preload = "metadata"
        val controls = host.node("div", "player-extra")
        val repeatButton = controls.button(if (repeat) "Repeat on" else "Repeat off", "link") {
            repeat = !repeat
            media.loop = repeat
            controls.firstElementChild?.textContent = if (repeat) "Repeat on" else "Repeat off"
        }
        repeatButton.setAttribute("aria-pressed", repeat.toString())
        repeatButton.addEventListener("click", { repeatButton.setAttribute("aria-pressed", repeat.toString()) })
        media.loop = repeat
        media.onended = {
            onProgress(track, 0.0)
            step(1)
        }
        var savedSecond = -5
        media.ontimeupdate = {
            val position = media.currentTime
            if (position.toInt() / 5 != savedSecond) {
                savedSecond = position.toInt() / 5
                if (!media.ended) onProgress(track, position)
            }
        }
        var restore = resumeAt(track)
        media.onloadedmetadata = {
            if (restore > 0 && media.duration.isFinite() && restore < media.duration - 2) media.currentTime = restore
        }
        fun load(url: String) {
            status.textContent = ""
            media.src = url
            media.play().catch {
                if (element == media && media.error == null) status.textContent = "Press Play to start."
                Unit
            }
        }
        fun openStream(retry: Boolean) {
            job = scope.launch {
                status.textContent = "Opening stream…"
                try {
                    val ticket = if (track.mode == AppMode.MUSIC) musicTicket(track.id) else null
                    if (ticket != null) {
                        media.asDynamic().onerror = {
                            if (retry) status.textContent = "This audio stream could not be played."
                            else {
                                restore = media.currentTime
                                openStream(true)
                            }
                        }
                        load(ticket)
                    } else {
                        if (!ready.await()) throw ApiError("Streaming needs a browser with service workers on HTTPS or localhost.")
                        media.asDynamic().onerror = { status.textContent = "This stream is unavailable or uses a format your browser cannot play." }
                        load("media/${streamPath(track.id)}")
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Throwable) {
                    status.textContent = error.message ?: "Could not open the stream."
                }
            }
        }
        openStream(false)
    }

    private suspend fun musicTicket(id: String): String? {
        val payload = buildJsonObject { putJsonArray("ids") { add(id) } }
        val result = try {
            api.request("POST", "stream/tickets", payload)
        } catch (error: ApiError) {
            if (error.status == 404 || error.status == 429) return null
            throw error
        }
        val raw = readObject(result).obj("tickets")?.text(id).orEmpty()
        return runCatching { URL(raw) }.getOrNull()?.takeIf {
            it.protocol == "https:" && it.username.isEmpty() && it.password.isEmpty() &&
                it.pathname == "/__gateway/flixisx-media" && it.searchParams.has("ticket")
        }?.href
    }
}
