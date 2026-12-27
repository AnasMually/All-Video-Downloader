package com.anas_mugally.videodownloader.domain

data class DownloadTask(
    val id: String,
    val mediaId: String?,
    val sourceUrl: String,
    val title: String,
    val thumbnailUrl: String?,
    val formatId: String,
    val formatLabel: String,
    val formatHasAudio: Boolean,
    val audioTrackId: String? = null,
    val audioTrackLabel: String? = null,
    val kind: DownloadKind,
    val fileNameMode: FileNameMode,
    val audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
    val trimStartMs: Long? = null,
    val trimEndMs: Long? = null,
    val saveToVault: Boolean = false,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Int = 0,
    val downloadedBytes: Long? = null,
    val totalBytes: Long? = null,
    val speedBytesPerSecond: Long? = null,
    val etaSeconds: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val outputUri: String? = null,
    val outputMimeType: String? = null,
    val outputName: String? = null,
    val error: String? = null,
) {
    val isActive: Boolean
        get() = status == DownloadStatus.QUEUED || status == DownloadStatus.WAITING_FOR_WIFI || status == DownloadStatus.DOWNLOADING
    val canRetry: Boolean
        get() = status == DownloadStatus.FAILED || status == DownloadStatus.CANCELLED
    val hasTrimRange: Boolean
        get() = trimStartMs != null && trimEndMs != null && trimEndMs > trimStartMs
}

enum class DownloadStatus { QUEUED, WAITING_FOR_WIFI, DOWNLOADING, PAUSED, COMPLETED, FAILED, CANCELLED }
enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class FileNameMode { TITLE, TITLE_AND_ID, MEDIA_ID }
enum class AudioOutputFormat { M4A, MP3 }

data class AppSettings(
    val wifiOnly: Boolean = false,
    val dynamicColor: Boolean = true,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val outputFolder: String = DEFAULT_OUTPUT_FOLDER,
    val fileNameMode: FileNameMode = FileNameMode.TITLE_AND_ID,
    val maxConcurrentDownloads: Int = DEFAULT_CONCURRENT_DOWNLOADS,
    val maxSpeedKbps: Int = 0,
    val defaultAudioFormat: AudioOutputFormat = AudioOutputFormat.M4A,
    val vaultBiometricEnabled: Boolean = true,
    val lastSelectedKind: DownloadKind = DownloadKind.VIDEO,
    val lastQuickPresetId: String = QuickQualityPreset.P720.formatId,
    val lastVideoTargetHeight: Int? = DEFAULT_VIDEO_TARGET_HEIGHT,
) {
    companion object {
        const val DEFAULT_OUTPUT_FOLDER = "All Video Downloader"
        const val DEFAULT_CONCURRENT_DOWNLOADS = 2
        const val MIN_CONCURRENT_DOWNLOADS = 1
        const val MAX_CONCURRENT_DOWNLOADS = 3
        const val DEFAULT_VIDEO_TARGET_HEIGHT = 720
    }
}
