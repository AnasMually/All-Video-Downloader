package com.anas_mugally.videodownloader.ui

import android.app.Application
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import androidx.annotation.StringRes
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.VideoDownloaderApp
import com.anas_mugally.videodownloader.data.ApiException
import com.anas_mugally.videodownloader.data.AppTelemetry
import com.anas_mugally.videodownloader.data.LoginPlatform
import com.anas_mugally.videodownloader.data.MyAppAd
import com.anas_mugally.videodownloader.data.PlatformCookieManager
import com.anas_mugally.videodownloader.domain.AppSettings
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.DownloadStatus
import com.anas_mugally.videodownloader.domain.DownloadTask
import com.anas_mugally.videodownloader.domain.FileNameMode
import com.anas_mugally.videodownloader.domain.MediaFormat
import com.anas_mugally.videodownloader.domain.MediaInfo
import com.anas_mugally.videodownloader.domain.PlaylistInfo
import com.anas_mugally.videodownloader.domain.PlaylistItem
import com.anas_mugally.videodownloader.domain.QuickQualityMatcher
import com.anas_mugally.videodownloader.domain.QuickQualityPreset
import com.anas_mugally.videodownloader.domain.ThemeMode
import com.anas_mugally.videodownloader.domain.UrlTools
import com.anas_mugally.videodownloader.download.DownloadController
import com.anas_mugally.videodownloader.vault.PinVerifyResult
import com.anas_mugally.videodownloader.vault.VaultItem
import com.anas_mugally.videodownloader.vault.VaultPinCodec
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class MainUiState(
    val url: String = "",
    val analyzing: Boolean = false,
    val loadingPlaylist: Boolean = false,
    val media: MediaInfo? = null,
    val playlist: PlaylistInfo? = null,
    val selectedPlaylistUrls: Set<String> = emptySet(),
    val detectedLinks: List<String> = emptyList(),
    val selectedBatchUrls: Set<String> = emptySet(),
    val clipboardBannerUrls: List<String> = emptyList(),
    val selectedKind: DownloadKind = DownloadKind.VIDEO,
    val selectedVideoFormatId: String? = null,
    val selectedAudioFormatId: String? = null,
    val selectedAudioTrackId: String? = null,
    val selectedSubtitleId: String? = null,
    val selectedQuickPresetId: String = QuickQualityPreset.P720.formatId,
    val preferredVideoTargetHeight: Int? = AppSettings.DEFAULT_VIDEO_TARGET_HEIGHT,
    val selectedAudioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
    val trimEnabled: Boolean = false,
    val trimStartSeconds: Long = 0L,
    val trimEndSeconds: Long = 0L,
    val saveToVault: Boolean = false,
    val vaultUnlocked: Boolean = false,
    val loginRequiredPlatform: LoginPlatform? = null,
    val browserInitialUrl: String? = null,
    val browserNavigationSequence: Long = 0L,
    val pendingRetryUrlAfterLogin: String? = null,
    val signedInPlatforms: Set<LoginPlatform> = emptySet(),
    val error: String? = null,
)

