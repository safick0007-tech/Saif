package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.example.R
import com.example.ui.theme.JarvisThemeModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Process-scoped async cache for the 5 exact uploaded theme Arc Reactor & 3D Holographic Face
 * artworks (Aero Glow, FRIDAY Rose, Nova Violet, Aurora Pearl, Stealth Shadow).
 *
 * All decoding and transparent luminance/radial keying runs off the main thread on
 * [Dispatchers.Default] so switching themes or launching the HUD never stalls the UI frame.
 */
object ThemeArtworkCache {

    private val reactorCache = ConcurrentHashMap<JarvisThemeModel, ImageBitmap>()
    private val faceCache = ConcurrentHashMap<JarvisThemeModel, ImageBitmap>()

    @DrawableRes
    fun reactorDrawableRes(model: JarvisThemeModel): Int? = when (model) {
        JarvisThemeModel.AERO_GLOW -> R.drawable.img_theme_reactor_aero_glow
        JarvisThemeModel.FRIDAY_ROSE -> R.drawable.img_theme_reactor_friday_rose
        JarvisThemeModel.NOVA_VIOLET -> R.drawable.img_theme_reactor_nova_violet
        JarvisThemeModel.AURORA_PEARL -> R.drawable.img_theme_reactor_aurora_pearl
        JarvisThemeModel.STEALTH_SHADOW -> R.drawable.img_theme_reactor_stealth_shadow
        else -> null
    }

    @DrawableRes
    fun faceDrawableRes(model: JarvisThemeModel): Int? = when (model) {
        JarvisThemeModel.AERO_GLOW -> R.drawable.img_theme_face_aero_glow
        JarvisThemeModel.FRIDAY_ROSE -> R.drawable.img_theme_face_friday_rose
        JarvisThemeModel.NOVA_VIOLET -> R.drawable.img_theme_face_nova_violet
        JarvisThemeModel.AURORA_PEARL -> R.drawable.img_theme_face_aurora_pearl
        JarvisThemeModel.STEALTH_SHADOW -> R.drawable.img_theme_face_stealth_shadow
        else -> null
    }

    fun hasCustomArtwork(model: JarvisThemeModel): Boolean = reactorDrawableRes(model) != null

    fun getCachedReactor(model: JarvisThemeModel): ImageBitmap? = reactorCache[model]

    fun getCachedFace(model: JarvisThemeModel): ImageBitmap? = faceCache[model]

    suspend fun loadReactorAsync(context: Context, model: JarvisThemeModel): ImageBitmap? {
        reactorCache[model]?.let { return it }
        val resId = reactorDrawableRes(model) ?: return null
        val appCtx = context.applicationContext ?: context
        return withContext(Dispatchers.Default) {
            reactorCache[model]?.let { return@withContext it }
            val loaded = decodeAndKeyReactor(appCtx, resId)
            if (loaded != null) {
                reactorCache[model] = loaded
            }
            loaded
        }
    }

    suspend fun loadFaceAsync(context: Context, model: JarvisThemeModel): ImageBitmap? {
        faceCache[model]?.let { return it }
        val resId = faceDrawableRes(model) ?: return null
        val appCtx = context.applicationContext ?: context
        return withContext(Dispatchers.Default) {
            faceCache[model]?.let { return@withContext it }
            val loaded = decodeAndKeyFace(appCtx, resId, model)
            if (loaded != null) {
                faceCache[model] = loaded
            }
            loaded
        }
    }

