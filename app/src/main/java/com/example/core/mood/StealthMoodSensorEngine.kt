package com.example.core.mood

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.YuvImage
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import androidx.annotation.OptIn
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.abs

private const val TAG = "StealthMoodSensor"

/**
 * Preview-less CameraX ImageAnalysis + On-Device ML Kit Face Detection engine.
 *
 * PRIVACY & HARDWARE GUARANTEES:
 * 1. Binds ONLY `ImageAnalysis` to `CameraSelector.DEFAULT_FRONT_CAMERA` — NEVER binds a `Preview`
 *    use case, keeping the futuristic JARVIS Arc Reactor HUD completely clean on screen.
 * 2. Runs fast local ML Kit face detection first; if 0 faces are present, skips JPEG encoding and
 *    skips the Gemini Vision API call completely.
 * 3. Zero Storage Privacy: frames are processed strictly as temporary in-memory JPEG byte arrays
 *    in RAM and never written to device storage or gallery.
 * 4. Immediately unbinds the front camera right after grabbing a single sample frame (or instantly
 *    via `forceUnbindCamera()` on ON_PAUSE, screen lock, phone call, or Vision Camera launch).
 */
class StealthMoodSensorEngine(private val context: Context) {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val analysisExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val cameraProviderLock = Any()

    @Volatile
    private var cachedCameraProvider: ProcessCameraProvider? = null

    @Volatile
    private var activeImageAnalysis: ImageAnalysis? = null

    @Volatile
    private var inFlightContinuation: CancellableContinuation<StealthSampleOutcome>? = null

