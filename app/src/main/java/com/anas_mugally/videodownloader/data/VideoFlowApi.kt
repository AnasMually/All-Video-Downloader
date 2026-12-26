package com.anas_mugally.videodownloader.data

import com.anas_mugally.videodownloader.BuildConfig
import com.anas_mugally.videodownloader.domain.AudioTrack
import com.anas_mugally.videodownloader.domain.MediaFormat
import com.anas_mugally.videodownloader.domain.MediaInfo
import com.anas_mugally.videodownloader.domain.PlaylistInfo
import com.anas_mugally.videodownloader.domain.PlaylistItem
import com.anas_mugally.videodownloader.domain.SubtitleTrack
import com.anas_mugally.videodownloader.domain.UrlTools
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class EngineState(
    val initializing: Boolean = false,
    val ready: Boolean = false,
    val version: String? = null,
    val error: String? = null,
)

data class MediaFragment(
    val url: String? = null,
    val path: String? = null,
    val fileSize: Long? = null,
    val durationSeconds: Double? = null,
)

data class MediaStream(
    val url: String,
    val headers: Map<String, String>,
    val extension: String,
    val fileSize: Long?,
    val protocol: String = "",
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val fragmentBaseUrl: String? = null,
    val fragments: List<MediaFragment> = emptyList(),
) {
    val isHeAac: Boolean
        get() {
            val normalizedAudioCodec = audioCodec?.lowercase().orEmpty()
            return normalizedAudioCodec.contains("mp4a.40.5") ||
                normalizedAudioCodec.contains("mp4a.40.29")
        }

    val hasVideo: Boolean
        get() = !videoCodec.isNullOrBlank() && !videoCodec.equals("none", ignoreCase = true)

    val isAdaptiveManifest: Boolean
        get() {
            val normalizedProtocol = protocol.lowercase()
            return fragments.isNotEmpty() ||
                normalizedProtocol.contains("m3u8") ||
                normalizedProtocol.contains("dash") ||
                normalizedProtocol.contains("segments") ||
                url.substringBefore('?').lowercase().let { it.endsWith(".m3u8") || it.endsWith(".mpd") }
        }

    val isVideoOnly: Boolean
        get() = hasVideo && (audioCodec.isNullOrBlank() || audioCodec.equals("none", ignoreCase = true))

    val isAudioOnly: Boolean
        get() = !hasVideo && !audioCodec.isNullOrBlank() && !audioCodec.equals("none", ignoreCase = true)
}

data class ResolvedDownload(
    val id: String,
    val label: String,
    val kind: String,
    val requiresMerge: Boolean,
    val extension: String,
    val fileSize: Long?,
    val stream: MediaStream?,
    val video: MediaStream?,
    val audio: MediaStream?,
)

data class ResolvedSubtitle(
    val id: String,
    val label: String,
    val language: String?,
    val extension: String,
    val automatic: Boolean,
    val stream: MediaStream,
)

data class ServerDownloadJob(
    val jobId: String,
    val token: String,
    val status: String,
    val stage: String,
    val progress: Int,
    val downloadUrl: String?,
    val fileSize: Long?,
    val extension: String?,
    val error: String?,
)

class ApiException(val code: String) : IllegalStateException(code)

class VideoFlowApi {
    private data class CachedMedia(val media: MediaInfo, val cachedAtMs: Long)
    private data class CachedResolution(val resolved: ResolvedDownload, val cachedAtMs: Long)
    private data class CachedPlaylist(val playlist: PlaylistInfo, val cachedAtMs: Long)

    private val _state = MutableStateFlow(EngineState())
    val state = _state.asStateFlow()
    private val extractCache = ConcurrentHashMap<String, CachedMedia>()
    private val resolvedCache = ConcurrentHashMap<String, CachedResolution>()
    private val playlistCache = ConcurrentHashMap<String, CachedPlaylist>()

    suspend fun refreshHealth() {
        _state.value = EngineState(initializing = true)
        runCatching {
            withContext(Dispatchers.IO) {
                val root = requestJson("health.php", method = "GET")
                val ytDlp = root.optJSONObject("tools")?.optJSONObject("yt_dlp")
                val ready = root.optBoolean("ok", false) && ytDlp?.optBoolean("ok", false) == true
                EngineState(
                    ready = ready,
                    version = ytDlp?.optString("version")?.takeIf(String::isNotBlank),
                    error = if (ready) null else "api_unavailable",
                )
            }
        }.onSuccess { _state.value = it }
            .onFailure { error -> _state.value = EngineState(error = error.message ?: "api_unavailable") }
    }

