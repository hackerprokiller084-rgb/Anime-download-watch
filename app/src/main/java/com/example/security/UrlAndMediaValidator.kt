package com.example.security

import android.net.Uri
import java.io.File
import java.net.InetAddress
import java.util.Locale

data class ParsedMediaMetadata(
    val animeTitle: String,
    val episodeName: String,
    val format: String,
    val mimeType: String,
    val suggestedFileName: String
)

sealed interface UrlValidationResult {
    data class Valid(val normalizedUrl: String, val extension: String, val mimeType: String) : UrlValidationResult
    data class Invalid(val reason: String) : UrlValidationResult
}

/**
 * Validates download URLs, rejects unsafe/executable payloads and private-network targets,
 * detects legitimate media formats, and sanitizes filenames and temp paths.
 */
object UrlAndMediaValidator {

    val supportedMediaExtensions: Map<String, String> = mapOf(
        "mp4" to "video/mp4",
        "mkv" to "video/x-matroska",
        "webm" to "video/webm",
        "m4v" to "video/x-m4v",
        "mov" to "video/quicktime",
        "ts" to "video/mp2t",
        "mp3" to "audio/mpeg",
        "aac" to "audio/aac",
        "m4a" to "audio/mp4"
    )

    val blockedExecutableExtensions: Set<String> = setOf(
        "apk", "apks", "xapk", "aab", "dex", "jar", "so", "sh", "exe",
        "msi", "bat", "cmd", "ps1", "scr", "vbs", "js", "html", "htm", "php"
    )

    private val allowedMimePrefixes = listOf("video/", "audio/", "application/octet-stream")

    private val privateHostLiterals = setOf(
        "localhost",
        "localhost.localdomain",
        "ip6-localhost",
        "ip6-loopback",
        "0.0.0.0",
        "::1"
    )

    /**
     * Strictly validates a download URL:
     * - Must use HTTPS
     * - Must not target loopback, private, or link-local IP ranges
     * - Must not point to executable or installer file extensions
     */
    fun validateDownloadUrl(
        rawUrl: String?,
        mimeTypeHint: String? = null,
        contentDisposition: String? = null
    ): UrlValidationResult {
        val trimmed = rawUrl?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Download URL is empty.")
        }
        if (trimmed.length > 2048) {
            return UrlValidationResult.Invalid("Download URL exceeds safe length.")
        }

        val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            ?: return UrlValidationResult.Invalid("Malformed download URL.")

        val scheme = uri.scheme?.lowercase(Locale.US)
        if (scheme != "https") {
            return UrlValidationResult.Invalid("Only secure HTTPS download links are allowed.")
        }

        val host = uri.host?.trim()?.lowercase(Locale.US)
        if (host.isNullOrBlank()) {
            return UrlValidationResult.Invalid("Download URL is missing a valid host.")
        }

        if (isPrivateOrLocalHost(host)) {
            return UrlValidationResult.Invalid("Local or private network addresses cannot be downloaded.")
        }

        val detectedExt = extractExtension(trimmed, contentDisposition, mimeTypeHint)
        if (detectedExt in blockedExecutableExtensions) {
            return UrlValidationResult.Invalid("Executable or non-media files (.$detectedExt) are blocked for security.")
        }

        val normalizedMime = mimeTypeHint?.substringBefore(';')?.trim()?.lowercase(Locale.US)
        if (normalizedMime != null && normalizedMime.isNotEmpty()) {
            if (normalizedMime == "application/vnd.android.package-archive" ||
                normalizedMime.startsWith("text/html") ||
                normalizedMime.contains("javascript")
            ) {
                return UrlValidationResult.Invalid("Non-media content type ($normalizedMime) is not permitted.")
            }
        }

        val resolvedExt = when {
            detectedExt in supportedMediaExtensions -> detectedExt
            normalizedMime != null && normalizedMime.startsWith("video/") -> extensionFromMime(normalizedMime)
            normalizedMime != null && normalizedMime.startsWith("audio/") -> extensionFromMime(normalizedMime)
            else -> "mp4"
        }

        val resolvedMime = supportedMediaExtensions[resolvedExt]
            ?: if (normalizedMime != null && allowedMimePrefixes.any { normalizedMime.startsWith(it) }) {
                normalizedMime
            } else {
                "video/mp4"
            }

