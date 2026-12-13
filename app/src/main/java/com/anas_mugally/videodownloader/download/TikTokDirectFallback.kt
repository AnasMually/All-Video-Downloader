package com.anas_mugally.videodownloader.download

import com.anas_mugally.videodownloader.data.MediaStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.LinkedHashMap
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Direct cookie-free TikTok fallback used when a CDN URL (such as `v16-webapp-prime.tiktok.com`)
 * rejects requests from the device IP with HTTP 403/401.
 *
 * Parses TikTok's `__UNIVERSAL_DATA_FOR_REHYDRATION__` JSON payload and selects
 * `/aweme/v1/play/` CDN URLs which serve MP4 bytes across IPs without session cookies.
 */
object TikTokDirectFallback {
    private const val MAX_REDIRECTS = 8
    internal const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val rehydrationRegex = Regex(
        """<script\b[^>]*id=["']__UNIVERSAL_DATA_FOR_REHYDRATION__["'][^>]*>(.*?)</script>""",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun isTikTokUrl(url: String): Boolean {
        val host = runCatching { URI(url.trim()).host?.lowercase()?.trimEnd('.') }.getOrNull()
            ?: return false
        return host == "tiktok.com" || host.endsWith(".tiktok.com")
    }

    internal fun parseUniversalDataJson(html: String): JSONObject? {
        val match = rehydrationRegex.find(html) ?: return null
        val rawJson = match.groupValues.getOrNull(1)?.trim()?.takeIf(String::isNotEmpty) ?: return null
        return runCatching { JSONObject(rawJson) }.getOrNull()
    }

    internal fun selectStreamFromHtml(
        html: String,
        preferredHeight: Int?,
        preferAudio: Boolean,
        userAgent: String = DEFAULT_USER_AGENT,
        cookies: Map<String, String> = emptyMap(),
    ): MediaStream? {
        val root = parseUniversalDataJson(html) ?: return null
        val item = root.optJSONObject("__DEFAULT_SCOPE__")
            ?.optJSONObject("webapp.video-detail")
            ?.optJSONObject("itemInfo")
            ?.optJSONObject("itemStruct")
            ?: return null

        val headers = buildMap {
            put("User-Agent", userAgent)
            if (cookies.isNotEmpty()) {
                put("Referer", "https://www.tiktok.com/")
                put("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
            }
        }

        if (preferAudio) {
            val musicUrl = item.optJSONObject("music")
                ?.optString("playUrl")
                ?.trim()
                ?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            if (musicUrl != null) {
                return MediaStream(
                    url = musicUrl,
                    headers = headers,
                    extension = "mp3",
                    fileSize = null,
                    protocol = "https",
                    videoCodec = null,
                    audioCodec = "mp3",
                )
            }
        }

        val video = item.optJSONObject("video") ?: return null
        val bitrateInfo = video.optJSONArray("bitrateInfo") ?: return null
        val fallbackWidth = video.optInt("width", 0).takeIf { it > 0 }
        val fallbackHeight = video.optInt("height", 0).takeIf { it > 0 }

        var bestCandidate: MediaStream? = null
        var bestScore = Long.MIN_VALUE

        for (index in 0 until bitrateInfo.length()) {
            val entry = bitrateInfo.optJSONObject(index) ?: continue
            val playAddr = entry.optJSONObject("PlayAddr") ?: continue
            val urlList = playAddr.optJSONArray("UrlList") ?: continue

            var primeUrl: String? = null
            var playRedirectUrl: String? = null
            for (uIndex in 0 until urlList.length()) {
                val candidate = urlList.optString(uIndex).trim()
                if (!candidate.startsWith("https://") && !candidate.startsWith("http://")) continue
                if (candidate.contains("/aweme/v1/play/")) {
                    if (playRedirectUrl == null) playRedirectUrl = candidate
                } else {
                    if (primeUrl == null) primeUrl = candidate
                }
            }
            val playUrl = if (cookies.isNotEmpty()) {
                primeUrl ?: playRedirectUrl
            } else {
                playRedirectUrl
            } ?: continue

            val width = playAddr.optInt("Width", 0).takeIf { it > 0 } ?: fallbackWidth
            val height = playAddr.optInt("Height", 0).takeIf { it > 0 } ?: fallbackHeight
            val shortEdge = when {
                width != null && height != null -> minOf(width, height)
                else -> height ?: width ?: 0
            }
            val dataSize = playAddr.optLong("DataSize", -1L).takeIf { it > 0L }
            val bitrate = entry.optLong("Bitrate", 0L).coerceAtLeast(0L)
            val codecType = entry.optString("CodecType").lowercase()
            val isHevc = codecType.contains("265") || codecType.contains("hevc") || codecType.contains("bytevc1") || codecType.contains("hvc")
            val vcodec = if (isHevc) "h265" else "h264"

            var score = 0L
            if (preferredHeight != null && preferredHeight > 0 && shortEdge > 0) {
                score -= abs(shortEdge - preferredHeight).toLong() * 100_000L
            } else {
                score += shortEdge.toLong() * 100_000L
            }
            if (!isHevc) score += 50_000_000L
            score += (bitrate / 1_000L)

            if (score > bestScore) {
                bestScore = score
                bestCandidate = MediaStream(
                    url = playUrl,
                    headers = headers,
                    extension = "mp4",
                    fileSize = dataSize,
                    protocol = "https",
                    videoCodec = vcodec,
                    audioCodec = "aac",
                )
            }
        }

        return bestCandidate
    }

    suspend fun resolveDirectStream(
        pageUrl: String,
        preferredHeight: Int? = null,
        preferAudio: Boolean = false,
    ): MediaStream? = withContext(Dispatchers.IO) {
        if (!isTikTokUrl(pageUrl)) return@withContext null

        val cookies = LinkedHashMap<String, String>()
        var currentUrl = pageUrl.trim()

        repeat(MAX_REDIRECTS + 1) {
            val connection = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = false
                connectTimeout = 12_000
                readTimeout = 20_000
                useCaches = false
                setRequestProperty("User-Agent", DEFAULT_USER_AGENT)
                setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                setRequestProperty("Accept-Language", "en-US,en;q=0.9")
                setRequestProperty("Accept-Encoding", "gzip")
                if (cookies.isNotEmpty()) {
                    val cookieHeader = cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
                    setRequestProperty("Cookie", cookieHeader)
                }
            }

            try {
                val code = connection.responseCode
                collectCookies(connection, cookies)

                if (code in 300..399) {
                    val location = connection.getHeaderField("Location")?.trim()?.takeIf(String::isNotEmpty)
                        ?: return@withContext null
                    currentUrl = URL(URL(currentUrl), location).toString()
                    return@repeat
                }

                if (code !in 200..299) {
                    return@withContext null
                }

                val stream = if (connection.contentEncoding.equals("gzip", ignoreCase = true)) {
                    GZIPInputStream(connection.inputStream)
                } else {
                    connection.inputStream
                }
                val html = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                return@withContext selectStreamFromHtml(html, preferredHeight, preferAudio, cookies = cookies)
            } finally {
                connection.disconnect()
            }
        }

        null
    }

    private fun collectCookies(connection: HttpURLConnection, jar: MutableMap<String, String>) {
        val headerFields = connection.headerFields ?: return
        for ((name, values) in headerFields) {
            if (!name.equals("Set-Cookie", ignoreCase = true) || values == null) continue
            for (rawCookie in values) {
                val pair = rawCookie.substringBefore(';').trim()
                val eqIndex = pair.indexOf('=')
                if (eqIndex > 0) {
                    val key = pair.substring(0, eqIndex).trim()
                    val value = pair.substring(eqIndex + 1).trim()
                    if (key.isNotEmpty()) jar[key] = value
                }
            }
        }
    }
}
