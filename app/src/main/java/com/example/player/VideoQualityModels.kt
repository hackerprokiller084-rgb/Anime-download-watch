package com.example.player

import java.util.Locale

enum class VideoQualityMode(val label: String) {
    AUTO("Auto"),
    MANUAL_LOCKED("Manual / Locked");

    companion object {
        fun fromStored(value: String?): VideoQualityMode {
            return entries.firstOrNull { it.name == value } ?: AUTO
        }
    }
}

enum class VideoQualityOption(val label: String, val targetHeight: Int?) {
    AUTO("Auto", null),
    P1080("1080p", 1080),
    P720("720p", 720),
    P480("480p", 480),
    P360("360p", 360);

    companion object {
        val manualResolutions: List<VideoQualityOption> = listOf(P1080, P720, P480, P360)

        fun fromStored(value: String?): VideoQualityOption {
            return entries.firstOrNull { it.name == value } ?: AUTO
        }

        fun fromHeight(height: Int): VideoQualityOption? {
            return when {
                height >= 900 -> P1080
                height in 600..899 -> P720
                height in 420..599 -> P480
                height in 240..419 -> P360
                else -> null
            }
        }
    }
}

enum class DetectedPlayerType(
    val displayName: String,
    val supportsQualityLock: Boolean
) {
    MEDIA3_EXOPLAYER("Media3 ExoPlayer", true),
    WEBVIEW_HLS_JS("WebView HLS.js Player", true),
    WEBVIEW_DASH_JS("WebView DASH.js Player", true),
    WEBVIEW_SHAKA("WebView Shaka Player", true),
    WEBVIEW_JWPLAYER("WebView JWPlayer", true),
    WEBVIEW_VIDEO_JS("WebView Video.js Player", true),
    WEBVIEW_HTML5_SINGLE("WebView HTML5 Video (Single Source)", false),
    THIRD_PARTY_EMBEDDED("Third-Party Embedded Player", false),
    NONE("No Active Video Player Detected", false)
}

enum class StreamProtocol(val label: String) {
    HLS("HLS"),
    DASH("DASH"),
    PROGRESSIVE("MP4"),
    LOCAL("LOCAL");

    companion object {
        fun detectFromUrl(url: String): StreamProtocol {
            val lower = url.lowercase(Locale.US)
            return when {
                lower.startsWith("content://") || lower.startsWith("file://") -> LOCAL
                lower.contains(".m3u8") -> HLS
                lower.contains(".mpd") -> DASH
                else -> PROGRESSIVE
            }
        }
    }
}

data class DetectedStreamItem(
    val url: String,
    val title: String,
    val protocol: StreamProtocol,
    val refererUrl: String? = null,
    val userAgent: String? = null,
    val isDrmOrProtected: Boolean = false
)

data class WebPlayerInspectionResult(
    val playerType: DetectedPlayerType = DetectedPlayerType.NONE,
    val availableQualities: List<VideoQualityOption> = emptyList(),
    val activeQuality: VideoQualityOption = VideoQualityOption.AUTO,
    val activeHeight: Int = 0,
    val isBuffering: Boolean = false,
    val isLocked: Boolean = false,
    val isDrmProtected: Boolean = false,
    val detectedVideoSrc: String? = null,
    val detectedMediaUrls: List<String> = emptyList(),
    val statusMessage: String = "Open an episode to detect the active video player."
)

data class Media3TrackOption(
    val option: VideoQualityOption,
    val width: Int,
    val height: Int,
    val bitrate: Int,
    val groupIndex: Int,
    val trackIndex: Int
)

data class Media3PlaybackSession(
    val streamUrl: String,
    val title: String,
    val protocol: StreamProtocol,
    val refererUrl: String? = null,
    val userAgent: String? = null
)
