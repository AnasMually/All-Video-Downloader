package com.anas_mugally.videodownloader.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaStreamTest {
    @Test
    fun directHeAacAudioDownloadsViaHttpBeforeOnDeviceNormalization() {
        val stream = MediaStream(
            url = "https://video.xx.fbcdn.net/audio.m4a",
            headers = emptyMap(),
            extension = "m4a",
            fileSize = 752_208L,
            protocol = "https",
            videoCodec = null,
            audioCodec = "mp4a.40.5",
        )

        assertTrue(stream.isHeAac)
        assertTrue(stream.isAudioOnly)
        assertFalse(stream.hasVideo)
        assertFalse(stream.isAdaptiveManifest)
    }

    @Test
    fun directHeAacV2AudioIsFlaggedAsHeAacAndNotAdaptiveManifest() {
        val stream = MediaStream(
            url = "https://video.xx.fbcdn.net/audio-v2.mp4",
            headers = emptyMap(),
            extension = "mp4",
            fileSize = 752_208L,
            protocol = "https",
            videoCodec = null,
            audioCodec = "mp4a.40.29",
        )

        assertTrue(stream.isHeAac)
        assertTrue(stream.isAudioOnly)
        assertFalse(stream.hasVideo)
        assertFalse(stream.isAdaptiveManifest)
    }

    @Test
    fun ordinaryDirectAacLcAudioKeepsNormalDownloadPath() {
        val stream = MediaStream(
            url = "https://cdn.example/audio.m4a",
            headers = emptyMap(),
            extension = "m4a",
            fileSize = 752_208L,
            protocol = "https",
            videoCodec = null,
            audioCodec = "mp4a.40.2",
        )

        assertFalse(stream.isHeAac)
        assertTrue(stream.isAudioOnly)
        assertFalse(stream.isAdaptiveManifest)
    }

    @Test
    fun hlsAndFragmentedStreamsUseAdaptivePath() {
        val hls = MediaStream(
            url = "https://cdn.example/master.m3u8",
            headers = emptyMap(),
            extension = "mp4",
            fileSize = null,
            protocol = "m3u8_native",
            videoCodec = "avc1.640028",
            audioCodec = "none",
        )
        assertTrue(hls.hasVideo)
        assertTrue(hls.isVideoOnly)
        assertFalse(hls.isAudioOnly)
        assertTrue(hls.isAdaptiveManifest)

        val dashFragments = MediaStream(
            url = "https://cdn.example/init.mp4",
            headers = emptyMap(),
            extension = "mp4",
            fileSize = 1024L,
            protocol = "http_dash_segments",
            videoCodec = "av01.0.08M.08",
            audioCodec = null,
            fragments = listOf(MediaFragment(path = "seg1.m4s", fileSize = 512L)),
        )
        assertTrue(dashFragments.hasVideo)
        assertTrue(dashFragments.isVideoOnly)
        assertTrue(dashFragments.isAdaptiveManifest)
    }

    @Test
    fun muxedVideoStreamReportsHasVideoAndNotAudioOnly() {
        val stream = MediaStream(
            url = "https://cdn.example/video.mp4",
            headers = emptyMap(),
            extension = "mp4",
            fileSize = 13_000_000L,
            protocol = "https",
            videoCodec = "avc1.640028",
            audioCodec = "mp4a.40.5",
        )

        assertTrue(stream.hasVideo)
        assertTrue(stream.isHeAac)
        assertFalse(stream.isAudioOnly)
        assertFalse(stream.isVideoOnly)
        assertFalse(stream.isAdaptiveManifest)
    }
}