    suspend fun extract(
        rawUrl: String,
        cookiesNetscape: String? = null,
        forceRefresh: Boolean = false,
    ): MediaInfo = withContext(Dispatchers.IO) {
        val url = UrlTools.extractHttpUrl(rawUrl) ?: throw IllegalArgumentException("Invalid web link")
        val cookieHash = cookieFingerprint(cookiesNetscape)
        val cacheKey = "$url|$cookieHash"
        if (!forceRefresh) {
            val cached = extractCache[cacheKey]
            if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs) <= CACHE_TTL_MS) {
                return@withContext cached.media
            }
        }
        val body = JSONObject()
            .put("url", url)
            .put("adaptive_client", true)
        if (!cookiesNetscape.isNullOrBlank()) body.put("cookies", cookiesNetscape)
        if (forceRefresh) body.put("force_refresh", true)
        val root = requestJson("extract.php", body = body)
        val media = parseMediaInfo(url, root, cookieHash)
        extractCache[cacheKey] = CachedMedia(media, System.currentTimeMillis())
        media
    }

    suspend fun extractPlaylist(
        rawUrl: String,
        cookiesNetscape: String? = null,
        limit: Int = 50,
        forceRefresh: Boolean = false,
    ): PlaylistInfo = withContext(Dispatchers.IO) {
        val url = UrlTools.extractHttpUrl(rawUrl) ?: throw IllegalArgumentException("Invalid web link")
        val safeLimit = limit.coerceIn(1, 100)
        val cookieHash = cookieFingerprint(cookiesNetscape)
        val cacheKey = "$url|$safeLimit|$cookieHash"
        if (!forceRefresh) {
            val cached = playlistCache[cacheKey]
            if (cached != null && (System.currentTimeMillis() - cached.cachedAtMs) <= CACHE_TTL_MS) {
                return@withContext cached.playlist
            }
        }
        val body = JSONObject()
            .put("url", url)
            .put("limit", safeLimit)
        if (!cookiesNetscape.isNullOrBlank()) body.put("cookies", cookiesNetscape)
        if (forceRefresh) body.put("force_refresh", true)
        val root = requestJson("playlist.php", body = body)
        val playlist = parsePlaylistInfo(url, root)
        playlistCache[cacheKey] = CachedPlaylist(playlist, System.currentTimeMillis())
        playlist
    }

    internal fun parsePlaylistInfo(url: String, root: JSONObject): PlaylistInfo {
        val pl = root.getJSONObject("playlist")
        val itemsArray = pl.optJSONArray("items")
        val items = buildList {
            if (itemsArray != null) {
                for (i in 0 until itemsArray.length()) {
                    val obj = itemsArray.optJSONObject(i) ?: continue
                    val itemUrl = obj.optString("url").takeIf(String::isNotBlank) ?: continue
                    val id = obj.optString("id").ifBlank { "item_${i + 1}" }
                    add(
                        PlaylistItem(
                            index = obj.optInt("index", i + 1),
                            id = id,
                            title = obj.optString("title").ifBlank { "Video ${i + 1}" },
                            url = itemUrl,
                            durationSeconds = obj.optLong("duration", 0L).takeIf { it > 0L },
                            thumbnailUrl = obj.optString("thumbnail").takeIf(String::isNotBlank),
                            uploader = obj.optString("uploader").takeIf(String::isNotBlank),
                        ),
                    )
                }
            }
        }
        check(items.isNotEmpty()) { "playlist_empty" }
        return PlaylistInfo(
            id = pl.optString("id"),
            title = pl.optString("title").ifBlank { "Playlist" },
            uploader = pl.optString("uploader").takeIf(String::isNotBlank),
            webpageUrl = pl.optString("webpage_url").ifBlank { url },
            totalCount = pl.optInt("total_count", items.size).coerceAtLeast(items.size),
            items = items,
        )
    }

    fun getCachedResolution(
        sourceUrl: String,
        downloadId: String,
        cookiesNetscape: String? = null,
    ): ResolvedDownload? {
        if (downloadId.contains("@@")) return null
        val url = UrlTools.extractHttpUrl(sourceUrl) ?: sourceUrl.trim()
        val key = "$url|$downloadId|${cookieFingerprint(cookiesNetscape)}"
        val entry = resolvedCache[key] ?: return null
        if ((System.currentTimeMillis() - entry.cachedAtMs) > CACHE_TTL_MS) {
            resolvedCache.remove(key)
            return null
        }
        return entry.resolved
    }

    internal fun parseMediaInfo(url: String, root: JSONObject, cookieHash: String = "anon"): MediaInfo {
        val video = root.getJSONObject("video")
        val downloads = video.optJSONArray("downloads")
        val now = System.currentTimeMillis()
        val formats = buildList {
            if (downloads != null) {
                for (index in 0 until downloads.length()) {
                    val item = downloads.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf(String::isNotBlank) ?: continue
                    val kind = item.optString("kind")
                    val requiresMerge = item.optBoolean("requires_merge", false)
                    val audioBitrate = item.optDouble("audio_bitrate_kbps", 0.0).takeIf { it > 0 }?.toInt()
                        ?: item.optDouble("bitrate_kbps", 0.0).takeIf { kind == "audio" && it > 0 }?.toInt()
                    runCatching { parseDownload(item) }.getOrNull()?.let { parsed ->
                        val hasDirectMedia = (parsed.requiresMerge && parsed.video != null && parsed.audio != null) ||
                            (!parsed.requiresMerge && parsed.stream != null)
                        val needsAdaptiveSwap = item.has("adaptive_stream")
                        val needsFragments = listOfNotNull(parsed.stream, parsed.video, parsed.audio).any {
                            it.isAdaptiveManifest && it.fragments.isEmpty()
                        }
                        if (hasDirectMedia && !needsAdaptiveSwap && !needsFragments) {
                            resolvedCache["$url|$id|$cookieHash"] = CachedResolution(parsed, now)
                        }
                    }
                    add(
                        MediaFormat(
                            formatId = id,
                            label = item.optString("label", id),
                            extension = item.optString("ext", if (kind == "audio") "m4a" else "mp4"),
                            height = item.optInt("height", 0).takeIf { it > 0 },
                            width = item.optInt("width", 0).takeIf { it > 0 },
                            framesPerSecond = item.optDouble("fps", 0.0).takeIf { it > 0 }?.toInt(),
                            audioBitrateKbps = audioBitrate,
                            fileSize = item.optLong("filesize", -1L).takeIf { it > 0L },
                            hasVideo = kind != "audio",
                            hasAudio = kind == "audio" || (kind != "video_only" && !requiresMerge),
                            requiresMerge = requiresMerge,
                        ),
                    )
                }
            }
        }
        check(formats.isNotEmpty()) { "No downloadable formats were returned by the API" }

        val audioTracks = buildList {
            val array = video.optJSONArray("audio_tracks")
            if (array != null) {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf(String::isNotBlank) ?: continue
                    add(
                        AudioTrack(
                            id = id,
                            label = item.optString("label", item.optString("language", "Audio")),
                            language = item.optString("language").takeIf(String::isNotBlank),
                            isOriginal = item.optBoolean("is_original", false),
                            isDefault = item.optBoolean("is_default", false),
                            extension = item.optString("ext", "m4a"),
                            bitrateKbps = item.optDouble("bitrate_kbps", 0.0).takeIf { it > 0 }?.toInt(),
                            fileSize = item.optLong("filesize", -1L).takeIf { it > 0L },
                        ),
                    )
                }
            }
        }

        val subtitles = buildList {
            val array = video.optJSONArray("subtitles")
            if (array != null) {
                for (index in 0 until array.length()) {
                    val item = array.optJSONObject(index) ?: continue
                    val id = item.optString("id").takeIf(String::isNotBlank) ?: continue
                    add(
                        SubtitleTrack(
                            id = id,
                            label = item.optString("label", item.optString("language", "Subtitle")),
                            language = item.optString("language").takeIf(String::isNotBlank),
                            extension = item.optString("ext", "vtt"),
                            automatic = item.optBoolean("automatic", false),
                        ),
                    )
                }
            }
        }

        return MediaInfo(
            id = video.optString("id").takeIf(String::isNotBlank),
            sourceUrl = url,
            title = video.optString("title", "Media"),
            thumbnailUrl = video.optString("thumbnail").takeIf(String::isNotBlank),
            durationSeconds = video.optLong("duration", 0L).takeIf { it > 0L },
            extractor = root.optString("platform", video.optString("extractor")),
            formats = formats,
            audioTracks = audioTracks,
            defaultAudioTrackId = video.optString("default_audio_track_id").takeIf(String::isNotBlank),
            subtitles = subtitles,
        )
    }

    suspend fun resolve(
        sourceUrl: String,
        downloadId: String,
        audioTrackId: String? = null,
        cookiesNetscape: String? = null,
        forceRefresh: Boolean = false,
    ): ResolvedDownload = withContext(Dispatchers.IO) {
        val encoded = downloadId.split("@@", limit = 2)
        val actualDownloadId = encoded.first()
        val actualAudioTrackId = audioTrackId?.takeIf(String::isNotBlank)
            ?: encoded.getOrNull(1)?.takeIf(String::isNotBlank)
        val body = JSONObject()
            .put("url", sourceUrl)
            .put("download_id", actualDownloadId)
            .put("adaptive_client", true)
        if (actualAudioTrackId != null) body.put("audio_track_id", actualAudioTrackId)
        if (!cookiesNetscape.isNullOrBlank()) body.put("cookies", cookiesNetscape)
        if (forceRefresh) body.put("force_refresh", true)
        val root = requestJson("resolve.php", body = body)
        parseDownload(root.getJSONObject("download"))
    }

    suspend fun resolveSubtitle(sourceUrl: String, subtitleId: String): ResolvedSubtitle = withContext(Dispatchers.IO) {
        val root = requestJson(
            "subtitle.php",
            body = JSONObject().put("url", sourceUrl).put("subtitle_id", subtitleId),
        )
        val item = root.getJSONObject("subtitle")
        val stream = item.optJSONObject("stream")?.let(::parseStream)
            ?: throw ApiException("subtitle_stream_missing")
        ResolvedSubtitle(
            id = item.optString("id"),
            label = item.optString("label"),
            language = item.optString("language").takeIf(String::isNotBlank),
            extension = item.optString("ext", stream.extension.ifBlank { "vtt" }),
            automatic = item.optBoolean("automatic", false),
            stream = stream,
        )
    }

    suspend fun startServerDownload(
        sourceUrl: String,
        downloadId: String,
        title: String? = null,
        cookiesNetscape: String? = null,
    ): ServerDownloadJob = withContext(Dispatchers.IO) {
        val encoded = downloadId.split("@@", limit = 2)
        val actualDownloadId = encoded.first()
        val actualAudioTrackId = encoded.getOrNull(1)?.takeIf(String::isNotBlank)
        val body = JSONObject()
            .put("url", sourceUrl)
            .put("download_id", actualDownloadId)
        if (actualAudioTrackId != null) body.put("audio_track_id", actualAudioTrackId)
        if (!title.isNullOrBlank()) body.put("title", title)
        if (!cookiesNetscape.isNullOrBlank()) body.put("cookies", cookiesNetscape)
        val root = requestJson("web-download.php", body = body)
        parseServerDownloadJob(root)
    }

    suspend fun pollServerDownload(jobId: String, token: String): ServerDownloadJob = withContext(Dispatchers.IO) {
        val query = "web-download.php?action=status" +
            "&job=${URLEncoder.encode(jobId, Charsets.UTF_8.name())}" +
            "&token=${URLEncoder.encode(token, Charsets.UTF_8.name())}"
        val root = requestJson(query, method = "GET")
        parseServerDownloadJob(root, jobIdFallback = jobId, tokenFallback = token)
    }

    fun serverApiHeaders(): Map<String, String> =
        if (BuildConfig.VIDEOFLOW_API_KEY.isNotBlank()) {
            mapOf("X-API-Key" to BuildConfig.VIDEOFLOW_API_KEY)
        } else {
            emptyMap()
        }

    internal fun parseServerDownloadJob(
        root: JSONObject,
        jobIdFallback: String = "",
        tokenFallback: String = "",
        baseUrl: String = BuildConfig.VIDEOFLOW_API_BASE_URL,
    ): ServerDownloadJob {
        val jobId = root.optString("job_id").ifBlank { jobIdFallback }
        val token = root.optString("token").ifBlank { tokenFallback }
        val status = root.optString("status", "queued")
        val downloadUrl = if (status == "ready" && jobId.isNotBlank() && token.isNotBlank()) {
            "${baseUrl.trimEnd('/')}/web-download.php?action=file" +
                "&job=${URLEncoder.encode(jobId, Charsets.UTF_8.name())}" +
                "&token=${URLEncoder.encode(token, Charsets.UTF_8.name())}"
        } else {
            null
        }
        return ServerDownloadJob(
            jobId = jobId,
            token = token,
            status = status,
            stage = root.optString("stage", status),
            progress = root.optInt("progress", 0).coerceIn(0, 100),
            downloadUrl = downloadUrl,
            fileSize = root.optLong("filesize", -1L).takeIf { it > 0L },
            extension = root.optString("ext").takeIf(String::isNotBlank),
            error = root.optString("error").takeIf(String::isNotBlank),
        )
    }

    private fun parseDownload(item: JSONObject): ResolvedDownload = ResolvedDownload(
        id = item.optString("id"),
        label = item.optString("label"),
        kind = item.optString("kind"),
        requiresMerge = item.optBoolean("requires_merge", false),
        extension = item.optString("ext", "mp4"),
        fileSize = item.optLong("filesize", -1L).takeIf { it > 0L },
        stream = item.optJSONObject("stream")?.let(::parseStream),
        video = item.optJSONObject("video")?.let(::parseStream),
        audio = item.optJSONObject("audio")?.let(::parseStream),
    )

    private fun parseStream(item: JSONObject): MediaStream {
        val headers = buildMap {
            val objectHeaders = item.optJSONObject("headers")
            if (objectHeaders != null) {
                objectHeaders.keys().forEach { name ->
                    val value = objectHeaders.optString(name)
                    if (name.isNotBlank() && value.isNotBlank()) put(name, value)
                }
            }
        }
        val fragments = buildList {
            val array = item.optJSONArray("fragments")
            if (array != null) {
                for (index in 0 until array.length()) {
                    val fragment = array.optJSONObject(index) ?: continue
                    val url = fragment.optString("url").takeIf(String::isNotBlank)
                    val path = fragment.optString("path").takeIf(String::isNotBlank)
                    if (url == null && path == null) continue
                    add(
                        MediaFragment(
                            url = url,
                            path = path,
                            fileSize = fragment.optLong("filesize", -1L).takeIf { it > 0L },
                            durationSeconds = fragment.optDouble("duration", -1.0).takeIf { it >= 0.0 },
                        ),
                    )
                }
            }
        }
        return MediaStream(
            url = item.getString("url"),
            headers = headers,
            extension = item.optString("ext", "mp4"),
            fileSize = item.optLong("filesize", -1L).takeIf { it > 0L },
            protocol = item.optString("protocol"),
            videoCodec = item.optString("vcodec").takeIf { it.isNotBlank() && !it.equals("none", true) },
            audioCodec = item.optString("acodec").takeIf { it.isNotBlank() && !it.equals("none", true) },
            fragmentBaseUrl = item.optString("fragment_base_url").takeIf(String::isNotBlank),
            fragments = fragments,
        )
    }

    private fun requestJson(endpoint: String, method: String = "POST", body: JSONObject? = null): JSONObject {
        val base = BuildConfig.VIDEOFLOW_API_BASE_URL.trimEnd('/') + "/"
        val connection = (URL(base + endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            useCaches = false
            setRequestProperty("Accept", "application/json")
            if (BuildConfig.VIDEOFLOW_API_KEY.isNotBlank()) setRequestProperty("X-API-Key", BuildConfig.VIDEOFLOW_API_KEY)
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
        }
        try {
            if (body != null) connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body.toString()) }
            val code = connection.responseCode
            val input = if (code in 200..299) connection.inputStream else connection.errorStream
            val text = input?.use { stream ->
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader -> reader.readText() }
            }.orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse { throw ApiException("invalid_api_response") }
            if (code !in 200..299 || !json.optBoolean("ok", false)) throw ApiException(json.optString("error", "api_request_failed"))
            return json
        } finally {
            connection.disconnect()
        }
    }

    private fun cookieFingerprint(cookiesNetscape: String?): String {
        val clean = cookiesNetscape?.trim().orEmpty()
        if (clean.isEmpty()) return "anon"
        return clean.hashCode().toUInt().toString(16)
    }

    companion object {
        private const val CACHE_TTL_MS = 150_000L
    }
}