data class UiEvent(@StringRes val message: Int, val arg: String? = null)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private data class BatchQueueEntry(
        val url: String,
        val title: String,
        val thumbnailUrl: String? = null,
        val mediaId: String? = null,
    )

    private val app = application as VideoDownloaderApp
    private val repository = app.repository
    private val api = app.api
    private val adsRepository = app.adsRepository
    private val vaultManager = app.vaultManager
    private val _state = MutableStateFlow(MainUiState())
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    private var analysisJob: Job? = null
    private var dismissedClipboardKey: String? = null
    private var userTouchedQualityInSession = false
    private val enqueueMutex = Mutex()

    val state = _state.asStateFlow()
    val events = _events.asSharedFlow()
    val currentAd = adsRepository.currentAd
    val vaultItems = vaultManager.items
    val vaultPinConfigured = vaultManager.pinConfigured
    val settings = repository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = AppSettings(),
    )
    val tasks = repository.tasks.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyList(),
    )
    val engineState = api.state

    init {
        refreshSignedInPlatforms()
        viewModelScope.launch {
            val savedSettings = repository.settings.first()
            if (!userTouchedQualityInSession) {
                _state.value = _state.value.copy(
                    selectedAudioOutputFormat = savedSettings.defaultAudioFormat,
                    selectedKind = savedSettings.lastSelectedKind,
                    selectedQuickPresetId = savedSettings.lastQuickPresetId,
                    preferredVideoTargetHeight = savedSettings.lastVideoTargetHeight,
                )
            }
        }
    }

    fun setUrl(value: String) {
        analysisJob?.cancel()
        adsRepository.clearCurrent()
        val extracted = UrlTools.extractAllHttpUrls(value)
        val multi = if (extracted.size >= 2) extracted else emptyList()
        _state.value = _state.value.copy(
            url = if (multi.isNotEmpty()) multi.first() else value,
            analyzing = false,
            loadingPlaylist = false,
            media = null,
            playlist = null,
            selectedPlaylistUrls = emptySet(),
            detectedLinks = multi,
            selectedBatchUrls = multi.toSet(),
            selectedVideoFormatId = null,
            selectedAudioFormatId = null,
            selectedAudioTrackId = null,
            selectedSubtitleId = null,
            trimEnabled = false,
            trimStartSeconds = 0L,
            trimEndSeconds = 0L,
            loginRequiredPlatform = null,
            error = null,
        )
    }

    fun consumeSharedText(value: String) {
        consumeTextOrLinks(value, autoAnalyzeSingle = false)
    }

    fun consumeTextOrLinks(rawText: String, autoAnalyzeSingle: Boolean = true) {
        analysisJob?.cancel()
        adsRepository.clearCurrent()
        val links = UrlTools.extractAllHttpUrls(rawText)
        when {
            links.size >= 2 -> {
                AppTelemetry.logEvent("multi_links_detected", mapOf("count" to links.size))
                _state.value = _state.value.copy(
                    url = links.first(),
                    analyzing = false,
                    loadingPlaylist = false,
                    media = null,
                    playlist = null,
                    selectedPlaylistUrls = emptySet(),
                    detectedLinks = links,
                    selectedBatchUrls = links.toSet(),
                    trimEnabled = false,
                    trimStartSeconds = 0L,
                    trimEndSeconds = 0L,
                    loginRequiredPlatform = null,
                    error = null,
                )
            }
            links.size == 1 -> {
                val single = links.first()
                _state.value = _state.value.copy(
                    url = single,
                    analyzing = false,
                    loadingPlaylist = false,
                    media = null,
                    playlist = null,
                    selectedPlaylistUrls = emptySet(),
                    detectedLinks = emptyList(),
                    selectedBatchUrls = emptySet(),
                    trimEnabled = false,
                    trimStartSeconds = 0L,
                    trimEndSeconds = 0L,
                    loginRequiredPlatform = null,
                    error = null,
                )
                if (autoAnalyzeSingle) {
                    if (UrlTools.isPurePlaylistUrl(single)) {
                        loadPlaylist(single)
                    } else {
                        analyze()
                    }
                }
            }
            else -> {
                _state.value = _state.value.copy(
                    url = rawText.trim(),
                    analyzing = false,
                    loadingPlaylist = false,
                    media = null,
                    playlist = null,
                    selectedPlaylistUrls = emptySet(),
                    detectedLinks = emptyList(),
                    selectedBatchUrls = emptySet(),
                    trimEnabled = false,
                    trimStartSeconds = 0L,
                    trimEndSeconds = 0L,
                    loginRequiredPlatform = null,
                    error = if (autoAnalyzeSingle) app.getString(R.string.invalid_url) else null,
                )
            }
        }
    }

    fun checkForegroundClipboard(rawClipboardText: String?) {
        val links = UrlTools.extractAllHttpUrls(rawClipboardText.orEmpty())
        if (links.isEmpty()) {
            if (_state.value.clipboardBannerUrls.isNotEmpty()) {
                _state.value = _state.value.copy(clipboardBannerUrls = emptyList())
            }
            return
        }
        val key = links.joinToString("|")
        if (key == dismissedClipboardKey) return
        if (links.size == 1 && links.first() == _state.value.url.trim()) return
        _state.value = _state.value.copy(clipboardBannerUrls = links)
    }

    fun applyClipboardBanner() {
        val links = _state.value.clipboardBannerUrls
        if (links.isEmpty()) return
        dismissedClipboardKey = links.joinToString("|")
        _state.value = _state.value.copy(clipboardBannerUrls = emptyList())
        AppTelemetry.logEvent("clipboard_banner_used", mapOf("count" to links.size))
        consumeTextOrLinks(links.joinToString("\n"), autoAnalyzeSingle = true)
    }

    fun dismissClipboardBanner() {
        val links = _state.value.clipboardBannerUrls
        if (links.isNotEmpty()) {
            dismissedClipboardKey = links.joinToString("|")
        }
        _state.value = _state.value.copy(clipboardBannerUrls = emptyList())
    }

    fun toggleDetectedLink(url: String) {
        val current = _state.value.selectedBatchUrls
        val updated = if (url in current) current - url else current + url
        _state.value = _state.value.copy(selectedBatchUrls = updated)
    }

    fun selectAllDetectedLinks(selectAll: Boolean) {
        _state.value = _state.value.copy(
            selectedBatchUrls = if (selectAll) _state.value.detectedLinks.toSet() else emptySet(),
        )
    }

    fun openSingleDetectedLink(url: String) {
        _state.value = _state.value.copy(
            url = url,
            detectedLinks = emptyList(),
            selectedBatchUrls = emptySet(),
        )
        if (UrlTools.isPurePlaylistUrl(url)) loadPlaylist(url) else analyze()
    }

    fun clearDetectedLinks() {
        _state.value = _state.value.copy(detectedLinks = emptyList(), selectedBatchUrls = emptySet())
    }

    fun togglePlaylistItem(url: String) {
        val current = _state.value.selectedPlaylistUrls
        val updated = if (url in current) current - url else current + url
        _state.value = _state.value.copy(selectedPlaylistUrls = updated)
    }

    fun selectAllPlaylistItems(selectAll: Boolean) {
        val all = _state.value.playlist?.items?.map(PlaylistItem::url)?.toSet().orEmpty()
        _state.value = _state.value.copy(selectedPlaylistUrls = if (selectAll) all else emptySet())
    }

    fun openSinglePlaylistItem(url: String) {
        _state.value = _state.value.copy(url = url, playlist = null, selectedPlaylistUrls = emptySet())
        analyze()
    }

    fun loadPlaylist(rawUrl: String? = null) {
        analysisJob?.cancel()
        val url = UrlTools.extractHttpUrl(rawUrl ?: _state.value.url)
        if (url == null) {
            _state.value = _state.value.copy(error = app.getString(R.string.invalid_url), loginRequiredPlatform = null)
            return
        }
        analysisJob = viewModelScope.launch {
            adsRepository.clearCurrent()
            _state.value = _state.value.copy(
                url = url,
                analyzing = false,
                loadingPlaylist = true,
                media = null,
                playlist = null,
                selectedPlaylistUrls = emptySet(),
                detectedLinks = emptyList(),
                selectedBatchUrls = emptySet(),
                loginRequiredPlatform = null,
                error = null,
            )
            try {
                val cookiesNetscape = withContext(Dispatchers.IO) {
                    PlatformCookieManager.exportNetscapeCookiesForUrl(url)
                }
                val playlist = api.extractPlaylist(url, cookiesNetscape = cookiesNetscape, limit = 50)
                AppTelemetry.logEvent("playlist_loaded", mapOf("item_count" to playlist.items.size))
                _state.value = _state.value.copy(
                    loadingPlaylist = false,
                    playlist = playlist,
                    selectedPlaylistUrls = playlist.items.map(PlaylistItem::url).toSet(),
                    loginRequiredPlatform = null,
                    error = null,
                )
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val code = (error as? ApiException)?.code ?: error.javaClass.simpleName
                AppTelemetry.logEvent("playlist_failed", mapOf("error_code" to code))
                val loginPlatform = if (
                    error is ApiException &&
                    (error.code == "private_or_login_required" || error.code == "bot_check_required")
                ) {
                    PlatformCookieManager.platformForUrl(url)
                } else {
                    null
                }
                _state.value = _state.value.copy(
                    loadingPlaylist = false,
                    playlist = null,
                    loginRequiredPlatform = loginPlatform,
                    error = userFacingError(error),
                )
            }
        }
    }

    fun analyze() {
        analysisJob?.cancel()
        val allLinks = UrlTools.extractAllHttpUrls(_state.value.url)
        if (allLinks.size >= 2) {
            consumeTextOrLinks(_state.value.url, autoAnalyzeSingle = false)
            return
        }
        val url = allLinks.firstOrNull()
        if (url == null) {
            _state.value = _state.value.copy(error = app.getString(R.string.invalid_url), loginRequiredPlatform = null)
            return
        }
        if (UrlTools.isPurePlaylistUrl(url)) {
            loadPlaylist(url)
            return
        }
        analysisJob = viewModelScope.launch {
            adsRepository.clearCurrent()
            _state.value = _state.value.copy(
                url = url,
                analyzing = true,
                loadingPlaylist = false,
                media = null,
                playlist = null,
                selectedPlaylistUrls = emptySet(),
                detectedLinks = emptyList(),
                selectedBatchUrls = emptySet(),
                loginRequiredPlatform = null,
                error = null,
            )
            try {
                val cookiesNetscape = withContext(Dispatchers.IO) {
                    PlatformCookieManager.exportNetscapeCookiesForUrl(url)
                }
                val media = api.extract(url, cookiesNetscape = cookiesNetscape)
                AppTelemetry.logEvent(
                    "analyze_success",
                    mapOf("platform" to media.extractor.ifBlank { UrlTools.hostLabel(url) }, "format_count" to media.formats.size),
                )
                val current = _state.value
                val savedSettings = if (!userTouchedQualityInSession) {
                    repository.settings.first()
                } else {
                    null
                }
                val desiredKind = savedSettings?.lastSelectedKind ?: current.selectedKind
                val desiredQuickPresetId = savedSettings?.lastQuickPresetId ?: current.selectedQuickPresetId
                val desiredTargetHeight = if (savedSettings != null) {
                    savedSettings.lastVideoTargetHeight
                } else {
                    current.preferredVideoTargetHeight
                }
                val desiredAudioOutput = savedSettings?.defaultAudioFormat ?: settings.value.defaultAudioFormat
                val video = QuickQualityMatcher.match(media.formats, DownloadKind.VIDEO, desiredTargetHeight)
                    ?: media.formats.firstOrNull(MediaFormat::hasVideo)
                val audio = QuickQualityMatcher.match(media.formats, DownloadKind.AUDIO, null)
                    ?: media.formats.firstOrNull(MediaFormat::hasAudio)
                val resolvedKind = when {
                    desiredKind == DownloadKind.AUDIO && audio != null -> DownloadKind.AUDIO
                    video != null -> DownloadKind.VIDEO
                    else -> DownloadKind.AUDIO
                }
                val preferredTrack = media.audioTracks.firstOrNull { it.id == media.defaultAudioTrackId }
                    ?: media.audioTracks.firstOrNull { it.isOriginal }
                    ?: media.audioTracks.firstOrNull { it.isDefault }
                    ?: media.audioTracks.firstOrNull()
                _state.value = _state.value.copy(
                    analyzing = false,
                    media = media,
                    selectedKind = resolvedKind,
                    selectedQuickPresetId = desiredQuickPresetId,
                    preferredVideoTargetHeight = desiredTargetHeight,
                    selectedVideoFormatId = video?.formatId,
                    selectedAudioFormatId = audio?.formatId,
                    selectedAudioTrackId = preferredTrack?.id,
                    selectedSubtitleId = media.subtitles.firstOrNull()?.id,
                    selectedAudioOutputFormat = desiredAudioOutput,
                    trimEnabled = false,
                    trimStartSeconds = 0L,
                    trimEndSeconds = media.durationSeconds ?: 0L,
                    loginRequiredPlatform = null,
                )
                runCatching { adsRepository.loadNextAd() }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                val code = (error as? ApiException)?.code ?: error.javaClass.simpleName
                AppTelemetry.logEvent(
                    "analyze_failed",
                    mapOf("host" to UrlTools.hostLabel(url), "error_code" to code),
                )
                val loginPlatform = if (
                    error is ApiException &&
                    (error.code == "private_or_login_required" || error.code == "bot_check_required")
                ) {
                    PlatformCookieManager.platformForUrl(url)
                } else {
                    null
                }
                _state.value = _state.value.copy(
                    analyzing = false,
                    media = null,
                    loginRequiredPlatform = loginPlatform,
                    error = userFacingError(error),
                )
            }
        }
    }

    fun selectKind(kind: DownloadKind) {
        userTouchedQualityInSession = true
        val current = _state.value
        val nextPresetId = when {
            kind == DownloadKind.AUDIO -> QuickQualityPreset.AUDIO_BEST.formatId
            current.selectedQuickPresetId == QuickQualityPreset.AUDIO_BEST.formatId ->
                QuickQualityMatcher.videoPresetForTargetHeight(current.preferredVideoTargetHeight).formatId
            else -> current.selectedQuickPresetId
        }
        _state.value = current.copy(
            selectedKind = kind,
            selectedQuickPresetId = nextPresetId,
        )
        updateSettings {
            it.copy(
                lastSelectedKind = kind,
                lastQuickPresetId = nextPresetId,
            )
        }
    }

    fun selectQuickPreset(preset: QuickQualityPreset) {
        userTouchedQualityInSession = true
        val current = _state.value
        if (preset.kind == DownloadKind.VIDEO) {
            _state.value = current.copy(
                selectedQuickPresetId = preset.formatId,
                selectedKind = DownloadKind.VIDEO,
                preferredVideoTargetHeight = preset.targetHeight,
            )
            updateSettings {
                it.copy(
                    lastSelectedKind = DownloadKind.VIDEO,
                    lastQuickPresetId = preset.formatId,
                    lastVideoTargetHeight = preset.targetHeight,
                )
            }
        } else {
            _state.value = current.copy(
                selectedQuickPresetId = preset.formatId,
                selectedKind = DownloadKind.AUDIO,
            )
            updateSettings {
                it.copy(
                    lastSelectedKind = DownloadKind.AUDIO,
                    lastQuickPresetId = preset.formatId,
                )
            }
        }
    }

    fun setAudioOutputFormat(format: AudioOutputFormat) {
        _state.value = _state.value.copy(selectedAudioOutputFormat = format)
    }

    fun setTrimEnabled(enabled: Boolean) {
        val current = _state.value
        val duration = current.media?.durationSeconds ?: 0L
        if (!enabled || duration < 2L) {
            _state.value = current.copy(trimEnabled = false)
            return
        }
        val safeStart = current.trimStartSeconds.coerceIn(0L, duration - 1L)
        val safeEnd = current.trimEndSeconds
            .takeIf { it > safeStart && it <= duration }
            ?: duration
        _state.value = current.copy(
            trimEnabled = true,
            trimStartSeconds = safeStart,
            trimEndSeconds = safeEnd,
        )
    }

    fun setTrimRange(startSeconds: Long, endSeconds: Long) {
        val current = _state.value
        val duration = current.media?.durationSeconds ?: return
        if (duration < 2L) return
        val clampedStart = startSeconds.coerceIn(0L, duration - 1L)
        val clampedEnd = endSeconds.coerceIn(clampedStart + 1L, duration)
        _state.value = current.copy(
            trimStartSeconds = clampedStart,
            trimEndSeconds = clampedEnd,
        )
    }

    fun setSaveToVault(enabled: Boolean) {
        _state.value = _state.value.copy(saveToVault = enabled)
    }

    fun selectFormat(formatId: String) {
        userTouchedQualityInSession = true
        val current = _state.value
        when (current.selectedKind) {
            DownloadKind.VIDEO -> {
                val chosen = current.media?.formats?.firstOrNull { it.formatId == formatId && it.hasVideo }
                val targetHeight = chosen?.let { fmt ->
                    QuickQualityMatcher.effectiveTier(fmt) ?: when {
                        fmt.label.contains("HD", ignoreCase = true) -> 1080
                        fmt.label.contains("SD", ignoreCase = true) -> 360
                        else -> current.preferredVideoTargetHeight
                    }
                } ?: current.preferredVideoTargetHeight
                val mappedPreset = QuickQualityMatcher.videoPresetForTargetHeight(targetHeight)
                _state.value = current.copy(
                    selectedVideoFormatId = formatId,
                    preferredVideoTargetHeight = targetHeight,
                    selectedQuickPresetId = mappedPreset.formatId,
                )
                updateSettings {
                    it.copy(
                        lastSelectedKind = DownloadKind.VIDEO,
                        lastVideoTargetHeight = targetHeight,
                        lastQuickPresetId = mappedPreset.formatId,
                    )
                }
            }
            DownloadKind.AUDIO -> {
                _state.value = current.copy(selectedAudioFormatId = formatId)
                updateSettings {
                    it.copy(
                        lastSelectedKind = DownloadKind.AUDIO,
                        lastQuickPresetId = QuickQualityPreset.AUDIO_BEST.formatId,
                    )
                }
            }
        }
    }

    fun notifyLinkCopied() {
        viewModelScope.launch { _events.emit(UiEvent(R.string.link_copied)) }
    }

    fun selectAudioTrack(trackId: String) {
        if (_state.value.media?.audioTracks?.any { it.id == trackId } == true) {
            _state.value = _state.value.copy(selectedAudioTrackId = trackId)
        }
    }

    fun openBrowserForLogin(platform: LoginPlatform, pendingVideoUrl: String? = null) {
        _state.value = _state.value.copy(
            browserInitialUrl = platform.loginUrl,
            browserNavigationSequence = _state.value.browserNavigationSequence + 1L,
            pendingRetryUrlAfterLogin = pendingVideoUrl?.takeIf(String::isNotBlank),
        )
    }

    fun openBrowserUrl(url: String, pendingVideoUrl: String? = null) {
        val target = url.takeIf(String::isNotBlank)
        _state.value = _state.value.copy(
            browserInitialUrl = target,
            browserNavigationSequence = if (target != null) {
                _state.value.browserNavigationSequence + 1L
            } else {
                _state.value.browserNavigationSequence
            },
            pendingRetryUrlAfterLogin = pendingVideoUrl?.takeIf(String::isNotBlank),
        )
    }

    fun completeLoginAndRetry(videoUrl: String) {
        PlatformCookieManager.flush()
        refreshSignedInPlatforms()
        _state.value = _state.value.copy(pendingRetryUrlAfterLogin = null)
        consumeTextOrLinks(videoUrl, autoAnalyzeSingle = true)
    }

    fun openUrlFromBrowser(url: String) {
        PlatformCookieManager.flush()
        refreshSignedInPlatforms()
        AppTelemetry.logEvent("browser_download_triggered", mapOf("host" to UrlTools.hostLabel(url)))
        consumeTextOrLinks(url, autoAnalyzeSingle = true)
    }

    fun refreshSignedInPlatforms() {
        viewModelScope.launch(Dispatchers.IO) {
            val signedIn = runCatching { PlatformCookieManager.signedInPlatforms() }.getOrDefault(emptySet())
            _state.value = _state.value.copy(signedInPlatforms = signedIn)
        }
    }

    fun clearPlatformSession(platform: LoginPlatform) {
        viewModelScope.launch(Dispatchers.IO) {
            PlatformCookieManager.clearPlatformCookies(platform)
            val signedIn = runCatching { PlatformCookieManager.signedInPlatforms() }.getOrDefault(emptySet())
            _state.value = _state.value.copy(signedInPlatforms = signedIn)
            _events.emit(UiEvent(R.string.browser_login_cleared, platform.displayName))
        }
    }

    fun selectSubtitle(subtitleId: String) {
        if (_state.value.media?.subtitles?.any { it.id == subtitleId } == true) {
            _state.value = _state.value.copy(selectedSubtitleId = subtitleId)
        }
    }

    fun downloadSelectedSubtitle() {
        val current = _state.value
        val media = current.media ?: return
        val subtitleId = current.selectedSubtitleId ?: return
        val subtitle = media.subtitles.firstOrNull { it.id == subtitleId } ?: return
        viewModelScope.launch {
            try {
                val resolved = api.resolveSubtitle(media.sourceUrl, subtitleId)
                val safeTitle = media.title
                    .replace(Regex("[\\/:*?\"<>|]"), "_")
                    .trim()
                    .take(90)
                    .ifBlank { "subtitle" }
                val language = resolved.language?.takeIf(String::isNotBlank) ?: subtitle.language ?: "sub"
                val ext = resolved.extension.lowercase().filter(Char::isLetterOrDigit).ifBlank { "vtt" }
                val request = DownloadManager.Request(Uri.parse(resolved.stream.url)).apply {
                    setTitle(app.getString(R.string.subtitles))
                    setDescription("$safeTitle · $language")
                    setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    setDestinationInExternalPublicDir(
                        Environment.DIRECTORY_DOWNLOADS,
                        "$safeTitle.$language.$ext",
                    )
                    resolved.stream.headers.forEach { (name, value) ->
                        if (name.isNotBlank() && value.isNotBlank() && !name.equals("Cookie", ignoreCase = true)) {
                            addRequestHeader(name, value)
                        }
                    }
                }
                val manager = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                manager.enqueue(request)
                _events.emit(UiEvent(R.string.subtitle_download_started))
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                _events.emit(UiEvent(R.string.subtitle_download_failed))
            }
        }
    }

    fun recordAdClick(ad: MyAppAd) = adsRepository.recordClick(ad)

    fun enqueueSelectedBatchLinks() {
        val current = _state.value
        val selected = current.detectedLinks.filter { it in current.selectedBatchUrls }
        if (selected.isEmpty()) return
        enqueueBatch(
            entries = selected.map { url -> BatchQueueEntry(url = url, title = UrlTools.quickTitleFromUrl(url)) },
            source = "multi_link",
        )
    }

    fun enqueueSelectedPlaylist() {
        val current = _state.value
        val items = current.playlist?.items?.filter { it.url in current.selectedPlaylistUrls }.orEmpty()
        if (items.isEmpty()) return
        enqueueBatch(
            entries = items.map { item ->
                BatchQueueEntry(
                    url = item.url,
                    title = item.title,
                    thumbnailUrl = item.thumbnailUrl,
                    mediaId = item.id.takeIf(String::isNotBlank),
                )
            },
            source = "playlist",
        )
    }

    private fun enqueueBatch(entries: List<BatchQueueEntry>, source: String) {
        val current = _state.value
        val preset = if (current.selectedKind == DownloadKind.AUDIO) {
            QuickQualityPreset.AUDIO_BEST
        } else {
            QuickQualityMatcher.presetFromFormatId(current.selectedQuickPresetId)
                ?.takeIf { it.kind == DownloadKind.VIDEO }
                ?: QuickQualityPreset.P720
        }
        val audioFormat = if (preset.kind == DownloadKind.AUDIO) {
            current.selectedAudioOutputFormat
        } else {
            AudioOutputFormat.M4A
        }
        val formatLabel = if (
            preset.kind == DownloadKind.AUDIO &&
            audioFormat == AudioOutputFormat.MP3 &&
            !preset.defaultLabel.contains("MP3", ignoreCase = true)
        ) {
            "${preset.defaultLabel} · MP3"
        } else {
            preset.defaultLabel
        }
        val saveToVault = current.saveToVault
        viewModelScope.launch {
            val createdTasks = enqueueMutex.withLock {
                val existingTasks = repository.tasks.first()
                val currentSettings = repository.settings.first()
                val added = mutableListOf<DownloadTask>()
                val now = System.currentTimeMillis()
                entries.forEachIndexed { idx, entry ->
                    val duplicate = existingTasks.any { existing ->
                        (existing.isActive || existing.status == DownloadStatus.PAUSED) &&
                            existing.sourceUrl == entry.url &&
                            existing.formatId == preset.formatId &&
                            existing.kind == preset.kind &&
                            existing.audioOutputFormat == audioFormat &&
                            existing.saveToVault == saveToVault &&
                            existing.trimStartMs == null &&
                            existing.trimEndMs == null
                    }
                    if (!duplicate) {
                        val task = DownloadTask(
                            id = UUID.randomUUID().toString(),
                            mediaId = entry.mediaId,
                            sourceUrl = entry.url,
                            title = entry.title,
                            thumbnailUrl = entry.thumbnailUrl,
                            formatId = preset.formatId,
                            formatLabel = formatLabel,
                            formatHasAudio = true,
                            kind = preset.kind,
                            fileNameMode = currentSettings.fileNameMode,
                            createdAt = now + idx,
                            audioOutputFormat = audioFormat,
                            saveToVault = saveToVault,
                        )
                        repository.upsertTask(task)
                        added += task
                    }
                }
                added
            }
            if (createdTasks.isEmpty()) {
                _events.emit(UiEvent(R.string.download_already_queued))
                return@launch
            }
            AppTelemetry.logEvent(
                "batch_download_enqueued",
                mapOf(
                    "source" to source,
                    "count" to createdTasks.size,
                    "preset" to preset.defaultLabel,
                    "vault" to saveToVault.toString(),
                ),
            )
            try {
                DownloadController.enqueue(app, createdTasks.first().id)
                _events.emit(UiEvent(R.string.batch_downloads_added, createdTasks.size.toString()))
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                createdTasks.forEach { t ->
                    repository.updateTask(t.id) { saved ->
                        saved.copy(status = DownloadStatus.FAILED, error = app.getString(R.string.download_failed_user))
                    }
                }
                _events.emit(UiEvent(R.string.download_failed))
            }
        }
    }

    fun enqueueSelectedDownload() {
        val current = _state.value
        val media = current.media ?: return
        val selectedId = when (current.selectedKind) {
            DownloadKind.VIDEO -> current.selectedVideoFormatId
            DownloadKind.AUDIO -> current.selectedAudioFormatId
        } ?: return
        val format = when (current.selectedKind) {
            DownloadKind.VIDEO -> media.formats.firstOrNull { it.formatId == selectedId && it.hasVideo }
            DownloadKind.AUDIO -> media.formats.firstOrNull { it.formatId == selectedId && it.hasAudio }
        } ?: return
        val selectedTrack = media.audioTracks.firstOrNull { it.id == current.selectedAudioTrackId }
        val selectedTrackId = selectedTrack?.id
        val usesSelectableTrack = selectedTrackId != null &&
            (format.requiresMerge || current.selectedKind == DownloadKind.AUDIO)
        val storedFormatId = if (usesSelectableTrack) "$selectedId@@$selectedTrackId" else selectedId
        val audioFormat = if (current.selectedKind == DownloadKind.AUDIO) {
            current.selectedAudioOutputFormat
        } else {
            AudioOutputFormat.M4A
        }
        val fullDuration = media.durationSeconds ?: 0L
        val applyTrim = current.trimEnabled &&
            fullDuration >= 2L &&
            current.trimEndSeconds > current.trimStartSeconds &&
            !(current.trimStartSeconds == 0L && current.trimEndSeconds == fullDuration)
        val trimStartMs = if (applyTrim) current.trimStartSeconds * 1_000L else null
        val trimEndMs = if (applyTrim) current.trimEndSeconds * 1_000L else null
        val saveToVault = current.saveToVault
        val formatLabel = if (
            current.selectedKind == DownloadKind.AUDIO &&
            audioFormat == AudioOutputFormat.MP3 &&
            !format.label.contains("MP3", ignoreCase = true)
        ) {
            "${format.label} · MP3"
        } else {
            format.label
        }

        viewModelScope.launch {
            val task = enqueueMutex.withLock {
                val duplicate = repository.tasks.first().any { existing ->
                    (existing.isActive || existing.status == DownloadStatus.PAUSED) &&
                        existing.sourceUrl == media.sourceUrl &&
                        existing.formatId == storedFormatId &&
                        existing.kind == current.selectedKind &&
                        existing.audioOutputFormat == audioFormat &&
                        existing.trimStartMs == trimStartMs &&
                        existing.trimEndMs == trimEndMs &&
                        existing.saveToVault == saveToVault
                }
                if (duplicate) return@withLock null

                val currentSettings = repository.settings.first()
                DownloadTask(
                    id = UUID.randomUUID().toString(),
                    mediaId = media.id,
                    sourceUrl = media.sourceUrl,
                    title = media.title,
                    thumbnailUrl = media.thumbnailUrl,
                    formatId = storedFormatId,
                    formatLabel = formatLabel,
                    formatHasAudio = format.hasAudio,
                    audioTrackId = if (usesSelectableTrack) selectedTrackId else null,
                    audioTrackLabel = if (usesSelectableTrack) selectedTrack?.label else null,
                    kind = current.selectedKind,
                    fileNameMode = currentSettings.fileNameMode,
                    audioOutputFormat = audioFormat,
                    trimStartMs = trimStartMs,
                    trimEndMs = trimEndMs,
                    saveToVault = saveToVault,
                ).also { repository.upsertTask(it) }
            }
            if (task == null) {
                _events.emit(UiEvent(R.string.download_already_queued))
                return@launch
            }
            AppTelemetry.logEvent(
                "download_enqueued",
                mapOf(
                    "kind" to task.kind.name.lowercase(),
                    "format_label" to task.formatLabel,
                    "mode" to "exact",
                    "audio_format" to task.audioOutputFormat.name.lowercase(),
                    "trimmed" to task.hasTrimRange.toString(),
                    "vault" to task.saveToVault.toString(),
                ),
            )
            try {
                DownloadController.enqueue(app, task.id)
                _events.emit(UiEvent(R.string.download_added_to_queue))
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                repository.updateTask(task.id) { saved ->
                    saved.copy(status = DownloadStatus.FAILED, error = app.getString(R.string.download_failed_user))
                }
                _events.emit(UiEvent(R.string.download_failed))
            }
        }
    }

    fun enqueueQuickPresetDownload() {
        val current = _state.value
        if (current.detectedLinks.size >= 2) {
            enqueueSelectedBatchLinks()
            return
        }
        if (current.playlist != null) {
            enqueueSelectedPlaylist()
            return
        }
        if (current.media != null) {
            enqueueSelectedDownload()
            return
        }
        val url = UrlTools.extractHttpUrl(current.url)
        if (url == null) {
            _state.value = current.copy(error = app.getString(R.string.invalid_url), loginRequiredPlatform = null)
            return
        }
        val preset = if (current.selectedKind == DownloadKind.AUDIO) {
            QuickQualityPreset.AUDIO_BEST
        } else {
            QuickQualityMatcher.presetFromFormatId(current.selectedQuickPresetId)
                ?.takeIf { it.kind == DownloadKind.VIDEO }
                ?: QuickQualityPreset.P720
        }
        val audioFormat = if (preset.kind == DownloadKind.AUDIO) {
            current.selectedAudioOutputFormat
        } else {
            AudioOutputFormat.M4A
        }
        val formatLabel = if (
            preset.kind == DownloadKind.AUDIO &&
            audioFormat == AudioOutputFormat.MP3 &&
            !preset.defaultLabel.contains("MP3", ignoreCase = true)
        ) {
            "${preset.defaultLabel} · MP3"
        } else {
            preset.defaultLabel
        }
        val saveToVault = current.saveToVault
        viewModelScope.launch {
            val task = enqueueMutex.withLock {
                val duplicate = repository.tasks.first().any { existing ->
                    (existing.isActive || existing.status == DownloadStatus.PAUSED) &&
                        existing.sourceUrl == url &&
                        existing.formatId == preset.formatId &&
                        existing.kind == preset.kind &&
                        existing.audioOutputFormat == audioFormat &&
                        existing.saveToVault == saveToVault &&
                        existing.trimStartMs == null &&
                        existing.trimEndMs == null
                }
                if (duplicate) return@withLock null

                val currentSettings = repository.settings.first()
                DownloadTask(
                    id = UUID.randomUUID().toString(),
                    mediaId = null,
                    sourceUrl = url,
                    title = UrlTools.quickTitleFromUrl(url),
                    thumbnailUrl = null,
                    formatId = preset.formatId,
                    formatLabel = formatLabel,
                    formatHasAudio = true,
                    kind = preset.kind,
                    fileNameMode = currentSettings.fileNameMode,
                    audioOutputFormat = audioFormat,
                    saveToVault = saveToVault,
                ).also { repository.upsertTask(it) }
            }
            if (task == null) {
                _events.emit(UiEvent(R.string.download_already_queued))
                return@launch
            }
            AppTelemetry.logEvent(
                "download_enqueued",
                mapOf(
                    "kind" to task.kind.name.lowercase(),
                    "format_label" to task.formatLabel,
                    "mode" to "quick",
                    "vault" to task.saveToVault.toString(),
                ),
            )
            try {
                DownloadController.enqueue(app, task.id)
                _events.emit(UiEvent(R.string.download_added_to_queue))
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                repository.updateTask(task.id) { saved ->
                    saved.copy(status = DownloadStatus.FAILED, error = app.getString(R.string.download_failed_user))
                }
                _events.emit(UiEvent(R.string.download_failed))
            }
        }
    }

    fun pause(taskId: String) = DownloadController.pause(app, taskId)
    fun resume(taskId: String) = DownloadController.resume(app, taskId)
    fun retry(taskId: String) = DownloadController.retry(app, taskId)
    fun cancel(taskId: String) = DownloadController.cancel(app, taskId)

    fun delete(taskId: String) {
        viewModelScope.launch {
            val task = repository.task(taskId) ?: return@launch
            if (task.isActive) DownloadController.cancel(app, taskId)
            repository.deleteTask(taskId)
            DownloadController.cleanTaskFiles(app, taskId)
            _events.emit(UiEvent(R.string.history_item_deleted))
        }
    }

    fun clearFinished() {
        viewModelScope.launch {
            tasks.value.filterNot { it.isActive || it.status == DownloadStatus.PAUSED }
                .forEach { DownloadController.cleanTaskFiles(app, it.id) }
            repository.clearFinished()
            _events.emit(UiEvent(R.string.history_cleared))
        }
    }

    fun setWifiOnly(enabled: Boolean) = updateSettings { it.copy(wifiOnly = enabled) }
    fun setDynamicColor(enabled: Boolean) = updateSettings { it.copy(dynamicColor = enabled) }
    fun setThemeMode(mode: ThemeMode) = updateSettings { it.copy(themeMode = mode) }
    fun setOutputFolder(folder: String) = updateSettings { it.copy(outputFolder = folder) }
    fun setFileNameMode(mode: FileNameMode) = updateSettings { it.copy(fileNameMode = mode) }
    fun setMaxConcurrentDownloads(count: Int) = updateSettings {
        it.copy(
            maxConcurrentDownloads = count.coerceIn(
                AppSettings.MIN_CONCURRENT_DOWNLOADS,
                AppSettings.MAX_CONCURRENT_DOWNLOADS,
            ),
        )
    }

    fun setMaxSpeedKbps(kbps: Int) = updateSettings { it.copy(maxSpeedKbps = kbps.coerceAtLeast(0)) }

    fun setDefaultAudioFormat(format: AudioOutputFormat) {
        _state.value = _state.value.copy(selectedAudioOutputFormat = format)
        updateSettings { it.copy(defaultAudioFormat = format) }
    }

    fun setVaultBiometricEnabled(enabled: Boolean) = updateSettings {
        it.copy(vaultBiometricEnabled = enabled)
    }

    fun setupVaultPin(pin: String): Boolean {
        if (!VaultPinCodec.isValidPinFormat(pin)) return false
        vaultManager.setPin(pin)
        _state.value = _state.value.copy(vaultUnlocked = true)
        viewModelScope.launch { _events.emit(UiEvent(R.string.vault_pin_saved)) }
        return true
    }

    fun changeVaultPin(currentPin: String, newPin: String): PinVerifyResult {
        val verify = vaultManager.verifyPin(currentPin)
        if (verify is PinVerifyResult.Success) {
            if (!VaultPinCodec.isValidPinFormat(newPin)) {
                return PinVerifyResult.Invalid(0)
            }
            vaultManager.setPin(newPin)
            viewModelScope.launch { _events.emit(UiEvent(R.string.vault_pin_saved)) }
        }
        return verify
    }

    fun unlockVaultWithPin(pin: String): PinVerifyResult {
        val result = vaultManager.verifyPin(pin)
        if (result is PinVerifyResult.Success) {
            vaultManager.refresh()
            _state.value = _state.value.copy(vaultUnlocked = true)
        }
        return result
    }

    fun unlockVaultBiometric() {
        vaultManager.refresh()
        _state.value = _state.value.copy(vaultUnlocked = true)
    }

    fun lockVault() {
        _state.value = _state.value.copy(vaultUnlocked = false)
    }

    fun vaultFileFor(item: VaultItem): File = vaultManager.fileFor(item)

    fun deleteVaultItem(itemId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val deleted = vaultManager.deleteItem(itemId)
            if (deleted) {
                _events.emit(UiEvent(R.string.vault_item_deleted))
            }
        }
    }

    fun exportVaultItemToGallery(itemId: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val folder = settings.value.outputFolder
            val exported = runCatching {
                vaultManager.exportToGallery(app, itemId, folder)
            }.getOrNull()
            if (exported != null) {
                _events.emit(UiEvent(R.string.vault_exported_to_gallery))
            } else {
                _events.emit(UiEvent(R.string.vault_export_failed))
            }
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch { repository.updateSettings(transform) }
    }

    private fun userFacingError(error: Throwable): String {
        if (error is IllegalArgumentException) return app.getString(R.string.invalid_url)
        if (error is ApiException) {
            return when (error.code) {
                "unsupported_platform" -> app.getString(R.string.error_unsupported_platform)
                "private_or_login_required" -> app.getString(R.string.error_private_or_login_required)
                "bot_check_required" -> app.getString(R.string.error_bot_check_required)
                "video_unavailable" -> app.getString(R.string.error_video_unavailable)
                "video_too_long" -> app.getString(R.string.error_video_too_long)
                "rate_limited" -> app.getString(R.string.error_rate_limited)
                "playlist_empty" -> app.getString(R.string.playlist_empty)
                else -> app.getString(R.string.analysis_failed)
            }
        }
        return app.getString(R.string.analysis_failed)
    }
}