    private fun decodeAndKeyReactor(context: Context, @DrawableRes resId: Int): ImageBitmap? {
        return try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeResource(context.resources, resId, opts) ?: return null
            val targetSize = 560
            val bmp = if (raw.width > targetSize || raw.height > targetSize) {
                Bitmap.createScaledBitmap(raw, targetSize, targetSize, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else {
                raw
            }

            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)

            val cx = w * 0.5f
            val cy = h * 0.5f
            val maxR = min(cx, cy)
            val blackFloor = 10
            val softRange = 42f

            for (y in 0 until h) {
                val dy = (y - cy) / maxR
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    val dx = (x - cx) / maxR
                    val rNorm = sqrt(dx * dx + dy * dy)
                    if (rNorm >= 0.995f) {
                        pixels[idx] = 0
                        continue
                    }

                    val c = pixels[idx]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    val maxC = max(r, max(g, b))

                    if (maxC <= blackFloor) {
                        pixels[idx] = 0
                        continue
                    }

                    // Keep inner core & metallic bevels 100% opaque while melting outer black halo smoothly
                    val radialFade = if (rNorm > 0.87f) {
                        ((0.995f - rNorm) / 0.125f).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                    val lumaAlpha = if (rNorm < 0.64f) {
                        // Inner metallic rings & dark shadow crevices stay solid & crisp!
                        ((maxC - blackFloor) / 14f).coerceIn(0f, 1f)
                    } else {
                        ((maxC - blackFloor) / softRange).coerceIn(0f, 1f)
                    }
                    val alpha = (255f * radialFade * lumaAlpha).roundToInt().coerceIn(0, 255)
                    pixels[idx] = if (alpha <= 2) {
                        0
                    } else {
                        (alpha shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            if (bmp !== out) bmp.recycle()
            out.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeAndKeyFace(
        context: Context,
        @DrawableRes resId: Int,
        model: JarvisThemeModel
    ): ImageBitmap? {
        return try {
            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val raw = BitmapFactory.decodeResource(context.resources, resId, opts) ?: return null
            val maxW = if (model == JarvisThemeModel.AERO_GLOW) 760 else 500
            val bmp = if (raw.width > maxW) {
                val newH = ((raw.height.toFloat() / raw.width.toFloat()) * maxW).roundToInt().coerceAtLeast(64)
                Bitmap.createScaledBitmap(raw, maxW, newH, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else {
                raw
            }

            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)

            // Solid cybernetic skin on Nova Violet uses tighter dark floor so shading stays rich & opaque;
            // luminous wireframe faces (Aero Glow, FRIDAY Rose, Aurora Pearl, Stealth Shadow) key smoothly.
            val isSolidCyberFace = model == JarvisThemeModel.NOVA_VIOLET
            val blackFloor = if (isSolidCyberFace) 10 else 12
            val ramp = if (isSolidCyberFace) 24f else 46f

            for (y in 0 until h) {
                val yNorm = y.toFloat() / h.toFloat()
                // Smooth bottom neck fade so there is zero hard horizontal cutoff
                val bottomFade = if (yNorm > 0.88f) {
                    ((1f - yNorm) / 0.12f).coerceIn(0f, 1f)
                } else {
                    1f
                }
                val topFade = if (yNorm < 0.04f) {
                    (yNorm / 0.04f).coerceIn(0f, 1f)
                } else {
                    1f
                }
                val row = y * w

                for (x in 0 until w) {
                    val idx = row + x
                    val c = pixels[idx]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    val maxC = max(r, max(g, b))

                    if (maxC <= blackFloor || bottomFade <= 0.01f) {
                        pixels[idx] = 0
                        continue
                    }

                    val xNorm = x.toFloat() / w.toFloat()
                    val sideFade = when {
                        xNorm < 0.04f -> (xNorm / 0.04f).coerceIn(0f, 1f)
                        xNorm > 0.96f -> ((1f - xNorm) / 0.04f).coerceIn(0f, 1f)
                        else -> 1f
                    }

                    val lumaAlpha = ((maxC - blackFloor) / ramp).coerceIn(0f, 1f)
                    val alpha = (255f * lumaAlpha * bottomFade * topFade * sideFade)
                        .roundToInt()
                        .coerceIn(0, 255)
                    pixels[idx] = if (alpha <= 2) {
                        0
                    } else {
                        (alpha shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            if (bmp !== out) bmp.recycle()
            out.asImageBitmap()
        } catch (_: Throwable) {
            null
        }
    }
}
