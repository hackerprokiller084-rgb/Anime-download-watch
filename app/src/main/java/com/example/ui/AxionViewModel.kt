package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.AppContainer
import com.example.browser.DetectedMediaItem
import com.example.data.local.DownloadEntity
import com.example.data.preferences.UserSettings
import com.example.download.DownloadRequestSpec
import com.example.download.EnqueueResult
import com.example.download.LiveTransferMetrics
import com.example.network.NetworkState
import com.example.player.DetectedStreamItem
import com.example.player.Media3PlaybackSession
import com.example.player.VideoQualityMode
import com.example.player.VideoQualityOption
import com.example.player.WebPlayerInspectionResult
import com.example.security.AdBlockFilterList
import com.example.security.ShieldStats
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class AxionTab(val route: String) {
    HOME("home"),
    BROWSER("browser"),
    DOWNLOADS("downloads"),
    HISTORY("history"),
    SETTINGS("settings")
}

data class BrowserUiState(
    val currentUrl: String = AdBlockFilterList.PRIMARY_HOME_URL,
    val pageTitle: String = "HelloAnime",
    val isLoading: Boolean = false,
    val loadProgress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val errorMessage: String? = null,
    val detectedMedia: List<DetectedMediaItem> = emptyList(),
    val detectedStreams: List<DetectedStreamItem> = emptyList(),
    val playerInspection: WebPlayerInspectionResult = WebPlayerInspectionResult(),
    val pendingDownloadPrompt: DetectedMediaItem? = null
)

