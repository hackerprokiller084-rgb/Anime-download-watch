package com.example.download

import android.content.Context
import android.webkit.CookieManager
import com.example.data.local.DownloadDao
import com.example.data.local.DownloadEntity
import com.example.data.local.DownloadStatus
import com.example.data.preferences.UserPreferencesRepository
import com.example.security.UrlAndMediaValidator
import com.example.security.UrlValidationResult
import com.example.storage.MediaStoreStorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class LiveTransferMetrics(
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L
)

data class DownloadRequestSpec(
    val url: String,
    val animeTitle: String,
    val episodeName: String,
    val mimeTypeHint: String? = null,
    val contentDisposition: String? = null,
    val refererUrl: String? = null,
    val userAgent: String? = null
)

sealed interface EnqueueResult {
    data class Started(val downloadId: String) : EnqueueResult
    data class Duplicate(val existing: DownloadEntity) : EnqueueResult
    data class Rejected(val reason: String) : EnqueueResult
}

/**
 * Dedicated resumable HTTPS media download manager.
 * Supports true HTTP Range pause/resume, live speed tracking, duplicate detection,
 * bounded concurrency (RAM-friendly), retry, cancel, and MediaStore publishing to
 * /storage/emulated/0/Download/AXION_ANIME/.
 */
class AnimeDownloadManager(
    private val context: Context,
    private val downloadDao: DownloadDao,
    private val storageManager: MediaStoreStorageManager,
    private val notificationHelper: DownloadNotificationHelper,
    private val preferencesRepository: UserPreferencesRepository,
    private val okHttpClient: OkHttpClient = defaultOkHttpClient()
) {

    companion object {
        private const val MAX_CONCURRENT_DOWNLOADS = 2
        private const val STREAM_BUFFER_SIZE = 16 * 1024
        private const val PROGRESS_EMIT_INTERVAL_MS = 350L

        fun defaultOkHttpClient(): OkHttpClient {
            return OkHttpClient.Builder()
                .connectTimeout(25, TimeUnit.SECONDS)
                .readTimeout(45, TimeUnit.SECONDS)
                .writeTimeout(30, TimeUnit.SECONDS)
                .followRedirects(true)
                .followSslRedirects(true)
                .retryOnConnectionFailure(true)
                .build()
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val concurrencyLimiter = Semaphore(MAX_CONCURRENT_DOWNLOADS)
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val tempDownloadsDir: File by lazy {
        File(context.cacheDir, "axion_partial_downloads").apply { mkdirs() }
    }

    private val _liveMetrics = MutableStateFlow<Map<String, LiveTransferMetrics>>(emptyMap())
    val liveMetrics: StateFlow<Map<String, LiveTransferMetrics>> = _liveMetrics.asStateFlow()

    val allDownloads: Flow<List<DownloadEntity>> = downloadDao.observeAllDownloads()
    val activeAndQueuedDownloads: Flow<List<DownloadEntity>> = downloadDao.observeActiveAndQueueDownloads()
    val completedDownloads: Flow<List<DownloadEntity>> = downloadDao.observeCompletedDownloads()
    val recentCompletedDownloads: Flow<List<DownloadEntity>> = downloadDao.observeRecentCompletedDownloads(5)

    init {
        scope.launch {
            downloadDao.recoverInterruptedDownloads()
        }
    }

    /**
     * Validates URL, checks duplicates, persists the task, and starts downloading.
     */
    suspend fun enqueueDownload(spec: DownloadRequestSpec): EnqueueResult {
        val validation = UrlAndMediaValidator.validateDownloadUrl(
            rawUrl = spec.url,
            mimeTypeHint = spec.mimeTypeHint,
            contentDisposition = spec.contentDisposition
        )
        if (validation is UrlValidationResult.Invalid) {
            return EnqueueResult.Rejected(validation.reason)
        }
        val valid = validation as UrlValidationResult.Valid

        val existing = downloadDao.findDuplicateByUrl(valid.normalizedUrl)
        if (existing != null) {
            return EnqueueResult.Duplicate(existing)
        }

        val cleanTitle = spec.animeTitle.trim().ifBlank { "Axion Anime" }.take(80)
        val cleanEpisode = spec.episodeName.trim().ifBlank { "Episode 1" }.take(40)
        val fileName = UrlAndMediaValidator.buildSafeMediaFileName(
            animeTitle = cleanTitle,
            episodeName = cleanEpisode,
            format = valid.extension
        )

        val id = UUID.randomUUID().toString()
        val entity = DownloadEntity(
            id = id,
            url = valid.normalizedUrl,
            animeTitle = cleanTitle,
            episodeName = cleanEpisode,
            fileName = fileName,
            format = valid.extension.uppercase(),
            mimeType = valid.mimeType,
            refererUrl = spec.refererUrl,
            userAgent = spec.userAgent,
            status = DownloadStatus.QUEUED
        )

        downloadDao.upsert(entity)
        launchDownloadJob(id)
        return EnqueueResult.Started(id)
    }

    fun pauseDownload(downloadId: String) {
        activeJobs.remove(downloadId)?.cancel()
        scope.launch {
            val current = downloadDao.getById(downloadId) ?: return@launch
            if (current.status == DownloadStatus.DOWNLOADING || current.status == DownloadStatus.QUEUED) {
                downloadDao.updateStatus(downloadId, DownloadStatus.PAUSED, null)
            }
            clearLiveMetrics(downloadId)
            syncForegroundServiceState()
        }
    }

    fun resumeDownload(downloadId: String) {
        scope.launch {
            val current = downloadDao.getById(downloadId) ?: return@launch
            if (current.status == DownloadStatus.PAUSED || current.status == DownloadStatus.FAILED) {
                downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED, null)
                launchDownloadJob(downloadId)
            }
        }
    }

    fun retryDownload(downloadId: String) {
        scope.launch {
            val current = downloadDao.getById(downloadId) ?: return@launch
            val tempFile = UrlAndMediaValidator.resolveSafeTempFile(tempDownloadsDir, downloadId)
            if (current.status == DownloadStatus.CANCELED || !current.supportsResume) {
                runCatching { tempFile.delete() }
                downloadDao.updateProgress(
                    id = downloadId,
                    status = DownloadStatus.QUEUED,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    supportsResume = true,
                    errorMessage = null
                )
            } else {
                downloadDao.updateStatus(downloadId, DownloadStatus.QUEUED, null)
            }
            launchDownloadJob(downloadId)
        }
    }

    fun cancelDownload(downloadId: String) {
        activeJobs.remove(downloadId)?.cancel()
        scope.launch {
            runCatching {
                val tempFile = UrlAndMediaValidator.resolveSafeTempFile(tempDownloadsDir, downloadId)
                if (tempFile.exists()) tempFile.delete()
            }
            downloadDao.updateStatus(downloadId, DownloadStatus.CANCELED, "Canceled by user")
            clearLiveMetrics(downloadId)
            syncForegroundServiceState()
        }
    }

    fun removeEntry(downloadId: String) {
        activeJobs.remove(downloadId)?.cancel()
        scope.launch {
            runCatching {
                val tempFile = UrlAndMediaValidator.resolveSafeTempFile(tempDownloadsDir, downloadId)
                if (tempFile.exists()) tempFile.delete()
            }
            downloadDao.deleteById(downloadId)
            clearLiveMetrics(downloadId)
            syncForegroundServiceState()
        }
    }

    suspend fun clearCompletedHistory() {
        downloadDao.clearCompletedHistory()
    }

    private fun launchDownloadJob(downloadId: String) {
        if (activeJobs.containsKey(downloadId)) return

        val job = scope.launch {
            try {
                concurrencyLimiter.withPermit {
                    executeDownload(downloadId)
                }
            } catch (_: CancellationException) {
                // Handled gracefully by pause/cancel
            } finally {
                activeJobs.remove(downloadId)
                clearLiveMetrics(downloadId)
                syncForegroundServiceState()
            }
        }
        activeJobs[downloadId] = job
    }

    private suspend fun executeDownload(downloadId: String) {
        val entity = downloadDao.getById(downloadId) ?: return

        // Re-validate URL before opening socket
        val validation = UrlAndMediaValidator.validateDownloadUrl(entity.url, entity.mimeType)
        if (validation is UrlValidationResult.Invalid) {
            failDownload(entity, validation.reason)
            return
        }

        val tempFile = UrlAndMediaValidator.resolveSafeTempFile(tempDownloadsDir, downloadId)
        val existingBytes = if (tempFile.exists() && entity.supportsResume) tempFile.length() else 0L

        val settings = preferencesRepository.settingsFlow.first()
        val notifEnabled = settings.downloadNotificationsEnabled
        if (notifEnabled) {
            DownloadForegroundService.start(context, "${entity.animeTitle} · ${entity.episodeName}")
        }

        // Route HLS (.m3u8, HLS format, or mpegurl MIME) streams through segment-assembly downloader
        val isHls = entity.format.equals("M3U8", ignoreCase = true) ||
            entity.format.equals("HLS", ignoreCase = true) ||
            entity.mimeType.contains("mpegurl", ignoreCase = true) ||
            UrlAndMediaValidator.isProbableAdaptiveStreamUrl(entity.url, entity.mimeType)
        if (isHls) {
            executeHlsDownload(
                entity = entity,
                tempFile = tempFile,
                notifEnabled = notifEnabled,
                preferredQuality = settings.effectiveQualityOption
            )
            return
        }

        downloadDao.updateProgress(
            id = downloadId,
            status = DownloadStatus.DOWNLOADING,
            downloadedBytes = existingBytes,
            totalBytes = entity.totalBytes,
            supportsResume = entity.supportsResume
        )

        val requestBuilder = Request.Builder()
            .url(entity.url)
            .header("Accept", "*/*")

        if (!entity.refererUrl.isNullOrBlank() && entity.refererUrl.startsWith("https://")) {
            requestBuilder.header("Referer", entity.refererUrl)
        }
        if (!entity.userAgent.isNullOrBlank()) {
            requestBuilder.header("User-Agent", entity.userAgent)
        }
        runCatching { CookieManager.getInstance().getCookie(entity.url) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { requestBuilder.header("Cookie", it) }
        if (existingBytes > 0L) {
            requestBuilder.header("Range", "bytes=$existingBytes-")
        }

        try {
            var handoffToHlsUrl: String? = null
            okHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                // Guard against redirect to non-HTTPS or private network host
                val finalUrl = response.request.url.toString()
                val responseContentType = response.header("Content-Type")
                val finalValidation = UrlAndMediaValidator.validateDownloadUrl(
                    rawUrl = finalUrl,
                    mimeTypeHint = responseContentType ?: entity.mimeType
                )
                if (finalValidation is UrlValidationResult.Invalid) {
                    failDownload(entity, finalValidation.reason)
                    return
                }

                if (!response.isSuccessful && response.code != 206) {
                    if (response.code == 416 && existingBytes > 0L) {
                        // Range unsatisfiable -> restart cleanly
                        runCatching { tempFile.delete() }
                    }
                    failDownload(entity, "Server returned HTTP ${response.code}")
                    return
                }

                // If an extensionless URL actually returns an HLS playlist, hand off to HLS downloader
                if (responseContentType?.contains("mpegurl", ignoreCase = true) == true) {
                    handoffToHlsUrl = finalUrl
                    return@use
                }

                val isPartial = response.code == 206
                val appendMode = isPartial && existingBytes > 0L
                val acceptRangesHeader = response.header("Accept-Ranges").orEmpty()
                val supportsResume = isPartial || acceptRangesHeader.equals("bytes", ignoreCase = true)

                val body = response.body ?: throw IOException("Empty media response body.")
                val contentLength = body.contentLength()
                val totalBytes = when {
                    appendMode && contentLength > 0L -> existingBytes + contentLength
                    contentLength > 0L -> contentLength
                    else -> -1L
                }

                var downloadedBytes = if (appendMode) existingBytes else 0L
                val buffer = ByteArray(STREAM_BUFFER_SIZE)
                var lastEmitTime = System.currentTimeMillis()
                var bytesSinceLastEmit = 0L

                body.byteStream().use { inputStream ->
                    FileOutputStream(tempFile, appendMode).use { outputStream ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val bytesRead = inputStream.read(buffer)
                            if (bytesRead == -1) break
                            outputStream.write(buffer, 0, bytesRead)
                            downloadedBytes += bytesRead
                            bytesSinceLastEmit += bytesRead

                            val now = System.currentTimeMillis()
                            val elapsed = now - lastEmitTime
                            if (elapsed >= PROGRESS_EMIT_INTERVAL_MS) {
                                val speed = ((bytesSinceLastEmit * 1000L) / elapsed.coerceAtLeast(1L))
                                emitProgress(
                                    entity = entity,
                                    downloaded = downloadedBytes,
                                    total = totalBytes,
                                    speed = speed,
                                    supportsResume = supportsResume,
                                    notifEnabled = notifEnabled
                                )
                                lastEmitTime = now
                                bytesSinceLastEmit = 0L
                            }
                        }
                        outputStream.flush()
                    }
                }

                // Publish finalized file into /storage/emulated/0/Download/AXION_ANIME/ via MediaStore
                val saved = storageManager.publishToDownloadFolder(
                    sourceFile = tempFile,
                    desiredFileName = entity.fileName,
                    mimeType = entity.mimeType
                )
                runCatching { tempFile.delete() }

                downloadDao.markCompleted(
                    id = downloadId,
                    finalBytes = downloadedBytes,
                    savedUri = saved.contentUri,
                    savedDisplayPath = saved.displayPath,
                    fileName = saved.finalFileName,
                    format = entity.format,
                    mimeType = entity.mimeType
                )

                val latestNotifEnabled = preferencesRepository.settingsFlow.first().downloadNotificationsEnabled
                notificationHelper.showDownloadCompleteNotification(
                    downloadId = downloadId,
                    animeTitle = entity.animeTitle,
                    episodeName = entity.episodeName,
                    contentUri = saved.contentUri,
                    mimeType = entity.mimeType,
                    enabled = latestNotifEnabled
                )
            }
            handoffToHlsUrl?.let { hlsUrl ->
                executeHlsDownload(
                    entity = entity.copy(url = hlsUrl),
                    tempFile = tempFile,
                    notifEnabled = notifEnabled,
                    preferredQuality = settings.effectiveQualityOption
                )
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val friendly = e.message?.take(120) ?: "Network error during download"
            failDownload(entity, friendly)
        }
    }

    private suspend fun executeHlsDownload(
        entity: DownloadEntity,
        tempFile: File,
        notifEnabled: Boolean,
        preferredQuality: com.example.player.VideoQualityOption
    ) {
        try {
            downloadDao.updateProgress(
                id = entity.id,
                status = DownloadStatus.DOWNLOADING,
                downloadedBytes = 0L,
                totalBytes = -1L,
                supportsResume = false
            )

            var currentPlaylistUrl = entity.url
            var mediaPlaylist: HlsParseResult.MediaPlaylist? = null

            // Resolve master -> media playlist (max 2 hops)
            for (hop in 0 until 2) {
                currentCoroutineContext().ensureActive()
                val text = fetchTextResponse(currentPlaylistUrl, entity.refererUrl, entity.userAgent)
                when (val parsed = HlsPlaylistParser.parse(currentPlaylistUrl, text, preferredQuality)) {
                    is HlsParseResult.MasterPlaylist -> {
                        currentPlaylistUrl = parsed.selectedVariantUrl
                    }
                    is HlsParseResult.MediaPlaylist -> {
                        mediaPlaylist = parsed
                        break
                    }
                    is HlsParseResult.Unsupported -> {
                        failDownload(entity, parsed.reason)
                        return
                    }
                }
            }

            val resolved = mediaPlaylist
            if (resolved == null) {
                failDownload(entity, "Unable to resolve downloadable HLS segments.")
                return
            }

            val allSegmentUrls = buildList {
                resolved.initSegmentUrl?.let { add(it) }
                addAll(resolved.segmentUrls)
            }
            val totalSegments = allSegmentUrls.size.coerceAtLeast(1)

            var downloadedBytes = 0L
            var completedSegments = 0
            var lastEmitTime = System.currentTimeMillis()
            var bytesSinceEmit = 0L
            val buffer = ByteArray(STREAM_BUFFER_SIZE)

            FileOutputStream(tempFile, false).use { output ->
                for (segUrl in allSegmentUrls) {
                    currentCoroutineContext().ensureActive()
                    val segReq = buildMediaRequest(segUrl, entity.refererUrl, entity.userAgent)
                    okHttpClient.newCall(segReq).execute().use { resp ->
                        val finalSegUrl = resp.request.url.toString()
                        if (UrlAndMediaValidator.validateDownloadUrl(finalSegUrl, "video/mp2t") is UrlValidationResult.Invalid) {
                            throw IOException("Blocked unsafe redirect during stream download")
                        }
                        if (!resp.isSuccessful) {
                            throw IOException("Segment HTTP ${resp.code}")
                        }
                        val body = resp.body ?: throw IOException("Empty segment body")
                        body.byteStream().use { input ->
                            var read: Int
                            while (input.read(buffer).also { read = it } != -1) {
                                currentCoroutineContext().ensureActive()
                                output.write(buffer, 0, read)
                                downloadedBytes += read
                                bytesSinceEmit += read
                            }
                        }
                    }
                    completedSegments++
                    val estimatedTotalBytes = ((downloadedBytes.toDouble() / completedSegments) * totalSegments).toLong()
                        .coerceAtLeast(downloadedBytes)

                    val now = System.currentTimeMillis()
                    val elapsed = now - lastEmitTime
                    if (elapsed >= PROGRESS_EMIT_INTERVAL_MS || completedSegments == totalSegments) {
                        val speed = (bytesSinceEmit * 1000L) / elapsed.coerceAtLeast(1L)
                        emitProgress(
                            entity = entity,
                            downloaded = downloadedBytes,
                            total = estimatedTotalBytes,
                            speed = speed,
                            supportsResume = false,
                            notifEnabled = notifEnabled
                        )
                        lastEmitTime = now
                        bytesSinceEmit = 0L
                    }
                }
                output.flush()
            }

            val finalExt = if (resolved.isFragmentedMp4) "mp4" else "ts"
            val finalMime = if (resolved.isFragmentedMp4) "video/mp4" else "video/mp2t"
            val finalFileName = UrlAndMediaValidator.buildSafeMediaFileName(
                animeTitle = entity.animeTitle,
                episodeName = entity.episodeName,
                format = finalExt
            )

            val saved = storageManager.publishToDownloadFolder(
                sourceFile = tempFile,
                desiredFileName = finalFileName,
                mimeType = finalMime
            )
            runCatching { tempFile.delete() }

            downloadDao.markCompleted(
                id = entity.id,
                finalBytes = downloadedBytes,
                savedUri = saved.contentUri,
                savedDisplayPath = saved.displayPath,
                fileName = saved.finalFileName,
                format = finalExt.uppercase(),
                mimeType = finalMime
            )

            val latestNotifEnabled = preferencesRepository.settingsFlow.first().downloadNotificationsEnabled
            notificationHelper.showDownloadCompleteNotification(
                downloadId = entity.id,
                animeTitle = entity.animeTitle,
                episodeName = entity.episodeName,
                contentUri = saved.contentUri,
                mimeType = finalMime,
                enabled = latestNotifEnabled
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            runCatching { tempFile.delete() }
            failDownload(entity, e.message?.take(120) ?: "Stream download failed")
        }
    }

    private fun buildMediaRequest(url: String, referer: String?, userAgent: String?): Request {
        val builder = Request.Builder().url(url).header("Accept", "*/*")
        if (!referer.isNullOrBlank() && referer.startsWith("https://")) {
            builder.header("Referer", referer)
        }
        if (!userAgent.isNullOrBlank()) {
            builder.header("User-Agent", userAgent)
        }
        runCatching { CookieManager.getInstance().getCookie(url) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { builder.header("Cookie", it) }
        return builder.build()
    }

    private fun fetchTextResponse(url: String, referer: String?, userAgent: String?): String {
        val req = buildMediaRequest(url, referer, userAgent)
        okHttpClient.newCall(req).execute().use { resp ->
            val finalUrl = resp.request.url.toString()
            if (UrlAndMediaValidator.validateDownloadUrl(finalUrl, "application/vnd.apple.mpegurl") is UrlValidationResult.Invalid) {
                throw IOException("Blocked unsafe playlist redirect")
            }
            if (!resp.isSuccessful) throw IOException("Playlist HTTP ${resp.code}")
            return resp.body?.string() ?: throw IOException("Empty playlist response")
        }
    }

    private suspend fun emitProgress(
        entity: DownloadEntity,
        downloaded: Long,
        total: Long,
        speed: Long,
        supportsResume: Boolean,
        notifEnabled: Boolean
    ) {
        _liveMetrics.update { current ->
            current + (entity.id to LiveTransferMetrics(downloaded, total, speed))
        }
        downloadDao.updateProgress(
            id = entity.id,
            status = DownloadStatus.DOWNLOADING,
            downloadedBytes = downloaded,
            totalBytes = total,
            supportsResume = supportsResume
        )
        val percent = if (total > 0L) ((downloaded * 100L) / total).toInt().coerceIn(0, 100) else 0
        notificationHelper.updateForegroundProgress(
            title = "${entity.animeTitle} · ${entity.episodeName}",
            progressPercent = percent,
            speedBytesPerSec = speed,
            indeterminate = total <= 0L,
            enabled = notifEnabled
        )
    }

    private suspend fun failDownload(entity: DownloadEntity, reason: String) {
        downloadDao.updateStatus(entity.id, DownloadStatus.FAILED, reason)
        val notifEnabled = preferencesRepository.settingsFlow.first().downloadNotificationsEnabled
        notificationHelper.showDownloadFailedNotification(
            downloadId = entity.id,
            animeTitle = entity.animeTitle,
            reason = reason,
            enabled = notifEnabled
        )
    }

    private fun clearLiveMetrics(downloadId: String) {
        _liveMetrics.update { it - downloadId }
    }

    private fun syncForegroundServiceState() {
        if (activeJobs.isEmpty()) {
            DownloadForegroundService.stop(context)
        }
    }
}
