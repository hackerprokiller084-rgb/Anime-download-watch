package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddLink
import androidx.compose.material.icons.rounded.Cancel
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadStatus
import com.example.download.LiveTransferMetrics
import com.example.storage.FormatUtils
import com.example.ui.components.AxionSurfaceCard
import com.example.ui.components.ConfirmMediaDownloadDialog
import com.example.ui.components.EmptyMediaStateCard
import com.example.ui.components.FormatBadge
import com.example.ui.theme.LocalAxionColors

private enum class DownloadFilter { ALL, ACTIVE, COMPLETED }

@Composable
fun DownloadsScreen(
    isVisible: Boolean,
    downloads: List<DownloadEntity>,
    liveMetrics: Map<String, LiveTransferMetrics>,
    onAddDirectDownload: (url: String, animeTitle: String, episodeName: String) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onRetry: (String) -> Unit,
    onCancel: (String) -> Unit,
    onRemove: (String) -> Unit,
    onPlayCompleted: (DownloadEntity) -> Unit,
    onOpenBrowser: () -> Unit,
    onBackToHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = isVisible) {
        onBackToHome()
    }

    var showAddUrlDialog by remember { mutableStateOf(false) }
    var selectedFilter by remember { mutableStateOf(DownloadFilter.ALL) }

    val activeCount = remember(downloads) {
        downloads.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED }
    }
    val completedCount = remember(downloads) {
        downloads.count { it.status == DownloadStatus.COMPLETED }
    }
    val visibleDownloads = remember(downloads, selectedFilter) {
        when (selectedFilter) {
            DownloadFilter.ALL -> downloads.sortedWith(
                compareBy<DownloadEntity> { it.status == DownloadStatus.COMPLETED }
                    .thenByDescending { it.updatedAt }
            )
            DownloadFilter.ACTIVE -> downloads.filter { it.status != DownloadStatus.COMPLETED }
            DownloadFilter.COMPLETED -> downloads.filter { it.status == DownloadStatus.COMPLETED }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.downloads_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Text(
                            text = "$activeCount active · $completedCount saved in Download/AXION_ANIME/",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    FilledTonalButton(
                        onClick = { showAddUrlDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("downloads_add_url_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.AddLink,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.downloads_add_url))
                    }
                }
            }

            // Filter Chips: All / Active / Completed
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedFilter == DownloadFilter.ALL,
                        onClick = { selectedFilter = DownloadFilter.ALL },
                        label = { Text("${stringResource(R.string.downloads_filter_all)} (${downloads.size})") },
                        modifier = Modifier.testTag("downloads_filter_all")
                    )
                    FilterChip(
                        selected = selectedFilter == DownloadFilter.ACTIVE,
                        onClick = { selectedFilter = DownloadFilter.ACTIVE },
                        label = { Text("${stringResource(R.string.downloads_filter_active)} (${downloads.size - completedCount})") },
                        modifier = Modifier.testTag("downloads_filter_active")
                    )
                    FilterChip(
                        selected = selectedFilter == DownloadFilter.COMPLETED,
                        onClick = { selectedFilter = DownloadFilter.COMPLETED },
                        label = { Text("${stringResource(R.string.downloads_filter_completed)} ($completedCount)") },
                        modifier = Modifier.testTag("downloads_filter_completed")
                    )
                }
            }

            if (visibleDownloads.isEmpty()) {
                item {
                    EmptyMediaStateCard(
                        title = stringResource(R.string.downloads_empty_title),
                        subtitle = stringResource(R.string.downloads_empty_subtitle),
                        actionLabel = stringResource(R.string.home_open_website),
                        onActionClick = onOpenBrowser
                    )
                }
            } else {
                items(visibleDownloads, key = { it.id }) { item ->
                    DownloadTaskCard(
                        item = item,
                        metrics = liveMetrics[item.id],
                        onPause = { onPause(item.id) },
                        onResume = { onResume(item.id) },
                        onRetry = { onRetry(item.id) },
                        onCancel = { onCancel(item.id) },
                        onRemove = { onRemove(item.id) },
                        onPlayCompleted = { onPlayCompleted(item) }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    if (showAddUrlDialog) {
        ConfirmMediaDownloadDialog(
            initialUrl = "",
            initialAnimeTitle = "",
            initialEpisodeName = "Episode 1",
            format = "MP4",
            editableUrl = true,
            onDismiss = { showAddUrlDialog = false },
            onConfirm = { url, title, episode ->
                showAddUrlDialog = false
                onAddDirectDownload(
                    url,
                    title.ifBlank { "Anime Episode" },
                    episode.ifBlank { "Episode 1" }
                )
            }
        )
    }
}

@Composable
private fun DownloadTaskCard(
    item: DownloadEntity,
    metrics: LiveTransferMetrics?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onRemove: () -> Unit,
    onPlayCompleted: () -> Unit
) {
    val axionColors = LocalAxionColors.current
    val downloadedBytes = metrics?.downloadedBytes ?: item.downloadedBytes
    val totalBytes = metrics?.totalBytes?.takeIf { it > 0L } ?: item.totalBytes
    val speed = metrics?.speedBytesPerSec ?: 0L

    val rawFraction = when {
        item.status == DownloadStatus.COMPLETED -> 1f
        totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }
    val animatedProgress by animateFloatAsState(
        targetValue = rawFraction,
        label = "download_progress"
    )
    val percent = (rawFraction * 100f).toInt().coerceIn(0, 100)

    val (statusLabel, statusTint) = when (item.status) {
        DownloadStatus.DOWNLOADING -> "Downloading" to axionColors.accentCyan
        DownloadStatus.QUEUED -> "Queued" to axionColors.accentViolet
        DownloadStatus.PAUSED -> "Paused" to axionColors.warning
        DownloadStatus.FAILED -> "Failed" to MaterialTheme.colorScheme.error
        DownloadStatus.CANCELED -> "Canceled" to MaterialTheme.colorScheme.onSurfaceVariant
        DownloadStatus.COMPLETED -> "Completed" to axionColors.success
    }

    AxionSurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("download_card_${item.id}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header row: Title + Format badge + Status chip
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.animeTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = item.episodeName,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        FormatBadge(format = item.format)
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))

                Surface(
                    shape = RoundedCornerShape(50),
                    color = statusTint.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, statusTint.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusTint,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            // Progress Bar
            if (item.status == DownloadStatus.DOWNLOADING && totalBytes <= 0L) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = axionColors.accentCyan,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            } else {
                LinearProgressIndicator(
                    progress = { animatedProgress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = statusTint,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                )
            }

            // Telemetry Row: Percentage + Size + Speed
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val sizeLabel = if (totalBytes > 0L) {
                    "${FormatUtils.formatBytes(downloadedBytes)} / ${FormatUtils.formatBytes(totalBytes)}"
                } else if (downloadedBytes > 0L) {
                    FormatUtils.formatBytes(downloadedBytes)
                } else {
                    "Calculating size…"
                }

                Text(
                    text = sizeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (item.status == DownloadStatus.DOWNLOADING && speed > 0L) {
                        Text(
                            text = FormatUtils.formatSpeed(speed),
                            style = MaterialTheme.typography.labelMedium,
                            color = axionColors.accentCyan
                        )
                    }
                    Text(
                        text = if (totalBytes > 0L) "$percent%" else "--%",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }

            // Error notice if failed
            if (!item.errorMessage.isNullOrBlank() && item.status == DownloadStatus.FAILED) {
                Text(
                    text = item.errorMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            // Controls Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                when (item.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        FilledTonalIconButton(
                            onClick = onPause,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("pause_download_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Pause,
                                contentDescription = stringResource(R.string.downloads_pause)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cancel_download_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Cancel,
                                contentDescription = stringResource(R.string.downloads_cancel),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    DownloadStatus.PAUSED -> {
                        FilledTonalIconButton(
                            onClick = onResume,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("resume_download_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.PlayArrow,
                                contentDescription = stringResource(R.string.downloads_resume)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(
                            onClick = onCancel,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("cancel_download_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Cancel,
                                contentDescription = stringResource(R.string.downloads_cancel),
                                tint = MaterialTheme.colorScheme.error
                            )
                        }
                    }

                    DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                        FilledTonalIconButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("retry_download_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = stringResource(R.string.downloads_retry)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        IconButton(
                            onClick = onRemove,
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("remove_download_${item.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "Delete download entry",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    DownloadStatus.COMPLETED -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = axionColors.success,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = stringResource(R.string.downloads_saved_phone_label),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = axionColors.success,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(
                                onClick = onPlayCompleted,
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                modifier = Modifier.testTag("play_completed_download_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.downloads_play))
                            }
                            IconButton(
                                onClick = onRemove,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("remove_download_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "Delete download entry",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
