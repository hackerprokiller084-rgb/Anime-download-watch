package com.example.ui.screens

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.example.R
import com.example.player.Media3PlaybackSession
import com.example.player.Media3QualityController
import com.example.player.Media3TrackOption
import com.example.player.StreamProtocol
import com.example.player.VideoQualityOption
import com.example.ui.theme.LocalAxionColors
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(UnstableApi::class)
@Composable
fun AxionVideoPlayerOverlay(
    session: Media3PlaybackSession,
    selectedQuality: VideoQualityOption,
    floatingDownloadButtonVisible: Boolean,
    onSetFloatingDownloadButtonVisible: (Boolean) -> Unit,
    onDownloadCurrentStream: (Media3PlaybackSession) -> Unit,
    onSelectQuality: (VideoQualityOption) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val axionColors = LocalAxionColors.current

    val latestSelectedQuality by rememberUpdatedState(selectedQuality)

    var isPlaying by remember { mutableStateOf(true) }
    var isBuffering by remember { mutableStateOf(true) }
    var currentPositionMs by remember { mutableLongStateOf(0L) }
    var durationMs by remember { mutableLongStateOf(0L) }
    var bufferedPositionMs by remember { mutableLongStateOf(0L) }
    var availableTracks by remember { mutableStateOf<List<Media3TrackOption>>(emptyList()) }
    var activeHeight by remember { mutableStateOf(0) }
    var isQualityLocked by remember { mutableStateOf(selectedQuality != VideoQualityOption.AUTO) }
    var playerError by remember { mutableStateOf<String?>(null) }
    var showControls by remember { mutableStateOf(true) }
    var showQualityDialog by remember { mutableStateOf(false) }

    val (exoPlayer, trackSelector) = remember(session.streamUrl) {
        Media3QualityController.createPlayer(
            context = context,
            session = session,
            initialQuality = selectedQuality
        )
    }

    // Re-apply quality lock whenever user changes quality preference without reloading video
    LaunchedEffect(selectedQuality, exoPlayer) {
        val result = Media3QualityController.applyQualityToPlayer(
            player = exoPlayer,
            trackSelector = trackSelector,
            desiredQuality = selectedQuality
        )
        isQualityLocked = selectedQuality != VideoQualityOption.AUTO &&
            (result.isFixedTrackLockActive || availableTracks.size <= 1)
    }

    // Listen to Media3 playback state, track updates, buffering, and errors
    DisposableEffect(exoPlayer) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBuffering = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_READY) {
                    playerError = null
                    durationMs = exoPlayer.duration.coerceAtLeast(0L)
                }
            }

            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onTracksChanged(tracks: Tracks) {
                val extracted = Media3QualityController.extractAvailableVideoTracks(tracks)
                availableTracks = extracted
                // Re-enforce user's locked track without reloading or resetting position
                if (latestSelectedQuality != VideoQualityOption.AUTO && extracted.isNotEmpty()) {
                    val result = Media3QualityController.applyQualityToPlayer(
                        player = exoPlayer,
                        trackSelector = trackSelector,
                        desiredQuality = latestSelectedQuality
                    )
                    isQualityLocked = result.isFixedTrackLockActive
                } else {
                    isQualityLocked = false
                }
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.height > 0) {
                    activeHeight = videoSize.height
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                isBuffering = false
                playerError = error.localizedMessage ?: "Playback error (${error.errorCodeName})"
            }
        }
        exoPlayer.addListener(listener)

        val lifecycleObserver = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> exoPlayer.pause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(lifecycleObserver)

        onDispose {
            lifecycleOwner.lifecycle.removeObserver(lifecycleObserver)
            exoPlayer.removeListener(listener)
            exoPlayer.release()
        }
    }

    // Smooth playback position ticker
    LaunchedEffect(exoPlayer) {
        while (true) {
            currentPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            durationMs = exoPlayer.duration.coerceAtLeast(0L)
            bufferedPositionMs = exoPlayer.bufferedPosition.coerceAtLeast(0L)
            delay(500L)
        }
    }

    BackHandler(onBack = onClose)

    val displayedQualityLabel = remember(selectedQuality, activeHeight, isQualityLocked) {
        when {
            selectedQuality != VideoQualityOption.AUTO -> "${selectedQuality.label} · LOCKED"
            activeHeight > 0 -> "Auto (${activeHeight}p)"
            else -> "Auto"
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { showControls = !showControls }
            .testTag("media3_player_overlay")
    ) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    player = exoPlayer
                    useController = false
                    keepScreenOn = true
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                }
            },
            update = { view ->
                if (view.player !== exoPlayer) {
                    view.player = exoPlayer
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        // Professional Buffering Indicator (preserves locked quality & playback position)
        AnimatedVisibility(
            visible = isBuffering && playerError == null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xD9090A12),
                border = BorderStroke(1.dp, axionColors.accentViolet.copy(alpha = 0.65f)),
                modifier = Modifier.testTag("media3_buffering_indicator")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = axionColors.accentCyan,
                        strokeWidth = 2.8.dp
                    )
                    Column {
                        Text(
                            text = if (selectedQuality != VideoQualityOption.AUTO) {
                                stringResource(R.string.player_buffering_locked, selectedQuality.label)
                            } else {
                                stringResource(R.string.player_buffering_auto)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            color = Color.White
                        )
                        Text(
                            text = "Preserving playback position (${formatDuration(currentPositionMs)})",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.72f)
                        )
                    }
                }
            }
        }

        // Playback Error Overlay with Retry (preserves currentPosition)
        playerError?.let { errorMsg ->
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = Color(0xEB111322),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.7f)),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp)
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Stream Interrupted",
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White
                    )
                    Text(
                        text = errorMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.8f)
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        TextButton(onClick = {
                            val resumePos = currentPositionMs
                            playerError = null
                            isBuffering = true
                            exoPlayer.prepare()
                            if (resumePos > 0L) exoPlayer.seekTo(resumePos)
                            exoPlayer.playWhenReady = true
                        }) {
                            Text("Retry from ${formatDuration(currentPositionMs)}", color = axionColors.accentCyan)
                        }
                        TextButton(onClick = onClose) {
                            Text("Close", color = Color.White)
                        }
                    }
                }
            }
        }

        // Top & Bottom Playback Controls
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Top bar
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(listOf(Color(0xCC090A12), Color.Transparent))
                        )
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("media3_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Close player",
                            tint = Color.White
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = session.title,
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Media3 ExoPlayer · ${session.protocol.label}",
                            style = MaterialTheme.typography.labelSmall,
                            color = axionColors.accentCyan
                        )
                    }

                    // Quality Lock Badge & Picker Trigger
                    Surface(
                        onClick = { showQualityDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selectedQuality != VideoQualityOption.AUTO) {
                            axionColors.accentViolet.copy(alpha = 0.35f)
                        } else {
                            Color.White.copy(alpha = 0.14f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (selectedQuality != VideoQualityOption.AUTO) axionColors.accentViolet else Color.White.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier.testTag("media3_quality_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = if (selectedQuality != VideoQualityOption.AUTO) Icons.Rounded.Lock else Icons.Rounded.HighQuality,
                                contentDescription = "Select video quality",
                                tint = Color.White,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = displayedQualityLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        }
                    }
                }

                // Center Play / Pause / Seek controls
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (!isBuffering && playerError == null) {
                        IconButton(
                            onClick = { exoPlayer.seekTo((exoPlayer.currentPosition - 10_000L).coerceAtLeast(0L)) },
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color(0x80090A12))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Replay10,
                                contentDescription = "Rewind 10 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play()
                            },
                            modifier = Modifier
                                .size(64.dp)
                                .clip(CircleShape)
                                .background(axionColors.accentViolet.copy(alpha = 0.88f))
                                .testTag("media3_play_pause_button")
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                                contentDescription = if (isPlaying) "Pause" else "Play",
                                tint = Color.White,
                                modifier = Modifier.size(36.dp)
                            )
                        }

                        IconButton(
                            onClick = {
                                val target = (exoPlayer.currentPosition + 10_000L)
                                    .coerceAtMost(durationMs.takeIf { it > 0L } ?: Long.MAX_VALUE)
                                exoPlayer.seekTo(target)
                            },
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(Color(0x80090A12))
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Forward10,
                                contentDescription = "Forward 10 seconds",
                                tint = Color.White,
                                modifier = Modifier.size(28.dp)
                            )
                        }
                    }
                }

                // Bottom scrubber bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(listOf(Color.Transparent, Color(0xDD090A12)))
                        )
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    val safeDuration = durationMs.coerceAtLeast(1L)
                    Slider(
                        value = (currentPositionMs.toFloat() / safeDuration.toFloat()).coerceIn(0f, 1f),
                        onValueChange = { fraction ->
                            val targetMs = (fraction * safeDuration).toLong()
                            currentPositionMs = targetMs
                            exoPlayer.seekTo(targetMs)
                        },
                        colors = SliderDefaults.colors(
                            thumbColor = axionColors.accentCyan,
                            activeTrackColor = axionColors.accentViolet,
                            inactiveTrackColor = Color.White.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${formatDuration(currentPositionMs)} / ${formatDuration(durationMs)}",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                        if (bufferedPositionMs > currentPositionMs && durationMs > 0L) {
                            val bufPct = ((bufferedPositionMs * 100L) / durationMs).coerceIn(0L, 100L)
                            Text(
                                text = "Buffered $bufPct%",
                                style = MaterialTheme.typography.labelSmall,
                                color = axionColors.accentCyan
                            )
                        }
                    }
                }

                // Hideable Floating Download Button inside Media3 player for online streams
                if (floatingDownloadButtonVisible && session.protocol != StreamProtocol.LOCAL) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = Color(0xD9090A12),
                        border = BorderStroke(1.dp, axionColors.accentViolet.copy(alpha = 0.8f)),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(end = 16.dp, bottom = 78.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(start = 6.dp, end = 2.dp, top = 3.dp, bottom = 3.dp)
                        ) {
                            Surface(
                                onClick = { onDownloadCurrentStream(session) },
                                shape = RoundedCornerShape(20.dp),
                                color = axionColors.accentViolet,
                                modifier = Modifier.testTag("media3_floating_download_button")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Download,
                                        contentDescription = stringResource(R.string.floating_download_episode),
                                        tint = Color.White,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.floating_download_episode),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White
                                    )
                                }
                            }
                            IconButton(
                                onClick = { onSetFloatingDownloadButtonVisible(false) },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("media3_floating_download_hide_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.VisibilityOff,
                                    contentDescription = stringResource(R.string.floating_download_hide),
                                    tint = Color.White.copy(alpha = 0.8f),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // Quality Selection Dialog
    if (showQualityDialog) {
        val supportedTiers = availableTracks.map { it.option }
        val optionsToDisplay = if (supportedTiers.isNotEmpty()) {
            listOf(VideoQualityOption.AUTO) + supportedTiers
        } else {
            listOf(VideoQualityOption.AUTO) + VideoQualityOption.manualResolutions
        }

        AlertDialog(
            onDismissRequest = { showQualityDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.HighQuality,
                    contentDescription = null,
                    tint = axionColors.accentViolet
                )
            },
            title = { Text("Video Quality Lock") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (supportedTiers.isEmpty()) {
                            "Single-resolution stream (${if (activeHeight > 0) "${activeHeight}p" else "native"}). Your preference is saved for multi-quality HLS/DASH streams."
                        } else {
                            "Selecting a fixed resolution disables adaptive quality downgrading. On slow internet, playback buffers instead of dropping resolution."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(4.dp))

                    optionsToDisplay.forEach { option ->
                        val isSelected = selectedQuality == option
                        val trackDetail = availableTracks.firstOrNull { it.option == option }
                        Surface(
                            onClick = {
                                onSelectQuality(option)
                                showQualityDialog = false
                            },
                            shape = RoundedCornerShape(12.dp),
                            color = if (isSelected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = BorderStroke(
                                1.dp,
                                if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("media3_quality_option_${option.name.lowercase(Locale.US)}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = if (option == VideoQualityOption.AUTO) {
                                            "Auto (Adaptive)"
                                        } else {
                                            "${option.label} (Locked)"
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (trackDetail != null && trackDetail.bitrate > 0) {
                                        Text(
                                            text = "${trackDetail.width}×${trackDetail.height} · ${trackDetail.bitrate / 1000} kbps",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                if (isSelected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = "Selected",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityDialog = false }) {
                    Text("Close")
                }
            }
        )
    }
}

private fun formatDuration(ms: Long): String {
    if (ms <= 0L) return "00:00"
    val totalSeconds = ms / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
