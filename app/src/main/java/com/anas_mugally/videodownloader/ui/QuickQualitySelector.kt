package com.anas_mugally.videodownloader.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.QuickQualityPreset

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickQualitySelector(
    selectedKind: DownloadKind,
    selectedPresetId: String,
    onKindSelected: (DownloadKind) -> Unit,
    onPresetSelected: (QuickQualityPreset) -> Unit,
    modifier: Modifier = Modifier,
    showDownloadButton: Boolean = false,
    downloadEnabled: Boolean = true,
    onDownloadClick: (() -> Unit)? = null,
) {
    val videoPresets = listOf(
        QuickQualityPreset.BEST,
        QuickQualityPreset.P1080,
        QuickQualityPreset.P720,
        QuickQualityPreset.P480,
        QuickQualityPreset.P360,
    )
    val presets = if (selectedKind == DownloadKind.AUDIO) {
        listOf(QuickQualityPreset.AUDIO_BEST)
    } else {
        videoPresets
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            text = stringResource(R.string.loading_exact_qualities),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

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
            ) {
                Text(stringResource(R.string.video_mp4))
            }
            SegmentedButton(
                selected = selectedKind == DownloadKind.AUDIO,
                onClick = {
                    onKindSelected(DownloadKind.AUDIO)
                    onPresetSelected(QuickQualityPreset.AUDIO_BEST)
                },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                icon = { Icon(painterResource(R.drawable.ic_headphones), contentDescription = null) },
            ) {
                Text(stringResource(R.string.audio_m4a))
            }
        }

        Text(
            text = stringResource(R.string.quick_quality_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
        )

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { preset ->
                val label = when (preset) {
                    QuickQualityPreset.BEST -> stringResource(R.string.quick_quality_best)
                    QuickQualityPreset.AUDIO_BEST -> stringResource(R.string.quick_quality_audio)
                    else -> preset.defaultLabel
                }
                val isSelected = selectedPresetId == preset.formatId ||
                    (selectedKind == DownloadKind.AUDIO && preset == QuickQualityPreset.AUDIO_BEST)
                FilterChip(
                    selected = isSelected,
                    onClick = { onPresetSelected(preset) },
                    label = { Text(label) },
                )
            }
        }

        Text(
            text = stringResource(R.string.quick_quality_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (showDownloadButton && onDownloadClick != null) {
            Button(
                onClick = onDownloadClick,
                enabled = downloadEnabled,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                shape = RoundedCornerShape(18.dp),
            ) {
                Icon(painterResource(R.drawable.ic_download), contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.start_download_now))
            }
        }
    }
}
