package com.anas_mugally.videodownloader.download

import java.util.concurrent.atomic.AtomicLong

/**
 * Thread-safe token-bucket rate limiter shared across concurrent download workers and segments.
 * When [maxBytesPerSecond] is 0 (unlimited), [acquire] returns immediately with zero overhead.
 */
class DownloadSpeedLimiter(
    private val nanoTimeProvider: () -> Long = System::nanoTime,
    private val sleeper: (Long) -> Unit = { millis -> Thread.sleep(millis) },
) {
    private val lock = Any()
    private val limitBytesPerSecond = AtomicLong(0L)
    private var nextAllowedNanos: Long = 0L

    fun setLimitKbps(kbps: Int) {
        val safeKbps = kbps.coerceAtLeast(0).toLong()
        val bytesPerSec = safeKbps * 1024L
        limitBytesPerSecond.set(bytesPerSec)
        synchronized(lock) {
            nextAllowedNanos = nanoTimeProvider()
        }
    }

    fun currentLimitBytesPerSecond(): Long = limitBytesPerSecond.get()

    fun recommendedChunkSize(defaultBytes: Int): Int {
        val limit = limitBytesPerSecond.get()
        if (limit <= 0L) return defaultBytes
        // Use <= 125ms chunks so throttling is smooth and pause/cancel stays responsive.
        return (limit / 8L).toInt().coerceIn(8 * 1024, defaultBytes)
    }

    /**
     * Waits until [byteCount] bytes are permitted under the configured bandwidth cap.
     * Checks [shouldStop] periodically so pausing/cancelling never stalls behind a tight speed limit.
     */
    fun acquire(byteCount: Int, shouldStop: () -> Boolean = { false }) {
        if (byteCount <= 0) return
        val limit = limitBytesPerSecond.get()
        if (limit <= 0L) return

        val durationNanos = (byteCount.toLong() * 1_000_000_000L) / limit
        val waitUntilNanos = synchronized(lock) {
            val now = nanoTimeProvider()
            val start = maxOf(now, nextAllowedNanos)
            val end = start + durationNanos
            nextAllowedNanos = end
            start
        }

        while (true) {
            if (shouldStop()) return
            val remainingNanos = waitUntilNanos - nanoTimeProvider()
            if (remainingNanos <= 0L) return
            val sleepMs = (remainingNanos / 1_000_000L).coerceIn(1L, 50L)
            try {
                sleeper(sleepMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }
}
