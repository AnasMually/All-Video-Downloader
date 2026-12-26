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

    @Test
    fun parseServerDownloadJobBuildsDownloadUrlOnlyWhenReady() {
        val api = VideoFlowApi()

        val merging = api.parseServerDownloadJob(
            root = JSONObject()
                .put("job_id", "0123456789abcdef0123456789abcdef")
                .put("token", "fedcba9876543210fedcba9876543210")
                .put("status", "merging")
                .put("stage", "merging")
                .put("progress", 88),
            baseUrl = "https://example.com/VideoDownloader/api/v1/",
        )
        assertEquals("merging", merging.status)
        assertEquals(88, merging.progress)
        assertNull(merging.downloadUrl)

        val ready = api.parseServerDownloadJob(
            root = JSONObject()
                .put("job_id", "0123456789abcdef0123456789abcdef")
                .put("token", "fedcba9876543210fedcba9876543210")
                .put("status", "ready")
                .put("stage", "ready")
                .put("progress", 100)
                .put("filesize", 1_900_000L)
                .put("ext", "mp4"),
            baseUrl = "https://example.com/VideoDownloader/api/v1/",
        )
        assertEquals("ready", ready.status)
        assertEquals(100, ready.progress)
        assertEquals(1_900_000L, ready.fileSize)
        assertEquals("mp4", ready.extension)
        assertEquals(
            "https://example.com/VideoDownloader/api/v1/web-download.php?action=file&job=0123456789abcdef0123456789abcdef&token=fedcba9876543210fedcba9876543210",
            ready.downloadUrl,
        )
    }

    @Test
    fun parsePlaylistInfoParsesItemsAndMetadata() {
        val api = VideoFlowApi()
        val root = JSONObject()
            .put("ok", true)
            .put("platform", "youtube")
            .put(
                "playlist",
                JSONObject()
                    .put("id", "PL12345")
                    .put("title", "Kotlin Course")
                    .put("uploader", "Dev Channel")
                    .put("webpage_url", "https://www.youtube.com/playlist?list=PL12345")
                    .put("total_count", 2)
                    .put(
                        "items",
                        JSONArray()
                            .put(
                                JSONObject()
                                    .put("index", 1)
                                    .put("id", "vid1")
                                    .put("title", "Intro")
                                    .put("url", "https://www.youtube.com/watch?v=vid1")
                                    .put("duration", 125)
                                    .put("thumbnail", "https://i.ytimg.com/vi/vid1/hqdefault.jpg")
                                    .put("uploader", "Dev Channel"),
                            )
                            .put(
                                JSONObject()
                                    .put("index", 2)
                                    .put("id", "vid2")
                                    .put("title", "Coroutines")
                                    .put("url", "https://www.youtube.com/watch?v=vid2")
                                    .put("duration", 340),
                            ),
                    ),
            )
        val parsed = api.parsePlaylistInfo("https://www.youtube.com/playlist?list=PL12345", root)
        assertEquals("PL12345", parsed.id)
        assertEquals("Kotlin Course", parsed.title)
        assertEquals("Dev Channel", parsed.uploader)
        assertEquals(2, parsed.totalCount)
        assertEquals(2, parsed.items.size)
        assertEquals("https://www.youtube.com/watch?v=vid1", parsed.items[0].url)
        assertEquals(125L, parsed.items[0].durationSeconds)
        assertEquals("https://i.ytimg.com/vi/vid1/hqdefault.jpg", parsed.items[0].thumbnailUrl)
        assertNull(parsed.items[1].thumbnailUrl)
    }

    @Test(expected = IllegalStateException::class)
    fun parsePlaylistInfoRejectsEmptyPlaylist() {
        val root = JSONObject().put(
            "playlist",
            JSONObject()
                .put("id", "PLempty")
                .put("title", "Empty")
                .put("items", JSONArray()),
        )
        VideoFlowApi().parsePlaylistInfo("https://www.youtube.com/playlist?list=PLempty", root)
    }
}
