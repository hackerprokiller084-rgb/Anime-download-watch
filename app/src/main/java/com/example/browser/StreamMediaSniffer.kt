package com.example.browser

import android.webkit.CookieManager
import com.example.security.UrlAndMediaValidator
import com.example.security.UrlValidationResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Collections
import java.util.Locale
import java.util.concurrent.TimeUnit

data class ProbedStreamInfo(
    val url: String,
    val isHls: Boolean,
    val mimeType: String,
    val formatLabel: String,
    val estimatedSizeBytes: Long
)

/**
 * Non-blocking background sniffer that verifies disguised or extensionless anime video/HLS URLs
 * (such as master.txt, proxy streams, or tokenized CDNs) by inspecting Content-Type and the
 * first 512 bytes without ever blocking WebView rendering or bypassing DRM.
 */
class StreamMediaSniffer(
    private val okHttpClient: OkHttpClient = defaultClient()
) {
    companion object {
        private const val MAX_CACHE_ENTRIES = 160
        private const val MIN_DIRECT_VIDEO_BYTES = 250_000L // Ignore tiny ad/bumper clips under 250 KB

        private fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probedUrls: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    fun cancelAll() {
        scope.cancel()
        probedUrls.clear()
    }

    fun probeAsync(
        url: String,
        refererUrl: String?,
        userAgent: String?,
        onConfirmed: (ProbedStreamInfo) -> Unit
    ) {
        synchronized(probedUrls) {
            if (probedUrls.contains(url)) return
            if (probedUrls.size >= MAX_CACHE_ENTRIES) {
                probedUrls.clear()
            }
            probedUrls.add(url)
        }

        scope.launch {
            val result = probeSync(url, refererUrl, userAgent) ?: return@launch
            onConfirmed(result)
        }
    }

    internal fun probeSync(
        url: String,
        refererUrl: String?,
        userAgent: String?
    ): ProbedStreamInfo? {
        if (UrlAndMediaValidator.validateDownloadUrl(url) is UrlValidationResult.Invalid) {
            return null
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("Range", "bytes=0-511")
            .header("Accept", "*/*")

        if (!refererUrl.isNullOrBlank() && refererUrl.startsWith("https://")) {
            reqBuilder.header("Referer", refererUrl)
        }
        if (!userAgent.isNullOrBlank()) {
            reqBuilder.header("User-Agent", userAgent)
        }
        runCatching { CookieManager.getInstance().getCookie(url) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { reqBuilder.header("Cookie", it) }

        return runCatching {
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful && resp.code != 206) return null

                val finalUrl = resp.request.url.toString()
                if (UrlAndMediaValidator.validateDownloadUrl(finalUrl) is UrlValidationResult.Invalid) {
                    return null
                }

                val contentType = resp.header("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase(Locale.US)
                    .orEmpty()

                val totalSize = parseTotalBytesFromHeaders(
                    contentRange = resp.header("Content-Range"),
                    contentLength = resp.header("Content-Length")
                )

                // Read up to 512 bytes safely to detect #EXTM3U playlists even if served as text/plain
                val snippetBytes = ByteArray(512)
                val readCount = resp.body?.byteStream()?.use { input ->
                    var offset = 0
                    while (offset < snippetBytes.size) {
                        val r = input.read(snippetBytes, offset, snippetBytes.size - offset)
                        if (r <= 0) break
                        offset += r
                    }
                    offset
                } ?: 0

                val snippetText = if (readCount > 0) {
                    String(snippetBytes, 0, readCount, Charsets.UTF_8).trimStart()
                } else {
                    ""
                }

                val isHlsContent = contentType.contains("mpegurl") ||
                    snippetText.startsWith("#EXTM3U")

                if (isHlsContent) {
                    // Never offer encrypted/DRM HLS manifests as downloadable
                    val hasEncryption = snippetText.contains("#EXT-X-KEY:", ignoreCase = true) &&
                        !snippetText.contains("METHOD=NONE", ignoreCase = true)
                    if (hasEncryption) return null

                    return ProbedStreamInfo(
                        url = finalUrl,
                        isHls = true,
                        mimeType = "application/vnd.apple.mpegurl",
                        formatLabel = "HLS",
                        estimatedSizeBytes = -1L
                    )
                }

                if (contentType.startsWith("video/") && contentType != "video/mp2t") {
                    if (totalSize in 1 until MIN_DIRECT_VIDEO_BYTES) return null
                    val fmt = when (contentType) {
                        "video/webm" -> "WEBM"
                        "video/x-matroska" -> "MKV"
                        "video/quicktime" -> "MOV"
                        else -> "MP4"
                    }
                    return ProbedStreamInfo(
                        url = finalUrl,
                        isHls = false,
                        mimeType = contentType,
                        formatLabel = fmt,
                        estimatedSizeBytes = totalSize
                    )
                }

                null
            }
        }.getOrNull()
    }

    private fun parseTotalBytesFromHeaders(contentRange: String?, contentLength: String?): Long {
        if (!contentRange.isNullOrBlank()) {
            val totalPart = contentRange.substringAfter('/', "").trim()
            totalPart.toLongOrNull()?.let { if (it > 0L) return it }
        }
        return contentLength?.trim()?.toLongOrNull() ?: -1L
    }
}
