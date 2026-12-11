package com.example.browser

import android.graphics.Bitmap
import android.net.http.SslError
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
    private val onStreamDetected: (DetectedStreamItem) -> Unit = {}
) : WebViewClient() {

    private var currentMainUrl: String? = null

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val req = request ?: return false
        val targetUrl = req.url?.toString() ?: return true

        // Allow main-frame direct downloadable media links to trigger download sheet instead of navigating away
        if (req.isForMainFrame && UrlAndMediaValidator.isProbableMediaUrl(targetUrl)) {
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
                    refererUrl = currentMainUrl,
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

        // Block third-party ad/tracker subresources when enabled
        if (!req.isForMainFrame && adBlocker.shouldBlockSubresource(url, isAdBlockEnabled())) {
            return WebResourceResponse(
                "text/plain",
                "utf-8",
                ByteArrayInputStream(ByteArray(0))
            )
        }

        // Passively detect legitimate HLS (.m3u8) / DASH (.mpd) streams for Media3 quality-locked playback
        if (!req.isForMainFrame &&
            !adBlocker.isBlockedDomain(req.url?.host) &&
            UrlAndMediaValidator.isProbableAdaptiveStreamUrl(url)
        ) {
            onStreamDetected(
                DetectedStreamItem(
                    url = url,
                    title = currentPageTitleProvider()?.takeIf { it.isNotBlank() } ?: "Anime Stream",
                    protocol = StreamProtocol.detectFromUrl(url),
                    refererUrl = currentMainUrl,
                    userAgent = userAgentProvider()
                )
            )
        }

        // Passively detect legitimate direct downloadable video files (MP4/MKV/WEBM/M4V)
        if (!req.isForMainFrame &&
            !adBlocker.isBlockedDomain(req.url?.host) &&
            UrlAndMediaValidator.isProbableMediaUrl(url)
        ) {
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
                    refererUrl = currentMainUrl,
                    userAgent = userAgentProvider()
                )
            )
            onStreamDetected(
                DetectedStreamItem(
                    url = url,
                    title = "${meta.animeTitle} · ${meta.episodeName}",
                    protocol = StreamProtocol.PROGRESSIVE,
                    refererUrl = currentMainUrl,
                    userAgent = userAgentProvider()
                )
            )
        }

        return super.shouldInterceptRequest(view, request)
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
}
