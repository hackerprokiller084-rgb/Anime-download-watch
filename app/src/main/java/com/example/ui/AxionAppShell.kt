package com.example.ui

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadStatus
import com.example.ui.screens.AnimeBrowserScreen
import com.example.ui.screens.AxionVideoPlayerOverlay
import com.example.ui.screens.DownloadHistoryScreen
import com.example.ui.screens.DownloadsScreen
import com.example.ui.screens.HomeScreen
import com.example.ui.screens.SettingsScreen

private data class NavItemSpec(
    val tab: AxionTab,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val mainNavItems = listOf(
    NavItemSpec(AxionTab.HOME, R.string.nav_home, Icons.Rounded.Home, Icons.Outlined.Home, "nav_home"),
    NavItemSpec(AxionTab.BROWSER, R.string.nav_browser, Icons.Rounded.Language, Icons.Outlined.Language, "nav_browser"),
    NavItemSpec(AxionTab.DOWNLOADS, R.string.nav_downloads, Icons.Rounded.Download, Icons.Outlined.Download, "nav_downloads"),
    NavItemSpec(AxionTab.HISTORY, R.string.nav_history, Icons.Rounded.History, Icons.Outlined.History, "nav_history"),
    NavItemSpec(AxionTab.SETTINGS, R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings, "nav_settings")
)

@Composable
fun AxionAppShell(
    viewModel: AxionViewModel,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val selectedTab by viewModel.selectedTab.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val networkState by viewModel.networkState.collectAsStateWithLifecycle()
    val shieldStats by viewModel.shieldStats.collectAsStateWithLifecycle()
    val allDownloads by viewModel.allDownloads.collectAsStateWithLifecycle()
    val activeDownloads by viewModel.activeDownloads.collectAsStateWithLifecycle()
    val completedDownloads by viewModel.completedDownloads.collectAsStateWithLifecycle()
    val recentDownloads by viewModel.recentCompletedDownloads.collectAsStateWithLifecycle()
    val liveMetrics by viewModel.liveMetrics.collectAsStateWithLifecycle()
    val browserState by viewModel.browserState.collectAsStateWithLifecycle()
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val activeMedia3Session by viewModel.activeMedia3Session.collectAsStateWithLifecycle()

    // Defer WebView instantiation until user actually opens the Browser tab (saves RAM on cold start!)
    var hasOpenedBrowser by remember { mutableStateOf(false) }
    LaunchedEffect(selectedTab) {
        if (selectedTab == AxionTab.BROWSER) {
            hasOpenedBrowser = true
        }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMessage) {
        snackbarMessage?.let { msg ->
            snackbarHostState.showSnackbar(msg)
            viewModel.consumeSnackbar()
        }
    }

    val activeRunningCount = remember(activeDownloads) {
        activeDownloads.count {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
    }

    val playMedia: (DownloadEntity) -> Unit = remember(context) {
        { entity -> launchSafeVideoPlayer(context, viewModel, entity) }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        windowInsets = WindowInsets.navigationBars,
                        containerColor = MaterialTheme.colorScheme.surface
                    ) {
                        mainNavItems.forEach { navItem ->
                            val selected = selectedTab == navItem.tab
                            val label = stringResource(navItem.labelRes)
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(navItem.tab) },
                                icon = {
                                    NavTabIcon(
                                        navItem = navItem,
                                        selected = selected,
                                        label = label,
                                        activeDownloadCount = activeRunningCount
                                    )
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(navItem.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.navigationBars)
                    ) {
                        mainNavItems.forEach { navItem ->
                            val selected = selectedTab == navItem.tab
                            val label = stringResource(navItem.labelRes)
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(navItem.tab) },
                                icon = {
                                    NavTabIcon(
                                        navItem = navItem,
                                        selected = selected,
                                        label = label,
                                        activeDownloadCount = activeRunningCount
                                    )
                                },
                                label = {
                                    Text(
                                        text = label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag(navItem.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    // Keep WebView mounted once opened so switching to Downloads/Settings never drops the page
                    if (hasOpenedBrowser) {
                        val browserActive = selectedTab == AxionTab.BROWSER
                        AnimeBrowserScreen(
                            isVisible = browserActive,
                            browserState = browserState,
                            networkState = networkState,
                            adBlockerEnabled = settings.adBlockerEnabled,
                            shieldStats = shieldStats,
                            adBlockerEngine = viewModel.adBlockerEngine,
                            selectedVideoQuality = settings.effectiveQualityOption,
                            floatingDownloadButtonVisible = settings.floatingDownloadButtonVisible,
                            onSetFloatingDownloadButtonVisible = viewModel::setFloatingDownloadButtonVisible,
                            onSelectVideoQuality = viewModel::setPreferredVideoQuality,
                            onPageStarted = viewModel::onPageStarted,
                            onPageFinished = viewModel::onPageFinished,
                            onProgressChanged = viewModel::onProgressChanged,
                            onTitleChanged = viewModel::onTitleChanged,
                            onBrowserError = viewModel::onBrowserError,
                            onClearError = viewModel::clearBrowserError,
                            onMediaDetected = viewModel::onMediaDetected,
                            onStreamDetected = viewModel::onStreamDetected,
                            onPlayerInspected = viewModel::onPlayerInspected,
                            onOpenInMedia3Player = viewModel::openInMedia3Player,
                            onOpenDownloadPrompt = viewModel::openDownloadPrompt,
                            onDismissDownloadPrompt = viewModel::dismissDownloadPrompt,
                            onStartDownload = { media, title, episode ->
                                viewModel.startDownload(
                                    url = media.url,
                                    animeTitle = title,
                                    episodeName = episode,
                                    mimeTypeHint = media.mimeType,
                                    contentDisposition = media.contentDisposition,
                                    refererUrl = media.refererUrl,
                                    userAgent = media.userAgent,
                                    navigateToDownloads = true
                                )
                            },
                            onBlockedNotice = viewModel::showMessage,
                            onBackToHome = { viewModel.selectTab(AxionTab.HOME) },
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(if (browserActive) 1f else 0f)
                                .alpha(if (browserActive) 1f else 0f)
                        )
                    }

                    when (selectedTab) {
                        AxionTab.HOME -> {
                            HomeScreen(
                                networkState = networkState,
                                shieldStats = shieldStats,
                                adBlockerEnabled = settings.adBlockerEnabled,
                                activeDownloadCount = activeRunningCount,
                                recentDownloads = recentDownloads,
                                onOpenWebsiteClick = { viewModel.selectTab(AxionTab.BROWSER) },
                                onOpenDownloadsClick = { viewModel.selectTab(AxionTab.DOWNLOADS) },
                                onOpenHistoryClick = { viewModel.selectTab(AxionTab.HISTORY) },
                                onPlayDownloadClick = playMedia,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(2f)
                            )
                        }

                        AxionTab.BROWSER -> Unit

                        AxionTab.DOWNLOADS -> {
                            DownloadsScreen(
                                isVisible = true,
                                downloads = allDownloads,
                                liveMetrics = liveMetrics,
                                onAddDirectDownload = { url, title, episode ->
                                    viewModel.startDownload(
                                        url = url,
                                        animeTitle = title,
                                        episodeName = episode
                                    )
                                },
                                onPause = viewModel::pauseDownload,
                                onResume = viewModel::resumeDownload,
                                onRetry = viewModel::retryDownload,
                                onCancel = viewModel::cancelDownload,
                                onRemove = viewModel::removeDownload,
                                onPlayCompleted = playMedia,
                                onOpenBrowser = { viewModel.selectTab(AxionTab.BROWSER) },
                                onBackToHome = { viewModel.selectTab(AxionTab.HOME) },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(2f)
                            )
                        }

                        AxionTab.HISTORY -> {
                            DownloadHistoryScreen(
                                isVisible = true,
                                completedDownloads = completedDownloads,
                                onPlayClick = playMedia,
                                onRemoveHistoryItem = viewModel::removeDownload,
                                onOpenBrowser = { viewModel.selectTab(AxionTab.BROWSER) },
                                onBackToHome = { viewModel.selectTab(AxionTab.HOME) },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(2f)
                            )
                        }

                        AxionTab.SETTINGS -> {
                            SettingsScreen(
                                isVisible = true,
                                settings = settings,
                                shieldStats = shieldStats,
                                completedHistoryCount = completedDownloads.size,
                                hasNotificationPermission = { viewModel.notificationHelper.hasNotificationPermission() },
                                onToggleAdBlocker = viewModel::setAdBlockerEnabled,
                                onToggleNotifications = viewModel::setDownloadNotificationsEnabled,
                                onToggleDarkTheme = viewModel::setDarkThemeEnabled,
                                onToggleFloatingDownloadButton = viewModel::setFloatingDownloadButtonVisible,
                                onSelectVideoQualityMode = viewModel::setVideoQualityMode,
                                onSelectPreferredQuality = viewModel::setPreferredVideoQuality,
                                onClearHistory = viewModel::clearDownloadHistory,
                                onNotifyUser = viewModel::showMessage,
                                onBackToHome = { viewModel.selectTab(AxionTab.HOME) },
                                modifier = Modifier
                                    .fillMaxSize()
                                    .zIndex(2f)
                            )
                        }
                    }
                }
            }
        }

        // Fullscreen Jetpack Media3 ExoPlayer overlay when playing HLS/DASH/MP4 with strict quality lock
        activeMedia3Session?.let { session ->
            AxionVideoPlayerOverlay(
                session = session,
                selectedQuality = settings.effectiveQualityOption,
                floatingDownloadButtonVisible = settings.floatingDownloadButtonVisible,
                onSetFloatingDownloadButtonVisible = viewModel::setFloatingDownloadButtonVisible,
                onDownloadCurrentStream = { activeSession ->
                    val meta = com.example.security.UrlAndMediaValidator.parseMediaMetadata(
                        url = activeSession.streamUrl,
                        pageTitle = activeSession.title
                    )
                    viewModel.closeMedia3Player()
                    viewModel.startDownload(
                        url = activeSession.streamUrl,
                        animeTitle = meta.animeTitle,
                        episodeName = meta.episodeName,
                        mimeTypeHint = meta.mimeType,
                        refererUrl = activeSession.refererUrl,
                        userAgent = activeSession.userAgent,
                        navigateToDownloads = true
                    )
                },
                onSelectQuality = viewModel::setPreferredVideoQuality,
                onClose = viewModel::closeMedia3Player,
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(10f)
            )
        }
    }
}

@Composable
private fun NavTabIcon(
    navItem: NavItemSpec,
    selected: Boolean,
    label: String,
    activeDownloadCount: Int
) {
    val icon = if (selected) navItem.selectedIcon else navItem.unselectedIcon
    if (navItem.tab == AxionTab.DOWNLOADS && activeDownloadCount > 0) {
        BadgedBox(
            badge = {
                Badge(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                ) {
                    Text("$activeDownloadCount")
                }
            }
        ) {
            Icon(imageVector = icon, contentDescription = label)
        }
    } else {
        Icon(imageVector = icon, contentDescription = label)
    }
}

private fun launchSafeVideoPlayer(
    context: Context,
    viewModel: AxionViewModel,
    entity: DownloadEntity
) {
    val uriStr = entity.savedUri
    if (uriStr.isNullOrBlank()) {
        viewModel.showMessage("Video file reference is unavailable.")
        return
    }
    val playIntent = viewModel.storageManager.createSafeMediaPlayIntent(uriStr, entity.mimeType)
    if (playIntent == null) {
        viewModel.showMessage("Blocked playback: unsupported or unsafe media type.")
        return
    }
    val launched = runCatching {
        context.startActivity(playIntent)
    }.isSuccess
    if (!launched) {
        viewModel.showMessage(context.getString(R.string.history_no_player_found))
    }
}
