package com.example

import android.app.Application
import android.content.Context
import com.example.data.local.AxionDatabase
import com.example.data.preferences.UserPreferencesRepository
import com.example.download.AnimeDownloadManager
import com.example.download.DownloadNotificationHelper
import com.example.network.NetworkMonitor
import com.example.security.AdBlockerEngine
import com.example.storage.MediaStoreStorageManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val database: AxionDatabase by lazy { AxionDatabase.getInstance(appContext) }
    val preferencesRepository: UserPreferencesRepository by lazy { UserPreferencesRepository(appContext) }
    val storageManager: MediaStoreStorageManager by lazy { MediaStoreStorageManager(appContext) }
    val notificationHelper: DownloadNotificationHelper by lazy {
        DownloadNotificationHelper(appContext, storageManager)
    }
    val adBlockerEngine: AdBlockerEngine by lazy { AdBlockerEngine() }
    val networkMonitor: NetworkMonitor by lazy { NetworkMonitor(appContext) }
    val downloadManager: AnimeDownloadManager by lazy {
        AnimeDownloadManager(
            context = appContext,
            downloadDao = database.downloadDao(),
            storageManager = storageManager,
            notificationHelper = notificationHelper,
            preferencesRepository = preferencesRepository
        )
    }
}

class AxionAnimeApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.networkMonitor.start()
    }
}
