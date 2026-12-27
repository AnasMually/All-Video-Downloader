package com.anas_mugally.videodownloader.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.anas_mugally.videodownloader.R
import com.anas_mugally.videodownloader.domain.DownloadKind
import com.anas_mugally.videodownloader.domain.DownloadStatus
import com.anas_mugally.videodownloader.domain.DownloadTask
import com.anas_mugally.videodownloader.download.DownloadProgressText
import java.text.DateFormat
import java.util.Date

private enum class DownloadFilter {
    ALL,
    ACTIVE,
    COMPLETED,
    FAILED,
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DownloadsScreen(
    contentPadding: PaddingValues,
    tasks: List<DownloadTask>,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onClearFinished: () -> Unit,
    onPlay: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    onOpenVault: () -> Unit,
    onRedownloadOtherQuality: (String) -> Unit,
    onOpenSourceUrl: (String) -> Unit,
    onCopySourceUrl: (String) -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(DownloadFilter.ALL) }

    val sortedTasks = remember(tasks) {
        tasks.sortedWith(
            compareBy<DownloadTask> { statusPriority(it.status) }
                .thenByDescending(DownloadTask::createdAt),
        )
    }
    val activeCount = remember(tasks) { tasks.count { it.isActive || it.status == DownloadStatus.PAUSED } }
    val completedCount = remember(tasks) { tasks.count { it.status == DownloadStatus.COMPLETED } }
    val failedCount = remember(tasks) { tasks.count { it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELLED } }

    val filteredTasks = remember(sortedTasks, searchQuery, selectedFilter) {
        val q = searchQuery.trim()
        sortedTasks.filter { task ->
            val matchesFilter = when (selectedFilter) {
                DownloadFilter.ALL -> true
                DownloadFilter.ACTIVE -> task.isActive || task.status == DownloadStatus.PAUSED
                DownloadFilter.COMPLETED -> task.status == DownloadStatus.COMPLETED
                DownloadFilter.FAILED -> task.status == DownloadStatus.FAILED || task.status == DownloadStatus.CANCELLED
            }
            val matchesQuery = q.isEmpty() ||
                task.title.contains(q, ignoreCase = true) ||
                task.formatLabel.contains(q, ignoreCase = true) ||
                task.sourceUrl.contains(q, ignoreCase = true)
            matchesFilter && matchesQuery
        }
    }
    val hasFinished = tasks.any {
        it.status == DownloadStatus.COMPLETED ||
            it.status == DownloadStatus.FAILED ||
            it.status == DownloadStatus.CANCELLED
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.download_queue),
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = stringResource(R.string.download_queue_subtitle),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (hasFinished) {
                    TextButton(onClick = onClearFinished) {
                        Icon(painterResource(R.drawable.ic_history), contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.clear_finished))
                    }
                }
            }
        }

        if (tasks.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        placeholder = { Text(stringResource(R.string.downloads_search_hint)) },
                        leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotEmpty()) {
                                IconButton(onClick = { searchQuery = "" }) {
                                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.clear))
                                }
                            }
                        },
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = selectedFilter == DownloadFilter.ALL,
                            onClick = { selectedFilter = DownloadFilter.ALL },
                            label = { Text("${stringResource(R.string.filter_all)} (${tasks.size})") },
                        )
                        FilterChip(
                            selected = selectedFilter == DownloadFilter.ACTIVE,
                            onClick = { selectedFilter = DownloadFilter.ACTIVE },
                            label = { Text("${stringResource(R.string.filter_active)} ($activeCount)") },
                        )
                        FilterChip(
                            selected = selectedFilter == DownloadFilter.COMPLETED,
                            onClick = { selectedFilter = DownloadFilter.COMPLETED },
                            label = { Text("${stringResource(R.string.filter_completed)} ($completedCount)") },
                        )
                        FilterChip(
                            selected = selectedFilter == DownloadFilter.FAILED,
                            onClick = { selectedFilter = DownloadFilter.FAILED },
                            label = { Text("${stringResource(R.string.filter_failed)} ($failedCount)") },
                        )
                    }
                }
            }
        }

        if (filteredTasks.isEmpty()) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                    shape = RoundedCornerShape(24.dp),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_download),
                            contentDescription = null,
                            modifier = Modifier.size(52.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(
                                if (tasks.isEmpty()) R.string.no_downloads else R.string.no_matching_downloads,
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = stringResource(R.string.no_downloads_description),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        items(filteredTasks, key = DownloadTask::id) { task ->
            DownloadTaskCard(
                modifier = Modifier.animateItemPlacement(),
                task = task,
                onPause = { onPause(task.id) },
                onResume = { onResume(task.id) },
                onRetry = { onRetry(task.id) },
                onCancel = { onCancel(task.id) },
                onDelete = { onDelete(task.id) },
                onPlay = { onPlay(task) },
                onShare = { onShare(task) },
                onOpenVault = onOpenVault,
                onRedownloadOtherQuality = onRedownloadOtherQuality,
                onOpenSourceUrl = onOpenSourceUrl,
                onCopySourceUrl = onCopySourceUrl,
            )
        }
    }
}

