package com.muxics.app

import android.os.SystemClock

internal sealed interface UploadProgress {
    data class Transferring(val sent: Long, val total: Long) : UploadProgress
    data class Finalizing(val total: Long) : UploadProgress
}

/** Report the first bytes immediately, then limit updates while the HTTP body is being written. */
internal class UploadProgressReporter(
    private val total: Long,
    private val publish: (UploadProgress) -> Unit,
) {
    private var lastSent = -1L
    private var lastUpdate = 0L

    fun transferred(sent: Long, confirmed: Boolean = false) {
        val bytes = sent.coerceIn(0, total)
        if (bytes == lastSent && !confirmed) return
        val now = SystemClock.elapsedRealtime()
        if (!confirmed && lastSent > 0 && bytes > lastSent && bytes < total && now - lastUpdate < 100) return
        lastSent = bytes
        lastUpdate = now
        publish(UploadProgress.Transferring(bytes, total))
    }

    fun finalizing() {
        publish(UploadProgress.Finalizing(total))
    }
}
