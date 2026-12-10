package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AxionDatabase
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadStatus
import com.example.data.preferences.UserPreferencesRepository
import com.example.download.AnimeDownloadManager
import com.example.download.DownloadNotificationHelper
import com.example.download.DownloadRequestSpec
import com.example.download.EnqueueResult
import com.example.security.UrlAndMediaValidator
import com.example.security.UrlValidationResult
import com.example.storage.FormatUtils
import com.example.storage.MediaStoreStorageManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DownloadSecurityAndManagerTest {

    private lateinit var context: Context
    private lateinit var database: AxionDatabase
    private lateinit var storageManager: MediaStoreStorageManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AxionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        storageManager = MediaStoreStorageManager(context)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `validates secure HTTPS media URLs and rejects unsafe schemes, private hosts, and executables`() {
        val validMp4 = UrlAndMediaValidator.validateDownloadUrl(
            "https://cdn.example.org/videos/demon_slayer_ep05.mp4"
        )
        assertTrue(validMp4 is UrlValidationResult.Valid)
        assertEquals("mp4", (validMp4 as UrlValidationResult.Valid).extension)

        // Reject plaintext HTTP
        assertTrue(
            UrlAndMediaValidator.validateDownloadUrl("http://cdn.example.org/video.mp4") is UrlValidationResult.Invalid
        )
        // Reject private / loopback SSRF hosts
        assertTrue(
            UrlAndMediaValidator.validateDownloadUrl("https://localhost/video.mp4") is UrlValidationResult.Invalid
        )
        assertTrue(
            UrlAndMediaValidator.validateDownloadUrl("https://127.0.0.1/video.mp4") is UrlValidationResult.Invalid
        )
        assertTrue(
            UrlAndMediaValidator.validateDownloadUrl("https://192.168.1.10/video.mp4") is UrlValidationResult.Invalid
        )
        // Reject executables / installers
        assertTrue(
            UrlAndMediaValidator.validateDownloadUrl("https://cdn.example.org/update.apk") is UrlValidationResult.Invalid
        )
        assertTrue(
            UrlAndMediaValidator.validateDownloadUrl("https://cdn.example.org/payload.dex") is UrlValidationResult.Invalid
        )
    }

    @Test
    fun `parses anime title, episode name, and sanitized safe filename`() {
        val meta = UrlAndMediaValidator.parseMediaMetadata(
            url = "https://cdn.example.org/media/stream_file.mp4",
            pageTitle = "Solo Leveling Episode 12 - HelloAnime"
        )
        assertEquals("Solo Leveling", meta.animeTitle)
        assertEquals("Episode 12", meta.episodeName)
        assertEquals("MP4", meta.format)
        assertEquals("Solo_Leveling_Episode_12.mp4", meta.suggestedFileName)
    }

    @Test
    fun `confines temp download files inside base directory against path traversal`() {
        val baseDir = File(context.cacheDir, "test_confined_downloads").apply { mkdirs() }
        val resolved = UrlAndMediaValidator.resolveSafeTempFile(baseDir, "../../etc/passwd")
        assertTrue(resolved.canonicalPath.startsWith(baseDir.canonicalPath + File.separator))
    }

    @Test
    fun `MediaStoreStorageManager permits safe video intents and blocks APK execution intents`() {
        val safeIntent = storageManager.createSafeMediaPlayIntent(
            "content://media/external_primary/downloads/42",
            "video/mp4"
        )
        assertNotNull(safeIntent)
        assertEquals("video/mp4", safeIntent?.type)

        val blockedApkIntent = storageManager.createSafeMediaPlayIntent(
            "content://media/external_primary/downloads/99",
            "application/vnd.android.package-archive"
        )
        assertNull(blockedApkIntent)
    }

    @Test
    fun `AnimeDownloadManager prevents duplicate URLs and supports DAO history clearing`() = runTest {
        val dao = database.downloadDao()
        val prefs = UserPreferencesRepository(context)
        val notifHelper = DownloadNotificationHelper(context, storageManager)

        // Intercept network call cleanly for deterministic JVM testing
        val testClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("Accept-Ranges", "bytes")
                    .body(ByteArray(1024).toResponseBody(null))
                    .build()
            }
            .build()

        val manager = AnimeDownloadManager(
            context = context,
            downloadDao = dao,
            storageManager = storageManager,
            notificationHelper = notifHelper,
            preferencesRepository = prefs,
            okHttpClient = testClient
        )

        // Pre-insert an existing paused entry to verify duplicate rejection deterministically
        val existingUrl = "https://cdn.example.org/anime/frieren_ep04.mp4"
        dao.upsert(
            DownloadEntity(
                id = "dl-1",
                url = existingUrl,
                animeTitle = "Frieren",
                episodeName = "Episode 4",
                fileName = "Frieren_Episode_4.mp4",
                format = "MP4",
                mimeType = "video/mp4",
                status = DownloadStatus.PAUSED
            )
        )

        val dupResult = manager.enqueueDownload(
            DownloadRequestSpec(
                url = existingUrl,
                animeTitle = "Frieren",
                episodeName = "Episode 4"
            )
        )
        assertTrue(dupResult is EnqueueResult.Duplicate)

        val rejectedResult = manager.enqueueDownload(
            DownloadRequestSpec(
                url = "https://cdn.example.org/malware.apk",
                animeTitle = "Bad",
                episodeName = "File"
            )
        )
        assertTrue(rejectedResult is EnqueueResult.Rejected)

        // Verify completed history clearing preserves active/paused items
        dao.upsert(
            DownloadEntity(
                id = "dl-completed",
                url = "https://cdn.example.org/anime/frieren_ep01.mp4",
                animeTitle = "Frieren",
                episodeName = "Episode 1",
                fileName = "Frieren_Episode_1.mp4",
                format = "MP4",
                mimeType = "video/mp4",
                status = DownloadStatus.COMPLETED,
                downloadedBytes = 2048L,
                totalBytes = 2048L
            )
        )
        assertEquals(1, dao.observeCompletedDownloads().first().size)
        manager.clearCompletedHistory()
        assertEquals(0, dao.observeCompletedDownloads().first().size)
        assertEquals(1, dao.observeActiveAndQueueDownloads().first().size)
    }

    @Test
    fun `FormatUtils formats byte sizes and transfer speeds accurately`() {
        assertEquals("0 B", FormatUtils.formatBytes(0))
        assertEquals("512 B", FormatUtils.formatBytes(512))
        assertEquals("2 KB", FormatUtils.formatBytes(2048))
        assertEquals("1.5 MB", FormatUtils.formatBytes((1.5 * 1024 * 1024).toLong()))
        assertEquals("2.0 MB/s", FormatUtils.formatSpeed(2L * 1024L * 1024L))
    }
}
