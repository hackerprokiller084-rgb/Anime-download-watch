package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import com.example.download.DownloadNotificationHelper
import com.example.storage.MediaStoreStorageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app identity and least-privilege manifest permissions are configured correctly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Axion Anime", context.getString(R.string.app_name))

        val packageInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val requested = packageInfo.requestedPermissions?.toSet().orEmpty()

        // Required runtime & network permissions
        assertTrue(requested.contains(Manifest.permission.INTERNET))
        assertTrue(requested.contains(Manifest.permission.ACCESS_NETWORK_STATE))
        assertTrue(requested.contains(Manifest.permission.POST_NOTIFICATIONS))

        // Must NOT request broad modern storage permissions
        assertFalse(requested.contains(Manifest.permission.READ_EXTERNAL_STORAGE))
        assertFalse(requested.contains(Manifest.permission.READ_MEDIA_VIDEO))
        assertFalse(requested.contains(Manifest.permission.READ_MEDIA_IMAGES))
    }

    @Test
    fun `DownloadNotificationHelper accurately reflects POST_NOTIFICATIONS runtime permission`() {
        val app = ApplicationProvider.getApplicationContext<AxionAnimeApp>()
        val helper = DownloadNotificationHelper(app, MediaStoreStorageManager(app))

        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(helper.hasNotificationPermission())

        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue(helper.hasNotificationPermission())
    }

    @Test
    fun `MainActivity handles full Android lifecycle without crashing`() {
        val controller = Robolectric.buildActivity(MainActivity::class.java)
        controller.create().start().resume().pause().stop().destroy()
    }
}
