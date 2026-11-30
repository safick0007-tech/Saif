package com.example.core.scheduler

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

private const val TAG = "ScheduledPhotoStorage"

/**
 * Safely copies user-selected gallery photos (from zero-permission Android Photo Picker) into
 * app-owned internal storage (`filesDir/scheduled_photos/`) and exposes them via FileProvider
 * `content://` URIs so scheduled deliveries continue working reliably after restarts or reboots.
 */
object ScheduledPhotoStorage {

    private const val FOLDER_NAME = "scheduled_photos"

    private fun ensureDir(context: Context): File {
        val dir = File(context.filesDir, FOLDER_NAME)
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    suspend fun persistPickedPhotos(
        context: Context,
        sourceUris: List<Uri>
    ): List<String> = withContext(Dispatchers.IO) {
        val dir = ensureDir(context)
        val batchId = UUID.randomUUID().toString().take(8)
        val savedPaths = mutableListOf<String>()

        sourceUris.forEachIndexed { index, uri ->
            runCatching {
                val mime = context.contentResolver.getType(uri).orEmpty().lowercase()
                val ext = when {
                    mime.contains("png") -> "png"
                    mime.contains("webp") -> "webp"
                    else -> "jpg"
                }
                val dest = File(dir, "sched_${batchId}_${index}_${System.currentTimeMillis()}.$ext")
                context.contentResolver.openInputStream(uri)?.use { input ->
                    FileOutputStream(dest).use { output ->
                        input.copyTo(output)
                    }
                }
                if (dest.exists() && dest.length() > 0L) {
                    savedPaths.add(dest.absolutePath)
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed to persist picked photo $uri", err)
            }
        }
        savedPaths
    }

    fun getFileProviderUris(
        context: Context,
        filePaths: List<String>
    ): ArrayList<Uri> {
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>()
        filePaths.forEach { path ->
            val file = File(path)
            if (file.exists() && file.length() > 0L) {
                runCatching {
                    uris.add(FileProvider.getUriForFile(context, authority, file))
                }.onFailure { err ->
                    Log.e(TAG, "FileProvider URI creation failed for $path", err)
                }
            }
        }
        return uris
    }

    fun deletePersistedFiles(filePaths: List<String>) {
        filePaths.forEach { path ->
            runCatching {
                val file = File(path)
                if (file.exists()) file.delete()
            }
        }
    }
}