@Composable
internal fun SavedSourceLinkRow(
    sourceUrl: String,
    onOpen: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_link),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = sourceUrl,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onCopy,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_content_paste),
                    contentDescription = stringResource(R.string.copy_link),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DownloadTaskCard(
    task: DownloadTask,
    modifier: Modifier = Modifier,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onOpenVault: () -> Unit,
    onRedownloadOtherQuality: (String) -> Unit,
    onOpenSourceUrl: (String) -> Unit,
    onCopySourceUrl: (String) -> Unit,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (task.status == DownloadStatus.FAILED) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(
                    model = task.thumbnailUrl,
                    contentDescription = null,
                    modifier = Modifier
                        .size(82.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = task.title,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            R.string.task_format,
                            if (task.kind == DownloadKind.AUDIO) {
                                stringResource(R.string.audio)
                            } else {
                                stringResource(R.string.video)
                            },
                            task.formatLabel,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (task.saveToVault || task.hasTrimRange) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (task.saveToVault) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_lock),
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        text = stringResource(R.string.private_vault),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                            if (task.hasTrimRange) {
                                val startSec = (task.trimStartMs ?: 0L) / 1_000L
                                val endSec = (task.trimEndMs ?: 0L) / 1_000L
                                Text(
                                    text = stringResource(
                                        R.string.trim_badge,
                                        formatClipTime(startSec),
                                        formatClipTime(endSec),
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary,
                                )
                            }
                        }
                    }
                    Text(
                        text = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                            .format(Date(task.createdAt)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AssistChip(
                    onClick = {},
                    label = { Text(statusText(task.status)) },
                )
            }

            if (task.sourceUrl.isNotBlank()) {
                SavedSourceLinkRow(
                    sourceUrl = task.sourceUrl,
                    onOpen = { onOpenSourceUrl(task.sourceUrl) },
                    onCopy = { onCopySourceUrl(task.sourceUrl) },
                )
            }

            when (task.status) {
                DownloadStatus.DOWNLOADING -> {
                    val context = LocalContext.current
                    LinearProgressIndicator(
                        progress = task.progress / 100f,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = DownloadProgressText.primary(context, task),
                        style = MaterialTheme.typography.labelMedium,
                    )
                    DownloadProgressText.secondary(context, task)?.let { details ->
                        Text(
                            text = details,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                DownloadStatus.QUEUED, DownloadStatus.WAITING_FOR_WIFI -> {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    if (task.status == DownloadStatus.WAITING_FOR_WIFI) {
                        Text(
                            text = stringResource(R.string.waiting_for_wifi),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }

                DownloadStatus.FAILED -> {
                    Text(
                        text = stringResource(R.string.download_failed_user),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }

                else -> Unit
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when (task.status) {
                    DownloadStatus.DOWNLOADING,
                    DownloadStatus.QUEUED,
                    DownloadStatus.WAITING_FOR_WIFI -> {
                        FilledTonalButton(onClick = onPause) {
                            Icon(painterResource(R.drawable.ic_pause), contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.pause))
                        }
                        OutlinedButton(onClick = onCancel) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.cancel))
                        }
                    }

                    DownloadStatus.PAUSED -> {
                        Button(onClick = onResume) {
                            Icon(painterResource(R.drawable.ic_play), contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.resume))
                        }
                        OutlinedButton(onClick = onCancel) {
                            Icon(painterResource(R.drawable.ic_close), contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.cancel))
                        }
                    }

                    DownloadStatus.COMPLETED -> {
                        if (task.saveToVault) {
                            Button(onClick = onOpenVault) {
                                Icon(
                                    painterResource(R.drawable.ic_lock),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.open_vault))
                            }
                        } else {
                            Button(onClick = onPlay) {
                                Icon(painterResource(R.drawable.ic_play), contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.play))
                            }
                            FilledTonalButton(onClick = onShare) {
                                Icon(painterResource(R.drawable.ic_share), contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.share))
                            }
                        }
                        TextButton(onClick = onDelete) {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.delete))
                        }
                    }

                    DownloadStatus.FAILED,
                    DownloadStatus.CANCELLED -> {
                        Button(onClick = onRetry) {
                            Icon(painterResource(R.drawable.ic_retry), contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.retry))
                        }
                        TextButton(onClick = onDelete) {
                            Icon(painterResource(R.drawable.ic_delete), contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.delete))
                        }
                    }
                }
                if (task.sourceUrl.isNotBlank() && !task.isActive) {
                    OutlinedButton(onClick = { onRedownloadOtherQuality(task.sourceUrl) }) {
                        Icon(
                            painterResource(R.drawable.ic_download),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.download_other_quality))
                    }
                    TextButton(onClick = { onOpenSourceUrl(task.sourceUrl) }) {
                        Icon(
                            painterResource(R.drawable.ic_link),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.open_original_link))
                    }
                }
            }
        }
    }
}

@Composable
private fun statusText(status: DownloadStatus): String = when (status) {
    DownloadStatus.QUEUED -> stringResource(R.string.status_queued)
    DownloadStatus.WAITING_FOR_WIFI -> stringResource(R.string.status_waiting)
    DownloadStatus.DOWNLOADING -> stringResource(R.string.status_downloading)
    DownloadStatus.PAUSED -> stringResource(R.string.status_paused)
    DownloadStatus.COMPLETED -> stringResource(R.string.status_completed)
    DownloadStatus.FAILED -> stringResource(R.string.status_failed)
    DownloadStatus.CANCELLED -> stringResource(R.string.status_cancelled)
}

private fun statusPriority(status: DownloadStatus): Int = when (status) {
    DownloadStatus.DOWNLOADING -> 0
    DownloadStatus.QUEUED -> 1
    DownloadStatus.WAITING_FOR_WIFI -> 2
    DownloadStatus.PAUSED -> 3
    DownloadStatus.FAILED -> 4
    DownloadStatus.COMPLETED -> 5
    DownloadStatus.CANCELLED -> 6
}
