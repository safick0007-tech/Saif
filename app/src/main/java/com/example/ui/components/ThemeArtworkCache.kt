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
        JarvisThemeModel.CRIMSON_ARMOR -> R.drawable.img_theme_face_crimson_armor
        JarvisThemeModel.AERO_GLOW -> R.drawable.img_theme_face_aero_glow
        JarvisThemeModel.FRIDAY_ROSE -> R.drawable.img_theme_face_friday_rose
        JarvisThemeModel.NOVA_VIOLET -> R.drawable.img_theme_face_nova_violet
        JarvisThemeModel.AURORA_PEARL -> R.drawable.img_theme_face_aurora_pearl
        JarvisThemeModel.STEALTH_SHADOW -> R.drawable.img_theme_face_stealth_shadow
        else -> null
    }

    fun hasCustomArtwork(model: JarvisThemeModel): Boolean = reactorDrawableRes(model) != null

    fun hasCustomFaceArtwork(model: JarvisThemeModel): Boolean = faceDrawableRes(model) != null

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
            val blackFloor = 14
            val softRange = 46f

            for (y in 0 until h) {
                val dy = (y - cy) / maxR
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    val dx = (x - cx) / maxR
                    val rNorm = sqrt(dx * dx + dy * dy)
                    if (rNorm >= 0.992f) {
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

                    // Keep inner core & metallic bevels 100% opaque while melting outer black halo cleanly
                    val radialFade = if (rNorm > 0.86f) {
                        ((0.992f - rNorm) / 0.132f).coerceIn(0f, 1f)
                    } else {
                        1f
                    }
                    val lumaAlpha = if (rNorm < 0.64f) {
                        ((maxC - blackFloor) / 14f).coerceIn(0f, 1f)
                    } else {
                        val t = ((maxC - blackFloor) / softRange).coerceIn(0f, 1f)
                        t * t * (3f - 2f * t)
                    }
                    val alpha = (255f * radialFade * lumaAlpha).roundToInt().coerceIn(0, 255)
                    pixels[idx] = if (alpha <= 3) {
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
            val maxW = if (model == JarvisThemeModel.AERO_GLOW) 800 else 520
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

            // Solid/richly shaded 3D faces (Nova Violet, Crimson Armor) keep smooth depth while cutting
            // every dark background speck to 0 alpha; wireframe faces lift edge color so zero smoky dark halo remains!
            val isRichShadedFace = model == JarvisThemeModel.NOVA_VIOLET ||
                model == JarvisThemeModel.CRIMSON_ARMOR
            val blackFloor = if (isRichShadedFace) 14 else 18
            val ramp = if (isRichShadedFace) 28f else 54f

            for (y in 0 until h) {
                val yNorm = y.toFloat() / h.toFloat()
                val bottomFade = if (yNorm > 0.87f) {
                    val t = ((1f - yNorm) / 0.13f).coerceIn(0f, 1f)
                    t * t * (3f - 2f * t)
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
                        xNorm < 0.03f -> (xNorm / 0.03f).coerceIn(0f, 1f)
                        xNorm > 0.97f -> ((1f - xNorm) / 0.03f).coerceIn(0f, 1f)
                        else -> 1f
                    }

                    val normLuma = ((maxC - blackFloor) / ramp).coerceIn(0f, 1f)
                    // Smooth Hermite ramp kills hazy background fog completely while keeping bright lines crisp
                    val cleanAlpha = normLuma * normLuma * (3f - 2f * normLuma)
                    val alpha = (255f * cleanAlpha * bottomFade * topFade * sideFade)
                        .roundToInt()
                        .coerceIn(0, 255)
                    if (alpha <= 3) {
                        pixels[idx] = 0
                    } else if (!isRichShadedFace && maxC < 165) {
                        // De-darken semi-transparent wireframe edges so ZERO grey/black shadow fringe ever appears
                        val lift = (1f + (1f - maxC / 165f) * 0.58f).coerceIn(1f, 1.58f)
                        val nr = min(255, (r * lift).roundToInt())
                        val ng = min(255, (g * lift).roundToInt())
                        val nb = min(255, (b * lift).roundToInt())
                        pixels[idx] = (alpha shl 24) or (nr shl 16) or (ng shl 8) or nb
                    } else {
                        pixels[idx] = (alpha shl 24) or (r shl 16) or (g shl 8) or b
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
