package com.anas_mugally.videodownloader.download

import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadSpeedLimiterTest {
    @Test
    fun unlimitedReturnsImmediatelyWithoutSleeping() {
        val sleptMs = AtomicLong(0L)
        val limiter = DownloadSpeedLimiter(
            nanoTimeProvider = { 1_000_000L },
            sleeper = { sleptMs.addAndGet(it) },
        )
        limiter.setLimitKbps(0)
        limiter.acquire(10 * 1024 * 1024)
        assertEquals(0L, sleptMs.get())
        assertEquals(512 * 1024, limiter.recommendedChunkSize(512 * 1024))
    }

    @Test
    fun throttlesCumulativeBytesAtConfiguredRate() {
        val nowNanos = AtomicLong(0L)
        val sleptMs = AtomicLong(0L)
        val limiter = DownloadSpeedLimiter(
            nanoTimeProvider = { nowNanos.get() },
            sleeper = { ms ->
                sleptMs.addAndGet(ms)
                nowNanos.addAndGet(ms * 1_000_000L)
            },
        )
        // 100 KB/s => 100 KB takes ~1000ms
        limiter.setLimitKbps(100)
        val chunk = 50 * 1024
        limiter.acquire(chunk)
        limiter.acquire(chunk)
        limiter.acquire(chunk)
        // 1st chunk starts immediately at t=0, 2nd waits ~500ms, 3rd waits another ~500ms => ~1000ms total
        assertTrue("Expected >= 950ms wait, got ${sleptMs.get()}ms", sleptMs.get() >= 950L)
        assertTrue("Expected <= 1150ms wait, got ${sleptMs.get()}ms", sleptMs.get() <= 1150L)
    }

    @Test
    fun stopSignalAbortsPendingWaitImmediately() {
        val nowNanos = AtomicLong(0L)
        val stop = AtomicBoolean(false)
        val sleptMs = AtomicLong(0L)
        val limiter = DownloadSpeedLimiter(
            nanoTimeProvider = { nowNanos.get() },
            sleeper = { ms ->
                sleptMs.addAndGet(ms)
                nowNanos.addAndGet(ms * 1_000_000L)
                stop.set(true)
            },
        )
        limiter.setLimitKbps(10) // very slow
        limiter.acquire(100 * 1024) // reserves ~10s window
        limiter.acquire(1024) { stop.get() }
        assertTrue("Expected fast abort on stop signal, got ${sleptMs.get()}ms", sleptMs.get() <= 50L)
    }

    @Test
    fun recommendedChunkSizeBoundsBetween8KbAndDefault() {
        val limiter = DownloadSpeedLimiter()
        limiter.setLimitKbps(16) // 16 KB/s -> /8 = 2 KB -> clamped to 8 KB
        assertEquals(8 * 1024, limiter.recommendedChunkSize(512 * 1024))

        limiter.setLimitKbps(512) // 512 KB/s -> /8 = 64 KB
        assertEquals(64 * 1024, limiter.recommendedChunkSize(512 * 1024))

        limiter.setLimitKbps(20_000) // very fast -> capped at default
        assertEquals(512 * 1024, limiter.recommendedChunkSize(512 * 1024))
    }
}