class AxionViewModel(
    private val container: AppContainer
) : ViewModel() {

    val settings: StateFlow<UserSettings> = container.preferencesRepository.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = UserSettings()
        )

    val networkState: StateFlow<NetworkState> = container.networkMonitor.networkState
    val shieldStats: StateFlow<ShieldStats> = container.adBlockerEngine.stats
    val liveMetrics: StateFlow<Map<String, LiveTransferMetrics>> = container.downloadManager.liveMetrics

    val allDownloads: StateFlow<List<DownloadEntity>> = container.downloadManager.allDownloads
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val activeDownloads: StateFlow<List<DownloadEntity>> = container.downloadManager.activeAndQueuedDownloads
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val completedDownloads: StateFlow<List<DownloadEntity>> = container.downloadManager.completedDownloads
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val recentCompletedDownloads: StateFlow<List<DownloadEntity>> = container.downloadManager.recentCompletedDownloads
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _selectedTab = MutableStateFlow(AxionTab.HOME)
    val selectedTab: StateFlow<AxionTab> = _selectedTab.asStateFlow()

    private val _browserState = MutableStateFlow(BrowserUiState())
    val browserState: StateFlow<BrowserUiState> = _browserState.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _activeMedia3Session = MutableStateFlow<Media3PlaybackSession?>(null)
    val activeMedia3Session: StateFlow<Media3PlaybackSession?> = _activeMedia3Session.asStateFlow()

    val adBlockerEngine get() = container.adBlockerEngine
    val storageManager get() = container.storageManager
    val notificationHelper get() = container.notificationHelper

    fun selectTab(tab: AxionTab) {
        _selectedTab.value = tab
    }

    fun consumeSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(message: String) {
        _snackbarMessage.value = message
    }

    fun refreshNetwork() {
        container.networkMonitor.refresh()
    }

    // Browser state updates
    fun onPageStarted(url: String, canGoBack: Boolean, canGoForward: Boolean) {
        _browserState.update {
            it.copy(
                currentUrl = url.ifBlank { it.currentUrl },
                isLoading = true,
                errorMessage = null,
                canGoBack = canGoBack,
                canGoForward = canGoForward
            )
        }
    }

    fun onPageFinished(url: String, canGoBack: Boolean, canGoForward: Boolean) {
        _browserState.update {
            it.copy(
                currentUrl = url.ifBlank { it.currentUrl },
                isLoading = false,
                loadProgress = 100,
                canGoBack = canGoBack,
                canGoForward = canGoForward
            )
        }
    }

    fun onProgressChanged(progress: Int) {
        _browserState.update {
            it.copy(
                loadProgress = progress,
                isLoading = progress in 1..99
            )
        }
    }

    fun onTitleChanged(title: String) {
        _browserState.update { it.copy(pageTitle = title) }
    }

    fun onBrowserError(message: String) {
        _browserState.update {
            it.copy(
                isLoading = false,
                errorMessage = message
            )
        }
    }

    fun clearBrowserError() {
        _browserState.update { it.copy(errorMessage = null) }
    }

    fun onMediaDetected(item: DetectedMediaItem, openPromptImmediately: Boolean = false) {
        _browserState.update { state ->
            val exists = state.detectedMedia.any { it.url == item.url }
            val updatedList = if (exists) state.detectedMedia else (listOf(item) + state.detectedMedia).take(12)
            state.copy(
                detectedMedia = updatedList,
                pendingDownloadPrompt = if (openPromptImmediately) item else state.pendingDownloadPrompt
            )
        }
    }

    fun openDownloadPrompt(item: DetectedMediaItem) {
        _browserState.update { it.copy(pendingDownloadPrompt = item) }
    }

    fun dismissDownloadPrompt() {
        _browserState.update { it.copy(pendingDownloadPrompt = null) }
    }

    fun onStreamDetected(stream: DetectedStreamItem) {
        _browserState.update { state ->
            val exists = state.detectedStreams.any { it.url == stream.url }
            val updated = if (exists) state.detectedStreams else (listOf(stream) + state.detectedStreams).take(8)
            state.copy(detectedStreams = updated)
        }
    }

    fun onPlayerInspected(result: WebPlayerInspectionResult) {
        _browserState.update { it.copy(playerInspection = result) }
    }

    fun openInMedia3Player(stream: DetectedStreamItem) {
        _activeMedia3Session.value = Media3PlaybackSession(
            streamUrl = stream.url,
            title = stream.title,
            protocol = stream.protocol,
            refererUrl = stream.refererUrl,
            userAgent = stream.userAgent
        )
    }

    fun closeMedia3Player() {
        _activeMedia3Session.value = null
    }

    // Download actions
    fun startDownload(
        url: String,
        animeTitle: String,
        episodeName: String,
        mimeTypeHint: String? = null,
        contentDisposition: String? = null,
        refererUrl: String? = null,
        userAgent: String? = null,
        navigateToDownloads: Boolean = false
    ) {
        viewModelScope.launch {
            val result = container.downloadManager.enqueueDownload(
                DownloadRequestSpec(
                    url = url,
                    animeTitle = animeTitle,
                    episodeName = episodeName,
                    mimeTypeHint = mimeTypeHint,
                    contentDisposition = contentDisposition,
                    refererUrl = refererUrl,
                    userAgent = userAgent
                )
            )
            when (result) {
                is EnqueueResult.Started -> {
                    _snackbarMessage.value = "Download started: $animeTitle · $episodeName"
                    if (navigateToDownloads) {
                        _selectedTab.value = AxionTab.DOWNLOADS
                    }
                }
                is EnqueueResult.Duplicate -> {
                    _snackbarMessage.value = "Already in downloads: ${result.existing.animeTitle} (${result.existing.status.name.lowercase()})"
                }
                is EnqueueResult.Rejected -> {
                    _snackbarMessage.value = result.reason
                }
            }
        }
    }

    fun pauseDownload(id: String) = container.downloadManager.pauseDownload(id)
    fun resumeDownload(id: String) = container.downloadManager.resumeDownload(id)
    fun retryDownload(id: String) = container.downloadManager.retryDownload(id)
    fun cancelDownload(id: String) = container.downloadManager.cancelDownload(id)
    fun removeDownload(id: String) = container.downloadManager.removeEntry(id)

    fun clearDownloadHistory() {
        viewModelScope.launch {
            container.downloadManager.clearCompletedHistory()
            _snackbarMessage.value = "Download history cleared."
        }
    }

    // Settings actions
    fun setAdBlockerEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesRepository.setAdBlockerEnabled(enabled)
        }
    }

    fun setDownloadNotificationsEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesRepository.setDownloadNotificationsEnabled(enabled)
        }
    }

    fun setDarkThemeEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferencesRepository.setDarkThemeEnabled(enabled)
        }
    }

    fun setVideoQualityMode(mode: VideoQualityMode) {
        viewModelScope.launch {
            container.preferencesRepository.setVideoQualityMode(mode)
        }
    }

    fun setPreferredVideoQuality(option: VideoQualityOption) {
        viewModelScope.launch {
            container.preferencesRepository.setPreferredVideoQuality(option)
        }
    }

    fun setFloatingDownloadButtonVisible(visible: Boolean) {
        viewModelScope.launch {
            container.preferencesRepository.setFloatingDownloadButtonVisible(visible)
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AxionViewModel(container) as T
        }
    }
}
