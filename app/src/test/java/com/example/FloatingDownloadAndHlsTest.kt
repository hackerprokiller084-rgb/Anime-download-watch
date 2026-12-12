package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.browser.WebPlayerQualityController
import com.example.data.local.AxionDatabase
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadStatus
import com.example.data.preferences.UserPreferencesRepository
import com.example.download.HlsParseResult
import com.example.download.HlsPlaylistParser
import com.example.player.DetectedPlayerType
import com.example.player.VideoQualityOption
import com.example.security.UrlAndMediaValidator
import com.example.security.UrlValidationResult
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FloatingDownloadAndHlsTest {

    private lateinit var context: Context
    private lateinit var database: AxionDatabase

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AxionDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `UserPreferencesRepository persists floating download button visibility toggle`() = runTest {
        val repo = UserPreferencesRepository(context)

        // Visible by default while streaming
        assertTrue(repo.settingsFlow.first().floatingDownloadButtonVisible)

        // User hides the floating download button
        repo.setFloatingDownloadButtonVisible(false)
        assertFalse(repo.settingsFlow.first().floatingDownloadButtonVisible)

        // User restores the floating download button
        repo.setFloatingDownloadButtonVisible(true)
        assertTrue(repo.settingsFlow.first().floatingDownloadButtonVisible)
    }

    @Test
    fun `WebPlayerQualityController extracts HTTPS direct video source and ignores insecure URLs`() {
        val httpsJson = """
            "{\"playerType\":\"WEBVIEW_HTML5_SINGLE\",\"heights\":[720],\"activeHeight\":720,\"isLocked\":false,\"isBuffering\":false,\"isDrm\":false,\"videoSrc\":\"https://cdn.example.org/episodes/naruto_ep01.mp4\"}"
        """.trimIndent()
        val httpsResult = WebPlayerQualityController.parseInspectionJson(httpsJson)
        assertEquals(DetectedPlayerType.WEBVIEW_HTML5_SINGLE, httpsResult.playerType)
        assertEquals("https://cdn.example.org/episodes/naruto_ep01.mp4", httpsResult.detectedVideoSrc)

        val insecureJson = """
            "{\"playerType\":\"WEBVIEW_HTML5_SINGLE\",\"heights\":[720],\"activeHeight\":720,\"isLocked\":false,\"isBuffering\":false,\"isDrm\":false,\"videoSrc\":\"http://cdn.example.org/episodes/naruto_ep01.mp4\"}"
        """.trimIndent()
        val insecureResult = WebPlayerQualityController.parseInspectionJson(insecureJson)
        assertNull(insecureResult.detectedVideoSrc)
    }

    @Test
    fun `HlsPlaylistParser selects preferred resolution variant and highest in Auto mode`() {
        val masterUrl = "https://stream.example.org/anime/ep05/master.m3u8"
        val masterContent = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            360p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720
            720p/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            1080p/index.m3u8
        """.trimIndent()

        val locked720 = HlsPlaylistParser.parse(masterUrl, masterContent, VideoQualityOption.P720)
        assertTrue(locked720 is HlsParseResult.MasterPlaylist)
        assertEquals(
            "https://stream.example.org/anime/ep05/720p/index.m3u8",
            (locked720 as HlsParseResult.MasterPlaylist).selectedVariantUrl
        )

        val autoBest = HlsPlaylistParser.parse(masterUrl, masterContent, VideoQualityOption.AUTO)
        assertTrue(autoBest is HlsParseResult.MasterPlaylist)
        assertEquals(
            "https://stream.example.org/anime/ep05/1080p/index.m3u8",
            (autoBest as HlsParseResult.MasterPlaylist).selectedVariantUrl
        )
    }

    @Test
    fun `HlsPlaylistParser parses unprotected TS and fMP4 playlists and blocks DRM encrypted streams`() {
        val tsPlaylistUrl = "https://stream.example.org/anime/ep05/720p/index.m3u8"
        val tsContent = """
            #EXTM3U
            #EXT-X-TARGETDURATION:6
            #EXTINF:6.0,
            seg_001.ts
            #EXTINF:6.0,
            seg_002.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val tsResult = HlsPlaylistParser.parse(tsPlaylistUrl, tsContent)
        assertTrue(tsResult is HlsParseResult.MediaPlaylist)
        val tsMedia = tsResult as HlsParseResult.MediaPlaylist
        assertFalse(tsMedia.isFragmentedMp4)
        assertNull(tsMedia.initSegmentUrl)
        assertEquals(
            listOf(
                "https://stream.example.org/anime/ep05/720p/seg_001.ts",
                "https://stream.example.org/anime/ep05/720p/seg_002.ts"
            ),
            tsMedia.segmentUrls
        )

        val fmp4Content = """
            #EXTM3U
            #EXT-X-VERSION:7
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:4.0,
            chunk_001.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        val fmp4Result = HlsPlaylistParser.parse(tsPlaylistUrl, fmp4Content)
        assertTrue(fmp4Result is HlsParseResult.MediaPlaylist)
        val fmp4Media = fmp4Result as HlsParseResult.MediaPlaylist
        assertTrue(fmp4Media.isFragmentedMp4)
        assertEquals(
            "https://stream.example.org/anime/ep05/720p/init.mp4",
            fmp4Media.initSegmentUrl
        )
        assertEquals(
            listOf("https://stream.example.org/anime/ep05/720p/chunk_001.m4s"),
            fmp4Media.segmentUrls
        )

        val encryptedContent = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="https://stream.example.org/key.bin"
            #EXTINF:6.0,
            seg_001.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val encryptedResult = HlsPlaylistParser.parse(tsPlaylistUrl, encryptedContent)
        assertTrue(encryptedResult is HlsParseResult.Unsupported)

        // Verify UrlAndMediaValidator accepts HTTPS .m3u8 links safely
        val m3u8Validation = UrlAndMediaValidator.validateDownloadUrl(tsPlaylistUrl)
        assertTrue(m3u8Validation is UrlValidationResult.Valid)
        assertEquals("m3u8", (m3u8Validation as UrlValidationResult.Valid).extension)
    }

    @Test
    fun `DownloadDao observeAllDownloads keeps completed downloads visible in Download Manager with updated format`() = runTest {
        val dao = database.downloadDao()

        dao.upsert(
            DownloadEntity(
                id = "active-ep",
                url = "https://cdn.example.org/anime/one_piece_ep100.mp4",
                animeTitle = "One Piece",
                episodeName = "Episode 100",
                fileName = "One_Piece_Episode_100.mp4",
                format = "MP4",
                mimeType = "video/mp4",
                status = DownloadStatus.DOWNLOADING,
                downloadedBytes = 5_000_000L,
                totalBytes = 20_000_000L
            )
        )
        dao.upsert(
            DownloadEntity(
                id = "hls-ep",
                url = "https://cdn.example.org/anime/bleach_ep12/master.m3u8",
                animeTitle = "Bleach",
                episodeName = "Episode 12",
                fileName = "Bleach_Episode_12.m3u8",
                format = "M3U8",
                mimeType = "application/vnd.apple.mpegurl",
                status = DownloadStatus.DOWNLOADING
            )
        )

        dao.markCompleted(
            id = "hls-ep",
            finalBytes = 42_000_000L,
            savedUri = "content://media/external_primary/downloads/777",
            savedDisplayPath = "/storage/emulated/0/Download/AXION_ANIME/Bleach_Episode_12.mp4",
            fileName = "Bleach_Episode_12.mp4",
            format = "MP4",
            mimeType = "video/mp4"
        )

        // Both active and completed items stay visible in Download Manager's allDownloads stream
        val allItems = dao.observeAllDownloads().first()
        assertEquals(2, allItems.size)
        val completed = allItems.first { it.id == "hls-ep" }
        assertEquals(DownloadStatus.COMPLETED, completed.status)
        assertEquals("MP4", completed.format)
        assertEquals("video/mp4", completed.mimeType)
        assertEquals("/storage/emulated/0/Download/AXION_ANIME/Bleach_Episode_12.mp4", completed.savedDisplayPath)
        assertEquals(100, completed.progressPercent)
    }

    @Test
    fun `detects extensionless HTML5 video via headers, disguised HLS manifests, and filters out chunk segments`() {
        // Extensionless CDN stream requested by <video> element with Sec-Fetch-Dest: video or Range header
        val extensionlessUrl = "https://vidcdn.example.org/stream/84920194?token=abc"
        assertTrue(
            UrlAndMediaValidator.isProbableMediaUrl(
                url = extensionlessUrl,
                requestHeaders = mapOf("Sec-Fetch-Dest" to "video")
            )
        )
        assertTrue(
            UrlAndMediaValidator.isProbableMediaUrl(
                url = extensionlessUrl,
                requestHeaders = mapOf("Range" to "bytes=0-")
            )
        )

        // Disguised HLS manifests (query-embedded .m3u8 and master.txt)
        assertTrue(
            UrlAndMediaValidator.isProbableAdaptiveStreamUrl(
                "https://proxy.example.org/fetch?url=https%3A%2F%2Fcdn.example.org%2Fep1%2Fmaster.m3u8"
            )
        )
        assertTrue(
            UrlAndMediaValidator.isProbableAdaptiveStreamUrl(
                "https://cdn.example.org/hls/ep04/master.txt?exp=12345"
            )
        )

        // HLS chunk segments must NOT flood direct media sniffing
        assertTrue(UrlAndMediaValidator.isHlsSegmentUrl("https://cdn.example.org/hls/seg_001.ts"))
        assertTrue(UrlAndMediaValidator.isHlsSegmentUrl("https://cdn.example.org/hls/chunk_002.m4s"))
        assertFalse(UrlAndMediaValidator.isProbableMediaUrl("https://cdn.example.org/hls/seg_001.ts"))
    }

    @Test
    fun `StreamMediaSniffer probes disguised HLS master txt and extensionless MP4 while blocking DRM`() {
        val hlsText = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1280x720\n720p.m3u8"
        val drmHlsText = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"https://cdn.example.org/k\"\nseg1.ts"

        val testClient = okhttp3.OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                when {
                    url.contains("master.txt") -> okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Type", "text/plain")
                        .body(hlsText.toByteArray().let { okhttp3.ResponseBody.create(null, it) })
                        .build()
                    url.contains("drm_stream") -> okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Type", "application/vnd.apple.mpegurl")
                        .body(drmHlsText.toByteArray().let { okhttp3.ResponseBody.create(null, it) })
                        .build()
                    else -> okhttp3.Response.Builder()
                        .request(chain.request())
                        .protocol(okhttp3.Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .header("Content-Type", "video/mp4")
                        .header("Content-Range", "bytes 0-511/15000000")
                        .body(ByteArray(512).let { okhttp3.ResponseBody.create(null, it) })
                        .build()
                }
            }
            .build()

        val sniffer = com.example.browser.StreamMediaSniffer(testClient)

        val hlsProbe = sniffer.probeSync("https://cdn.example.org/v2/master.txt", "https://embed.example.org/", "UA")
        assertTrue(hlsProbe != null && hlsProbe.isHls && hlsProbe.formatLabel == "HLS")

        val mp4Probe = sniffer.probeSync("https://cdn.example.org/stream/99482", "https://embed.example.org/", "UA")
        assertTrue(mp4Probe != null && !mp4Probe.isHls && mp4Probe.formatLabel == "MP4")
        assertEquals(15_000_000L, mp4Probe?.estimatedSizeBytes)

        val drmProbe = sniffer.probeSync("https://cdn.example.org/drm_stream/index.txt", "https://embed.example.org/", "UA")
        assertNull(drmProbe)
    }

    @Test
    fun `WebPlayerQualityController parses multiple detectedUrls from player APIs and resource entries`() {
        val json = """
            "{\"playerType\":\"WEBVIEW_HLS_JS\",\"heights\":[720,1080],\"activeHeight\":1080,\"isLocked\":false,\"isBuffering\":false,\"isDrm\":false,\"videoSrc\":\"https://cdn.example.org/ep09/master.m3u8\",\"detectedUrls\":[\"https://cdn.example.org/ep09/master.m3u8\",\"https://cdn.example.org/ep09/direct_1080p.mp4\"]}"
        """.trimIndent()
        val parsed = WebPlayerQualityController.parseInspectionJson(json)
        assertEquals(2, parsed.detectedMediaUrls.size)
        assertEquals("https://cdn.example.org/ep09/master.m3u8", parsed.detectedVideoSrc)
        assertTrue(parsed.detectedMediaUrls.contains("https://cdn.example.org/ep09/direct_1080p.mp4"))
    }

    @Test
    fun `AxionWebViewClient shouldInterceptRequest runs safely on background Chrome_IOThread without touching WebView`() {
        val detected = java.util.concurrent.CopyOnWriteArrayList<com.example.browser.DetectedMediaItem>()
        val client = com.example.browser.AxionWebViewClient(
            adBlocker = com.example.security.AdBlockerEngine(),
            isAdBlockEnabled = { true },
            currentPageTitleProvider = { "Naruto Episode 5 - HelloAnime" },
            userAgentProvider = { "AxionTestUA/1.0" },
            onPageStartedCallback = { _, _, _ -> },
            onPageFinishedCallback = { _, _, _ -> },
            onErrorCallback = {},
            onNavigationBlockedCallback = {},
            onMediaLinkDetected = { detected.add(it) }
        )

        val request = object : android.webkit.WebResourceRequest {
            override fun getUrl() = android.net.Uri.parse("https://cdn.example.org/streams/ep05/master.m3u8")
            override fun isForMainFrame() = false
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = mapOf("Referer" to "https://embed.example.org/watch/5")
        }

        var threadFailure: Throwable? = null
        val ioThread = Thread {
            try {
                client.shouldInterceptRequest(null, request)
            } catch (t: Throwable) {
                threadFailure = t
            }
        }
        ioThread.start()
        ioThread.join(5000L)
        client.shutdown()

        assertNull("shouldInterceptRequest threw on background thread: $threadFailure", threadFailure)
        assertEquals(1, detected.size)
        assertEquals("AxionTestUA/1.0", detected.first().userAgent)
        assertEquals("https://embed.example.org/watch/5", detected.first().refererUrl)
    }
}
