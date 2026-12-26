package com.anas_mugally.videodownloader.domain

import java.net.URI

object UrlTools {
    private val webUrlPattern = Regex("""https?://[^\s<>\"']+""", RegexOption.IGNORE_CASE)

    fun extractHttpUrl(rawText: String): String? = extractAllHttpUrls(rawText).firstOrNull()

    fun extractAllHttpUrls(rawText: String): List<String> {
        if (rawText.isBlank()) return emptyList()
        val results = LinkedHashSet<String>()
        webUrlPattern.findAll(rawText).forEach { match ->
            var candidate = match.value.trimEnd('.', ',', '،', ';', '!', ':', '>', ']', '}')
            while (candidate.endsWith(')') && candidate.count { it == ')' } > candidate.count { it == '(' }) {
                candidate = candidate.dropLast(1)
            }
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return@forEach
            val scheme = uri.scheme?.lowercase()
            if ((scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()) {
                results.add(candidate)
            }
        }
        return results.toList()
    }

    fun isPlaylistUrl(url: String): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        val isYouTube = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
        if (!isYouTube) return false
        val path = uri.path?.lowercase().orEmpty()
        if (path.contains("/playlist")) return true
        val listParam = queryParam(uri.rawQuery, "list")
        return !listParam.isNullOrBlank() && listParam.length >= 2
    }

    fun isPurePlaylistUrl(url: String): Boolean {
        val uri = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return false
        val isYouTube = host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")
        if (!isYouTube) return false
        val path = uri.path?.lowercase().orEmpty()
        if (path.contains("/playlist")) return true
        val listParam = queryParam(uri.rawQuery, "list")
        val videoParam = queryParam(uri.rawQuery, "v")
        return !listParam.isNullOrBlank() && listParam.length >= 2 &&
            videoParam.isNullOrBlank() && !path.contains("/shorts/") && host != "youtu.be"
    }

    fun hostLabel(url: String): String {
        val host = runCatching { URI(url.trim()).host?.lowercase()?.trimEnd('.') }.getOrNull().orEmpty()
        return host.removePrefix("www.").removePrefix("m.").ifBlank { "Web" }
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
            host == "threads.net" || host.endsWith(".threads.net") || host == "threads.com" -> "Threads Video"
            host.isNotBlank() -> host.removePrefix("www.")
            else -> "Video"
        }
    }

    private fun queryParam(rawQuery: String?, name: String): String? {
        if (rawQuery.isNullOrBlank()) return null
        return rawQuery.split('&').firstNotNullOfOrNull { pair ->
            val idx = pair.indexOf('=')
            if (idx <= 0) null
            else if (pair.substring(0, idx).equals(name, ignoreCase = true)) pair.substring(idx + 1).trim()
            else null
        }
    }
}
