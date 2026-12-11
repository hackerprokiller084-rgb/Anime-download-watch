package com.example.player

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import kotlin.math.abs

data class TrackLockApplyResult(
    val parameters: TrackSelectionParameters,
    val appliedOption: VideoQualityOption,
    val lockedTrack: Media3TrackOption?,
    val isFixedTrackLockActive: Boolean
)

/**
 * Configures Media3 ExoPlayer TrackSelectionParameters and buffering policy so that
 * manually selected video resolutions are strictly locked using single-track
 * TrackSelectionOverride (disabling adaptive bandwidth downgrades) while preserving
 * audio tracks and playback position across slow-network buffering and pause/resume.
 */
object Media3QualityController {

    const val MIN_BUFFER_MS = 15_000
    const val MAX_BUFFER_MS = 60_000
    const val BUFFER_FOR_PLAYBACK_MS = 2_500
    const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 5_000

    /**
     * Resilient load control tuned for slow connections and 4GB–6GB RAM devices:
     * buffers smoothly instead of starving or reloading, and resumes cleanly once buffered.
     */
    @OptIn(UnstableApi::class)
    fun createResilientLoadControl(): DefaultLoadControl {
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                MIN_BUFFER_MS,
                MAX_BUFFER_MS,
                BUFFER_FOR_PLAYBACK_MS,
                BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS
            )
            .setPrioritizeTimeOverSizeThresholds(true)
            .build()
    }

    /**
     * Extracts supported video quality tiers (1080p, 720p, 480p, 360p) from Media3 Tracks.
     * Picks the highest-bitrate variant if multiple tracks map to the same tier.
     */
    fun extractAvailableVideoTracks(tracks: Tracks): List<Media3TrackOption> {
        val bestByTier = linkedMapOf<VideoQualityOption, Media3TrackOption>()

        tracks.groups.forEachIndexed { groupIdx, group ->
            if (group.type != C.TRACK_TYPE_VIDEO) return@forEachIndexed
            for (trackIdx in 0 until group.length) {
                if (!group.isTrackSupported(trackIdx)) continue
                val format = group.getTrackFormat(trackIdx)
                val height = format.height
                if (height <= 0) continue
                val tier = VideoQualityOption.fromHeight(height) ?: continue
                val candidate = Media3TrackOption(
                    option = tier,
                    width = format.width,
                    height = height,
                    bitrate = format.bitrate.coerceAtLeast(0),
                    groupIndex = groupIdx,
                    trackIndex = trackIdx
                )
                val existing = bestByTier[tier]
                if (existing == null || candidate.bitrate > existing.bitrate) {
                    bestByTier[tier] = candidate
                }
            }
        }

        return VideoQualityOption.manualResolutions.mapNotNull { bestByTier[it] }
    }

    /**
     * Builds TrackSelectionParameters for either Auto (adaptive) or Manual/Locked resolution.
     *
     * When Manual/Locked is requested and a supported video track is available:
     * - Applies a single-track TrackSelectionOverride on C.TRACK_TYPE_VIDEO.
     * - ExoPlayer converts single-track overrides to FixedTrackSelection, permanently disabling
     *   bandwidth-driven quality downgrades (never drops 1080p -> 720p/480p/360p).
     * - Preserves all audio and subtitle track selections untouched.
     */
    fun buildTrackSelectionParameters(
        currentParameters: TrackSelectionParameters,
        tracks: Tracks,
        desiredQuality: VideoQualityOption
    ): TrackLockApplyResult {
        val builder = currentParameters.buildUpon()
            .clearOverridesOfType(C.TRACK_TYPE_VIDEO)

        if (desiredQuality == VideoQualityOption.AUTO || desiredQuality.targetHeight == null) {
            val autoParams = builder
                .clearVideoSizeConstraints()
                .setMaxVideoBitrate(Int.MAX_VALUE)
                .setMinVideoBitrate(0)
                .build()
            return TrackLockApplyResult(
                parameters = autoParams,
                appliedOption = VideoQualityOption.AUTO,
                lockedTrack = null,
                isFixedTrackLockActive = false
            )
        }

        val targetHeight = desiredQuality.targetHeight
        val available = extractAvailableVideoTracks(tracks)

        if (available.isNotEmpty()) {
            // Exact resolution match first, otherwise closest supported resolution
            val chosen = available.firstOrNull { it.option == desiredQuality }
                ?: available.minByOrNull { abs(it.height - targetHeight) }!!

            val videoGroup = tracks.groups.getOrNull(chosen.groupIndex)
            if (videoGroup != null && videoGroup.type == C.TRACK_TYPE_VIDEO) {
                val fixedOverride = TrackSelectionOverride(
                    videoGroup.mediaTrackGroup,
                    listOf(chosen.trackIndex)
                )
                val lockedParams = builder
                    .clearVideoSizeConstraints()
                    .setOverrideForType(fixedOverride)
                    .build()

                return TrackLockApplyResult(
                    parameters = lockedParams,
                    appliedOption = chosen.option,
                    lockedTrack = chosen,
                    isFixedTrackLockActive = true
                )
            }
        }

        // Pre-prepare constraint before tracks are parsed: clamp initial track selection near desired height
        val minHeight = when (desiredQuality) {
            VideoQualityOption.P1080 -> 900
            VideoQualityOption.P720 -> 600
            VideoQualityOption.P480 -> 420
            VideoQualityOption.P360 -> 240
            VideoQualityOption.AUTO -> 0
        }
        val constrainedParams = builder
            .setMinVideoSize(0, minHeight)
            .setMaxVideoSize(Int.MAX_VALUE, targetHeight + 60)
            .build()

        return TrackLockApplyResult(
            parameters = constrainedParams,
            appliedOption = desiredQuality,
            lockedTrack = null,
            isFixedTrackLockActive = false
        )
    }

    /**
     * Applies [desiredQuality] to an active [ExoPlayer] without reloading or seeking,
     * preserving audio tracks and playback position.
     */
    @OptIn(UnstableApi::class)
    fun applyQualityToPlayer(
        player: ExoPlayer,
        trackSelector: DefaultTrackSelector,
        desiredQuality: VideoQualityOption
    ): TrackLockApplyResult {
        val result = buildTrackSelectionParameters(
            currentParameters = player.trackSelectionParameters,
            tracks = player.currentTracks,
            desiredQuality = desiredQuality
        )

        val locked = desiredQuality != VideoQualityOption.AUTO
        trackSelector.setParameters(
            trackSelector.buildUponParameters()
                .setAllowVideoMixedMimeTypeAdaptiveness(!locked)
                .setAllowVideoNonSeamlessAdaptiveness(!locked)
                .setExceedVideoConstraintsIfNecessary(true)
        )
        player.trackSelectionParameters = result.parameters
        return result
    }

    /**
     * Creates an ExoPlayer instance configured with HLS/DASH support, resilient buffering,
     * and safe HTTPS headers (without altering DRM or protected auth).
     */
    @OptIn(UnstableApi::class)
    fun createPlayer(
        context: Context,
        session: Media3PlaybackSession,
        initialQuality: VideoQualityOption
    ): Pair<ExoPlayer, DefaultTrackSelector> {
        val trackSelector = DefaultTrackSelector(context).apply {
            val locked = initialQuality != VideoQualityOption.AUTO
            setParameters(
                buildUponParameters()
                    .setAllowVideoMixedMimeTypeAdaptiveness(!locked)
                    .setAllowVideoNonSeamlessAdaptiveness(!locked)
                    .setExceedVideoConstraintsIfNecessary(true)
            )
        }

        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(false)
            .setConnectTimeoutMs(20_000)
            .setReadTimeoutMs(30_000)
            .apply {
                if (!session.userAgent.isNullOrBlank()) {
                    setUserAgent(session.userAgent)
                }
                if (!session.refererUrl.isNullOrBlank() && session.refererUrl.startsWith("https://")) {
                    setDefaultRequestProperties(mapOf("Referer" to session.refererUrl))
                }
            }

        val dataSourceFactory = DefaultDataSource.Factory(context, httpFactory)
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)

        val player = ExoPlayer.Builder(context)
            .setTrackSelector(trackSelector)
            .setLoadControl(createResilientLoadControl())
            .setMediaSourceFactory(mediaSourceFactory)
            .build()

        // Apply initial quality constraint before prepare so initial selection respects user lock
        applyQualityToPlayer(player, trackSelector, initialQuality)

        val mediaItemBuilder = MediaItem.Builder()
            .setUri(Uri.parse(session.streamUrl))

        when (session.protocol) {
            StreamProtocol.HLS -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_M3U8)
            StreamProtocol.DASH -> mediaItemBuilder.setMimeType(MimeTypes.APPLICATION_MPD)
            else -> Unit
        }

        player.setMediaItem(mediaItemBuilder.build())
        player.prepare()
        player.playWhenReady = true
        return player to trackSelector
    }
}
