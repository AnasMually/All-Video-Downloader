package com.anas_mugally.videodownloader.domain

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

enum class QuickQualityPreset(
    val formatId: String,
    val targetHeight: Int?,
    val kind: DownloadKind,
    val defaultLabel: String,
) {
    BEST("auto:best", null, DownloadKind.VIDEO, "Best"),
    P1080("auto:1080p", 1080, DownloadKind.VIDEO, "1080p"),
    P720("auto:720p", 720, DownloadKind.VIDEO, "720p"),
    P480("auto:480p", 480, DownloadKind.VIDEO, "480p"),
    P360("auto:360p", 360, DownloadKind.VIDEO, "360p"),
    AUDIO_BEST("auto:audio", null, DownloadKind.AUDIO, "Audio"),
}

object QuickQualityMatcher {
    private val heightLabelRegex = Regex("""(\d{3,4})p""", RegexOption.IGNORE_CASE)

    fun isAutoFormatId(formatId: String): Boolean = formatId.startsWith("auto:")

    fun presetFromFormatId(formatId: String): QuickQualityPreset? =
        QuickQualityPreset.entries.firstOrNull { it.formatId == formatId }

    fun videoPresetForTargetHeight(targetHeight: Int?): QuickQualityPreset = when {
        targetHeight == null || targetHeight <= 0 -> QuickQualityPreset.BEST
        targetHeight >= 1440 -> QuickQualityPreset.BEST
        targetHeight >= 900 -> QuickQualityPreset.P1080
        targetHeight >= 600 -> QuickQualityPreset.P720
        targetHeight >= 420 -> QuickQualityPreset.P480
        else -> QuickQualityPreset.P360
    }

    fun effectiveTier(format: MediaFormat): Int? {
        val label = format.label.trim()
        when {
            label.contains("4K", ignoreCase = true) || label.contains("2160", ignoreCase = true) -> return 2160
            label.contains("2K", ignoreCase = true) || label.contains("1440", ignoreCase = true) -> return 1440
        }
        heightLabelRegex.find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { parsed ->
            if (parsed > 0) return parsed
        }
        val w = format.width?.takeIf { it > 0 }
        val h = format.height?.takeIf { it > 0 }
        return if (w != null && h != null) min(w, h) else h
    }

    /**
     * Picks the exact requested quality if present, otherwise rounds to the closest
     * logical tier using asymmetric log-ratio perceptual distance (mildly preferring
     * the closest lower/similar tier over a massive jump upward).
     */
    fun match(
        formats: List<MediaFormat>,
        kind: DownloadKind,
        targetHeight: Int?,
    ): MediaFormat? {
        if (formats.isEmpty()) return null

        if (kind == DownloadKind.AUDIO) {
            val audioOnly = formats.filter { it.hasAudio && !it.hasVideo }
            return audioOnly.maxWithOrNull(
                compareBy<MediaFormat>(
                    { it.audioBitrateKbps ?: 0 },
                    { it.fileSize ?: 0L },
                ),
            ) ?: formats.firstOrNull(MediaFormat::hasAudio)
        }

        val videos = formats.filter(MediaFormat::hasVideo)
        if (videos.isEmpty()) return null

        if (targetHeight == null || targetHeight <= 0) {
            return videos.maxWithOrNull(
                compareBy<MediaFormat>(
                    { effectiveTier(it) ?: 0 },
                    { it.framesPerSecond ?: 0 },
                    { if (it.extension.equals("mp4", ignoreCase = true)) 1 else 0 },
                    { if (it.hasAudio) 1 else 0 },
                    { it.fileSize ?: 0L },
                ),
            )
        }

        val tiered = videos.mapNotNull { fmt -> effectiveTier(fmt)?.let { fmt to it } }
        if (tiered.isEmpty()) {
            val preferredLabel = if (targetHeight >= 720) "hd" else if (targetHeight <= 480) "sd" else ""
            if (preferredLabel.isNotEmpty()) {
                videos.firstOrNull { it.label.contains(preferredLabel, ignoreCase = true) }?.let { return it }
            }
            return videos.first()
        }

        val exactMatches = tiered.filter { it.second == targetHeight }.map { it.first }
        if (exactMatches.isNotEmpty()) {
            return exactMatches.maxWithOrNull(
                compareBy<MediaFormat>(
                    { if (it.hasAudio && !it.requiresMerge) 1 else 0 },
                    { it.framesPerSecond ?: 0 },
                    { if (it.extension.equals("mp4", ignoreCase = true)) 1 else 0 },
                    { it.fileSize ?: 0L },
                ),
            )
        }

        return tiered.minWithOrNull(
            compareBy<Pair<MediaFormat, Int>>(
                { (_, tier) ->
                    val ratio = max(tier, targetHeight).toDouble() / min(tier, targetHeight).toDouble()
                    val weight = if (tier > targetHeight) 1.45 else 1.0
                    ln(ratio) * weight
                },
                { (fmt, _) -> -(fmt.framesPerSecond ?: 0) },
                { (fmt, _) -> if (fmt.extension.equals("mp4", ignoreCase = true)) 0 else 1 },
                { (fmt, _) -> if (fmt.hasAudio) 0 else 1 },
            ),
        )?.first
    }
}
