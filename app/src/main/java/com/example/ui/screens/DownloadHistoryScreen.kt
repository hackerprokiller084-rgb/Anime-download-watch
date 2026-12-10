package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.DownloadEntity
import com.example.storage.FormatUtils
import com.example.storage.MediaStoreStorageManager
import com.example.ui.components.AxionSurfaceCard
import com.example.ui.components.EmptyMediaStateCard
import com.example.ui.components.FormatBadge
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun DownloadHistoryScreen(
    isVisible: Boolean,
    completedDownloads: List<DownloadEntity>,
    onPlayClick: (DownloadEntity) -> Unit,
    onRemoveHistoryItem: (String) -> Unit,
    onOpenBrowser: () -> Unit,
    onBackToHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = isVisible) {
        onBackToHome()
    }

    var searchQuery by remember { mutableStateOf("") }
    var selectedDetailItem by remember { mutableStateOf<DownloadEntity?>(null) }

    val filteredItems = remember(completedDownloads, searchQuery) {
        val q = searchQuery.trim().lowercase(Locale.US)
        if (q.isEmpty()) completedDownloads
        else completedDownloads.filter {
            it.animeTitle.lowercase(Locale.US).contains(q) ||
                it.episodeName.lowercase(Locale.US).contains(q) ||
                it.format.lowercase(Locale.US).contains(q)
        }
    }

    val dateFormatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.history_title),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "${completedDownloads.size} saved episodes · ${MediaStoreStorageManager.DISPLAY_FOLDER_PATH}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (completedDownloads.isNotEmpty()) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = { Text(stringResource(R.string.history_search_hint)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Search,
                                    contentDescription = null
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { searchQuery = "" }) {
                                        Icon(
                                            imageVector = Icons.Rounded.Close,
                                            contentDescription = "Clear search"
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("history_search_input")
                        )
                    }
                }
            }

            if (filteredItems.isEmpty()) {
                item {
                    EmptyMediaStateCard(
                        title = if (searchQuery.isNotBlank()) "No Matching Episodes" else stringResource(R.string.history_empty_title),
                        subtitle = if (searchQuery.isNotBlank()) {
                            "Try another anime title or clear the search filter."
                        } else {
                            stringResource(R.string.history_empty_subtitle)
                        },
                        actionLabel = if (searchQuery.isBlank()) stringResource(R.string.home_open_website) else null,
                        onActionClick = if (searchQuery.isBlank()) onOpenBrowser else null
                    )
                }
            } else {
                items(filteredItems, key = { it.id }) { item ->
                    val completedLabel = dateFormatter.format(Date(item.completedAt ?: item.updatedAt))
                    AxionSurfaceCard(
                        onClick = { onPlayClick(item) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("history_item_${item.id}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(
                                                MaterialTheme.colorScheme.primary,
                                                MaterialTheme.colorScheme.secondary
                                            )
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.PlayArrow,
                                    contentDescription = "Play video",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }

                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = item.animeTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(3.dp))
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
                                Spacer(modifier = Modifier.height(3.dp))
                                Text(
                                    text = "${FormatUtils.formatBytes(item.downloadedBytes)} · $completedLabel",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            IconButton(
                                onClick = { selectedDetailItem = item },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Info,
                                    contentDescription = "File details",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            IconButton(
                                onClick = { onRemoveHistoryItem(item.id) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("history_delete_${item.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = stringResource(R.string.history_delete_entry),
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }

    selectedDetailItem?.let { detail ->
        AlertDialog(
            onDismissRequest = { selectedDetailItem = null },
            title = { Text(detail.animeTitle) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Episode: ${detail.episodeName}", style = MaterialTheme.typography.bodyMedium)
                    Text("Format: ${detail.format} (${detail.mimeType})", style = MaterialTheme.typography.bodyMedium)
                    Text("Size: ${FormatUtils.formatBytes(detail.downloadedBytes)}", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "Saved Location:\n${detail.savedDisplayPath ?: MediaStoreStorageManager.DISPLAY_FOLDER_PATH}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        selectedDetailItem = null
                        onPlayClick(detail)
                    }
                ) {
                    Text("Play Video")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedDetailItem = null }) {
                    Text("Close")
                }
            }
        )
    }
}
