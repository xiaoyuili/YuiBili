package com.yuilittle.bili

internal fun onlineBufferBytes(heapBytes: Long): Int {
    val mib = 1024 * 1024
    return when {
        heapBytes >= 512L * mib -> 64 * mib
        heapBytes >= 256L * mib -> 48 * mib
        else -> 36 * mib
    }
}

internal class PlaybackRecoveryPolicy(
    private val stablePlaybackMs: Long = 15_000L,
    private val windowMs: Long = 120_000L,
    private val maximumRetries: Int = 3
) {
    private val retries = ArrayDeque<Long>()
    private var playingSinceMs = -1L

    fun reset() {
        retries.clear()
        playingSinceMs = -1L
    }

    fun onPlaying(nowMs: Long): Boolean {
        if (playingSinceMs < 0L) playingSinceMs = nowMs
        if (nowMs - playingSinceMs >= stablePlaybackMs) {
            retries.clear()
            playingSinceMs = nowMs
            return true
        }
        return false
    }

    fun onBuffering() {
        playingSinceMs = -1L
    }

    fun allowRetry(nowMs: Long): Boolean {
        while (retries.isNotEmpty() && nowMs - retries.first() >= windowMs) retries.removeFirst()
        if (retries.size >= maximumRetries) return false
        retries.addLast(nowMs)
        return true
    }
}
