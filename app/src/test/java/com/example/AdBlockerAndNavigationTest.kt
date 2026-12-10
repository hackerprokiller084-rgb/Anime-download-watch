package com.example

import android.content.Context
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.test.core.app.ApplicationProvider
import com.example.browser.AxionWebChromeClient
import com.example.browser.WebViewConfigurator
import com.example.security.AdBlockFilterList
import com.example.security.AdBlockerEngine
import com.example.security.NavigationDecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdBlockerAndNavigationTest {

    private lateinit var engine: AdBlockerEngine
    private lateinit var context: Context

    @Before
    fun setUp() {
        engine = AdBlockerEngine()
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun `never blocks primary HelloAnime website or subdomains`() {
        assertFalse(engine.shouldBlockSubresource("https://helloanime.in/", adBlockEnabled = true))
        assertFalse(engine.shouldBlockSubresource("https://www.helloanime.in/anime/naruto", adBlockEnabled = true))
        assertFalse(engine.shouldBlockSubresource("https://cdn.helloanime.in/assets/app.js", adBlockEnabled = true))

        val nav = engine.evaluateNavigation(
            targetUrl = "https://helloanime.in/episode/one-piece-1",
            currentPageUrl = AdBlockFilterList.PRIMARY_HOME_URL,
            hasUserGesture = true,
            isRedirect = false,
            adBlockEnabled = true
        )
        assertEquals(NavigationDecision.Allow, nav)
    }

    @Test
    fun `blocks known advertising, popunder, and tracker domains including subdomains`() {
        assertTrue(engine.shouldBlockSubresource("https://googleads.g.doubleclick.net/pagead/ads", adBlockEnabled = true))
        assertTrue(engine.shouldBlockSubresource("https://serve.popads.net/pop.js", adBlockEnabled = true))
        assertTrue(engine.shouldBlockSubresource("https://cdn.adsterra.com/banner.js", adBlockEnabled = true))
        assertTrue(engine.shouldBlockSubresource("https://cdn.onesignal.com/sdks/OneSignalSDK.js", adBlockEnabled = true))
        assertTrue(engine.stats.value.blockedAds >= 4)
    }

    @Test
    fun `respects ad blocker off toggle`() {
        assertFalse(engine.shouldBlockSubresource("https://serve.popads.net/pop.js", adBlockEnabled = false))
        val nav = engine.evaluateNavigation(
            targetUrl = "https://serve.popads.net/offer",
            currentPageUrl = AdBlockFilterList.PRIMARY_HOME_URL,
            hasUserGesture = true,
            isRedirect = false,
            adBlockEnabled = false
        )
        assertEquals(NavigationDecision.Allow, nav)
    }

    @Test
    fun `blocks external app schemes, insecure http, and suspicious unprompted redirects`() {
        val intentNav = engine.evaluateNavigation(
            targetUrl = "intent://promo/#Intent;scheme=https;end",
            currentPageUrl = AdBlockFilterList.PRIMARY_HOME_URL,
            hasUserGesture = false,
            isRedirect = true,
            adBlockEnabled = true
        )
        assertTrue(intentNav is NavigationDecision.BlockExternalScheme)

        val httpNav = engine.evaluateNavigation(
            targetUrl = "http://insecure-tracker.example.com/ad",
            currentPageUrl = AdBlockFilterList.PRIMARY_HOME_URL,
            hasUserGesture = true,
            isRedirect = false,
            adBlockEnabled = true
        )
        assertTrue(httpNav is NavigationDecision.BlockInsecureScheme)

        val hijackRedirect = engine.evaluateNavigation(
            targetUrl = "https://random-redirect-promo.example.net/landing",
            currentPageUrl = AdBlockFilterList.PRIMARY_HOME_URL,
            hasUserGesture = false,
            isRedirect = true,
            adBlockEnabled = true
        )
        assertTrue(hijackRedirect is NavigationDecision.BlockSuspiciousRedirect)
    }

    @Test
    fun `allows legitimate direct video stream on non-ad CDN`() {
        val streamUrl = "https://media-cdn.example.org/streams/episode_01.mp4"
        assertFalse(engine.shouldBlockSubresource(streamUrl, adBlockEnabled = true))

        val nav = engine.evaluateNavigation(
            targetUrl = streamUrl,
            currentPageUrl = AdBlockFilterList.PRIMARY_HOME_URL,
            hasUserGesture = false,
            isRedirect = true,
            adBlockEnabled = true
        )
        assertEquals(NavigationDecision.Allow, nav)
    }

    @Test
    fun `WebViewConfigurator enforces security hardening settings`() {
        val webView = WebView(context)
        WebViewConfigurator.configureSecureWebView(webView)
        val settings = webView.settings

        assertTrue(settings.javaScriptEnabled)
        assertTrue(settings.domStorageEnabled)
        assertFalse(settings.allowFileAccess)
        assertFalse(settings.allowContentAccess)
        assertFalse(settings.javaScriptCanOpenWindowsAutomatically)
        assertEquals(WebSettings.MIXED_CONTENT_NEVER_ALLOW, settings.mixedContentMode)

        webView.destroy()
    }

    @Test
    fun `WebChromeClient blocks popup windows and denies geolocation and camera permissions`() {
        var popupNotified = false
        val chromeClient = AxionWebChromeClient(
            adBlocker = engine,
            isAdBlockEnabled = { true },
            onProgressChangedCallback = {},
            onTitleChangedCallback = {},
            onPopupBlockedCallback = { popupNotified = true },
            onEnterFullscreen = { _, _ -> },
            onExitFullscreen = {}
        )

        val created = chromeClient.onCreateWindow(null, isDialog = false, isUserGesture = false, resultMsg = null)
        assertFalse(created)
        assertTrue(popupNotified)
        assertEquals(1, engine.stats.value.blockedPopups)

        var geoAllowed = true
        var geoRetain = true
        chromeClient.onGeolocationPermissionsShowPrompt(
            "https://helloanime.in",
            GeolocationPermissions.Callback { _, allow, retain ->
                geoAllowed = allow
                geoRetain = retain
            }
        )
        assertFalse(geoAllowed)
        assertFalse(geoRetain)

        var permissionDenied = false
        val fakePermissionRequest = object : PermissionRequest() {
            override fun getOrigin() = android.net.Uri.parse("https://helloanime.in")
            override fun getResources() = arrayOf(RESOURCE_VIDEO_CAPTURE)
            override fun grant(resources: Array<out String>?) = Unit
            override fun deny() {
                permissionDenied = true
            }
        }
        chromeClient.onPermissionRequest(fakePermissionRequest)
        assertTrue(permissionDenied)
    }
}
