package com.example.data.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.player.VideoQualityMode
import com.example.player.VideoQualityOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.axionSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "axion_anime_settings"
)

data class UserSettings(
    val adBlockerEnabled: Boolean = true,
    val downloadNotificationsEnabled: Boolean = true,
    val darkThemeEnabled: Boolean = true,
    val videoQualityMode: VideoQualityMode = VideoQualityMode.AUTO,
    val preferredVideoQuality: VideoQualityOption = VideoQualityOption.AUTO,
    val floatingDownloadButtonVisible: Boolean = true
) {
    /** Effective quality target: always AUTO if mode is AUTO, otherwise locked resolution. */
    val effectiveQualityOption: VideoQualityOption
        get() = if (videoQualityMode == VideoQualityMode.MANUAL_LOCKED &&
            preferredVideoQuality != VideoQualityOption.AUTO
        ) {
            preferredVideoQuality
        } else {
            VideoQualityOption.AUTO
        }
}

class UserPreferencesRepository(private val context: Context) {

    private object Keys {
        val AD_BLOCKER = booleanPreferencesKey("ad_blocker_enabled")
        val NOTIFICATIONS = booleanPreferencesKey("download_notifications_enabled")
        val DARK_THEME = booleanPreferencesKey("dark_theme_enabled")
        val VIDEO_QUALITY_MODE = stringPreferencesKey("video_quality_mode")
        val PREFERRED_VIDEO_QUALITY = stringPreferencesKey("preferred_video_quality")
        val FLOATING_DOWNLOAD_VISIBLE = booleanPreferencesKey("floating_download_button_visible")
    }

    val settingsFlow: Flow<UserSettings> = context.axionSettingsDataStore.data.map { prefs ->
        val mode = VideoQualityMode.fromStored(prefs[Keys.VIDEO_QUALITY_MODE])
        val storedQuality = VideoQualityOption.fromStored(prefs[Keys.PREFERRED_VIDEO_QUALITY])
        UserSettings(
            adBlockerEnabled = prefs[Keys.AD_BLOCKER] ?: true,
            downloadNotificationsEnabled = prefs[Keys.NOTIFICATIONS] ?: true,
            darkThemeEnabled = prefs[Keys.DARK_THEME] ?: true,
            videoQualityMode = mode,
            preferredVideoQuality = storedQuality,
            floatingDownloadButtonVisible = prefs[Keys.FLOATING_DOWNLOAD_VISIBLE] ?: true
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

    suspend fun setVideoQualityMode(mode: VideoQualityMode) {
        context.axionSettingsDataStore.edit { prefs ->
            prefs[Keys.VIDEO_QUALITY_MODE] = mode.name
            if (mode == VideoQualityMode.AUTO) {
                prefs[Keys.PREFERRED_VIDEO_QUALITY] = VideoQualityOption.AUTO.name
            } else {
                val current = VideoQualityOption.fromStored(prefs[Keys.PREFERRED_VIDEO_QUALITY])
                if (current == VideoQualityOption.AUTO) {
                    prefs[Keys.PREFERRED_VIDEO_QUALITY] = VideoQualityOption.P1080.name
                }
            }
        }
    }

    suspend fun setPreferredVideoQuality(option: VideoQualityOption) {
        context.axionSettingsDataStore.edit { prefs ->
            prefs[Keys.PREFERRED_VIDEO_QUALITY] = option.name
            prefs[Keys.VIDEO_QUALITY_MODE] = if (option == VideoQualityOption.AUTO) {
                VideoQualityMode.AUTO.name
            } else {
                VideoQualityMode.MANUAL_LOCKED.name
            }
        }
    }

    suspend fun setFloatingDownloadButtonVisible(visible: Boolean) {
        context.axionSettingsDataStore.edit { it[Keys.FLOATING_DOWNLOAD_VISIBLE] = visible }
    }
}
