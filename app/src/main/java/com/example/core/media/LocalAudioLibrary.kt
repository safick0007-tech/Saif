package com.example.core.media

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

private const val TAG = "LocalAudioLibrary"

data class LocalAudioTrack(
    val id: Long,
    val contentUri: Uri,
    val title: String,
    val artist: String,
    val album: String,
    val displayName: String,
    val durationMs: Long
) {
    val cleanArtist: String
        get() = if (artist.isBlank() || artist.equals("<unknown>", ignoreCase = true)) {
            "Local Audio"
        } else {
            artist
        }
}

data class LocalAudioSearchOutcome(
    val permissionGranted: Boolean,
    val matches: List<LocalAudioTrack> = emptyList(),
    val allLibraryTracks: List<LocalAudioTrack> = emptyList()
)

/**
 * Searches offline device audio files via Android `MediaStore.Audio.Media.EXTERNAL_CONTENT_URI`
 * using case-insensitive partial matching on title, artist, and filename.
 */
object LocalAudioLibrary {

    fun requiredAudioPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    fun hasAudioLibraryPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            requiredAudioPermission()
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun searchLocalAudio(context: Context, query: String): LocalAudioSearchOutcome {
        if (!hasAudioLibraryPermission(context)) {
            return LocalAudioSearchOutcome(permissionGranted = false)
        }

        val allTracks = queryAllDeviceAudio(context)
        val cleanQuery = query.trim().lowercase(Locale.ROOT)
        if (cleanQuery.isBlank()) {
            return LocalAudioSearchOutcome(
                permissionGranted = true,
                matches = allTracks.take(25),
                allLibraryTracks = allTracks
            )
        }

        val tokens = cleanQuery
            .split(Regex("[\\s\\-_.,]+"))
            .filter { it.length >= 2 }

        val scored = allTracks.mapNotNull { track ->
            val titleLower = track.title.lowercase(Locale.ROOT)
            val artistLower = track.artist.lowercase(Locale.ROOT)
            val fileLower = track.displayName.lowercase(Locale.ROOT)
            val combined = "$titleLower $artistLower $fileLower"

            val score = when {
                titleLower == cleanQuery -> 100
                titleLower.startsWith(cleanQuery) -> 90
                titleLower.contains(cleanQuery) -> 80
                artistLower == cleanQuery -> 75
                artistLower.contains(cleanQuery) -> 70
                fileLower.contains(cleanQuery) -> 65
                tokens.isNotEmpty() && tokens.all { combined.contains(it) } -> 60
                tokens.size >= 2 && tokens.count { combined.contains(it) } >= (tokens.size + 1) / 2 -> 40
                else -> 0
            }
            if (score > 0) track to score else null
        }.sortedWith(compareByDescending<Pair<LocalAudioTrack, Int>> { it.second }.thenBy { it.first.title.lowercase(Locale.ROOT) })
            .map { it.first }

        return LocalAudioSearchOutcome(
            permissionGranted = true,
            matches = scored,
            allLibraryTracks = allTracks
        )
    }

    private fun queryAllDeviceAudio(context: Context): List<LocalAudioTrack> {
        val tracks = mutableListOf<LocalAudioTrack>()
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.DURATION
        )
        val sortOrder = "${MediaStore.Audio.Media.DATE_ADDED} DESC"

        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Audio.Media.DURATION} >= ?",
                arrayOf("5000"), // Filter out tiny UI notification chimes (<5s)
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(MediaStore.Audio.Media._ID)
                val titleIdx = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val artistIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumIdx = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM)
                val displayIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val durationIdx = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)

                while (cursor.moveToNext()) {
                    if (idIdx < 0) continue
                    val id = cursor.getLong(idIdx)
                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id
                    )
                    val displayName = if (displayIdx >= 0) cursor.getString(displayIdx)?.trim().orEmpty() else ""
                    val rawTitle = if (titleIdx >= 0) cursor.getString(titleIdx)?.trim().orEmpty() else ""
                    val title = rawTitle.ifBlank { displayName.substringBeforeLast('.') }.ifBlank { "Audio Track" }
                    val artist = if (artistIdx >= 0) cursor.getString(artistIdx)?.trim().orEmpty() else ""
                    val album = if (albumIdx >= 0) cursor.getString(albumIdx)?.trim().orEmpty() else ""
                    val duration = if (durationIdx >= 0) cursor.getLong(durationIdx) else 0L

                    tracks.add(
                        LocalAudioTrack(
                            id = id,
                            contentUri = contentUri,
                            title = title,
                            artist = artist,
                            album = album,
                            displayName = displayName,
                            durationMs = duration
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "MediaStore audio query failed", e)
        }
        return tracks
    }
}
