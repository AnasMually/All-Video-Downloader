package com.anas_mugally.videodownloader.domain

import java.net.URI

object UrlTools {
    private val webUrlPattern = Regex("""https?://[^\s<>\"']+""", RegexOption.IGNORE_CASE)

    fun extractHttpUrl(rawText: String): String? {
        val candidate = webUrlPattern.find(rawText.trim())?.value
            ?.trimEnd('.', ',', '،', ';')
            ?: return null
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        return candidate.takeIf {
            (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
        }
    }

    fun quickTitleFromUrl(url: String): String {
        val host = runCatching { URI(url.trim()).host?.lowercase()?.trimEnd('.') }.getOrNull().orEmpty()
        return when {
            host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com") -> "YouTube Video"
            host == "facebook.com" || host.endsWith(".facebook.com") || host == "fb.watch" -> "Facebook Video"
            host == "instagram.com" || host.endsWith(".instagram.com") -> "Instagram Video"
            host == "tiktok.com" || host.endsWith(".tiktok.com") -> "TikTok Video"
            host == "x.com" || host.endsWith(".x.com") || host == "twitter.com" || host.endsWith(".twitter.com") -> "X Video"
            host == "vimeo.com" || host.endsWith(".vimeo.com") -> "Vimeo Video"
            host == "reddit.com" || host.endsWith(".reddit.com") || host == "redd.it" -> "Reddit Video"
            host == "dailymotion.com" || host.endsWith(".dailymotion.com") -> "Dailymotion Video"
            host == "twitch.tv" || host.endsWith(".twitch.tv") -> "Twitch Video"
            host == "pinterest.com" || host.endsWith(".pinterest.com") -> "Pinterest Video"
            host == "soundcloud.com" || host.endsWith(".soundcloud.com") -> "SoundCloud Audio"
            host == "bsky.app" || host.endsWith(".bsky.app") -> "Bluesky Video"
            host.isNotBlank() -> host.removePrefix("www.")
            else -> "Video"
        }
    }
}
