package com.anas_mugally.videodownloader.data

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoFlowApiTest {
    @Test
    fun parseMediaInfoPopulatesWidthAudioBitrateAndVideoOnlyHasAudio() {
        val root = JSONObject()
            .put("platform", "Instagram")
            .put(
                "video",
                JSONObject()
                    .put("id", "reel-123")
                    .put("title", "Sample Reel")
                    .put("duration", 24)
                    .put(
                        "downloads",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("id", "single:audio")
                                    .put("kind", "audio")
                                    .put("label", "128 kbps")
                                    .put("ext", "m4a")
                                    .put("audio_bitrate_kbps", 128)
                                    .put("filesize", 384_000L)
                                    .put("requires_merge", false),
                            )
                            .put(
                                JSONObject()
                                    .put("id", "merge:v1+a1")
                                    .put("kind", "video")
                                    .put("label", "1080p")
                                    .put("ext", "mp4")
                                    .put("width", 1080)
                                    .put("height", 1920)
                                    .put("fps", 30.0)
                                    .put("filesize", 6_500_000L)
                                    .put("requires_merge", true),
                            )
                            .put(
                                JSONObject()
                                    .put("id", "hls:vo")
                                    .put("kind", "video_only")
                                    .put("label", "720p")
                                    .put("ext", "mp4")
                                    .put("width", 720)
                                    .put("height", 1280)
                                    .put("requires_merge", false),
                            )
                            .put(
                                JSONObject()
                                    .put("id", "single:hd")
                                    .put("kind", "video")
                                    .put("label", "360p")
                                    .put("ext", "mp4")
                                    .put("width", 360)
                                    .put("height", 640)
                                    .put("filesize", 1_200_000L)
                                    .put("requires_merge", false),
                            ),
                    ),
            )

        val info = VideoFlowApi().parseMediaInfo("https://www.instagram.com/reel/abc/", root)

        assertEquals("Instagram", info.extractor)
        assertEquals(4, info.formats.size)

        val audio = info.formats[0]
        assertFalse(audio.hasVideo)
        assertTrue(audio.hasAudio)
        assertEquals(128, audio.audioBitrateKbps)
        assertNull(audio.width)

        val merge1080 = info.formats[1]
        assertTrue(merge1080.hasVideo)
        assertFalse(merge1080.hasAudio)
        assertTrue(merge1080.requiresMerge)
        assertEquals(1080, merge1080.width)
        assertEquals(1920, merge1080.height)

        val videoOnly = info.formats[2]
        assertTrue(videoOnly.hasVideo)
        assertFalse(videoOnly.hasAudio)
        assertFalse(videoOnly.requiresMerge)

        val progressive = info.formats[3]
        assertTrue(progressive.hasVideo)
        assertTrue(progressive.hasAudio)
        assertFalse(progressive.requiresMerge)
        assertEquals(1_200_000L, progressive.fileSize)
    }
}