    private val faceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.12f)
            .build()
        FaceDetection.getClient(options)
    }

    fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    /**
     * Immediately unbinds the preview-less ImageAnalysis use case and cancels any in-flight capture.
     * Safe to invoke from any thread (e.g. ON_PAUSE, phone call start, screen lock, Vision Camera).
     */
    fun forceUnbindCamera(reason: String = "Hardware released") {
        val pending = inFlightContinuation
        inFlightContinuation = null
        if (pending != null && pending.isActive) {
            runCatching { pending.resume(StealthSampleOutcome.SkippedOrError(reason)) }
        }

        mainHandler.post {
            synchronized(cameraProviderLock) {
                try {
                    val analysis = activeImageAnalysis
                    activeImageAnalysis = null
                    analysis?.clearAnalyzer()
                    val provider = cachedCameraProvider
                    if (provider != null) {
                        if (analysis != null) {
                            provider.unbind(analysis)
                        } else {
                            provider.unbindAll()
                        }
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Error during camera unbind: ${e.message}")
                }
            }
        }
    }

    /**
     * Performs a brief, preview-less front-camera sample:
     * - Binds ONLY `ImageAnalysis` to `DEFAULT_FRONT_CAMERA`
     * - Skips 2 warmup frames for clean auto-exposure
     * - Runs local ML Kit face detection on the frame
     * - If face(s) detected, compresses an upright lightweight JPEG `ByteArray` strictly in RAM
     * - Unbinds the front camera immediately in `finally`
     */
    suspend fun sampleSingleFrame(lifecycleOwner: LifecycleOwner): StealthSampleOutcome {
        if (!hasCameraPermission()) {
            return StealthSampleOutcome.SkippedOrError("Camera permission not granted")
        }
        if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
            return StealthSampleOutcome.SkippedOrError("App not in foreground")
        }

        val provider = try {
            awaitCameraProvider()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Failed to obtain ProcessCameraProvider", e)
            return StealthSampleOutcome.SkippedOrError("Camera provider unavailable")
        }

        cachedCameraProvider = provider

        val hasFrontCamera = runCatching {
            provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
        }.getOrDefault(false)
        if (!hasFrontCamera) {
            return StealthSampleOutcome.SkippedOrError("Front camera not available on this device")
        }

        return try {
            val outcome = withTimeoutOrNull(4_500L) {
                captureSingleFrameInternal(provider, lifecycleOwner)
            } ?: StealthSampleOutcome.SkippedOrError("Frame capture timed out")
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Preview-less sample failed", e)
            StealthSampleOutcome.SkippedOrError(e.localizedMessage ?: "Camera sample failed")
        } finally {
            forceUnbindCamera("Sample complete")
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private suspend fun captureSingleFrameInternal(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner
    ): StealthSampleOutcome = suspendCancellableCoroutine { cont ->
        inFlightContinuation = cont
        val finished = AtomicBoolean(false)
        val frameCounter = AtomicInteger(0)

        fun completeOnce(result: StealthSampleOutcome) {
            if (finished.compareAndSet(false, true)) {
                inFlightContinuation = null
                if (cont.isActive) {
                    cont.resume(result)
                }
            }
        }

        val resolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(
                ResolutionStrategy(
                    Size(480, 360),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

        val imageAnalysis = ImageAnalysis.Builder()
            .setResolutionSelector(resolutionSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
            if (finished.get()) {
                imageProxy.close()
                return@setAnalyzer
            }

            // Skip first 2 frames so auto-exposure & white-balance settle cleanly
            if (frameCounter.incrementAndGet() <= 2) {
                imageProxy.close()
                return@setAnalyzer
            }

            val mediaImage = imageProxy.image
            if (mediaImage == null) {
                imageProxy.close()
                return@setAnalyzer
            }

            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val inputImage = try {
                InputImage.fromMediaImage(mediaImage, rotationDegrees)
            } catch (e: Exception) {
                imageProxy.close()
                completeOnce(StealthSampleOutcome.SkippedOrError("Frame decode error"))
                return@setAnalyzer
            }

            faceDetector.process(inputImage)
                .addOnSuccessListener(analysisExecutor) { faces ->
                    try {
                        if (finished.get()) return@addOnSuccessListener
                        if (faces.isEmpty()) {
                            // Fast local exit: no face visible -> skip JPEG encoding & Gemini Vision call
                            completeOnce(StealthSampleOutcome.NoFaceDetected)
                        } else {
                            val telemetry = extractFaceTelemetry(faces)
                            val jpegBytes = imageProxyToUprightRamJpeg(imageProxy, rotationDegrees)
                            if (jpegBytes != null && jpegBytes.isNotEmpty()) {
                                completeOnce(StealthSampleOutcome.FaceCaptured(jpegBytes, telemetry))
                            } else {
                                completeOnce(StealthSampleOutcome.SkippedOrError("Frame encoding failed"))
                            }
                        }
                    } finally {
                        imageProxy.close()
                    }
                }
                .addOnFailureListener(analysisExecutor) { err ->
                    imageProxy.close()
                    Log.w(TAG, "ML Kit local face check failed: ${err.message}")
                    completeOnce(StealthSampleOutcome.SkippedOrError("Local face detector error"))
                }
        }

        cont.invokeOnCancellation {
            finished.set(true)
            forceUnbindCamera("Cancelled")
        }

        mainHandler.post {
            if (finished.get()) return@post
            if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                completeOnce(StealthSampleOutcome.SkippedOrError("App paused before bind"))
                return@post
            }
            synchronized(cameraProviderLock) {
                try {
                    activeImageAnalysis?.clearAnalyzer()
                    provider.unbindAll()
                    activeImageAnalysis = imageAnalysis
                    // PREVIEW-LESS BINDING: Bind ONLY ImageAnalysis to Front Camera (zero Preview use case)
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_FRONT_CAMERA,
                        imageAnalysis
                    )
                } catch (e: Exception) {
                    Log.e(TAG, "Could not bind preview-less ImageAnalysis", e)
                    activeImageAnalysis = null
                    completeOnce(StealthSampleOutcome.SkippedOrError("Front camera busy"))
                }
            }
        }
    }

    private suspend fun awaitCameraProvider(): ProcessCameraProvider =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val future = ProcessCameraProvider.getInstance(context)
                future.addListener(
                    {
                        try {
                            val provider = future.get()
                            if (cont.isActive) cont.resume(provider)
                        } catch (e: Exception) {
                            if (cont.isActive) cont.cancel(e)
                        }
                    },
                    ContextCompat.getMainExecutor(context)
                )
            }
        }

    private fun extractFaceTelemetry(faces: List<Face>): LocalFaceTelemetry {
        val primary = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }
        val leftEye = primary?.leftEyeOpenProbability
        val rightEye = primary?.rightEyeOpenProbability
        val avgEye = when {
            leftEye != null && rightEye != null -> (leftEye + rightEye) / 2f
            leftEye != null -> leftEye
            rightEye != null -> rightEye
            else -> null
        }
        return LocalFaceTelemetry(
            faceCount = faces.size,
            primarySmileProb = primary?.smilingProbability,
            primaryEyesOpenProb = avgEye,
            primaryHeadYawDeg = abs(primary?.headEulerAngleY ?: 0f)
        )
    }

    /**
     * Converts a CameraX YUV_420_888 `ImageProxy` into a compact, upright JPEG `ByteArray`
     * strictly inside RAM (never persisted to disk).
     */
    private fun imageProxyToUprightRamJpeg(
        imageProxy: ImageProxy,
        rotationDegrees: Int
    ): ByteArray? {
        return try {
            val nv21 = yuv420888ToNv21(imageProxy)
            val yuvImage = YuvImage(nv21, ImageFormat.NV21, imageProxy.width, imageProxy.height, null)
            val rawOut = ByteArrayOutputStream()
            yuvImage.compressToJpeg(Rect(0, 0, imageProxy.width, imageProxy.height), 80, rawOut)
            val rawBytes = rawOut.toByteArray()

            val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return null
            rawBytes.fill(0)

            val matrix = Matrix().apply {
                if (rotationDegrees != 0) postRotate(rotationDegrees.toFloat())
                // Mirror front camera horizontally so orientation is natural for vision analysis
                postScale(-1f, 1f)
            }
            val rotated = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (rotated !== decoded) decoded.recycle()

            val maxSide = 448
            val scaled = if (rotated.width > maxSide || rotated.height > maxSide) {
                val scale = maxSide.toFloat() / maxOf(rotated.width, rotated.height).toFloat()
                val w = (rotated.width * scale).toInt().coerceAtLeast(64)
                val h = (rotated.height * scale).toInt().coerceAtLeast(64)
                Bitmap.createScaledBitmap(rotated, w, h, true).also {
                    if (it !== rotated) rotated.recycle()
                }
            } else {
                rotated
            }

            val finalOut = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 74, finalOut)
            scaled.recycle()
            finalOut.toByteArray()
        } catch (e: Exception) {
            Log.e(TAG, "RAM JPEG conversion failed", e)
            null
        }
    }

    private fun yuv420888ToNv21(image: ImageProxy): ByteArray {
        val width = image.width
        val height = image.height
        val ySize = width * height
        val uvSize = width * height / 4
        val nv21 = ByteArray(ySize + uvSize * 2)

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuffer = yPlane.buffer
        val uBuffer = uPlane.buffer
        val vBuffer = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride

        var pos = 0
        for (row in 0 until height) {
            val rowStart = row * yRowStride
            if (yPixelStride == 1) {
                yBuffer.position(rowStart)
                yBuffer.get(nv21, pos, width)
                pos += width
            } else {
                for (col in 0 until width) {
                    nv21[pos++] = yBuffer.get(rowStart + col * yPixelStride)
                }
            }
        }

        val uvRowStride = vPlane.rowStride
        val uvPixelStride = vPlane.pixelStride
        val uvHeight = height / 2
        val uvWidth = width / 2

        for (row in 0 until uvHeight) {
            val rowStart = row * uvRowStride
            for (col in 0 until uvWidth) {
                val offset = rowStart + col * uvPixelStride
                nv21[pos++] = vBuffer.get(offset)
                nv21[pos++] = uBuffer.get(offset)
            }
        }
        return nv21
    }

    fun release() {
        forceUnbindCamera("Engine released")
        runCatching { faceDetector.close() }
        runCatching { analysisExecutor.shutdownNow() }
    }
}
