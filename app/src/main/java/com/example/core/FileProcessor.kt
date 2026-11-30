package com.example.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.max

private const val TAG = "FileProcessor"

data class LoadedAttachment(
    val displayName: String,
    val mimeType: String,
    val bitmaps: List<Bitmap> = emptyList(),
    val extractedText: String? = null
)

class FileProcessor(private val context: Context) {

    suspend fun loadImageUri(uri: Uri): LoadedAttachment = withContext(Dispatchers.IO) {
        val name = queryFileName(uri) ?: "selected_image.jpg"
        val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
        val bitmap = decodeScaledBitmap(uri, maxDimension = 1280)
            ?: throw IllegalStateException("Could not decode image from selected file.")
        LoadedAttachment(
            displayName = name,
            mimeType = mime,
            bitmaps = listOf(bitmap)
        )
    }

    suspend fun loadDocumentUri(uri: Uri): LoadedAttachment = withContext(Dispatchers.IO) {
        val name = queryFileName(uri) ?: "document"
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"

        if (mime.contains("pdf", ignoreCase = true) || name.endsWith(".pdf", ignoreCase = true)) {
            val pages = renderPdfPages(uri, maxPages = 3)
            if (pages.isEmpty()) {
                throw IllegalStateException("PDF file could not be rendered or has 0 pages.")
            }
            return@withContext LoadedAttachment(
                displayName = name,
                mimeType = "application/pdf",
                bitmaps = pages
            )
        }

        if (mime.startsWith("image/")) {
            return@withContext loadImageUri(uri)
        }

        val text = context.contentResolver.openInputStream(uri)?.use { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                val sb = StringBuilder()
                var line = reader.readLine()
                while (line != null && sb.length < 30_000) {
                    sb.append(line).append('\n')
                    line = reader.readLine()
                }
                sb.toString()
            }
        } ?: throw IllegalStateException("Unable to read text content from $name.")

        LoadedAttachment(
            displayName = name,
            mimeType = mime,
            extractedText = text
        )
    }

    private fun decodeScaledBitmap(uri: Uri, maxDimension: Int): Bitmap? {
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, boundsOpts)
        }
        val maxSide = max(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (maxSide / sampleSize > maxDimension) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, decodeOpts)
        }
    }

    private fun renderPdfPages(uri: Uri, maxPages: Int): List<Bitmap> {
        val rendered = mutableListOf<Bitmap>()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = renderer.pageCount.coerceAtMost(maxPages)
                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val scale = (1080f / max(page.width, 1)).coerceAtMost(2f)
                            val w = (page.width * scale).toInt().coerceIn(300, 1280)
                            val h = (page.height * scale).toInt().coerceIn(300, 1600)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            Canvas(bmp).drawColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            rendered.add(bmp)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "PDF rendering error", e)
        }
        return rendered
    }

    private fun queryFileName(uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cursor.moveToFirst()) cursor.getString(idx) else null
            }
        } catch (_: Exception) {
            null
        }
    }
}
