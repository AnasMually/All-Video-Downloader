package com.anas_mugally.videodownloader.data

import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.DownloadStatus
import com.anas_mugally.videodownloader.domain.DownloadTask
import com.anas_mugally.videodownloader.domain.FileNameMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskJsonCodecTest {
    @Test
    fun roundTripPreservesDownloadTask() {
        val original = DownloadTask(
            id = "download-1",
            mediaId = "media-1",
            sourceUrl = "https://example.com/video",
            title = "A title with العربية",
            thumbnailUrl = "https://example.com/thumb.jpg",
            formatId = "137",
            formatLabel = "1080p",
            formatHasAudio = false,
            kind = DownloadKind.VIDEO,
            fileNameMode = FileNameMode.TITLE_AND_ID,
            status = DownloadStatus.COMPLETED,
            progress = 100,
            downloadedBytes = 8_000_000L,
            totalBytes = 8_000_000L,
            speedBytesPerSecond = 2_000_000L,
            etaSeconds = 0L,
            createdAt = 10L,
            updatedAt = 20L,
            outputUri = "vault://secret-id",
            outputMimeType = "video/mp4",
            outputName = "video.mp4",
            error = null,
            audioOutputFormat = AudioOutputFormat.MP3,
            trimStartMs = 5_000L,
            trimEndMs = 45_000L,
            saveToVault = true,
        )

        val decoded = TaskJsonCodec.decode(TaskJsonCodec.encode(listOf(original)))
        assertEquals(listOf(original), decoded)
        assertTrue(decoded.first().hasTrimRange)
    }

    @Test
    fun legacyTaskJsonDefaultsNewFieldsSafely() {
        val legacyJson = """
            [{"id":"old-1","sourceUrl":"https://example.com/v","title":"Old","formatId":"18","formatLabel":"360p","formatHasAudio":true,"kind":"VIDEO","fileNameMode":"TITLE","status":"COMPLETED","progress":100,"createdAt":1,"updatedAt":2}]
        """.trimIndent()
        val decoded = TaskJsonCodec.decode(legacyJson)
        assertEquals(1, decoded.size)
        val task = decoded.first()
        assertEquals(AudioOutputFormat.M4A, task.audioOutputFormat)
        assertNull(task.trimStartMs)
        assertNull(task.trimEndMs)
        assertFalse(task.saveToVault)
        assertFalse(task.hasTrimRange)
    }

    @Test
    fun malformedStorageDoesNotCrashStartup() {
        assertEquals(emptyList<DownloadTask>(), TaskJsonCodec.decode("{not-json"))
    }
}
