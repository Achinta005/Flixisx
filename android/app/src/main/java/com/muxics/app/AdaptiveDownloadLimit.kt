package com.muxics.app

/** Tries another Worker transfer only when the previous increase improved aggregate throughput. */
internal class AdaptiveDownloadLimit(private var ceiling: Int, private var start: Int = START) {
    private data class Probe(val previousLimit: Int, val previousRate: Double)

    var limit = start
        private set

    /** Switches the start/ceiling for the current network (Wi-Fi vs mobile) and clamps the live limit into it. */
    fun setProfile(start: Int, ceiling: Int) {
        if (this.start == start && this.ceiling == ceiling) return
        val wasAtStart = limit == this.start
        this.start = start
        this.ceiling = ceiling
        limit = if (wasAtStart) start else limit.coerceIn(MIN, ceiling)
    }

    private var probe: Probe? = null
    private var sampleStarted: Long? = null
    private var sampledBytes = 0L
    private var backlogStarted: Long? = null
    private var nextProbeAt = 0L
    private var lastCongestion: Long? = null

    fun downloaded(bytes: Long) {
        if (sampleStarted != null) sampledBytes += bytes
    }

    fun observe(now: Long, hasDemand: Boolean, encoderBacklog: Boolean) {
        if (encoderBacklog) {
            val start = backlogStarted ?: now.also { backlogStarted = it }
            if (now - start >= WINDOW_MS) {
                limit = (limit - 1).coerceAtLeast(MIN)
                probe = null
                nextProbeAt = now + COOLDOWN_MS
                backlogStarted = now
            }
            clearSample()
            return
        }
        backlogStarted = null
        if (!hasDemand || now < nextProbeAt) return
        val start = sampleStarted ?: run {
            sampleStarted = now
            return
        }
        val elapsed = now - start
        if (elapsed < WINDOW_MS) return
        val rate = sampledBytes.toDouble() / elapsed
        sampleStarted = now
        sampledBytes = 0
        val previous = probe
        if (previous != null && (rate <= 0 || rate < previous.previousRate * 1.10)) {
            limit = previous.previousLimit
            probe = null
            nextProbeAt = now + COOLDOWN_MS
            clearSample()
            return
        }
        probe = null
        if (rate > 0 && limit < ceiling) {
            probe = Probe(limit, rate)
            limit++
        }
    }

    fun congested(now: Long) {
        val last = lastCongestion
        if (last != null && now - last < WINDOW_MS) return
        lastCongestion = now
        limit = (limit / 2).coerceAtLeast(MIN)
        probe = null
        nextProbeAt = now + COOLDOWN_MS
        clearSample()
    }

    fun reset() {
        limit = start
        probe = null
        backlogStarted = null
        nextProbeAt = 0
        lastCongestion = null
        clearSample()
    }

    private fun clearSample() {
        sampleStarted = null
        sampledBytes = 0
    }

    private companion object {
        const val START = 4
        const val MIN = 2
        const val WINDOW_MS = 5_000L
        const val COOLDOWN_MS = 15_000L
    }
}
