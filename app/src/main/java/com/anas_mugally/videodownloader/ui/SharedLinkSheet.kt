package com.anas_mugally.videodownloader.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.anas_mugally.videodownloader.MainActivity
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.MediaFormat
import kotlinx.coroutines.flow.collectLatest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SharedLinkSheet(
    sharedText: String,
    waitingForClipboard: Boolean = false,
    viewModel: MainViewModel,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentAd by viewModel.currentAd.collectAsStateWithLifecycle()
    var enqueueAfterPermission by remember { mutableStateOf(false) }

    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        if (enqueueAfterPermission) {
            enqueueAfterPermission = false
            viewModel.enqueueQuickPresetDownload()
        }
    }

    LaunchedEffect(sharedText, waitingForClipboard) {
        if (!waitingForClipboard) {
            viewModel.consumeTextOrLinks(sharedText, autoAnalyzeSingle = true)
        }
    }
    LaunchedEffect(viewModel) {
        viewModel.events.collectLatest { event ->
            val message = if (event.arg != null) {
                context.getString(event.message, event.arg)
            } else {
                context.getString(event.message)
            }
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            if (event.message == R.string.download_added_to_queue ||
                event.message == R.string.download_already_queued ||
                event.message == R.string.batch_downloads_added
            ) {
                onDismiss()
            }
        }
    }

    val requestDownload = {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            enqueueAfterPermission = true
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.enqueueQuickPresetDownload()
        }
    }

    val media = state.media
    val formats = media?.let {
        val videoFormats = it.formats.filter(MediaFormat::hasVideo)
        val audioFormats = it.formats.filter { format -> format.hasAudio && !format.hasVideo }
            .ifEmpty { it.formats.filter(MediaFormat::hasAudio) }
        if (state.selectedKind == DownloadKind.VIDEO) videoFormats else audioFormats
    }.orEmpty()
    val selectedId = if (state.selectedKind == DownloadKind.VIDEO) state.selectedVideoFormatId else state.selectedAudioFormatId
    val selectedFormat = formats.firstOrNull { it.formatId == selectedId }
    val multiSelectedCount = state.detectedLinks.count { it in state.selectedBatchUrls }
    val playlistSelectedCount = state.playlist?.items?.count { it.url in state.selectedPlaylistUrls } ?: 0

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .navigationBarsPadding(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 6.dp,
        shadowElevation = 12.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 220.dp, max = 680.dp),
        ) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.share_sheet_title),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.share_sheet_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.close))
                    }
                }

                HorizontalDivider()

                if (waitingForClipboard || state.loadingPlaylist) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.padding(vertical = 8.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        Text(
                            text = stringResource(
                                if (state.loadingPlaylist) R.string.loading_playlist else R.string.reading_clipboard,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }

                if (state.detectedLinks.size >= 2) {
                    MultiLinkPickerCard(
                        links = state.detectedLinks,
                        selectedUrls = state.selectedBatchUrls,
                        selectedKind = state.selectedKind,
                        selectedPresetId = state.selectedQuickPresetId,
                        onToggleLink = viewModel::toggleDetectedLink,
                        onSelectAll = viewModel::selectAllDetectedLinks,
                        onOpenSingle = viewModel::openSingleDetectedLink,
                        onKindSelected = viewModel::selectKind,
                        onPresetSelected = viewModel::selectQuickPreset,
                        onDownloadSelected = requestDownload,
                        showDownloadButton = false,
                    )
                    TrimAndOptionsCard(
                        selectedKind = state.selectedKind,
                        audioOutputFormat = state.selectedAudioOutputFormat,
                        onAudioOutputFormatSelected = viewModel::setAudioOutputFormat,
                        durationSeconds = null,
                        trimEnabled = false,
                        trimStartSeconds = 0L,
                        trimEndSeconds = 0L,
                        onTrimEnabledChanged = {},
                        onTrimRangeChanged = { _, _ -> },
                        saveToVault = state.saveToVault,
                        onSaveToVaultChanged = viewModel::setSaveToVault,
                        showTrim = false,
                    )
                }

                state.playlist?.let { playlist ->
                    PlaylistPickerCard(
                        playlist = playlist,
                        selectedUrls = state.selectedPlaylistUrls,
                        selectedKind = state.selectedKind,
                        selectedPresetId = state.selectedQuickPresetId,
                        onToggleItem = viewModel::togglePlaylistItem,
                        onSelectAll = viewModel::selectAllPlaylistItems,
                        onOpenSingle = viewModel::openSinglePlaylistItem,
                        onKindSelected = viewModel::selectKind,
                        onPresetSelected = viewModel::selectQuickPreset,
                        onDownloadSelected = requestDownload,
                        showDownloadButton = false,
                    )
                    TrimAndOptionsCard(
                        selectedKind = state.selectedKind,
                        audioOutputFormat = state.selectedAudioOutputFormat,
                        onAudioOutputFormatSelected = viewModel::setAudioOutputFormat,
                        durationSeconds = null,
                        trimEnabled = false,
                        trimStartSeconds = 0L,
                        trimEndSeconds = 0L,
                        onTrimEnabledChanged = {},
                        onTrimRangeChanged = { _, _ -> },
                        saveToVault = state.saveToVault,
                        onSaveToVaultChanged = viewModel::setSaveToVault,
                        showTrim = false,
                    )
                }

                if (state.analyzing && media == null) {
                    QuickQualitySelector(
                        selectedKind = state.selectedKind,
                        selectedPresetId = state.selectedQuickPresetId,
                        onKindSelected = viewModel::selectKind,
                        onPresetSelected = viewModel::selectQuickPreset,
                    )
                    TrimAndOptionsCard(
                        selectedKind = state.selectedKind,
                        audioOutputFormat = state.selectedAudioOutputFormat,
                        onAudioOutputFormatSelected = viewModel::setAudioOutputFormat,
                        durationSeconds = null,
                        trimEnabled = false,
                        trimStartSeconds = 0L,
                        trimEndSeconds = 0L,
                        onTrimEnabledChanged = {},
                        onTrimRangeChanged = { _, _ -> },
                        saveToVault = state.saveToVault,
                        onSaveToVaultChanged = viewModel::setSaveToVault,
                        showTrim = false,
                    )
                }

                state.error?.let { error ->
                    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(18.dp)) {
                        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
                            Icon(painterResource(R.drawable.ic_error), contentDescription = null)
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(error, color = MaterialTheme.colorScheme.onErrorContainer)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = viewModel::analyze) { Text(stringResource(R.string.retry)) }
                                    state.loginRequiredPlatform?.let { platform ->
                                        Button(
                                            onClick = {
                                                val intent = Intent(context, MainActivity::class.java).apply {
                                                    putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_BROWSER)
                                                    putExtra(MainActivity.EXTRA_BROWSER_URL, platform.loginUrl)
                                                    putExtra(MainActivity.EXTRA_PENDING_VIDEO_URL, state.url)
                                                    addFlags(
                                                        Intent.FLAG_ACTIVITY_NEW_TASK or
                                                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                                            Intent.FLAG_ACTIVITY_SINGLE_TOP,
                                                    )
                                                }
                                                context.startActivity(intent)
                                                onDismiss()
                                            },
                                        ) {
                                            Icon(
                                                painterResource(R.drawable.ic_login),
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp),
                                            )
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.sign_in_to_platform, platform.displayName))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                media?.let { currentMedia ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = currentMedia.thumbnailUrl,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(width = 112.dp, height = 72.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = currentMedia.title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = state.url,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    currentAd?.let { ad ->
                        MyAppAdCard(
                            ad = ad,
                            onClick = {
                                viewModel.recordAdClick(it)
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(it.urlApp)))
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val videoFormats = currentMedia.formats.filter(MediaFormat::hasVideo)
                    val audioFormats = currentMedia.formats.filter { it.hasAudio && !it.hasVideo }
                        .ifEmpty { currentMedia.formats.filter(MediaFormat::hasAudio) }
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = state.selectedKind == DownloadKind.VIDEO,
                            onClick = { viewModel.selectKind(DownloadKind.VIDEO) },
                            enabled = videoFormats.isNotEmpty(),
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                            icon = { Icon(painterResource(R.drawable.ic_movie), contentDescription = null) },
                        ) { Text(stringResource(R.string.video_mp4)) }
                        SegmentedButton(
                            selected = state.selectedKind == DownloadKind.AUDIO,
                            onClick = { viewModel.selectKind(DownloadKind.AUDIO) },
                            enabled = audioFormats.isNotEmpty(),
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                            icon = { Icon(painterResource(R.drawable.ic_headphones), contentDescription = null) },
                        ) {
                            Text(
                                if (state.selectedAudioOutputFormat == AudioOutputFormat.MP3) {
                                    stringResource(R.string.audio_mp3)
                                } else {
                                    stringResource(R.string.audio_m4a)
                                },
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.choose_quality),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        formats.forEach { format ->
                            FormatChoiceCard(
                                format = format,
                                kind = state.selectedKind,
                                selected = format.formatId == selectedId,
                                onClick = { viewModel.selectFormat(format.formatId) },
                            )
                        }
                    }

                    val shouldChooseAudioTrack = currentMedia.audioTracks.isNotEmpty() &&
                        (state.selectedKind == DownloadKind.AUDIO || selectedFormat?.requiresMerge == true)
                    if (shouldChooseAudioTrack) {
                        AudioTrackSelector(
                            tracks = currentMedia.audioTracks,
                            selectedId = state.selectedAudioTrackId,
                            onSelected = viewModel::selectAudioTrack,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    if (currentMedia.subtitles.isNotEmpty()) {
                        SubtitleSelector(
                            tracks = currentMedia.subtitles,
                            selectedId = state.selectedSubtitleId,
                            onSelected = viewModel::selectSubtitle,
                            onDownload = viewModel::downloadSelectedSubtitle,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    TrimAndOptionsCard(
                        selectedKind = state.selectedKind,
                        audioOutputFormat = state.selectedAudioOutputFormat,
                        onAudioOutputFormatSelected = viewModel::setAudioOutputFormat,
                        durationSeconds = currentMedia.durationSeconds,
                        trimEnabled = state.trimEnabled,
                        trimStartSeconds = state.trimStartSeconds,
                        trimEndSeconds = state.trimEndSeconds,
                        onTrimEnabledChanged = viewModel::setTrimEnabled,
                        onTrimRangeChanged = viewModel::setTrimRange,
                        saveToVault = state.saveToVault,
                        onSaveToVaultChanged = viewModel::setSaveToVault,
                        showTrim = true,
                    )
                }
            }

            // Fixed action area: quality/playlist/multi-link lists scroll above it, while the
            // primary download action stays reachable at the bottom of the share window.
            val showActionBar = state.detectedLinks.size >= 2 ||
                state.playlist != null ||
                media != null ||
                (state.analyzing && state.url.isNotBlank())
            if (showActionBar) {
                HorizontalDivider()
                val actionEnabled = when {
                    state.detectedLinks.size >= 2 -> multiSelectedCount > 0
                    state.playlist != null -> playlistSelectedCount > 0
                    media != null -> selectedFormat != null
                    else -> state.url.isNotBlank()
                }
                val actionLabel = when {
                    state.detectedLinks.size >= 2 -> stringResource(R.string.download_selected_count, multiSelectedCount)
                    state.playlist != null -> stringResource(R.string.download_selected_count, playlistSelectedCount)
                    media != null -> stringResource(R.string.start_download)
                    else -> stringResource(R.string.start_download_now)
                }
                Button(
                    onClick = requestDownload,
                    enabled = actionEnabled,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp)
                        .height(54.dp),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(actionLabel)
                }
            }
        }
    }
}
