package com.anas_mugally.videodownloader.ui

import android.Manifest
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.anas_mugally.videodownloader.MainActivity
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.data.MyAppAd
import com.anas_mugally.videodownloader.domain.DownloadTask
import com.anas_mugally.videodownloader.download.DownloadService
import kotlinx.coroutines.flow.collectLatest

data class AppLaunchData(
    val screen: String? = null,
    val taskId: String? = null,
    val play: Boolean = false,
    val browserUrl: String? = null,
    val pendingVideoUrl: String? = null,
    val deepLinkUrl: String? = null,
    val sequence: Long = 0L,
)

private enum class AppDestination(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
) {
    HOME(R.string.home, R.drawable.ic_home),
    BROWSER(R.string.browser, R.drawable.ic_browser),
    DOWNLOADS(R.string.downloads, R.drawable.ic_download),
    VAULT(R.string.vault, R.drawable.ic_lock),
    SETTINGS(R.string.settings, R.drawable.ic_settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllVideoDownloaderApp(
    launchData: AppLaunchData,
    foregroundFocusSequence: Long = 0L,
    lockVaultSignal: Long = 0L,
    viewModel: MainViewModel,
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val engineState by viewModel.engineState.collectAsStateWithLifecycle()
    val currentAd by viewModel.currentAd.collectAsStateWithLifecycle()
    val vaultItems by viewModel.vaultItems.collectAsStateWithLifecycle()
    val vaultPinConfigured by viewModel.vaultPinConfigured.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var destination by rememberSaveable { mutableStateOf(AppDestination.HOME) }
    var browserMounted by rememberSaveable { mutableStateOf(false) }
    var handledLaunchSequence by remember { mutableLongStateOf(Long.MIN_VALUE) }
    var handledPlaySequence by remember { mutableLongStateOf(Long.MIN_VALUE) }
    var handledBrowserSequence by remember { mutableLongStateOf(Long.MIN_VALUE) }
    var handledDeepLinkSequence by remember { mutableLongStateOf(Long.MIN_VALUE) }
    var pendingDownloadAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var notificationsGranted by remember {
        mutableStateOf(
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
    }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        notificationsGranted = granted
        pendingDownloadAction?.let { action ->
            pendingDownloadAction = null
            action()
        }
    }

    LaunchedEffect(destination) {
        if (destination == AppDestination.BROWSER) {
            browserMounted = true
        }
        com.anas_mugally.videodownloader.data.AppTelemetry.logScreen(destination.name.lowercase())
    }

    LaunchedEffect(lockVaultSignal) {
        if (lockVaultSignal > 0L) {
            viewModel.lockVault()
        }
    }

    // Legitimate foreground-only clipboard check when the app gains window focus.
    LaunchedEffect(foregroundFocusSequence) {
        if (foregroundFocusSequence <= 0L) return@LaunchedEffect
        val clipText = runCatching {
            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
            clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
        }.getOrNull()
        viewModel.checkForegroundClipboard(clipText)
    }

    // Handle navigation intent extras ONCE per intent sequence (never re-fired on task progress updates).
    LaunchedEffect(launchData.sequence) {
        if (launchData.sequence == handledLaunchSequence) return@LaunchedEffect
        handledLaunchSequence = launchData.sequence
        when (launchData.screen) {
            MainActivity.SCREEN_DOWNLOADS -> destination = AppDestination.DOWNLOADS
            MainActivity.SCREEN_VAULT -> destination = AppDestination.VAULT
            MainActivity.SCREEN_SETTINGS -> destination = AppDestination.SETTINGS
            MainActivity.SCREEN_BROWSER -> {
                if (launchData.sequence != handledBrowserSequence) {
                    handledBrowserSequence = launchData.sequence
                    launchData.browserUrl?.let { targetUrl ->
                        viewModel.openBrowserUrl(targetUrl, launchData.pendingVideoUrl)
                    }
                    browserMounted = true
                    destination = AppDestination.BROWSER
                }
            }
        }
        if (!launchData.deepLinkUrl.isNullOrBlank() && launchData.sequence != handledDeepLinkSequence) {
            handledDeepLinkSequence = launchData.sequence
            viewModel.consumeTextOrLinks(launchData.deepLinkUrl, autoAnalyzeSingle = true)
            destination = AppDestination.HOME
        }
    }

    // Only auto-open completed media when explicitly launched with EXTRA_PLAY from a notification.
    LaunchedEffect(launchData.sequence, tasks) {
        if (launchData.play && launchData.sequence != handledPlaySequence && launchData.taskId != null) {
            val task = tasks.firstOrNull { it.id == launchData.taskId && it.outputUri != null }
            if (task != null) {
                handledPlaySequence = launchData.sequence
                if (isVaultTask(task)) {
                    destination = AppDestination.VAULT
                } else {
                    openDownloadedMediaExternally(context, task)
                }
            }
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collectLatest { event ->
            val message = if (event.arg != null) {
                context.getString(event.message, event.arg)
            } else {
                context.getString(event.message)
            }
            snackbarHostState.showSnackbar(message)
        }
    }

    fun runWithNotificationPermission(action: () -> Unit) {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingDownloadAction = action
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    val requestDownload = {
        runWithNotificationPermission {
            viewModel.enqueueSelectedDownload()
            destination = AppDestination.DOWNLOADS
        }
    }

    val requestQuickDownload = {
        runWithNotificationPermission {
            viewModel.enqueueQuickPresetDownload()
            destination = AppDestination.DOWNLOADS
        }
    }

    val requestBatchDownload = {
        runWithNotificationPermission {
            viewModel.enqueueSelectedBatchLinks()
            destination = AppDestination.DOWNLOADS
        }
    }

    val requestPlaylistDownload = {
        runWithNotificationPermission {
            viewModel.enqueueSelectedPlaylist()
            destination = AppDestination.DOWNLOADS
        }
    }

    val openSourceInBrowser: (String) -> Unit = { url ->
        viewModel.openBrowserUrl(url, null)
        browserMounted = true
        destination = AppDestination.BROWSER
    }

    val redownloadOtherQuality: (String) -> Unit = { url ->
        viewModel.consumeTextOrLinks(url, autoAnalyzeSingle = true)
        destination = AppDestination.HOME
    }

    val copySourceUrl: (String) -> Unit = { url ->
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("url", url))
        viewModel.notifyLinkCopied()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (destination != AppDestination.BROWSER) {
                CenterAlignedTopAppBar(
                    title = {
                        Text(
                            if (destination == AppDestination.HOME) context.getString(R.string.app_name)
                            else context.getString(destination.label),
                        )
                    },
                    actions = {
                        if (destination == AppDestination.HOME) {
                            IconButton(onClick = { destination = AppDestination.SETTINGS }) {
                                Icon(painterResource(R.drawable.ic_settings), contentDescription = context.getString(R.string.settings))
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            NavigationBar {
                AppDestination.entries.forEach { item ->
                    NavigationBarItem(
                        selected = destination == item,
                        onClick = { destination = item },
                        icon = { Icon(painterResource(item.icon), contentDescription = null) },
                        label = {
                            Text(
                                text = context.getString(item.label),
                                maxLines = 1,
                            )
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            // Keep BrowserScreen mounted after first visit so switching tabs never destroys/reloads the WebView.
            if (browserMounted) {
                BrowserScreen(
                    initialUrl = state.browserInitialUrl,
                    pendingVideoUrl = state.pendingRetryUrlAfterLogin,
                    signedInPlatforms = state.signedInPlatforms,
                    onDownloadCurrentUrl = { url ->
                        viewModel.openUrlFromBrowser(url)
                        destination = AppDestination.HOME
                    },
                    onLoginCompleted = { videoUrl ->
                        viewModel.completeLoginAndRetry(videoUrl)
                        destination = AppDestination.HOME
                    },
                    onSignedInChanged = viewModel::refreshSignedInPlatforms,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                    isVisible = destination == AppDestination.BROWSER,
                    navigationSequence = state.browserNavigationSequence,
                )
            }

            if (destination != AppDestination.BROWSER) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    when (destination) {
                        AppDestination.HOME -> HomeWithAdScreen(
                            contentPadding = padding,
                            state = state,
                            engineState = engineState,
                            ad = currentAd,
                            onUrlChange = viewModel::setUrl,
                            onAnalyze = viewModel::analyze,
                            onLoadPlaylist = { viewModel.loadPlaylist(state.url) },
                            onApplyClipboardBanner = viewModel::applyClipboardBanner,
                            onDismissClipboardBanner = viewModel::dismissClipboardBanner,
                            onToggleDetectedLink = viewModel::toggleDetectedLink,
                            onSelectAllDetectedLinks = viewModel::selectAllDetectedLinks,
                            onOpenSingleDetectedLink = viewModel::openSingleDetectedLink,
                            onDownloadSelectedBatchLinks = requestBatchDownload,
                            onTogglePlaylistItem = viewModel::togglePlaylistItem,
                            onSelectAllPlaylistItems = viewModel::selectAllPlaylistItems,
                            onOpenSinglePlaylistItem = viewModel::openSinglePlaylistItem,
                            onDownloadSelectedPlaylist = requestPlaylistDownload,
                            onKindSelected = viewModel::selectKind,
                            onQuickPresetSelected = viewModel::selectQuickPreset,
                            onQuickDownload = requestQuickDownload,
                            onSignInToPlatform = { platform ->
                                viewModel.openBrowserForLogin(platform, state.url)
                                browserMounted = true
                                destination = AppDestination.BROWSER
                            },
                            onFormatSelected = viewModel::selectFormat,
                            onAudioTrackSelected = viewModel::selectAudioTrack,
                            onSubtitleSelected = viewModel::selectSubtitle,
                            onSubtitleDownload = viewModel::downloadSelectedSubtitle,
                            onAudioOutputFormatSelected = viewModel::setAudioOutputFormat,
                            onTrimEnabledChanged = viewModel::setTrimEnabled,
                            onTrimRangeChanged = viewModel::setTrimRange,
                            onSaveToVaultChanged = viewModel::setSaveToVault,
                            onDownload = requestDownload,
                            onAdClick = { ad ->
                                viewModel.recordAdClick(ad)
                                openAd(context, ad)
                            },
                        )

                        AppDestination.DOWNLOADS -> DownloadsScreen(
                            contentPadding = padding,
                            tasks = tasks,
                            onPause = viewModel::pause,
                            onResume = viewModel::resume,
                            onRetry = viewModel::retry,
                            onCancel = viewModel::cancel,
                            onDelete = viewModel::delete,
                            onClearFinished = viewModel::clearFinished,
                            onPlay = { task ->
                                if (isVaultTask(task)) {
                                    destination = AppDestination.VAULT
                                } else {
                                    openDownloadedMediaExternally(context, task)
                                }
                            },
                            onShare = { task -> shareDownloadedMedia(context, task) },
                            onOpenVault = { destination = AppDestination.VAULT },
                            onRedownloadOtherQuality = redownloadOtherQuality,
                            onOpenSourceUrl = openSourceInBrowser,
                            onCopySourceUrl = copySourceUrl,
                        )

                        AppDestination.VAULT -> VaultScreen(
                            contentPadding = padding,
                            pinConfigured = vaultPinConfigured,
                            unlocked = state.vaultUnlocked,
                            biometricEnabled = settings.vaultBiometricEnabled,
                            items = vaultItems,
                            onSetupPin = viewModel::setupVaultPin,
                            onUnlockWithPin = viewModel::unlockVaultWithPin,
                            onUnlockBiometric = viewModel::unlockVaultBiometric,
                            onLock = viewModel::lockVault,
                            onFileFor = viewModel::vaultFileFor,
                            onExportToGallery = viewModel::exportVaultItemToGallery,
                            onDeleteItem = viewModel::deleteVaultItem,
                            onRedownloadOtherQuality = redownloadOtherQuality,
                            onOpenSourceUrl = openSourceInBrowser,
                            onCopySourceUrl = copySourceUrl,
                        )

                        AppDestination.SETTINGS -> SettingsScreen(
                            contentPadding = padding,
                            settings = settings,
                            engineState = engineState,
                            notificationsGranted = notificationsGranted,
                            signedInPlatforms = state.signedInPlatforms,
                            vaultPinConfigured = vaultPinConfigured,
                            onSignInPlatform = { platform ->
                                viewModel.openBrowserForLogin(platform, null)
                                browserMounted = true
                                destination = AppDestination.BROWSER
                            },
                            onSignOutPlatform = viewModel::clearPlatformSession,
                            onWifiOnlyChanged = viewModel::setWifiOnly,
                            onDynamicColorChanged = viewModel::setDynamicColor,
                            onThemeModeChanged = viewModel::setThemeMode,
                            onOutputFolderSaved = viewModel::setOutputFolder,
                            onFileNameModeChanged = viewModel::setFileNameMode,
                            onMaxConcurrentChanged = viewModel::setMaxConcurrentDownloads,
                            onMaxSpeedKbpsChanged = viewModel::setMaxSpeedKbps,
                            onDefaultAudioFormatChanged = viewModel::setDefaultAudioFormat,
                            onVaultBiometricChanged = viewModel::setVaultBiometricEnabled,
                            onChangeVaultPin = viewModel::changeVaultPin,
                            onSetupVaultPin = viewModel::setupVaultPin,
                            onOpenVault = { destination = AppDestination.VAULT },
                            onRequestNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                        )

                        AppDestination.BROWSER -> Unit
                    }
                }
            }
        }
    }
}

private fun isVaultTask(task: DownloadTask): Boolean =
    task.saveToVault || task.outputUri?.startsWith(DownloadService.VAULT_URI_PREFIX) == true

private fun openAd(context: Context, ad: MyAppAd) {
    val uri = runCatching { Uri.parse(ad.urlApp) }.getOrNull() ?: return
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
}

private fun openDownloadedMediaExternally(context: Context, task: DownloadTask) {
    if (isVaultTask(task)) return
    val uri = task.outputUri?.let(Uri::parse) ?: return
    val mimeType = task.outputMimeType ?: if (task.kind.name == "AUDIO") "audio/*" else "video/*"
    val viewIntent = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, mimeType)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        clipData = ClipData.newUri(context.contentResolver, task.outputName ?: task.title, uri)
    }
    runCatching { context.startActivity(viewIntent) }
        .recoverCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "*/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    clipData = viewIntent.clipData
                },
            )
        }
}

private fun shareDownloadedMedia(context: Context, task: DownloadTask) {
    if (isVaultTask(task)) return
    val uri = task.outputUri?.let(Uri::parse) ?: return
    val share = Intent(Intent.ACTION_SEND).apply {
        type = task.outputMimeType ?: "*/*"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newUri(context.contentResolver, task.outputName ?: task.title, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(share, context.getString(R.string.share_download)))
}
