package com.example

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.test.core.app.ApplicationProvider
import com.example.browser.WebPlayerQualityController
import com.example.data.preferences.UserPreferencesRepository
import com.example.player.DetectedPlayerType
import com.example.player.Media3QualityController
import com.example.player.VideoQualityMode
import com.example.player.VideoQualityOption
import com.example.security.UrlAndMediaValidator
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoQualityLockTest {

    private fun buildSampleAdaptiveTracks(): Pair<Tracks, TrackGroup> {
        val f1080 = Format.Builder()
            .setId("v1080")
            .setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(1920)
            .setHeight(1080)
            .setAverageBitrate(5_000_000)
            .build()
        val f720 = Format.Builder()
            .setId("v720")
            .setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(1280)
            .setHeight(720)
            .setAverageBitrate(2_800_000)
            .build()
        val f480 = Format.Builder()
            .setId("v480")
            .setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(854)
            .setHeight(480)
            .setAverageBitrate(1_200_000)
            .build()
        val f360 = Format.Builder()
            .setId("v360")
            .setSampleMimeType(MimeTypes.VIDEO_H264)
            .setWidth(640)
            .setHeight(360)
            .setAverageBitrate(700_000)
            .build()

        val videoGroup = TrackGroup("video", f1080, f720, f480, f360)
        val audioFormat = Format.Builder()
            .setId("a_jpn")
            .setSampleMimeType(MimeTypes.AUDIO_AAC)
            .setLanguage("ja")
            .build()
        val audioGroup = TrackGroup("audio", audioFormat)

        val tracks = Tracks(
            listOf(
                Tracks.Group(
                    videoGroup,
                    /* adaptiveSupported= */ true,
                    intArrayOf(
                        C.FORMAT_HANDLED,
                        C.FORMAT_HANDLED,
                        C.FORMAT_HANDLED,
                        C.FORMAT_HANDLED
                    ),
                    booleanArrayOf(true, false, false, false)
                ),
                Tracks.Group(
                    audioGroup,
                    /* adaptiveSupported= */ false,
                    intArrayOf(C.FORMAT_HANDLED),
                    booleanArrayOf(true)
                )
            )
        )
        return tracks to audioGroup
    }

    @Test
    fun `extractAvailableVideoTracks discovers 1080p 720p 480p 360p in descending order`() {
        val (tracks, _) = buildSampleAdaptiveTracks()
        val options = Media3QualityController.extractAvailableVideoTracks(tracks)

        assertEquals(
            listOf(
                VideoQualityOption.P1080,
                VideoQualityOption.P720,
                VideoQualityOption.P480,
                VideoQualityOption.P360
            ),
            options.map { it.option }
        )
    }

    @Test
    fun `manual quality lock applies single-track fixed video override and preserves audio selection`() {
        val (tracks, audioGroup) = buildSampleAdaptiveTracks()
        val initialParams = TrackSelectionParameters.DEFAULT_WITHOUT_CONTEXT
            .buildUpon()
            .setPreferredAudioLanguage("ja")
            .setOverrideForType(TrackSelectionOverride(audioGroup, listOf(0)))
            .build()

        // Lock 1080p -> must install single-track video override (disabling adaptive downgrade)
        val lock1080 = Media3QualityController.buildTrackSelectionParameters(
            currentParameters = initialParams,
            tracks = tracks,
            desiredQuality = VideoQualityOption.P1080
        )
        assertTrue(lock1080.isFixedTrackLockActive)
        assertEquals(VideoQualityOption.P1080, lock1080.appliedOption)
        assertEquals(1080, lock1080.lockedTrack?.height)

        val videoOverride = lock1080.parameters.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        assertNotNull(videoOverride)
        assertEquals(listOf(0), videoOverride?.trackIndices)

        // Audio override and language MUST remain untouched
        val preservedAudio = lock1080.parameters.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_AUDIO }
        assertNotNull(preservedAudio)
        assertEquals(listOf("ja"), lock1080.parameters.preferredAudioLanguages)

        // Switch lock to 720p -> updates video override cleanly without touching audio
        val lock720 = Media3QualityController.buildTrackSelectionParameters(
            currentParameters = lock1080.parameters,
            tracks = tracks,
            desiredQuality = VideoQualityOption.P720
        )
        assertTrue(lock720.isFixedTrackLockActive)
        assertEquals(720, lock720.lockedTrack?.height)
        val override720 = lock720.parameters.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_VIDEO }
        assertEquals(listOf(1), override720?.trackIndices)
        assertNotNull(lock720.parameters.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_AUDIO })

        // Return to Auto -> clears video override while keeping audio override intact
        val autoResult = Media3QualityController.buildTrackSelectionParameters(
            currentParameters = lock720.parameters,
            tracks = tracks,
            desiredQuality = VideoQualityOption.AUTO
        )
        assertFalse(autoResult.isFixedTrackLockActive)
        assertEquals(null, autoResult.parameters.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_VIDEO })
        assertNotNull(autoResult.parameters.overrides.values.firstOrNull { it.type == C.TRACK_TYPE_AUDIO })
    }

    @Test
    fun `resilient LoadControl configures slow-network buffering thresholds cleanly`() {
        val loadControl = Media3QualityController.createResilientLoadControl()
        assertNotNull(loadControl)
        assertEquals(15_000, Media3QualityController.MIN_BUFFER_MS)
        assertEquals(60_000, Media3QualityController.MAX_BUFFER_MS)
        assertEquals(5_000, Media3QualityController.BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
    }

    @Test
    fun `UserPreferencesRepository persists Video Quality Mode and locked resolution locally`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val repo = UserPreferencesRepository(context)

        // Default is Auto
        val initial = repo.settingsFlow.first()
        assertEquals(VideoQualityMode.AUTO, initial.videoQualityMode)
        assertEquals(VideoQualityOption.AUTO, initial.effectiveQualityOption)

        // Lock 1080p -> mode becomes MANUAL_LOCKED and persists
        repo.setPreferredVideoQuality(VideoQualityOption.P1080)
        val locked = repo.settingsFlow.first()
        assertEquals(VideoQualityMode.MANUAL_LOCKED, locked.videoQualityMode)
        assertEquals(VideoQualityOption.P1080, locked.effectiveQualityOption)

        // Switch to 720p
        repo.setPreferredVideoQuality(VideoQualityOption.P720)
        val locked720 = repo.settingsFlow.first()
        assertEquals(VideoQualityMode.MANUAL_LOCKED, locked720.videoQualityMode)
        assertEquals(VideoQualityOption.P720, locked720.effectiveQualityOption)

        // Switch back to Auto
        repo.setVideoQualityMode(VideoQualityMode.AUTO)
        val resetAuto = repo.settingsFlow.first()
        assertEquals(VideoQualityMode.AUTO, resetAuto.videoQualityMode)
        assertEquals(VideoQualityOption.AUTO, resetAuto.effectiveQualityOption)
    }

    @Test
    fun `WebPlayerQualityController detects supported adaptive players and flags unsupported embedded players honestly`() {
        val hlsJson = """
            "{\"playerType\":\"WEBVIEW_HLS_JS\",\"heights\":[360,480,720,1080],\"activeHeight\":1080,\"isLocked\":true,\"isBuffering\":false,\"isDrm\":false}"
        """.trimIndent()
        val hlsResult = WebPlayerQualityController.parseInspectionJson(hlsJson)
        assertEquals(DetectedPlayerType.WEBVIEW_HLS_JS, hlsResult.playerType)
        assertTrue(hlsResult.playerType.supportsQualityLock)
        assertTrue(hlsResult.isLocked)
        assertEquals(VideoQualityOption.P1080, hlsResult.activeQuality)
        assertEquals(4, hlsResult.availableQualities.size)

        val iframeJson = """
            "{\"playerType\":\"THIRD_PARTY_EMBEDDED\",\"heights\":[],\"activeHeight\":0,\"isLocked\":false,\"isBuffering\":false,\"isDrm\":false}"
        """.trimIndent()
        val iframeResult = WebPlayerQualityController.parseInspectionJson(iframeJson)
        assertEquals(DetectedPlayerType.THIRD_PARTY_EMBEDDED, iframeResult.playerType)
        assertFalse(iframeResult.playerType.supportsQualityLock)
        assertFalse(iframeResult.isLocked)

        val drmJson = """
            "{\"playerType\":\"WEBVIEW_SHAKA\",\"heights\":[720,1080],\"activeHeight\":1080,\"isLocked\":false,\"isBuffering\":false,\"isDrm\":true}"
        """.trimIndent()
        val drmResult = WebPlayerQualityController.parseInspectionJson(drmJson)
        assertTrue(drmResult.isDrmProtected)
    }

    @Test
    fun `adaptive HLS and DASH stream detector accepts valid HTTPS manifests and rejects DRM licenses and local hosts`() {
        assertTrue(UrlAndMediaValidator.isProbableAdaptiveStreamUrl("https://stream-cdn.example.org/hls/ep01/master.m3u8"))
        assertTrue(UrlAndMediaValidator.isProbableAdaptiveStreamUrl("https://stream-cdn.example.org/dash/ep01/manifest.mpd"))
        assertFalse(UrlAndMediaValidator.isProbableAdaptiveStreamUrl("http://stream-cdn.example.org/master.m3u8"))
        assertFalse(UrlAndMediaValidator.isProbableAdaptiveStreamUrl("https://127.0.0.1/master.m3u8"))
        assertFalse(UrlAndMediaValidator.isProbableAdaptiveStreamUrl("https://cdn.example.org/widevine/license.mpd"))
    }
}
