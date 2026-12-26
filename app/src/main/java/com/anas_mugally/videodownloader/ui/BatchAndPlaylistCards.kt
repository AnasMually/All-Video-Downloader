package com.anas_mugally.videodownloader.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.PlaylistInfo
import com.anas_mugally.videodownloader.domain.QuickQualityPreset
import com.anas_mugally.videodownloader.domain.UrlTools
import java.util.Locale

@Composable
fun ClipboardBannerCard(
    urls: List<String>,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (urls.isEmpty()) return
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(18.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_content_paste),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (urls.size == 1) {
                        stringResource(R.string.clipboard_link_found)
                    } else {
                        stringResource(R.string.clipboard_links_found, urls.size)
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    text = urls.first(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                )
            }
            Button(onClick = onApply) {
                Text(
                    text = stringResource(if (urls.size == 1) R.string.use_link else R.string.choose_links),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.close),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
fun MultiLinkPickerCard(
    links: List<String>,
    selectedUrls: Set<String>,
    selectedKind: DownloadKind,
    selectedPresetId: String,
    onToggleLink: (String) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onOpenSingle: (String) -> Unit,
    onKindSelected: (DownloadKind) -> Unit,
    onPresetSelected: (QuickQualityPreset) -> Unit,
    onDownloadSelected: () -> Unit,
    showDownloadButton: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val allSelected = links.isNotEmpty() && links.all { it in selectedUrls }
    val selectedCount = links.count { it in selectedUrls }

    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.multi_links_title, links.size),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.multi_links_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onSelectAll(!allSelected) }) {
                    Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all))
                }
            }

            CompactQualityPresetStrip(
                selectedKind = selectedKind,
                selectedPresetId = selectedPresetId,
                onKindSelected = onKindSelected,
                onPresetSelected = onPresetSelected,
            )

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                links.forEachIndexed { idx, link ->
                    val checked = link in selectedUrls
                    Surface(
                        color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleLink(link) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { onToggleLink(link) })
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "${idx + 1}. ${UrlTools.quickTitleFromUrl(link)}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = link,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onOpenSingle(link) }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = stringResource(R.string.show_qualities),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (showDownloadButton) {
                Button(
                    onClick = onDownloadSelected,
                    enabled = selectedCount > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.download_selected_count, selectedCount))
                }
            }
        }
    }
}

@Composable
fun PlaylistPickerCard(
    playlist: PlaylistInfo,
    selectedUrls: Set<String>,
    selectedKind: DownloadKind,
    selectedPresetId: String,
    onToggleItem: (String) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onOpenSingle: (String) -> Unit,
    onKindSelected: (DownloadKind) -> Unit,
    onPresetSelected: (QuickQualityPreset) -> Unit,
    onDownloadSelected: () -> Unit,
    showDownloadButton: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val allSelected = playlist.items.isNotEmpty() && playlist.items.all { it.url in selectedUrls }
    val selectedCount = playlist.items.count { it.url in selectedUrls }

    ElevatedCard(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = playlist.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val meta = listOfNotNull(
                        playlist.uploader,
                        stringResource(R.string.playlist_videos_count, playlist.items.size),
                    ).joinToString(" • ")
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onSelectAll(!allSelected) }) {
                    Text(stringResource(if (allSelected) R.string.deselect_all else R.string.select_all))
                }
            }

            CompactQualityPresetStrip(
                selectedKind = selectedKind,
                selectedPresetId = selectedPresetId,
                onKindSelected = onKindSelected,
                onPresetSelected = onPresetSelected,
            )

            HorizontalDivider()

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                playlist.items.forEach { item ->
                    val checked = item.url in selectedUrls
                    Surface(
                        color = if (checked) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.surface,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleItem(item.url) }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Checkbox(checked = checked, onCheckedChange = { onToggleItem(item.url) })
                            if (!item.thumbnailUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = item.thumbnailUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(width = 72.dp, height = 44.dp)
                                        .clip(RoundedCornerShape(8.dp)),
                                )
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = "${item.index}. ${item.title}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val sub = listOfNotNull(
                                    item.uploader,
                                    item.durationSeconds?.let(::formatCompactDuration),
                                ).joinToString(" • ")
                                if (sub.isNotBlank()) {
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            IconButton(onClick = { onOpenSingle(item.url) }) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_search),
                                    contentDescription = stringResource(R.string.show_qualities),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }

            if (showDownloadButton) {
                Button(
                    onClick = onDownloadSelected,
                    enabled = selectedCount > 0,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.download_selected_count, selectedCount))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun CompactQualityPresetStrip(
    selectedKind: DownloadKind,
    selectedPresetId: String,
    onKindSelected: (DownloadKind) -> Unit,
    onPresetSelected: (QuickQualityPreset) -> Unit,
) {
    val videoPresets = listOf(
        QuickQualityPreset.BEST,
        QuickQualityPreset.P1080,
        QuickQualityPreset.P720,
        QuickQualityPreset.P480,
        QuickQualityPreset.P360,
    )
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = selectedKind == DownloadKind.VIDEO,
                onClick = {
                    onKindSelected(DownloadKind.VIDEO)
                    if (selectedPresetId == QuickQualityPreset.AUDIO_BEST.formatId) {
                        onPresetSelected(QuickQualityPreset.P720)
                    }
                },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                icon = { Icon(painterResource(R.drawable.ic_movie), contentDescription = null) },
            ) { Text(stringResource(R.string.video_mp4)) }
            SegmentedButton(
                selected = selectedKind == DownloadKind.AUDIO,
                onClick = {
                    onKindSelected(DownloadKind.AUDIO)
                    onPresetSelected(QuickQualityPreset.AUDIO_BEST)
                },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                icon = { Icon(painterResource(R.drawable.ic_headphones), contentDescription = null) },
            ) { Text(stringResource(R.string.audio_m4a)) }
        }
        if (selectedKind == DownloadKind.VIDEO) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                videoPresets.forEach { preset ->
                    val label = if (preset == QuickQualityPreset.BEST) {
                        stringResource(R.string.quick_quality_best)
                    } else {
                        preset.defaultLabel
                    }
                    FilterChip(
                        selected = selectedPresetId == preset.formatId,
                        onClick = { onPresetSelected(preset) },
                        label = { Text(label) },
                    )
                }
            }
        }
    }
}

private fun formatCompactDuration(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = (seconds % 3600) / 60
    val secs = seconds % 60
    return if (hours > 0) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, secs)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", minutes, secs)
    }
}
