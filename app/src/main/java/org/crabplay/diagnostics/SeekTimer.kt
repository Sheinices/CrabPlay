package org.crabplay.diagnostics

/** Count buffering after the last seek, excluding time spent choosing a position. */
internal class SeekTimer {
    private var startMs: Long? = null
    var lastMs: Long? = null
        private set

    fun seek(nowMs: Long) {
        startMs = nowMs
        lastMs = null
    }

    fun ready(nowMs: Long) {
        val start = startMs ?: return
        lastMs = (nowMs - start).coerceAtLeast(0)
        startMs = null
    }

    fun reset() {
        startMs = null
        lastMs = null
    }
}
