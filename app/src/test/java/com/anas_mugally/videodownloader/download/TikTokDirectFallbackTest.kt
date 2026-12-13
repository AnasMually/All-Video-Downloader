package com.anas_mugally.videodownloader.download

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TikTokDirectFallbackTest {
    @Test
    fun detectsTikTokHostsProperly() {
        assertTrue(TikTokDirectFallback.isTikTokUrl("https://www.tiktok.com/@creator/video/123"))
        assertTrue(TikTokDirectFallback.isTikTokUrl("https://vm.tiktok.com/ZM8abc123/"))
        assertTrue(TikTokDirectFallback.isTikTokUrl("https://tiktok.com/@creator/video/123"))
        assertFalse(TikTokDirectFallback.isTikTokUrl("https://evil-tiktok.com/video/123"))
        assertFalse(TikTokDirectFallback.isTikTokUrl("https://www.instagram.com/reel/123"))
    }

    @Test
    fun selectsCookieFreePlayUrlAndPrefersH264NearRequestedTier() {
        val payload = JSONObject().put(
            "__DEFAULT_SCOPE__",
            JSONObject().put(
                "webapp.video-detail",
                JSONObject().put(
                    "itemInfo",
                    JSONObject().put(
                        "itemStruct",
                        JSONObject()
                            .put(
                                "video",
                                JSONObject()
                                    .put("width", 576)
                                    .put("height", 880)
                                    .put(
                                        "bitrateInfo",
                                        JSONArray()
                                            .put(
                                                JSONObject()
                                                    .put("Bitrate", 750_000L)
                                                    .put("CodecType", "bytevc1")
                                                    .put(
                                                        "PlayAddr",
                                                        JSONObject()
                                                            .put("Width", 576)
                                                            .put("Height", 880)
                                                            .put("DataSize", 1_500_000L)
                                                            .put(
                                                                "UrlList",
                                                                JSONArray()
                                                                    .put("https://v16-webapp-prime.tiktok.com/v?tk=tt_chain_token")
                                                                    .put("https://api16.tiktokv.com/aweme/v1/play/?video_id=hevc540"),
                                                            ),
                                                    ),
                                            )
                                            .put(
                                                JSONObject()
                                                    .put("Bitrate", 900_000L)
                                                    .put("CodecType", "h264")
                                                    .put(
                                                        "PlayAddr",
                                                        JSONObject()
                                                            .put("Width", 576)
                                                            .put("Height", 880)
                                                            .put("DataSize", 1_800_000L)
                                                            .put(
                                                                "UrlList",
                                                                JSONArray()
                                                                    .put("https://v16-webapp-prime.tiktok.com/v?tk=tt_chain_token")
                                                                    .put("https://api16.tiktokv.com/aweme/v1/play/?video_id=h264_540"),
                                                            ),
                                                    ),
                                            )
                                            .put(
                                                JSONObject()
                                                    .put("Bitrate", 1_600_000L)
                                                    .put("CodecType", "h264")
                                                    .put(
                                                        "PlayAddr",
                                                        JSONObject()
                                                            .put("Width", 720)
                                                            .put("Height", 1280)
                                                            .put("DataSize", 3_000_000L)
                                                            .put(
                                                                "UrlList",
                                                                JSONArray()
                                                                    .put("https://api16.tiktokv.com/aweme/v1/play/?video_id=h264_720"),
                                                            ),
                                                    ),
                                            ),
                                    ),
                            )
                            .put(
                                "music",
                                JSONObject().put("playUrl", "https://sf16.tiktokcdn.com/obj/audio.mp3"),
                            ),
                    ),
                ),
            ),
        )
        val html = """<html><body><script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">$payload</script></body></html>"""

        assertNotNull(TikTokDirectFallback.parseUniversalDataJson(html))

        val picked540 = TikTokDirectFallback.selectStreamFromHtml(html, preferredHeight = 540, preferAudio = false)
        assertEquals("https://api16.tiktokv.com/aweme/v1/play/?video_id=h264_540", picked540?.url)
        assertEquals("h264", picked540?.videoCodec)
        assertEquals(1_800_000L, picked540?.fileSize)

        val picked720 = TikTokDirectFallback.selectStreamFromHtml(html, preferredHeight = 720, preferAudio = false)
        assertEquals("https://api16.tiktokv.com/aweme/v1/play/?video_id=h264_720", picked720?.url)

        val pickedAudio = TikTokDirectFallback.selectStreamFromHtml(html, preferredHeight = null, preferAudio = true)
        assertEquals("https://sf16.tiktokcdn.com/obj/audio.mp3", pickedAudio?.url)
        assertEquals("mp3", pickedAudio?.extension)
        assertTrue(pickedAudio?.isAudioOnly == true)
    }

    @Test
    fun selectsPrimeCdnWithCookieAndRefererWhenSessionCookiesPresent() {
        val payload = JSONObject().put(
            "__DEFAULT_SCOPE__",
            JSONObject().put(
                "webapp.video-detail",
                JSONObject().put(
                    "itemInfo",
                    JSONObject().put(
                        "itemStruct",
                        JSONObject().put(
                            "video",
                            JSONObject()
                                .put("width", 720)
                                .put("height", 1280)
                                .put(
                                    "bitrateInfo",
                                    JSONArray().put(
                                        JSONObject()
                                            .put("Bitrate", 1_400_000L)
                                            .put("CodecType", "h264")
                                            .put(
                                                "PlayAddr",
                                                JSONObject()
                                                    .put("Width", 720)
                                                    .put("Height", 1280)
                                                    .put("DataSize", 556_517L)
                                                    .put(
                                                        "UrlList",
                                                        JSONArray()
                                                            .put("https://v16-webapp-prime.tiktok.com/v?tk=tt_chain_token")
                                                            .put("https://www.tiktok.com/aweme/v1/play/?video_id=h264_720"),
                                                    ),
                                            ),
                                    ),
                                ),
                        ),
                    ),
                ),
            ),
        )
        val html = """<html><body><script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">$payload</script></body></html>"""

        val picked = TikTokDirectFallback.selectStreamFromHtml(
            html = html,
            preferredHeight = 720,
            preferAudio = false,
            cookies = mapOf("tt_chain_token" to "tok123"),
        )
        assertEquals("https://v16-webapp-prime.tiktok.com/v?tk=tt_chain_token", picked?.url)
        assertEquals("https://www.tiktok.com/", picked?.headers?.get("Referer"))
        assertEquals("tt_chain_token=tok123", picked?.headers?.get("Cookie"))
    }
}