        return UrlValidationResult.Valid(
            normalizedUrl = trimmed,
            extension = resolvedExt,
            mimeType = resolvedMime
        )
    }

    /** Quick check used by WebView sniffer to detect direct downloadable video/audio links. */
    fun isProbableMediaUrl(url: String?, mimeType: String? = null): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase(Locale.US) != "https") return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        if (isPrivateOrLocalHost(host)) return false

        val pathExt = uri.lastPathSegment
            ?.substringBefore('?')
            ?.substringAfterLast('.', "")
            ?.lowercase(Locale.US)
            .orEmpty()

        if (pathExt in blockedExecutableExtensions) return false
        if (pathExt in supportedMediaExtensions) return true

        val cleanMime = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US).orEmpty()
        return cleanMime.startsWith("video/") && !cleanMime.contains("mpegurl")
    }

    /**
     * Passively detects HTTPS HLS (.m3u8) or DASH (.mpd) adaptive stream manifests for Media3 playback.
     * Excludes private hosts and DRM license endpoints.
     */
    fun isProbableAdaptiveStreamUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase(Locale.US) != "https") return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        if (isPrivateOrLocalHost(host)) return false

        val path = uri.path?.lowercase(Locale.US).orEmpty()
        if (path.contains("license") || path.contains("widevine") || path.contains("drm")) return false
        return path.endsWith(".m3u8") || path.endsWith(".mpd")
    }

    /**
     * Parses a human-friendly Anime Title, Episode Name, format, and safe filename
     * from the page title, URL path, and optional Content-Disposition header.
     */
    fun parseMediaMetadata(
        url: String,
        pageTitle: String? = null,
        contentDisposition: String? = null,
        mimeType: String? = null
    ): ParsedMediaMetadata {
        val ext = extractExtension(url, contentDisposition, mimeType)
            .takeIf { it in supportedMediaExtensions }
            ?: "mp4"
        val resolvedMime = supportedMediaExtensions[ext] ?: "video/mp4"

        val dispositionName = extractDispositionFileName(contentDisposition)
        val urlSegmentName = runCatching {
            Uri.parse(url).lastPathSegment?.substringBefore('?')
        }.getOrNull()

        val cleanedPageTitle = pageTitle
            ?.replace(Regex("(?i)\\s*[-|–—]\\s*(helloanime|watch online|free|sub|dub|hd).*$"), "")
            ?.replace(Regex("(?i)^watch\\s+"), "")
            ?.trim()
            .orEmpty()

        val rawCandidate = when {
            !dispositionName.isNullOrBlank() -> dispositionName.substringBeforeLast('.')
            cleanedPageTitle.isNotBlank() -> cleanedPageTitle
            !urlSegmentName.isNullOrBlank() -> Uri.decode(urlSegmentName).substringBeforeLast('.')
            else -> "Anime Video"
        }

        val normalizedCandidate = rawCandidate
            .replace('_', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()

        // Extract episode marker like "Episode 12", "Ep 05", "E08", "S01E04"
        val episodeRegex = Regex("(?i)(?:season\\s*\\d+\\s*)?(?:s\\d+\\s*e\\d+|episode\\s*\\d+|ep\\.?\\s*\\d+|e\\d{1,3})")
        val epMatch = episodeRegex.find(normalizedCandidate)

        val animeTitle: String
        val episodeName: String

        if (epMatch != null) {
            val rawEpisode = epMatch.value.trim()
            val titlePart = normalizedCandidate.removeRange(epMatch.range)
                .replace(Regex("[-–—:|\\[\\]()]+$"), "")
                .replace(Regex("^[-–—:|\\[\\]()]+"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            animeTitle = titlePart.ifBlank { "Axion Anime" }
            episodeName = formatEpisodeLabel(rawEpisode)
        } else {
            animeTitle = normalizedCandidate.ifBlank { "Axion Anime" }
            episodeName = "Episode 1"
        }

        val safeBase = sanitizeFileName("${animeTitle}_${episodeName}")
        val suggestedFileName = "$safeBase.$ext"

        return ParsedMediaMetadata(
            animeTitle = animeTitle.take(80),
            episodeName = episodeName.take(40),
            format = ext.uppercase(Locale.US),
            mimeType = resolvedMime,
            suggestedFileName = suggestedFileName
        )
    }

    /** Strips traversal characters and unsafe filesystem symbols from file names. */
    fun sanitizeFileName(rawName: String, maxLength: Int = 96): String {
        val cleaned = rawName
            .replace("..", "")
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
            .take(maxLength)
        return cleaned.ifBlank { "axion_anime_episode" }
    }

    /** Builds a clean final filename `<AnimeTitle>_<EpisodeName>.<ext>`. */
    fun buildSafeMediaFileName(animeTitle: String, episodeName: String, format: String): String {
        val cleanExt = format.lowercase(Locale.US)
            .takeIf { it in supportedMediaExtensions } ?: "mp4"
        val base = sanitizeFileName("${animeTitle.trim()}_${episodeName.trim()}")
        return "$base.$cleanExt"
    }

    /**
     * Resolves a temporary partial file strictly confined inside [baseDir].
     * Prevents path traversal via canonical boundary verification.
     */
    fun resolveSafeTempFile(baseDir: File, downloadId: String): File {
        if (!baseDir.exists()) {
            baseDir.mkdirs()
        }
        val safeId = sanitizeFileName(downloadId, maxLength = 48)
        val candidate = File(baseDir, "$safeId.part")
        val canonicalBase = baseDir.canonicalPath
        val canonicalCandidate = candidate.canonicalPath
        require(canonicalCandidate.startsWith(canonicalBase + File.separator)) {
            "Resolved download temp file escaped cache directory."
        }
        return candidate
    }

    fun isPrivateOrLocalHost(host: String): Boolean {
        val clean = host.trim().lowercase(Locale.US).trim('[', ']')
        if (clean in privateHostLiterals || clean.endsWith(".local") || clean.endsWith(".internal")) {
            return true
        }
        // Check literal IPv4/IPv6 ranges without performing blocking DNS lookup on hostnames
        val isIpLiteral = clean.matches(Regex("^\\d{1,3}(\\.\\d{1,3}){3}$")) || clean.contains(':')
        if (isIpLiteral) {
            val addr = runCatching { InetAddress.getByName(clean) }.getOrNull() ?: return true
            return addr.isLoopbackAddress ||
                addr.isAnyLocalAddress ||
                addr.isLinkLocalAddress ||
                addr.isSiteLocalAddress ||
                addr.isMulticastAddress
        }
        return false
    }

    private fun extractExtension(
        url: String,
        contentDisposition: String?,
        mimeType: String?
    ): String {
        val dispName = extractDispositionFileName(contentDisposition)
        val dispExt = dispName?.substringAfterLast('.', "")?.lowercase(Locale.US)
        if (!dispExt.isNullOrBlank() && dispExt.length <= 6) {
            return dispExt
        }

        val urlExt = runCatching {
            Uri.parse(url).lastPathSegment
                ?.substringBefore('?')
                ?.substringAfterLast('.', "")
                ?.lowercase(Locale.US)
        }.getOrNull()
        if (!urlExt.isNullOrBlank() && urlExt.length <= 6) {
            return urlExt
        }

        return extensionFromMime(mimeType)
    }

    private fun extractDispositionFileName(contentDisposition: String?): String? {
        if (contentDisposition.isNullOrBlank()) return null
        val match = Regex("filename\\*?=(?:UTF-8''|\"?)([^\";\\r\\n]+)", RegexOption.IGNORE_CASE)
            .find(contentDisposition)
        return match?.groupValues?.getOrNull(1)?.trim('"', ' ')?.let { Uri.decode(it) }
    }

    private fun extensionFromMime(mimeType: String?): String {
        val clean = mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.US) ?: return "mp4"
        return when (clean) {
            "video/mp4" -> "mp4"
            "video/x-matroska" -> "mkv"
            "video/webm" -> "webm"
            "video/x-m4v" -> "m4v"
            "video/quicktime" -> "mov"
            "video/mp2t" -> "ts"
            "audio/mpeg" -> "mp3"
            "audio/aac" -> "aac"
            "audio/mp4" -> "m4a"
            else -> "mp4"
        }
    }

    private fun formatEpisodeLabel(raw: String): String {
        val compact = raw.replace(Regex("\\s+"), " ").trim()
        return when {
            compact.startsWith("ep", ignoreCase = true) && !compact.startsWith("episode", ignoreCase = true) -> {
                val num = compact.replace(Regex("(?i)ep\\.?\\s*"), "")
                "Episode $num"
            }
            compact.matches(Regex("(?i)e\\d{1,3}")) -> {
                "Episode ${compact.drop(1)}"
            }
            else -> compact.replaceFirstChar { it.titlecase(Locale.US) }
        }
    }
}
