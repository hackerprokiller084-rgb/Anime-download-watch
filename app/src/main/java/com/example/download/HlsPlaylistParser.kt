package com.example.download

import com.example.player.VideoQualityOption
import com.example.security.UrlAndMediaValidator
import com.example.security.UrlValidationResult
import java.net.URI
import kotlin.math.abs

sealed interface HlsParseResult {
    data class MasterPlaylist(val selectedVariantUrl: String) : HlsParseResult
    data class MediaPlaylist(
        val initSegmentUrl: String?,
        val segmentUrls: List<String>,
        val isFragmentedMp4: Boolean
    ) : HlsParseResult
    data class Unsupported(val reason: String) : HlsParseResult
}

/**
 * Parses standard unprotected HLS (.m3u8) master and media playlists.
 * Refuses encrypted/DRM-protected playlists and validates every resolved segment URL.
 */
object HlsPlaylistParser {

    fun parse(
        playlistUrl: String,
        content: String,
        preferredQuality: VideoQualityOption = VideoQualityOption.AUTO
    ): HlsParseResult {
        val lines = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        if (lines.none { it.startsWith("#EXTM3U") }) {
            return HlsParseResult.Unsupported("Invalid HLS playlist format.")
        }

        // Refuse DRM or encrypted streams (respect content protection)
        val hasEncryptionKey = lines.any { line ->
            line.startsWith("#EXT-X-KEY:") &&
                !line.contains("METHOD=NONE", ignoreCase = true)
        }
        if (hasEncryptionKey) {
            return HlsParseResult.Unsupported("Encrypted or DRM-protected streams cannot be downloaded.")
        }

        // Check for Master Playlist (#EXT-X-STREAM-INF)
        val variants = mutableListOf<Pair<Int, String>>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                val height = extractResolutionHeight(line)
                var nextIdx = i + 1
                while (nextIdx < lines.size && lines[nextIdx].startsWith("#")) {
                    nextIdx++
                }
                if (nextIdx < lines.size) {
                    val resolved = resolveUrl(playlistUrl, lines[nextIdx])
                    if (resolved != null && isSafeHttpsUrl(resolved)) {
                        variants.add(height to resolved)
                    }
                }
                i = nextIdx + 1
            } else {
                i++
            }
        }

        if (variants.isNotEmpty()) {
            val desiredHeight = preferredQuality.targetHeight
            val chosen = if (desiredHeight != null) {
                variants.minByOrNull { (h, _) ->
                    if (h > 0) abs(h - desiredHeight) else Int.MAX_VALUE
                } ?: variants.first()
            } else {
                variants.maxByOrNull { it.first } ?: variants.first()
            }
            return HlsParseResult.MasterPlaylist(chosen.second)
        }

        // Parse Media Playlist segments
        var initSegmentUrl: String? = null
        val segments = mutableListOf<String>()

        for (line in lines) {
            if (line.startsWith("#EXT-X-MAP:")) {
                val uriMatch = Regex("URI=\"([^\"]+)\"").find(line)
                val mapUri = uriMatch?.groupValues?.getOrNull(1)
                if (!mapUri.isNullOrBlank()) {
                    val resolved = resolveUrl(playlistUrl, mapUri)
                    if (resolved != null && isSafeHttpsUrl(resolved)) {
                        initSegmentUrl = resolved
                    }
                }
            } else if (!line.startsWith("#")) {
                val resolved = resolveUrl(playlistUrl, line)
                if (resolved != null && isSafeHttpsUrl(resolved)) {
                    segments.add(resolved)
                }
            }
        }

        if (segments.isEmpty()) {
            return HlsParseResult.Unsupported("No downloadable video segments found in stream.")
        }

        val isFmp4 = initSegmentUrl != null ||
            segments.first().substringBefore('?').endsWith(".m4s", ignoreCase = true) ||
            segments.first().substringBefore('?').endsWith(".mp4", ignoreCase = true)

        return HlsParseResult.MediaPlaylist(
            initSegmentUrl = initSegmentUrl,
            segmentUrls = segments,
            isFragmentedMp4 = isFmp4
        )
    }

    private fun extractResolutionHeight(streamInfLine: String): Int {
        val match = Regex("RESOLUTION=\\d+x(\\d+)", RegexOption.IGNORE_CASE).find(streamInfLine)
        return match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }

    private fun resolveUrl(baseUrl: String, relativeOrAbsolute: String): String? {
        return runCatching {
            URI(baseUrl).resolve(relativeOrAbsolute).toString()
        }.getOrNull()
    }

    private fun isSafeHttpsUrl(url: String): Boolean {
        return UrlAndMediaValidator.validateDownloadUrl(url) is UrlValidationResult.Valid
    }
}
