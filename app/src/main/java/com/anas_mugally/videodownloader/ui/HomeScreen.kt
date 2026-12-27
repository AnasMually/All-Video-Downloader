package com.anas_mugally.videodownloader.ui

import android.content.ClipboardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.data.EngineState
import com.anas_mugally.videodownloader.data.LoginPlatform
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.MediaFormat
import com.anas_mugally.videodownloader.domain.QuickQualityPreset
import com.anas_mugally.videodownloader.domain.UrlTools
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    contentPadding: PaddingValues,
    state: MainUiState,
    engineState: EngineState,
    onUrlChange: (String) -> Unit,
    onAnalyze: () -> Unit,
    onLoadPlaylist: () -> Unit,
    onApplyClipboardBanner: () -> Unit,
    onDismissClipboardBanner: () -> Unit,
    onToggleDetectedLink: (String) -> Unit,
    onSelectAllDetectedLinks: (Boolean) -> Unit,
    onOpenSingleDetectedLink: (String) -> Unit,
    onDownloadSelectedBatchLinks: () -> Unit,
    onTogglePlaylistItem: (String) -> Unit,
    onSelectAllPlaylistItems: (Boolean) -> Unit,
    onOpenSinglePlaylistItem: (String) -> Unit,
    onDownloadSelectedPlaylist: () -> Unit,
    onKindSelected: (DownloadKind) -> Unit,
    onQuickPresetSelected: (QuickQualityPreset) -> Unit,
    onQuickDownload: () -> Unit,
    onSignInToPlatform: (LoginPlatform) -> Unit,
    onFormatSelected: (String) -> Unit,
    onAudioTrackSelected: (String) -> Unit,
    onSubtitleSelected: (String) -> Unit,
    onSubtitleDownload: () -> Unit,
    onAudioOutputFormatSelected: (AudioOutputFormat) -> Unit,
    onTrimEnabledChanged: (Boolean) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    onSaveToVaultChanged: (Boolean) -> Unit,
    onDownload: () -> Unit,
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.hero_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(R.string.supported_platforms),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (state.clipboardBannerUrls.isNotEmpty()) {
            item {
                ClipboardBannerCard(
                    urls = state.clipboardBannerUrls,
                    onApply = onApplyClipboardBanner,
                    onDismiss = onDismissClipboardBanner,
                )
            }
        }

        if (engineState.initializing) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.preparing_download_engine))
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = state.url,
                onValueChange = onUrlChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.video_link)) },
                placeholder = { Text(stringResource(R.string.video_link_hint)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_link), contentDescription = null) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(
                            onClick = {
                                val clipboard = context.getSystemService(ClipboardManager::class.java)
                                val text = clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                                if (text.isNotBlank()) onUrlChange(text)
                            },
                        ) {
                            Icon(painterResource(R.drawable.ic_content_paste), contentDescription = null)
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.paste))
                        }
                        if (state.url.isNotBlank()) {
                            IconButton(onClick = { onUrlChange("") }) {
                                Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.clear))
                            }
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { onAnalyze() }),
            )
        }

        item {
            Button(
                onClick = onAnalyze,
                enabled = !state.analyzing && !state.loadingPlaylist && state.url.isNotBlank(),
                modifier = Modifier.fillMaxWidth().height(56.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                if (state.analyzing || state.loadingPlaylist) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = MaterialTheme.colorScheme.onPrimary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                } else {
                    Icon(painterResource(R.drawable.ic_search), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    when {
                        state.loadingPlaylist -> stringResource(R.string.loading_playlist)
                        state.analyzing -> stringResource(R.string.analyzing_link)
                        else -> stringResource(R.string.show_qualities)
                    },
                )
            }
        }

        if (state.detectedLinks.size >= 2) {
            item {
                MultiLinkPickerCard(
                    links = state.detectedLinks,
                    selectedUrls = state.selectedBatchUrls,
                    selectedKind = state.selectedKind,
                    selectedPresetId = state.selectedQuickPresetId,
                    onToggleLink = onToggleDetectedLink,
                    onSelectAll = onSelectAllDetectedLinks,
                    onOpenSingle = onOpenSingleDetectedLink,
                    onKindSelected = onKindSelected,
                    onPresetSelected = onQuickPresetSelected,
                    onDownloadSelected = onDownloadSelectedBatchLinks,
                )
            }
            item {
                TrimAndOptionsCard(
                    selectedKind = state.selectedKind,
                    audioOutputFormat = state.selectedAudioOutputFormat,
                    onAudioOutputFormatSelected = onAudioOutputFormatSelected,
                    durationSeconds = null,
                    trimEnabled = false,
                    trimStartSeconds = 0L,
                    trimEndSeconds = 0L,
                    onTrimEnabledChanged = {},
                    onTrimRangeChanged = { _, _ -> },
                    saveToVault = state.saveToVault,
                    onSaveToVaultChanged = onSaveToVaultChanged,
                    showTrim = false,
                )
            }
        }

        state.playlist?.let { playlist ->
            item {
                PlaylistPickerCard(
                    playlist = playlist,
                    selectedUrls = state.selectedPlaylistUrls,
                    selectedKind = state.selectedKind,
                    selectedPresetId = state.selectedQuickPresetId,
                    onToggleItem = onTogglePlaylistItem,
                    onSelectAll = onSelectAllPlaylistItems,
                    onOpenSingle = onOpenSinglePlaylistItem,
                    onKindSelected = onKindSelected,
                    onPresetSelected = onQuickPresetSelected,
                    onDownloadSelected = onDownloadSelectedPlaylist,
                )
            }
            item {
                TrimAndOptionsCard(
                    selectedKind = state.selectedKind,
                    audioOutputFormat = state.selectedAudioOutputFormat,
                    onAudioOutputFormatSelected = onAudioOutputFormatSelected,
                    durationSeconds = null,
                    trimEnabled = false,
                    trimStartSeconds = 0L,
                    trimEndSeconds = 0L,
                    onTrimEnabledChanged = {},
                    onTrimRangeChanged = { _, _ -> },
                    saveToVault = state.saveToVault,
                    onSaveToVaultChanged = onSaveToVaultChanged,
                    showTrim = false,
                )
            }
        }

        if (state.analyzing && state.media == null) {
            item {
                ElevatedCard(shape = RoundedCornerShape(22.dp)) {
                    QuickQualitySelector(
                        selectedKind = state.selectedKind,
                        selectedPresetId = state.selectedQuickPresetId,
                        onKindSelected = onKindSelected,
                        onPresetSelected = onQuickPresetSelected,
                        showDownloadButton = true,
                        downloadEnabled = state.url.isNotBlank(),
                        onDownloadClick = onQuickDownload,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            item {
                TrimAndOptionsCard(
                    selectedKind = state.selectedKind,
                    audioOutputFormat = state.selectedAudioOutputFormat,
                    onAudioOutputFormatSelected = onAudioOutputFormatSelected,
                    durationSeconds = null,
                    trimEnabled = false,
                    trimStartSeconds = 0L,
                    trimEndSeconds = 0L,
                    onTrimEnabledChanged = {},
                    onTrimRangeChanged = { _, _ -> },
                    saveToVault = state.saveToVault,
                    onSaveToVaultChanged = onSaveToVaultChanged,
                    showTrim = false,
                )
            }
        }

        state.error?.let { error ->
            item {
                OutlinedCard(colors = CardDefaults.outlinedCardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                    Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                        Icon(
                            painterResource(R.drawable.ic_error),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(error, color = MaterialTheme.colorScheme.onErrorContainer)
                            state.loginRequiredPlatform?.let { platform ->
                                Button(onClick = { onSignInToPlatform(platform) }) {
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

        state.media?.let { media ->
            item {
                ElevatedCard(shape = RoundedCornerShape(24.dp)) {
                    Column {
                        AsyncImage(
                            model = media.thumbnailUrl,
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth().height(200.dp),
                        )
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = media.title,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (media.extractor.isNotBlank()) {
                                    AssistChip(onClick = {}, label = { Text(media.extractor) })
                                }
                                media.durationSeconds?.let {
                                    Text(
                                        text = formatDuration(it),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (UrlTools.isPlaylistUrl(state.url)) {
                                TextButton(onClick = onLoadPlaylist) {
                                    Icon(painterResource(R.drawable.ic_movie), contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.load_full_playlist))
                                }
                            }
                        }
                    }
                }
            }

            val videoFormats = media.formats.filter(MediaFormat::hasVideo)
            val audioFormats = media.formats.filter { it.hasAudio && !it.hasVideo }
                .ifEmpty { media.formats.filter(MediaFormat::hasAudio) }
            item {
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    SegmentedButton(
                        selected = state.selectedKind == DownloadKind.VIDEO,
                        onClick = { onKindSelected(DownloadKind.VIDEO) },
                        enabled = videoFormats.isNotEmpty(),
                        shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        icon = { Icon(painterResource(R.drawable.ic_movie), contentDescription = null) },
                    ) { Text(stringResource(R.string.video)) }
                    SegmentedButton(
                        selected = state.selectedKind == DownloadKind.AUDIO,
                        onClick = { onKindSelected(DownloadKind.AUDIO) },
                        enabled = audioFormats.isNotEmpty(),
                        shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        icon = { Icon(painterResource(R.drawable.ic_headphones), contentDescription = null) },
                    ) { Text(stringResource(R.string.audio)) }
                }
            }

            item {
                Text(
                    text = stringResource(R.string.choose_quality),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }

            val shownFormats = if (state.selectedKind == DownloadKind.AUDIO) audioFormats else videoFormats
            val selectedId = if (state.selectedKind == DownloadKind.AUDIO) state.selectedAudioFormatId else state.selectedVideoFormatId
            items(shownFormats, key = MediaFormat::formatId) { format ->
                FormatChoiceCard(
                    format = format,
                    kind = state.selectedKind,
                    selected = selectedId == format.formatId,
                    onClick = { onFormatSelected(format.formatId) },
                )
            }

            val selectedFormat = shownFormats.firstOrNull { it.formatId == selectedId }
            val shouldChooseAudioTrack = media.audioTracks.isNotEmpty() &&
                (state.selectedKind == DownloadKind.AUDIO || selectedFormat?.requiresMerge == true)
            if (shouldChooseAudioTrack) {
                item {
                    AudioTrackSelector(
                        tracks = media.audioTracks,
                        selectedId = state.selectedAudioTrackId,
                        onSelected = onAudioTrackSelected,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            if (media.subtitles.isNotEmpty()) {
                item {
                    SubtitleSelector(
                        tracks = media.subtitles,
                        selectedId = state.selectedSubtitleId,
                        onSelected = onSubtitleSelected,
                        onDownload = onSubtitleDownload,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            item {
                TrimAndOptionsCard(
                    selectedKind = state.selectedKind,
                    audioOutputFormat = state.selectedAudioOutputFormat,
                    onAudioOutputFormatSelected = onAudioOutputFormatSelected,
                    durationSeconds = media.durationSeconds,
                    trimEnabled = state.trimEnabled,
                    trimStartSeconds = state.trimStartSeconds,
                    trimEndSeconds = state.trimEndSeconds,
                    onTrimEnabledChanged = onTrimEnabledChanged,
                    onTrimRangeChanged = onTrimRangeChanged,
                    saveToVault = state.saveToVault,
                    onSaveToVaultChanged = onSaveToVaultChanged,
                    showTrim = true,
                )
            }

            item {
                Button(
                    onClick = onDownload,
                    enabled = selectedId != null,
                    modifier = Modifier.fillMaxWidth().height(58.dp),
                    shape = RoundedCornerShape(18.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.start_download))
                }
                Text(
                    text = stringResource(R.string.legal_download_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
    }
}

private fun formatDuration(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val remainingSeconds = seconds % 60
    return if (hours > 0) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, remainingSeconds)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", minutes, remainingSeconds)
    }
}
