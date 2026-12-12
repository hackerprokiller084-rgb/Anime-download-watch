package com.example.ui.screens

import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.HighQuality
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.browser.AxionWebChromeClient
import com.example.browser.AxionWebViewClient
import com.example.browser.DetectedMediaItem
import com.example.browser.WebPlayerQualityController
import com.example.browser.WebViewConfigurator
import com.example.network.NetworkState
import com.example.player.DetectedStreamItem
import com.example.player.StreamProtocol
import com.example.player.VideoQualityOption
import com.example.player.WebPlayerInspectionResult
import com.example.security.AdBlockFilterList
import com.example.security.AdBlockerEngine
import com.example.security.ShieldStats
import com.example.security.UrlAndMediaValidator
import com.example.security.UrlValidationResult
import com.example.ui.BrowserUiState
import com.example.ui.components.AxionSurfaceCard
import com.example.ui.components.ConfirmMediaDownloadDialog
import com.example.ui.components.FormatBadge
import com.example.ui.theme.LocalAxionColors
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

@Composable
fun AnimeBrowserScreen(
    isVisible: Boolean,
    browserState: BrowserUiState,
    networkState: NetworkState,
    adBlockerEnabled: Boolean,
    shieldStats: ShieldStats,
    adBlockerEngine: AdBlockerEngine,
    selectedVideoQuality: VideoQualityOption,
    floatingDownloadButtonVisible: Boolean,
    onSetFloatingDownloadButtonVisible: (Boolean) -> Unit,
    onSelectVideoQuality: (VideoQualityOption) -> Unit,
    onPageStarted: (String, Boolean, Boolean) -> Unit,
    onPageFinished: (String, Boolean, Boolean) -> Unit,
    onProgressChanged: (Int) -> Unit,
    onTitleChanged: (String) -> Unit,
    onBrowserError: (String) -> Unit,
    onClearError: () -> Unit,
    onMediaDetected: (DetectedMediaItem, Boolean) -> Unit,
    onStreamDetected: (DetectedStreamItem) -> Unit,
    onPlayerInspected: (WebPlayerInspectionResult) -> Unit,
    onOpenInMedia3Player: (DetectedStreamItem) -> Unit,
    onOpenDownloadPrompt: (DetectedMediaItem) -> Unit,
    onDismissDownloadPrompt: () -> Unit,
    onStartDownload: (DetectedMediaItem, String, String) -> Unit,
    onBlockedNotice: (String) -> Unit,
    onBackToHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val axionColors = LocalAxionColors.current

    val latestPageTitle by rememberUpdatedState(browserState.pageTitle)
    val latestSelectedQuality by rememberUpdatedState(selectedVideoQuality)

    // Thread-safe refs and main-looper handler so Chrome_IOThread (shouldInterceptRequest) NEVER touches WebView or Compose State
    val adBlockEnabledRef = remember { AtomicBoolean(adBlockerEnabled) }
    val pageTitleRef = remember { AtomicReference(browserState.pageTitle) }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    SideEffect {
        adBlockEnabledRef.set(adBlockerEnabled)
        pageTitleRef.set(browserState.pageTitle)
    }

    var fullscreenView by remember { mutableStateOf<View?>(null) }
    var fullscreenCallback by remember { mutableStateOf<WebChromeClient.CustomViewCallback?>(null) }
    var showShieldDialog by remember { mutableStateOf(false) }
    var showDetectedMediaDialog by remember { mutableStateOf(false) }
    var showQualityControlDialog by remember { mutableStateOf(false) }

    fun reportInspectionMedia(
        inspection: WebPlayerInspectionResult,
        pageUrl: String?,
        userAgent: String?
    ) {
        onPlayerInspected(inspection)
        if (inspection.isDrmProtected) return

        val candidateUrls = buildList {
            inspection.detectedVideoSrc?.let { add(it) }
            addAll(inspection.detectedMediaUrls)
        }.distinct()

        for (srcUrl in candidateUrls) {
            if (UrlAndMediaValidator.isHlsSegmentUrl(srcUrl)) continue
            if (UrlAndMediaValidator.validateDownloadUrl(srcUrl) is UrlValidationResult.Invalid) continue

            val isAdaptive = UrlAndMediaValidator.isProbableAdaptiveStreamUrl(srcUrl)
            val isDash = srcUrl.contains(".mpd", ignoreCase = true)
            val mimeHint = when {
                isAdaptive && !isDash -> "application/vnd.apple.mpegurl"
                else -> null
            }
            val meta = UrlAndMediaValidator.parseMediaMetadata(
                url = srcUrl,
                pageTitle = latestPageTitle,
                mimeType = mimeHint
            )
            if (!isDash) {
                onMediaDetected(
                    DetectedMediaItem(
                        url = srcUrl,
                        animeTitle = meta.animeTitle,
                        episodeName = meta.episodeName,
                        format = if (isAdaptive) "HLS" else meta.format,
                        mimeType = if (isAdaptive) "application/vnd.apple.mpegurl" else meta.mimeType,
                        refererUrl = pageUrl,
                        userAgent = userAgent
                    ),
                    false
                )
            }
            onStreamDetected(
                DetectedStreamItem(
                    url = srcUrl,
                    title = "${meta.animeTitle} · ${meta.episodeName}",
                    protocol = when {
                        isDash -> StreamProtocol.DASH
                        isAdaptive -> StreamProtocol.HLS
                        else -> StreamProtocol.PROGRESSIVE
                    },
                    refererUrl = pageUrl,
                    userAgent = userAgent
                )
            )
        }
    }

    fun scanWebViewForMedia(targetWebView: WebView, pageUrl: String? = targetWebView.url) {
        if (!targetWebView.isAttachedToWindow) return
        runCatching {
            val ua = targetWebView.settings.userAgentString
            targetWebView.evaluateJavascript(WebPlayerQualityController.buildInspectPlayerScript()) { raw ->
                val inspection = WebPlayerQualityController.parseInspectionJson(raw)
                reportInspectionMedia(
                    inspection = inspection,
                    pageUrl = pageUrl,
                    userAgent = ua
                )
            }
        }
    }

    val axionClientHolder = remember { AtomicReference<AxionWebViewClient?>(null) }
    var webViewSessionKey by remember { mutableIntStateOf(0) }

    // Single lifecycle-managed WebView instance preserved across tab switches, recreated cleanly if renderer terminates
    val webView = remember(webViewSessionKey) {
        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(android.graphics.Color.parseColor("#090A12"))
            WebViewConfigurator.configureSecureWebView(this)
            // Cache User-Agent ONCE on UI thread so shouldInterceptRequest on Chrome_IOThread never calls WebView.getSettings()
            val cachedUserAgent = runCatching { settings.userAgentString }.getOrNull()

            val client = AxionWebViewClient(
                adBlocker = adBlockerEngine,
                isAdBlockEnabled = { adBlockEnabledRef.get() },
                currentPageTitleProvider = { pageTitleRef.get() },
                userAgentProvider = { cachedUserAgent },
                onPageStartedCallback = onPageStarted,
                onPageFinishedCallback = { url, back, forward ->
                    onPageFinished(url, back, forward)
                    // Inspect player safely without modifying playback
                    runCatching {
                        evaluateJavascript(WebPlayerQualityController.buildInspectPlayerScript()) { raw ->
                            val inspection = WebPlayerQualityController.parseInspectionJson(raw)
                            reportInspectionMedia(
                                inspection = inspection,
                                pageUrl = url,
                                userAgent = cachedUserAgent
                            )
                            if (inspection.playerType.supportsQualityLock &&
                                !inspection.isDrmProtected &&
                                latestSelectedQuality != VideoQualityOption.AUTO
                            ) {
                                evaluateJavascript(
                                    WebPlayerQualityController.buildApplyQualityScript(latestSelectedQuality)
                                ) { _ ->
                                    evaluateJavascript(WebPlayerQualityController.buildInspectPlayerScript()) { updated ->
                                        reportInspectionMedia(
                                            inspection = WebPlayerQualityController.parseInspectionJson(updated),
                                            pageUrl = url,
                                            userAgent = cachedUserAgent
                                        )
                                    }
                                }
                            }
                        }
                    }
                    // Delayed rescan for JS players that mount shortly after initial page load
                    mainHandler.postDelayed({
                        scanWebViewForMedia(this, url)
                    }, 2500L)
                },
                onErrorCallback = onBrowserError,
                onNavigationBlockedCallback = onBlockedNotice,
                onMediaLinkDetected = { item ->
                    mainHandler.post { onMediaDetected(item, false) }
                },
                onStreamDetected = { stream ->
                    mainHandler.post { onStreamDetected(stream) }
                },
                onRenderProcessGoneCallback = {
                    mainHandler.post {
                        onBlockedNotice("Browser renderer recovered automatically.")
                        webViewSessionKey += 1
                    }
                }
            )
            axionClientHolder.set(client)
            webViewClient = client

            webChromeClient = AxionWebChromeClient(
                adBlocker = adBlockerEngine,
                isAdBlockEnabled = { adBlockEnabledRef.get() },
                onProgressChangedCallback = onProgressChanged,
                onTitleChangedCallback = onTitleChanged,
                onPopupBlockedCallback = {
                    onBlockedNotice(context.getString(R.string.browser_blocked_popup))
                },
                onEnterFullscreen = { view, callback ->
                    fullscreenView = view
                    fullscreenCallback = callback
                    scanWebViewForMedia(this)
                },
                onExitFullscreen = {
                    fullscreenCallback?.onCustomViewHidden()
                    fullscreenCallback = null
                    fullscreenView = null
                }
            )

            setDownloadListener { url, userAgent, contentDisposition, mimetype, contentLength ->
                val meta = UrlAndMediaValidator.parseMediaMetadata(
                    url = url,
                    pageTitle = latestPageTitle,
                    contentDisposition = contentDisposition,
                    mimeType = mimetype
                )
                val item = DetectedMediaItem(
                    url = url,
                    animeTitle = meta.animeTitle,
                    episodeName = meta.episodeName,
                    format = meta.format,
                    mimeType = meta.mimeType,
                    contentDisposition = contentDisposition,
                    refererUrl = this.url,
                    userAgent = userAgent,
                    estimatedSizeBytes = contentLength
                )
                onMediaDetected(item, true)
            }

            val initialUrl = browserState.currentUrl.takeIf { it.startsWith("https://") }
                ?: AdBlockFilterList.PRIMARY_HOME_URL
            loadUrl(initialUrl)
        }
    }

    // Properly bind WebView pause/resume and clean destruction to Activity lifecycle
    DisposableEffect(lifecycleOwner, webView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> webView.onResume()
                Lifecycle.Event.ON_PAUSE -> webView.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            mainHandler.removeCallbacksAndMessages(null)
            axionClientHolder.getAndSet(null)?.shutdown()
            fullscreenCallback?.onCustomViewHidden()
            runCatching {
                webView.stopLoading()
                webView.webChromeClient = null
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.destroy()
            }
        }
    }

    // Re-apply quality preference when changed in Settings/Dialog without reloading the video
    LaunchedEffect(selectedVideoQuality, webView) {
        if (!webView.isAttachedToWindow) return@LaunchedEffect
        runCatching {
            webView.evaluateJavascript(WebPlayerQualityController.buildInspectPlayerScript()) { raw ->
                val inspection = WebPlayerQualityController.parseInspectionJson(raw)
                onPlayerInspected(inspection)
                if (inspection.playerType.supportsQualityLock && !inspection.isDrmProtected) {
                    webView.evaluateJavascript(
                        WebPlayerQualityController.buildApplyQualityScript(selectedVideoQuality)
                    ) { _ ->
                        webView.evaluateJavascript(WebPlayerQualityController.buildInspectPlayerScript()) { updated ->
                            onPlayerInspected(WebPlayerQualityController.parseInspectionJson(updated))
                        }
                    }
                }
            }
        }
    }

    // Back gesture handling when Browser tab is visible
    BackHandler(enabled = isVisible) {
        when {
            fullscreenView != null -> {
                fullscreenCallback?.onCustomViewHidden()
                fullscreenCallback = null
                fullscreenView = null
            }
            webView.canGoBack() -> {
                onClearError()
                webView.goBack()
            }
            else -> onBackToHome()
        }
    }

    val hostLabel = remember(browserState.currentUrl) {
        runCatching { Uri.parse(browserState.currentUrl).host }.getOrNull()
            ?: AdBlockFilterList.PRIMARY_DOMAIN
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Compact Browser Navigation & Shield Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            if (webView.canGoBack()) {
                                onClearError()
                                webView.goBack()
                            }
                        },
                        enabled = browserState.canGoBack,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = stringResource(R.string.browser_back)
                        )
                    }

                    IconButton(
                        onClick = {
                            if (webView.canGoForward()) {
                                onClearError()
                                webView.goForward()
                            }
                        },
                        enabled = browserState.canGoForward,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_forward_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = stringResource(R.string.browser_forward)
                        )
                    }

                    // Address / HTTPS + Shield Pill
                    Surface(
                        onClick = { showShieldDialog = true },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, axionColors.cardBorder.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .testTag("browser_shield_pill")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Lock,
                                contentDescription = "HTTPS Secured",
                                tint = axionColors.success,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = hostLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Icon(
                                imageVector = Icons.Rounded.Shield,
                                contentDescription = "Ad Shield Status",
                                tint = if (adBlockerEnabled) axionColors.accentViolet else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            if (adBlockerEnabled && shieldStats.totalBlocked > 0) {
                                Text(
                                    text = "${shieldStats.totalBlocked}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = axionColors.accentCyan
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = {
                            if (browserState.isLoading) {
                                webView.stopLoading()
                            } else {
                                onClearError()
                                webView.reload()
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_reload_button")
                    ) {
                        Icon(
                            imageVector = if (browserState.isLoading) Icons.Rounded.Close else Icons.Rounded.Refresh,
                            contentDescription = if (browserState.isLoading) {
                                stringResource(R.string.browser_stop)
                            } else {
                                stringResource(R.string.browser_reload)
                            }
                        )
                    }

                    IconButton(
                        onClick = {
                            onClearError()
                            webView.loadUrl(AdBlockFilterList.PRIMARY_HOME_URL)
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_home_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Home,
                            contentDescription = stringResource(R.string.browser_home)
                        )
                    }

                    IconButton(
                        onClick = {
                            webView.evaluateJavascript(WebPlayerQualityController.buildInspectPlayerScript()) { raw ->
                                onPlayerInspected(WebPlayerQualityController.parseInspectionJson(raw))
                            }
                            showQualityControlDialog = true
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_quality_button")
                    ) {
                        Icon(
                            imageVector = if (selectedVideoQuality != VideoQualityOption.AUTO) {
                                Icons.Rounded.Lock
                            } else {
                                Icons.Rounded.HighQuality
                            },
                            contentDescription = stringResource(R.string.browser_video_quality),
                            tint = if (selectedVideoQuality != VideoQualityOption.AUTO) {
                                axionColors.accentViolet
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    IconButton(
                        onClick = {
                            scanWebViewForMedia(webView)
                            showDetectedMediaDialog = true
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("browser_detected_media_button")
                    ) {
                        BadgedBox(
                            badge = {
                                if (browserState.detectedMedia.isNotEmpty()) {
                                    Badge(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary
                                    ) {
                                        Text("${browserState.detectedMedia.size}")
                                    }
                                }
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = stringResource(R.string.browser_detected_media),
                                tint = if (browserState.detectedMedia.isNotEmpty()) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = browserState.isLoading && browserState.loadProgress in 1..99) {
                    LinearProgressIndicator(
                        progress = { browserState.loadProgress / 100f },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = MaterialTheme.colorScheme.secondary,
                        trackColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                }
            }
        }

        // Main WebView Container + Error / Fullscreen Overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            key(webViewSessionKey) {
                AndroidView(
                    factory = { webView },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("anime_webview")
                )
            }

            // Offline or Load Error Recovery Overlay
            val showErrorOverlay = !networkState.isConnected || browserState.errorMessage != null
            if (showErrorOverlay) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background.copy(alpha = 0.96f))
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    AxionSurfaceCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(48.dp)
                            )
                            Text(
                                text = stringResource(R.string.browser_offline_title),
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                textAlign = TextAlign.Center
                            )
                            Text(
                                text = browserState.errorMessage
                                    ?: stringResource(R.string.browser_offline_subtitle),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Button(
                                    onClick = {
                                        onClearError()
                                        webView.reload()
                                    },
                                    modifier = Modifier.testTag("browser_retry_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Refresh,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.browser_retry))
                                }
                                TextButton(
                                    onClick = {
                                        onClearError()
                                        webView.loadUrl(AdBlockFilterList.PRIMARY_HOME_URL)
                                    }
                                ) {
                                    Text("HelloAnime Home")
                                }
                            }
                        }
                    }
                }
            }

            // Fullscreen HTML5 Video Container
            fullscreenView?.let { customVideoView ->
                AndroidView(
                    factory = { ctx ->
                        FrameLayout(ctx).apply {
                            setBackgroundColor(android.graphics.Color.BLACK)
                            (customVideoView.parent as? ViewGroup)?.removeView(customVideoView)
                            addView(
                                customVideoView,
                                FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                            )
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }

            // Hideable Floating Download Button while streaming anime (remains accessible above fullscreen too)
            androidx.compose.animation.AnimatedVisibility(
                visible = floatingDownloadButtonVisible && !showErrorOverlay,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                val detectedCount = browserState.detectedMedia.size
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                    border = BorderStroke(1.2.dp, axionColors.accentViolet.copy(alpha = 0.85f)),
                    shadowElevation = 8.dp
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 6.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                    ) {
                        Surface(
                            onClick = {
                                scanWebViewForMedia(webView)
                                showDetectedMediaDialog = true
                            },
                            shape = RoundedCornerShape(22.dp),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("floating_download_button")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Download,
                                    contentDescription = stringResource(R.string.floating_download_episode),
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (detectedCount > 0) {
                                        "${stringResource(R.string.floating_download_episode)} ($detectedCount)"
                                    } else {
                                        stringResource(R.string.floating_download_episode)
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White
                                )
                            }
                        }

                        IconButton(
                            onClick = {
                                onSetFloatingDownloadButtonVisible(false)
                                onBlockedNotice("Download button hidden. Tap the Download icon in toolbar or Settings to show it again.")
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("floating_download_hide_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VisibilityOff,
                                contentDescription = stringResource(R.string.floating_download_hide),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    // Shield Summary Dialog
    if (showShieldDialog) {
        AlertDialog(
            onDismissRequest = { showShieldDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Shield,
                    contentDescription = null,
                    tint = axionColors.accentViolet
                )
            },
            title = { Text("Axion Ad & Popup Shield") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (adBlockerEnabled) {
                            "Protection is ON for $hostLabel. HelloAnime navigation and legitimate video playback remain allowed."
                        } else {
                            "Ad protection is currently OFF. Enable it in Settings for popup and tracker blocking."
                        },
                        style = MaterialTheme.typography.bodyMedium
                    )
                    HorizontalDivider()
                    Text(
                        text = "Blocked Ad Requests: ${shieldStats.blockedAds}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = "Blocked Popup Windows: ${shieldStats.blockedPopups}",
                        style = MaterialTheme.typography.labelMedium
                    )
                    Text(
                        text = "Blocked Redirects / External Launches: ${shieldStats.blockedRedirects}",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showShieldDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // Detected Media Links Sheet/Dialog
    if (showDetectedMediaDialog) {
        AlertDialog(
            onDismissRequest = { showDetectedMediaDialog = false },
            icon = {
                Icon(
                    imageVector = Icons.Rounded.Download,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
            },
            title = { Text("Detected Episodes") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (browserState.detectedMedia.isEmpty()) {
                        Text(
                            text = "No episode video stream detected yet. Play an episode or tap a video download link on HelloAnime, then tap Download Ep.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Text(
                            text = "Tap Download to save to Phone Downloads (Download/AXION_ANIME) and track progress in Download Manager.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        LazyColumn(
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.height(250.dp)
                        ) {
                            items(browserState.detectedMedia, key = { it.url }) { media ->
                                AxionSurfaceCard(
                                    onClick = {
                                        showDetectedMediaDialog = false
                                        onOpenDownloadPrompt(media)
                                    },
                                    modifier = Modifier.testTag("detected_episode_item")
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = media.animeTitle,
                                                style = MaterialTheme.typography.titleSmall,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = media.episodeName,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                FormatBadge(format = media.format)
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                showDetectedMediaDialog = false
                                                onOpenDownloadPrompt(media)
                                            },
                                            shape = RoundedCornerShape(10.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Download,
                                                contentDescription = "Download episode",
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text("Download")
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if (!floatingDownloadButtonVisible) {
                        HorizontalDivider()
                        TextButton(
                            onClick = {
                                onSetFloatingDownloadButtonVisible(true)
                            },
                            modifier = Modifier.testTag("floating_download_show_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Visibility,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.floating_download_show))
                        }
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { scanWebViewForMedia(webView) },
                    modifier = Modifier.testTag("detected_media_rescan_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Scan Again")
                }
            },
            confirmButton = {
                TextButton(onClick = { showDetectedMediaDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // Video Quality & Player Control Dialog
    if (showQualityControlDialog) {
        val inspection = browserState.playerInspection
        val canControlInWebView = inspection.playerType.supportsQualityLock &&
            !inspection.isDrmProtected &&
            inspection.availableQualities.isNotEmpty()

        AlertDialog(
            onDismissRequest = { showQualityControlDialog = false },
            icon = {
                Icon(
                    imageVector = if (selectedVideoQuality != VideoQualityOption.AUTO) {
                        Icons.Rounded.Lock
                    } else {
                        Icons.Rounded.HighQuality
                    },
                    contentDescription = null,
                    tint = axionColors.accentViolet
                )
            },
            title = { Text("Video Quality Control") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Detected Player: ${inspection.playerType.displayName}",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = inspection.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    if (canControlInWebView) {
                        HorizontalDivider()
                        val options = listOf(VideoQualityOption.AUTO) + inspection.availableQualities
                        options.forEach { option ->
                            val isSelected = selectedVideoQuality == option
                            Surface(
                                onClick = {
                                    onSelectVideoQuality(option)
                                    webView.evaluateJavascript(
                                        WebPlayerQualityController.buildApplyQualityScript(option)
                                    ) { rawApply ->
                                        val (applied, reason) = WebPlayerQualityController.parseApplyResult(rawApply)
                                        if (applied) {
                                            val label = if (option == VideoQualityOption.AUTO) "Auto" else "${option.label} (Locked)"
                                            onBlockedNotice("Video quality set to $label")
                                        } else if (!reason.isNullOrBlank()) {
                                            onBlockedNotice(reason)
                                        }
                                        webView.evaluateJavascript(WebPlayerQualityController.buildInspectPlayerScript()) { raw ->
                                            onPlayerInspected(WebPlayerQualityController.parseInspectionJson(raw))
                                        }
                                    }
                                    showQualityControlDialog = false
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("browser_quality_option_${option.name.lowercase(Locale.US)}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (option == VideoQualityOption.AUTO) "Auto" else "${option.label} (Locked)",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    if (isSelected) {
                                        Icon(
                                            imageVector = Icons.Rounded.Check,
                                            contentDescription = "Selected",
                                            tint = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    } else if (!inspection.isDrmProtected) {
                        Text(
                            text = stringResource(R.string.player_quality_unsupported_notice),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }

                    // Offer native Media3 ExoPlayer with strict TrackSelectionOverride when HLS/DASH/MP4 stream is detected
                    if (browserState.detectedStreams.isNotEmpty()) {
                        HorizontalDivider()
                        Text(
                            text = "Detected Streams (Media3 Quality Lock):",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        browserState.detectedStreams.take(3).forEach { stream ->
                            AxionSurfaceCard(
                                onClick = {
                                    showQualityControlDialog = false
                                    onOpenInMedia3Player(stream)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("open_media3_stream_card")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.PlayCircle,
                                        contentDescription = null,
                                        tint = axionColors.accentCyan
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = stringResource(R.string.player_open_media3),
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                        Text(
                                            text = "${stream.protocol.label} · ${stream.title}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showQualityControlDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    // Confirm Download Dialog triggered by WebView DownloadListener or Detected Media tap
    browserState.pendingDownloadPrompt?.let { pending ->
        ConfirmMediaDownloadDialog(
            initialUrl = pending.url,
            initialAnimeTitle = pending.animeTitle,
            initialEpisodeName = pending.episodeName,
            format = pending.format,
            editableUrl = false,
            onDismiss = onDismissDownloadPrompt,
            onConfirm = { _, title, episode ->
                onDismissDownloadPrompt()
                onStartDownload(pending, title, episode)
            }
        )
    }
}
