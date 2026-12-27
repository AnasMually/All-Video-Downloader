package com.anas_mugally.videodownloader.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class QuickQualityMatcherTest {
    private fun video(id: String, label: String, w: Int? = null, h: Int? = null, fps: Int? = 30, size: Long? = null, merge: Boolean = true) =
        MediaFormat(
            formatId = id,
            label = label,
            extension = "mp4",
            height = h,
            width = w,
            framesPerSecond = fps,
            audioBitrateKbps = null,
            fileSize = size,
            hasVideo = true,
            hasAudio = !merge,
            requiresMerge = merge,
        )

    private fun audio(id: String, bitrate: Int, size: Long? = null) = MediaFormat(
        formatId = id,
        label = "$bitrate kbps",
        extension = "m4a",
        height = null,
        width = null,
        framesPerSecond = null,
        audioBitrateKbps = bitrate,
        fileSize = size,
        hasVideo = false,
        hasAudio = true,
    )

    @Test
    fun matchesExactTierAndBestAndAudio() {
        val formats = listOf(
            video("2160", "4K", 3840, 2160, 60),
            video("1080", "1080p", 1920, 1080, 30),
            video("720", "720p", 1280, 720, 30, merge = false),
            video("360", "360p", 640, 360, 30, merge = false),
            audio("a128", 128),
            audio("a192", 192),
        )
        assertEquals("720", QuickQualityMatcher.match(formats, DownloadKind.VIDEO, 720)?.formatId)
        assertEquals("2160", QuickQualityMatcher.match(formats, DownloadKind.VIDEO, null)?.formatId)
        assertEquals("a192", QuickQualityMatcher.match(formats, DownloadKind.AUDIO, null)?.formatId)
    }

    @Test
    fun roundsPerceptuallyToClosestLogicalQuality() {
        // 480p on {540p, 360p} -> 540p (540/480=1.125 weighted vs 480/360=1.333)
        val ttLike = listOf(video("540", "540p", 576, 1024), video("360", "360p", 360, 640))
        assertEquals("540", QuickQualityMatcher.match(ttLike, DownloadKind.VIDEO, 480)?.formatId)

        // 720p on {1080p, 540p} -> 540p (avoids big jump up to 1080p)
        val f1 = listOf(video("1080", "1080p"), video("540", "540p"))
        assertEquals("540", QuickQualityMatcher.match(f1, DownloadKind.VIDEO, 720)?.formatId)

        // 720p on {1080p, 360p} -> 1080p (360p is too far down)
        val f2 = listOf(video("1080", "1080p"), video("360", "360p"))
        assertEquals("1080", QuickQualityMatcher.match(f2, DownloadKind.VIDEO, 720)?.formatId)

        // 1080p on {1440p, 720p} -> 720p (moderate safe step down)
        val f3 = listOf(video("1440", "2K"), video("720", "720p"))
        assertEquals("720", QuickQualityMatcher.match(f3, DownloadKind.VIDEO, 1080)?.formatId)

        // 1080p on {720p, 540p} -> 720p
        val f4 = listOf(video("720", "720p"), video("540", "540p"))
        assertEquals("720", QuickQualityMatcher.match(f4, DownloadKind.VIDEO, 1080)?.formatId)

        // 360p on {540p, 720p} -> 540p
        val f5 = listOf(video("540", "540p"), video("720", "720p"))
        assertEquals("540", QuickQualityMatcher.match(f5, DownloadKind.VIDEO, 360)?.formatId)
    }

    @Test
    fun handlesLabelOnlyHdAndSd() {
        val fbLegacy = listOf(video("hd", "HD"), video("sd", "SD"))
        assertEquals("hd", QuickQualityMatcher.match(fbLegacy, DownloadKind.VIDEO, 1080)?.formatId)
        assertEquals("sd", QuickQualityMatcher.match(fbLegacy, DownloadKind.VIDEO, 360)?.formatId)
    }

    @Test
    fun mapsTargetHeightsToVideoPresets() {
        assertEquals(QuickQualityPreset.BEST, QuickQualityMatcher.videoPresetForTargetHeight(null))
        assertEquals(QuickQualityPreset.BEST, QuickQualityMatcher.videoPresetForTargetHeight(2160))
        assertEquals(QuickQualityPreset.BEST, QuickQualityMatcher.videoPresetForTargetHeight(1440))
        assertEquals(QuickQualityPreset.P1080, QuickQualityMatcher.videoPresetForTargetHeight(1080))
        assertEquals(QuickQualityPreset.P720, QuickQualityMatcher.videoPresetForTargetHeight(720))
        assertEquals(QuickQualityPreset.P480, QuickQualityMatcher.videoPresetForTargetHeight(480))
        assertEquals(QuickQualityPreset.P360, QuickQualityMatcher.videoPresetForTargetHeight(360))
        assertEquals(QuickQualityPreset.P360, QuickQualityMatcher.videoPresetForTargetHeight(240))
    }
}
