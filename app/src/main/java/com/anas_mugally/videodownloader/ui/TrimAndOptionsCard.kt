package com.anas_mugally.videodownloader.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.domain.AudioOutputFormat
import com.anas_mugally.videodownloader.domain.DownloadKind
import java.util.Locale
import kotlin.math.roundToLong

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrimAndOptionsCard(
    selectedKind: DownloadKind,
    audioOutputFormat: AudioOutputFormat,
    onAudioOutputFormatSelected: (AudioOutputFormat) -> Unit,
    durationSeconds: Long?,
    trimEnabled: Boolean,
    trimStartSeconds: Long,
    trimEndSeconds: Long,
    onTrimEnabledChanged: (Boolean) -> Unit,
    onTrimRangeChanged: (Long, Long) -> Unit,
    saveToVault: Boolean,
    onSaveToVaultChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    showTrim: Boolean = true,
) {
    val canTrim = showTrim && durationSeconds != null && durationSeconds >= 2L
    val totalDuration = (durationSeconds ?: 0L).coerceAtLeast(0L)
    val safeStart = if (canTrim) trimStartSeconds.coerceIn(0L, totalDuration - 1L) else 0L
    val safeEnd = if (canTrim) trimEndSeconds.takeIf { it > safeStart && it <= totalDuration } ?: totalDuration else totalDuration

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (selectedKind == DownloadKind.AUDIO) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(R.string.audio_output_format),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        SegmentedButton(
                            selected = audioOutputFormat == AudioOutputFormat.M4A,
                            onClick = { onAudioOutputFormatSelected(AudioOutputFormat.M4A) },
                            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                        ) { Text("M4A") }
                        SegmentedButton(
                            selected = audioOutputFormat == AudioOutputFormat.MP3,
                            onClick = { onAudioOutputFormatSelected(AudioOutputFormat.MP3) },
                            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                        ) { Text("MP3") }
                    }
                    Text(
                        text = stringResource(
                            if (audioOutputFormat == AudioOutputFormat.MP3) {
                                R.string.mp3_on_device_note
                            } else {
                                R.string.m4a_media3_note
                            },
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }

            if (canTrim) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.trim_clip),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.trim_clip_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(
                            checked = trimEnabled,
                            onCheckedChange = onTrimEnabledChanged,
                        )
                    }
                    AnimatedVisibility(visible = trimEnabled) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            RangeSlider(
                                value = safeStart.toFloat()..safeEnd.toFloat(),
                                onValueChange = { range ->
                                    val newStart = range.start.roundToLong().coerceIn(0L, totalDuration - 1L)
                                    val newEnd = range.endInclusive.roundToLong().coerceIn(newStart + 1L, totalDuration)
                                    onTrimRangeChanged(newStart, newEnd)
                                },
                                valueRange = 0f..totalDuration.toFloat(),
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${stringResource(R.string.trim_start)}: ${formatClipTime(safeStart)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.trim_duration_value,
                                        formatClipTime((safeEnd - safeStart).coerceAtLeast(1L)),
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "${stringResource(R.string.trim_end)}: ${formatClipTime(safeEnd)}",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilledTonalButton(
                                        onClick = { onTrimRangeChanged((safeStart - 1L).coerceAtLeast(0L), safeEnd) },
                                        enabled = safeStart > 0L,
                                    ) { Text("-1s") }
                                    FilledTonalButton(
                                        onClick = {
                                            val next = (safeStart + 1L).coerceAtMost(safeEnd - 1L)
                                            onTrimRangeChanged(next, safeEnd)
                                        },
                                        enabled = safeStart + 1L < safeEnd,
                                    ) { Text("+1s") }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    FilledTonalButton(
                                        onClick = {
                                            val next = (safeEnd - 1L).coerceAtLeast(safeStart + 1L)
                                            onTrimRangeChanged(safeStart, next)
                                        },
                                        enabled = safeEnd - 1L > safeStart,
                                    ) { Text("-1s") }
                                    FilledTonalButton(
                                        onClick = {
                                            onTrimRangeChanged(safeStart, (safeEnd + 1L).coerceAtMost(totalDuration))
                                        },
                                        enabled = safeEnd < totalDuration,
                                    ) { Text("+1s") }
                                }
                            }
                        }
                    }
                }
                HorizontalDivider()
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_lock),
                    contentDescription = null,
                    tint = if (saveToVault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.save_to_private_vault),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.save_to_private_vault_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(
                    checked = saveToVault,
                    onCheckedChange = onSaveToVaultChanged,
                )
            }
        }
    }
}

internal fun formatClipTime(seconds: Long): String {
    val safe = seconds.coerceAtLeast(0L)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val remaining = safe % 60
    return if (hours > 0) {
        String.format(Locale.getDefault(), "%d:%02d:%02d", hours, minutes, remaining)
    } else {
        String.format(Locale.getDefault(), "%d:%02d", minutes, remaining)
    }
}
