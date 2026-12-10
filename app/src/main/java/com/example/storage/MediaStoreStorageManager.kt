package com.example.storage

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.security.UrlAndMediaValidator
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.util.Locale

data class SavedMediaResult(
    val contentUri: String,
    val displayPath: String,
    val finalFileName: String
)

/**
 * Saves downloaded media files into /storage/emulated/0/Download/AXION_ANIME/
 * using Android Scoped Storage (MediaStore.Downloads) on Android 10–16 without
 * requesting broad storage permissions, and ensures visibility in Gallery/video players.
 */
class MediaStoreStorageManager(private val context: Context) {

    companion object {
        const val SUBFOLDER_NAME = "AXION_ANIME"
        val RELATIVE_DOWNLOAD_PATH: String = "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER_NAME"
        const val DISPLAY_FOLDER_PATH = "/storage/emulated/0/Download/AXION_ANIME/"
    }

    /**
     * Moves a completed temporary download file into /Download/AXION_ANIME/ via MediaStore.
     */
    @Throws(IOException::class)
    fun publishToDownloadFolder(
        sourceFile: File,
        desiredFileName: String,
        mimeType: String
    ): SavedMediaResult {
        val safeName = ensureUniqueExtension(desiredFileName, mimeType)

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            publishViaMediaStoreQPlus(sourceFile, safeName, mimeType)
        } else {
            publishLegacyPreQ(sourceFile, safeName, mimeType)
        }
    }

    private fun publishViaMediaStoreQPlus(
        sourceFile: File,
        fileName: String,
        mimeType: String
    ): SavedMediaResult {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_DOWNLOAD_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val itemUri = resolver.insert(collection, values)
            ?: throw IOException("Unable to create MediaStore entry in $RELATIVE_DOWNLOAD_PATH")

        try {
            resolver.openOutputStream(itemUri)?.use { output ->
                FileInputStream(sourceFile).use { input ->
                    val buffer = ByteArray(16 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: throw IOException("Unable to open MediaStore output stream.")

            val finalizeValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(itemUri, finalizeValues, null, null)

            // Trigger media scan on resolved path if available so Gallery & players see it immediately
            resolveAbsolutePath(itemUri)?.let { path ->
                MediaScannerConnection.scanFile(context, arrayOf(path), arrayOf(mimeType), null)
            }

            return SavedMediaResult(
                contentUri = itemUri.toString(),
                displayPath = "$DISPLAY_FOLDER_PATH$fileName",
                finalFileName = fileName
            )
        } catch (e: Exception) {
            runCatching { resolver.delete(itemUri, null, null) }
            throw IOException("Failed to write downloaded media to MediaStore: ${e.message}", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun publishLegacyPreQ(
        sourceFile: File,
        fileName: String,
        mimeType: String
    ): SavedMediaResult {
        val publicDownloads = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = File(publicDownloads, SUBFOLDER_NAME).let { dir ->
            if (dir.exists() || dir.mkdirs()) dir
            else File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), SUBFOLDER_NAME).apply { mkdirs() }
        }

        val targetFile = deduplicateFile(targetDir, fileName)
        sourceFile.inputStream().use { input ->
            targetFile.outputStream().use { output ->
                input.copyTo(output, bufferSize = 16 * 1024)
            }
        }

        MediaScannerConnection.scanFile(
            context,
            arrayOf(targetFile.absolutePath),
            arrayOf(mimeType),
            null
        )

        return SavedMediaResult(
            contentUri = Uri.fromFile(targetFile).toString(),
            displayPath = targetFile.absolutePath,
            finalFileName = targetFile.name
        )
    }

    private fun resolveAbsolutePath(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.MediaColumns.DATA),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    private fun deduplicateFile(dir: File, fileName: String): File {
        var candidate = File(dir, fileName)
        if (!candidate.exists()) return candidate
        val nameWithoutExt = fileName.substringBeforeLast('.')
        val ext = fileName.substringAfterLast('.', "mp4")
        var counter = 1
        while (candidate.exists() && counter < 999) {
            candidate = File(dir, "${nameWithoutExt}_($counter).$ext")
            counter++
        }
        return candidate
    }

    private fun ensureUniqueExtension(desiredFileName: String, mimeType: String): String {
        val rawBase = desiredFileName.substringBeforeLast('.')
        val rawExt = desiredFileName.substringAfterLast('.', "").lowercase(Locale.US)
        val safeExt = if (rawExt in UrlAndMediaValidator.supportedMediaExtensions) {
            rawExt
        } else if (mimeType.startsWith("audio/")) {
            "mp3"
        } else {
            "mp4"
        }
        val safeBase = UrlAndMediaValidator.sanitizeFileName(rawBase)
        return "$safeBase.$safeExt"
    }

    /**
     * Creates a strictly constrained media viewing Intent.
     * Never opens APK/executable types or arbitrary unknown files.
     */
    fun createSafeMediaPlayIntent(contentUriString: String, mimeType: String): Intent? {
        val cleanMime = mimeType.substringBefore(';').trim().lowercase(Locale.US)
        if (!cleanMime.startsWith("video/") && !cleanMime.startsWith("audio/")) {
            return null
        }
        val uri = runCatching { Uri.parse(contentUriString) }.getOrNull() ?: return null
        if (uri.scheme != "content" && uri.scheme != "file") return null

        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, cleanMime)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

object FormatUtils {
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format(Locale.US, "%.2f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        return "${formatBytes(bytesPerSec)}/s"
    }
}
