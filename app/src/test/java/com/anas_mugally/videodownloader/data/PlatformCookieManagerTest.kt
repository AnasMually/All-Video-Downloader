package com.anas_mugally.videodownloader.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformCookieManagerTest {
    @Test
    fun mapsUrlsToLoginPlatforms() {
        assertEquals(LoginPlatform.YOUTUBE, PlatformCookieManager.platformForUrl("https://www.youtube.com/watch?v=abc"))
        assertEquals(LoginPlatform.YOUTUBE, PlatformCookieManager.platformForUrl("https://youtu.be/abc"))
        assertEquals(LoginPlatform.FACEBOOK, PlatformCookieManager.platformForUrl("https://m.facebook.com/reel/123"))
        assertEquals(LoginPlatform.INSTAGRAM, PlatformCookieManager.platformForUrl("https://www.instagram.com/reel/abc/"))
        assertEquals(LoginPlatform.X, PlatformCookieManager.platformForUrl("https://x.com/user/status/1"))
        assertEquals(LoginPlatform.TIKTOK, PlatformCookieManager.platformForUrl("https://vt.tiktok.com/ZSGhoSLtb/"))
        assertEquals(LoginPlatform.REDDIT, PlatformCookieManager.platformForUrl("https://www.reddit.com/r/aww/comments/1/x/"))
        assertEquals(LoginPlatform.VIMEO, PlatformCookieManager.platformForUrl("https://vimeo.com/76979871"))
        assertEquals(LoginPlatform.DAILYMOTION, PlatformCookieManager.platformForUrl("https://www.dailymotion.com/video/x8abc"))
        assertEquals(LoginPlatform.TWITCH, PlatformCookieManager.platformForUrl("https://www.twitch.tv/videos/12345"))
        assertEquals(LoginPlatform.PINTEREST, PlatformCookieManager.platformForUrl("https://www.pinterest.com/pin/12345/"))
        assertEquals(LoginPlatform.THREADS, PlatformCookieManager.platformForUrl("https://www.threads.net/@user/post/abc"))
        assertEquals(LoginPlatform.SOUNDCLOUD, PlatformCookieManager.platformForUrl("https://soundcloud.com/artist/track"))
        assertNull(PlatformCookieManager.platformForUrl("https://example.org/video"))
        // Ensure AppTelemetry stays safe in JVM unit test environments without Android runtime
        AppTelemetry.logEvent("unit_test_event", mapOf("k" to "v"))
        AppTelemetry.recordNonFatal("unit_test_tag", RuntimeException("test"))
    }

    @Test
    fun formatsNetscapeCookiesAndDeduplicates() {
        val out = PlatformCookieManager.formatNetscapeCookies(
            domainCookiePairs = listOf(
                "youtube.com" to "SAPISID=first; PREF=123",
                ".youtube.com" to "SAPISID=latest",
            ),
            nowEpochSeconds = 1_700_000_000L,
        )
        assertNotNull(out)
        val text = out!!
        assertTrue(text.startsWith("# Netscape HTTP Cookie File\n"))
        assertTrue(text.contains(".youtube.com\tTRUE\t/\tTRUE\t"))
        assertTrue(text.contains("\tSAPISID\tlatest"))
        assertFalse(text.contains("SAPISID\tfirst"))
        assertTrue(text.contains("\tPREF\t123"))
    }

    @Test
    fun cleansWebViewUserAgentForOAuthCompatibility() {
        val raw = "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP1A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36"
        val cleaned = PlatformCookieManager.browserUserAgent(raw)
        assertFalse(cleaned.contains("; wv"))
        assertFalse(cleaned.contains("Version/4.0"))
        assertTrue(cleaned.contains("Chrome/131.0.0.0"))
    }
}
