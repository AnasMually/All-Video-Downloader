package com.anas_mugally.videodownloader.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlToolsTest {
    @Test
    fun extractsUrlFromSharedSentence() {
        assertEquals(
            "https://www.youtube.com/watch?v=abc123",
            UrlTools.extractHttpUrl("Watch this: https://www.youtube.com/watch?v=abc123"),
        )
    }

    @Test
    fun removesTrailingSentencePunctuation() {
        assertEquals(
            "https://example.com/video",
            UrlTools.extractHttpUrl("https://example.com/video,"),
        )
        assertEquals(
            "https://youtu.be/abc123",
            UrlTools.extractHttpUrl("(شاهد https://youtu.be/abc123)، رائع!"),
        )
    }

    @Test
    fun extractsMultipleUniqueHttpUrlsFromNoisyText() {
        val raw = """
            شاهد الفيديو الأول: https://www.youtube.com/watch?v=aaa111،
            والثاني (https://vt.tiktok.com/ZSGhoSLtb/)!
            رابط مكرر: https://www.youtube.com/watch?v=aaa111.
            ورابط ثالث: https://x.com/antigravity/status/2123476398601908551;
            ملف محلي غير صالح: file:///sdcard/test.mp4
        """.trimIndent()
        assertEquals(
            listOf(
                "https://www.youtube.com/watch?v=aaa111",
                "https://vt.tiktok.com/ZSGhoSLtb/",
                "https://x.com/antigravity/status/2123476398601908551",
            ),
            UrlTools.extractAllHttpUrls(raw),
        )
    }

    @Test
    fun detectsPlaylistAndPurePlaylistUrls() {
        val purePlaylist = "https://www.youtube.com/playlist?list=PL1234567890"
        val watchWithList = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=PL1234567890"
        val singleVideo = "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
        val nonYoutube = "https://example.com/playlist?list=PL1234567890"

        assertTrue(UrlTools.isPlaylistUrl(purePlaylist))
        assertTrue(UrlTools.isPurePlaylistUrl(purePlaylist))

        assertTrue(UrlTools.isPlaylistUrl(watchWithList))
        assertFalse(UrlTools.isPurePlaylistUrl(watchWithList))

        assertFalse(UrlTools.isPlaylistUrl(singleVideo))
        assertFalse(UrlTools.isPurePlaylistUrl(singleVideo))

        assertFalse(UrlTools.isPlaylistUrl(nonYoutube))
        assertFalse(UrlTools.isPurePlaylistUrl(nonYoutube))
    }

    @Test
    fun rejectsNonWebSchemesAndMissingHosts() {
        assertNull(UrlTools.extractHttpUrl("file:///sdcard/video.mp4"))
        assertNull(UrlTools.extractHttpUrl("https:///missing-host"))
        assertNull(UrlTools.extractHttpUrl("not a link"))
        assertEquals(emptyList<String>(), UrlTools.extractAllHttpUrls("no links here"))
    }
}

