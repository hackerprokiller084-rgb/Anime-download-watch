package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.axionSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "axion_anime_settings"
)

data class UserSettings(
    val adBlockerEnabled: Boolean = true,
    val downloadNotificationsEnabled: Boolean = true,
    val darkThemeEnabled: Boolean = true
)

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val AD_BLOCKER = booleanPreferencesKey("ad_blocker_enabled")
        val NOTIFICATIONS = booleanPreferencesKey("download_notifications_enabled")
        val DARK_THEME = booleanPreferencesKey("dark_theme_enabled")
    }

    val settingsFlow: Flow<UserSettings> = context.axionSettingsDataStore.data.map { prefs ->
        UserSettings(
            adBlockerEnabled = prefs[Keys.AD_BLOCKER] ?: true,
            downloadNotificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true,
            darkThemeEnabled = prefs[Keys.DARK_THEME] ?: true
        )
    }

    suspend fun setAdBlockerEnabled(enabled: Boolean) {
        context.axionSettingsDataStore.edit { it[Keys.AD_BLOCKER] = enabled }
    }

    suspend fun setDownloadNotificationsEnabled(enabled: Boolean) {
        context.axionSettingsDataStore.edit { it[Keys.NOTIFICATIONS] = enabled }
    }

    suspend fun setDarkThemeEnabled(enabled: Boolean) {
        context.axionSettingsDataStore.edit { it[Keys.DARK_THEME] = enabled }
    }
}
