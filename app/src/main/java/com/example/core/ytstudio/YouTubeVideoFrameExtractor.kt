package com.example.core.ytstudio

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

private const val TAG = "YTVideoFrameExtractor"

data class ExtractedVideoAnalysisData(
    val displayName: String,
    val uriString: String,
    val durationSec: Int,
    val width: Int,
    val height: Int,
    val isVerticalShorts: Boolean,
    val frameTimestampsSec: List<Int>,
    val frames: List<Bitmap>
)

/**
 * Extracts lightweight downscaled keyframes + metadata from a user-selected video URI
 * using zero-permission MediaMetadataRetriever (Play Policy compliant).
 */
object YouTubeVideoFrameExtractor {

    suspend fun extractFrames(
        context: Context,
        videoUri: Uri,
        maxFrames: Int = 4,
        maxDimensionPx: Int = 512
    ): ExtractedVideoAnalysisData = withContext(Dispatchers.IO) {
        val displayName = resolveDisplayName(context, videoUri)
        val retriever = MediaMetadataRetriever()
        val extractedBitmaps = mutableListOf<Bitmap>()
        val extractedTimestamps = mutableListOf<Int>()
        var durationSec = 0
        var width = 0
        var height = 0

        try {
            retriever.setDataSource(context, videoUri)
            val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 0L
            durationSec = (durationMs / 1000L).toInt().coerceAtLeast(1)

            val rawW = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            val rawH = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            if (rotation == 90 || rotation == 270) {
                width = rawH
                height = rawW
            } else {
                width = rawW
                height = rawH
            }

            // Pick strategic sample points: Hook (1s / 5%), Early (28%), Mid (56%), End (85%)
            val fractions = if (durationMs <= 5_000L) {
                listOf(0.10, 0.50, 0.85)
            } else {
                listOf(0.04, 0.28, 0.56, 0.84)
            }

            val totalUs = (durationMs * 1000L).coerceAtLeast(1_000_000L)
            for (fraction in fractions.take(maxFrames)) {
                val timeUs = (totalUs * fraction).toLong().coerceIn(0L, max(0L, totalUs - 100_000L))
                val frame = runCatching {
                    retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                }.getOrNull()
                if (frame != null) {
                    val scaled = downscaleBitmap(frame, maxDimensionPx)
                    if (scaled !== frame) frame.recycle()
                    extractedBitmaps.add(scaled)
                    extractedTimestamps.add((timeUs / 1_000_000L).toInt())
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Video frame extraction error: ${e.message}", e)
        } finally {
            runCatching { retriever.release() }
        }

        val isVertical = (height > width && height > 0) || (durationSec <= 62 && width == 0)

        ExtractedVideoAnalysisData(
            displayName = displayName,
            uriString = videoUri.toString(),
            durationSec = durationSec,
            width = width,
            height = height,
            isVerticalShorts = isVertical,
            frameTimestampsSec = extractedTimestamps,
            frames = extractedBitmaps
        )
    }

    private fun downscaleBitmap(source: Bitmap, maxDim: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxDim && h <= maxDim) return source
        val scale = maxDim.toFloat() / max(w, h).toFloat()
        val targetW = (w * scale).toInt().coerceAtLeast(64)
        val targetH = (h * scale).toInt().coerceAtLeast(64)
        return Bitmap.createScaledBitmap(source, targetW, targetH, true)
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (idx >= 0) cursor.getString(idx) else null
                    } else null
                }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "My_YouTube_Video.mp4"
    }
}
