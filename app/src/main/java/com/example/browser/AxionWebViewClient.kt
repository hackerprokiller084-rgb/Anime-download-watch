package com.example.browser

import android.graphics.Bitmap
import android.net.http.SslError
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.example.player.DetectedStreamItem
import com.example.player.StreamProtocol
import com.example.security.AdBlockerEngine
import com.example.security.NavigationDecision
import com.example.security.UrlAndMediaValidator
import java.io.ByteArrayInputStream

/**
 * Security-hardened WebViewClient with integrated ad/tracker blocking,
 * malicious redirect interception, HTTPS enforcement, and legitimate media link detection.
 */
class AxionWebViewClient(
    private val adBlocker: AdBlockerEngine,
    private val isAdBlockEnabled: () -> Boolean,
    private val currentPageTitleProvider: () -> String?,
    private val userAgentProvider: () -> String?,
    private val onPageStartedCallback: (url: String, canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    private val onPageFinishedCallback: (url: String, canGoBack: Boolean, canGoForward: Boolean) -> Unit,
    private val onErrorCallback: (errorMessage: String) -> Unit,
    private val onNavigationBlockedCallback: (reason: String) -> Unit,
    private val onMediaLinkDetected: (DetectedMediaItem) -> Unit,
    private val onStreamDetected: (DetectedStreamItem) -> Unit = {},
    private val onRenderProcessGoneCallback: () -> Unit = {}
) : WebViewClient() {

    @Volatile
    private var currentMainUrl: String? = null
    private val streamSniffer = StreamMediaSniffer()

    fun shutdown() {
        streamSniffer.cancelAll()
    }

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val req = request ?: return false
        val targetUrl = req.url?.toString() ?: return true

        // Allow main-frame direct downloadable media links to trigger download sheet instead of navigating away
        if (req.isForMainFrame && UrlAndMediaValidator.isProbableMediaUrl(targetUrl, requestHeaders = req.requestHeaders)) {
            val meta = UrlAndMediaValidator.parseMediaMetadata(
                url = targetUrl,
                pageTitle = currentPageTitleProvider()
            )
            onMediaLinkDetected(
                DetectedMediaItem(
                    url = targetUrl,
                    animeTitle = meta.animeTitle,
                    episodeName = meta.episodeName,
                    format = meta.format,
                    mimeType = meta.mimeType,
                    refererUrl = extractSafeReferer(req) ?: currentMainUrl,
                    userAgent = userAgentProvider()
                )
            )
            return true
        }

        val decision = adBlocker.evaluateNavigation(
            targetUrl = targetUrl,
            currentPageUrl = currentMainUrl ?: view?.url,
            hasUserGesture = req.hasGesture(),
            isRedirect = req.isRedirect,
            adBlockEnabled = isAdBlockEnabled()
        )

        return when (decision) {
            NavigationDecision.Allow -> false // Keep browsing inside WebView
            is NavigationDecision.BlockAdDomain -> {
                onNavigationBlockedCallback("Blocked ad navigation (${decision.host})")
                true
            }
            is NavigationDecision.BlockSuspiciousRedirect -> {
                onNavigationBlockedCallback("Blocked suspicious redirect (${decision.host})")
                true
            }
            is NavigationDecision.BlockExternalScheme -> {
                onNavigationBlockedCallback("Blocked external launch (${decision.scheme}://)")
                true
            }
            is NavigationDecision.BlockInsecureScheme -> {
                onNavigationBlockedCallback("Blocked non-HTTPS connection")
                true
            }
        }
    }

    override fun shouldInterceptRequest(
        view: WebView?,
        request: WebResourceRequest?
    ): WebResourceResponse? {
        val req = request ?: return null
        val url = req.url?.toString() ?: return null
        val headers = req.requestHeaders

        // Block third-party ad/tracker subresources when enabled
        if (!req.isForMainFrame && adBlocker.shouldBlockSubresource(url, isAdBlockEnabled())) {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                ByteArrayInputStream(ByteArray(0))
            )
        }

        if (!req.isForMainFrame && !adBlocker.isBlockedDomain(req.url?.host)) {
            runCatching {
                val effectiveReferer = extractSafeReferer(req) ?: currentMainUrl
                val ua = userAgentProvider()

                // 1. Passively detect legitimate HLS (.m3u8 / master.txt) and DASH (.mpd) streams
                if (UrlAndMediaValidator.isProbableAdaptiveStreamUrl(url)) {
                    val streamTitle = currentPageTitleProvider()?.takeIf { it.isNotBlank() } ?: "Anime Stream"
                    val protocol = if (url.contains(".mpd", ignoreCase = true)) StreamProtocol.DASH else StreamProtocol.HLS
                    onStreamDetected(
                        DetectedStreamItem(
                            url = url,
                            title = streamTitle,
                            protocol = protocol,
                            refererUrl = effectiveReferer,
                            userAgent = ua
                        )
                    )
                    if (protocol == StreamProtocol.HLS) {
                        val meta = UrlAndMediaValidator.parseMediaMetadata(
                            url = url,
                            pageTitle = currentPageTitleProvider(),
                            mimeType = "application/vnd.apple.mpegurl"
                        )
                        onMediaLinkDetected(
                            DetectedMediaItem(
                                url = url,
                                animeTitle = meta.animeTitle,
                                episodeName = meta.episodeName,
                                format = "HLS",
                                mimeType = "application/vnd.apple.mpegurl",
                                refererUrl = effectiveReferer,
                                userAgent = ua
                            )
                        )
                    }
                } else if (UrlAndMediaValidator.isProbableMediaUrl(url, requestHeaders = headers)) {
                    // 2. Passively detect direct downloadable video files (including extensionless <video> Range/Sec-Fetch-Dest requests)
                    val meta = UrlAndMediaValidator.parseMediaMetadata(
                        url = url,
                        pageTitle = currentPageTitleProvider()
                    )
                    onMediaLinkDetected(
                        DetectedMediaItem(
                            url = url,
                            animeTitle = meta.animeTitle,
                            episodeName = meta.episodeName,
                            format = meta.format,
                            mimeType = meta.mimeType,
                            refererUrl = effectiveReferer,
                            userAgent = ua
                        )
                    )
                    onStreamDetected(
                        DetectedStreamItem(
                            url = url,
                            title = "${meta.animeTitle} · ${meta.episodeName}",
                            protocol = StreamProtocol.PROGRESSIVE,
                            refererUrl = effectiveReferer,
                            userAgent = ua
                        )
                    )
                } else if (UrlAndMediaValidator.isCandidateForHeaderProbe(url, headers)) {
                    // 3. Non-blocking probe for disguised HLS manifests or extensionless stream endpoints
                    streamSniffer.probeAsync(
                        url = url,
                        refererUrl = effectiveReferer,
                        userAgent = ua
                    ) { probed ->
                        val pageTitle = currentPageTitleProvider()
                        val meta = UrlAndMediaValidator.parseMediaMetadata(
                            url = probed.url,
                            pageTitle = pageTitle,
                            mimeType = probed.mimeType
                        )
                        onMediaLinkDetected(
                            DetectedMediaItem(
                                url = probed.url,
                                animeTitle = meta.animeTitle,
                                episodeName = meta.episodeName,
                                format = probed.formatLabel,
                                mimeType = probed.mimeType,
                                refererUrl = effectiveReferer,
                                userAgent = ua,
                                estimatedSizeBytes = probed.estimatedSizeBytes
                            )
                        )
                        onStreamDetected(
                            DetectedStreamItem(
                                url = probed.url,
                                title = "${meta.animeTitle} · ${meta.episodeName}",
                                protocol = if (probed.isHls) StreamProtocol.HLS else StreamProtocol.PROGRESSIVE,
                                refererUrl = effectiveReferer,
                                userAgent = ua
                            )
                        )
                    }
                }
            }
        }

        return super.shouldInterceptRequest(view, request)
    }

    private fun extractSafeReferer(request: WebResourceRequest): String? {
        val raw = request.requestHeaders?.entries
            ?.firstOrNull { it.key.equals("Referer", ignoreCase = true) }
            ?.value
            ?.trim()
        return raw?.takeIf { it.startsWith("https://") }
    }

    override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
        super.onPageStarted(view, url, favicon)
        currentMainUrl = url
        onPageStartedCallback(
            url.orEmpty(),
            view?.canGoBack() == true,
            view?.canGoForward() == true
        )
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        currentMainUrl = url
        onPageFinishedCallback(
            url.orEmpty(),
            view?.canGoBack() == true,
            view?.canGoForward() == true
        )
    }

    override fun onReceivedError(
        view: WebView?,
        request: WebResourceRequest?,
        error: WebResourceError?
    ) {
        super.onReceivedError(view, request, error)
        if (request?.isForMainFrame == true) {
            val desc = error?.description?.toString()?.takeIf { it.isNotBlank() }
                ?: "Unable to load page. Check your internet connection."
            onErrorCallback(desc)
        }
    }

    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?
    ) {
        // Never bypass SSL certificate verification
        handler?.cancel()
        onErrorCallback("Blocked insecure SSL/TLS certificate.")
    }

    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?
    ): Boolean {
        // Handle WebView renderer crash/OOM gracefully instead of killing the host Activity
        onRenderProcessGoneCallback()
        return true
    }
}
