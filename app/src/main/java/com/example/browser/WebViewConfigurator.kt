package com.example.browser

import android.annotation.SuppressLint
import android.os.Build
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView

/**
 * Configures Android WebView for responsive mobile anime browsing while enforcing
 * strict security hardening (no file/content access, no mixed HTTP content,
 * no automatic JS popups, Safe Browsing enabled).
 */
object WebViewConfigurator {

    @SuppressLint("SetJavaScriptEnabled")
    fun configureSecureWebView(webView: WebView) {
        webView.settings.apply {
            // Required for modern responsive streaming site navigation & players
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = false

            // Security hardening: disable unnecessary local file/content URI access
            allowFileAccess = false
            allowContentAccess = false
            @Suppress("DEPRECATION")
            allowFileAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            allowUniversalAccessFromFileURLs = false
            @Suppress("DEPRECATION")
            setGeolocationEnabled(false)

            // Block intrusive popups and trap multi-window calls inside WebChromeClient
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(true)

            // Enforce secure HTTPS resources only (prevent mixed content downgrade)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW

            // Enable Google Safe Browsing on supported Android versions
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                safeBrowsingEnabled = true
            }

            // Balanced caching for 4GB–6GB RAM devices
            cacheMode = WebSettings.LOAD_DEFAULT
            loadsImagesAutomatically = true
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, false)
        }
    }
}
