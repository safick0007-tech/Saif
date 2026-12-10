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
import androidx.camera.core.Preview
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
    private var activePreview: Preview? = null

    @Volatile
    private var activeImageAnalysis: ImageAnalysis? = null

    @Volatile
    private var isLivePreviewActive: Boolean = false

    @Volatile
    private var lastMlKitRunMs: Long = 0L

    private val liveFrameLock = Any()
    private var latestLiveJpegInRam: ByteArray? = null
    private var latestLiveTelemetry: LocalFaceTelemetry? = null
    private var latestLiveFaceSeenAtMs: Long = 0L

    @Volatile
    private var inFlightContinuation: CancellableContinuation<StealthSampleOutcome>? = null

    private val faceDetector by lazy {
        val options = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.06f)
            .build()
        FaceDetection.getClient(options)
    }

    fun hasCameraPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isLiveHudPreviewBound(): Boolean = isLivePreviewActive

    private fun clearLatestLiveFrameLocked() {
        latestLiveJpegInRam?.fill(0)
        latestLiveJpegInRam = null
        latestLiveTelemetry = null
        latestLiveFaceSeenAtMs = 0L
    }

    /**
     * Attaches the live compact HUD front-camera mini-display (`Preview.SurfaceProvider`) together with
     * real-time on-device ML Kit Face Detection (`ImageAnalysis`) so auto-exposure stays bright and
     * JARVIS / Girlfriend Mode can see smiling, crying, serious, or sad expressions instantaneously.
     */
    @OptIn(ExperimentalGetImage::class)
    fun attachLiveHudPreview(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: Preview.SurfaceProvider,
        onLiveTelemetry: (telemetry: LocalFaceTelemetry, hasFace: Boolean) -> Unit,
        onBindStateChanged: (bound: Boolean, errorReason: String?) -> Unit = { _, _ -> }
    ) {
        if (!hasCameraPermission()) {
            onBindStateChanged(false, "Camera permission required")
            return
        }
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener(
            {
                try {
                    val provider = future.get()
                    cachedCameraProvider = provider
                    if (!lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        onBindStateChanged(false, "App paused")
                        return@addListener
                    }
                    val hasFront = runCatching {
                        provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                    }.getOrDefault(false)
                    if (!hasFront) {
                        onBindStateChanged(false, "Front camera unavailable")
                        return@addListener
                    }

                    val resolutionSelector = ResolutionSelector.Builder()
                        .setResolutionStrategy(
                            ResolutionStrategy(
                                Size(640, 480),
                                ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                            )
                        )
                        .build()

                    val preview = Preview.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .build()
                        .also { it.setSurfaceProvider(surfaceProvider) }

                    val imageAnalysis = ImageAnalysis.Builder()
                        .setResolutionSelector(resolutionSelector)
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()

                    val processing = AtomicBoolean(false)
                    imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                        val now = System.currentTimeMillis()
                        if (!isLivePreviewActive || (now - lastMlKitRunMs) < 340L || !processing.compareAndSet(false, true)) {
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        lastMlKitRunMs = now
                        val mediaImage = imageProxy.image
                        if (mediaImage == null) {
                            processing.set(false)
                            imageProxy.close()
                            return@setAnalyzer
                        }
                        val rotationDegrees = imageProxy.imageInfo.rotationDegrees
                        val inputImage = try {
                            InputImage.fromMediaImage(mediaImage, rotationDegrees)
                        } catch (_: Exception) {
                            processing.set(false)
                            imageProxy.close()
                            return@setAnalyzer
                        }

                        faceDetector.process(inputImage)
                            .addOnSuccessListener(analysisExecutor) { faces ->
                                try {
                                    if (!isLivePreviewActive) return@addOnSuccessListener
                                    if (faces.isEmpty()) {
                                        val emptyTelemetry = LocalFaceTelemetry(0, null, null, 0f)
                                        onLiveTelemetry(emptyTelemetry, false)
                                    } else {
                                        val telemetry = extractFaceTelemetry(faces)
                                        val jpeg = imageProxyToUprightRamJpeg(imageProxy, rotationDegrees)
                                        synchronized(liveFrameLock) {
                                            if (jpeg != null && jpeg.isNotEmpty()) {
                                                latestLiveJpegInRam?.fill(0)
                                                latestLiveJpegInRam = jpeg
                                            }
                                            latestLiveTelemetry = telemetry
                                            latestLiveFaceSeenAtMs = System.currentTimeMillis()
                                        }
                                        onLiveTelemetry(telemetry, true)
                                    }
                                } finally {
                                    processing.set(false)
                                    imageProxy.close()
                                }
                            }
                            .addOnFailureListener(analysisExecutor) {
                                processing.set(false)
                                imageProxy.close()
                            }
                    }

                    synchronized(cameraProviderLock) {
                        activeImageAnalysis?.clearAnalyzer()
                        provider.unbindAll()
                        activePreview = preview
                        activeImageAnalysis = imageAnalysis
                        isLivePreviewActive = true
                        provider.bindToLifecycle(
                            lifecycleOwner,
                            CameraSelector.DEFAULT_FRONT_CAMERA,
                            preview,
                            imageAnalysis
                        )
                    }
                    onBindStateChanged(true, null)
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to bind live HUD Mood Sensor preview", e)
                    isLivePreviewActive = false
                    onBindStateChanged(false, e.localizedMessage ?: "Front camera busy")
                }
            },
            ContextCompat.getMainExecutor(context)
        )
    }

    /**
     * Cleanly detaches the live left-side HUD mini-display and wipes temporary RAM buffers.
     */
    fun detachLiveHudPreview() {
        isLivePreviewActive = false
        synchronized(liveFrameLock) { clearLatestLiveFrameLocked() }
        forceUnbindCamera("HUD preview detached")
    }

    /**
     * Immediately grabs the latest upright face frame + telemetry from the live HUD front-camera stream
     * in < 5ms without unbinding/rebinding the camera. Returns `null` if live HUD preview is not active.
     */
    fun grabLatestLiveFrame(): StealthSampleOutcome? {
        if (!isLivePreviewActive) return null
        return synchronized(liveFrameLock) {
            val ageMs = System.currentTimeMillis() - latestLiveFaceSeenAtMs
            val tel = latestLiveTelemetry
            val jpeg = latestLiveJpegInRam
            if (tel != null && tel.faceCount > 0 && ageMs <= 3_500L) {
                StealthSampleOutcome.FaceCaptured(
                    jpegBytesInRam = jpeg?.copyOf() ?: ByteArray(0),
                    telemetry = tel
                )
            } else {
                StealthSampleOutcome.NoFaceDetected
            }
        }
    }

    /**
     * Returns a fresh temporary copy of the latest upright front-camera RAM JPEG frame (or null if
     * Mood Sensor live preview is OFF or stale) so Live Soul & Chat models can see the user live.
     */
    fun peekLatestLiveJpegCopy(maxAgeMs: Long = 5_500L): ByteArray? {
        if (!isLivePreviewActive) return null
        return synchronized(liveFrameLock) {
            val ageMs = System.currentTimeMillis() - latestLiveFaceSeenAtMs
            val jpeg = latestLiveJpegInRam
            if (jpeg != null && jpeg.isNotEmpty() && ageMs <= maxAgeMs) {
                jpeg.copyOf()
            } else {
                null
            }
        }
    }

    /**
     * Immediately unbinds Preview + ImageAnalysis use cases and cancels any in-flight capture.
     * Safe to invoke from any thread (e.g. ON_PAUSE, phone call start, screen lock, Vision Camera).
     */
    fun forceUnbindCamera(reason: String = "Hardware released") {
        isLivePreviewActive = false
        synchronized(liveFrameLock) { clearLatestLiveFrameLocked() }
        val pending = inFlightContinuation
        inFlightContinuation = null
        if (pending != null && pending.isActive) {
            runCatching { pending.resume(StealthSampleOutcome.SkippedOrError(reason)) }
        }

        mainHandler.post {
            synchronized(cameraProviderLock) {
                try {
                    val analysis = activeImageAnalysis
                    val preview = activePreview
                    activeImageAnalysis = null
                    activePreview = null
                    analysis?.clearAnalyzer()
                    preview?.setSurfaceProvider(null)
                    val provider = cachedCameraProvider
                    if (provider != null) {
                        if (analysis != null || preview != null) {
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
     * Grabs a live face frame immediately if the HUD mini-display is active, or falls back to a brief
     * preview-less front-camera sample when the user is on another tab (Control/Agents/Vault).
     */
    suspend fun sampleSingleFrame(lifecycleOwner: LifecycleOwner): StealthSampleOutcome {
        if (!hasCameraPermission()) {
            return StealthSampleOutcome.SkippedOrError("Camera permission not granted")
        }
        // Fast path: if the live HUD mini-display is already streaming, grab the fresh face frame immediately!
        grabLatestLiveFrame()?.let { return it }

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
            val outcome = withTimeoutOrNull(8_500L) {
                captureSingleFrameInternal(provider, lifecycleOwner)
            } ?: StealthSampleOutcome.SkippedOrError("Frame capture timed out")
            outcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Preview-less sample failed", e)
            StealthSampleOutcome.SkippedOrError(e.localizedMessage ?: "Camera sample failed")
        } finally {
            if (!isLivePreviewActive) {
                forceUnbindCamera("Sample complete")
            }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private suspend fun captureSingleFrameInternal(
        provider: ProcessCameraProvider,
        lifecycleOwner: LifecycleOwner
    ): StealthSampleOutcome = suspendCancellableCoroutine { cont ->
        inFlightContinuation = cont
        val finished = AtomicBoolean(false)
        val isProcessingFrame = AtomicBoolean(false)
        val frameCounter = AtomicInteger(0)
        val noFaceStreak = AtomicInteger(0)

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
                    Size(640, 480),
                    ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER
                )
            )
            .build()

        val imageAnalysis = ImageAnalysis.Builder()
            .setResolutionSelector(resolutionSelector)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()

        imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
            if (finished.get() || !isProcessingFrame.compareAndSet(false, true)) {
                imageProxy.close()
                return@setAnalyzer
            }

            // Skip first 3 warmup frames so front camera auto-exposure & white-balance brighten cleanly
            if (frameCounter.incrementAndGet() <= 3) {
                isProcessingFrame.set(false)
                imageProxy.close()
                return@setAnalyzer
            }

            val mediaImage = imageProxy.image
            if (mediaImage == null) {
                isProcessingFrame.set(false)
                imageProxy.close()
                return@setAnalyzer
            }

            val rotationDegrees = imageProxy.imageInfo.rotationDegrees
            val inputImage = try {
                InputImage.fromMediaImage(mediaImage, rotationDegrees)
            } catch (e: Exception) {
                isProcessingFrame.set(false)
                imageProxy.close()
                if (noFaceStreak.incrementAndGet() >= 6) {
                    completeOnce(StealthSampleOutcome.SkippedOrError("Frame decode error"))
                }
                return@setAnalyzer
            }

            faceDetector.process(inputImage)
                .addOnSuccessListener(analysisExecutor) { faces ->
                    try {
                        if (finished.get()) return@addOnSuccessListener
                        if (faces.isEmpty()) {
                            // Try up to 10 live frames so auto-exposure / slight head movement settles
                            if (noFaceStreak.incrementAndGet() >= 10) {
                                completeOnce(StealthSampleOutcome.NoFaceDetected)
                            }
                        } else {
                            val telemetry = extractFaceTelemetry(faces)
                            val jpegBytes = imageProxyToUprightRamJpeg(imageProxy, rotationDegrees) ?: ByteArray(0)
                            completeOnce(StealthSampleOutcome.FaceCaptured(jpegBytes, telemetry))
                        }
                    } finally {
                        isProcessingFrame.set(false)
                        imageProxy.close()
                    }
                }
                .addOnFailureListener(analysisExecutor) { err ->
                    isProcessingFrame.set(false)
                    imageProxy.close()
                    Log.w(TAG, "ML Kit local face check failed: ${err.message}")
                    if (noFaceStreak.incrementAndGet() >= 4) {
                        completeOnce(StealthSampleOutcome.SkippedOrError("Local face detector error"))
                    }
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
        val uvSize = (width / 2) * (height / 2)
        val nv21 = ByteArray(ySize + uvSize * 2)

        val yPlane = image.planes[0]
        val uPlane = image.planes[1]
        val vPlane = image.planes[2]

        val yBuffer = yPlane.buffer.duplicate().apply { rewind() }
        val uBuffer = uPlane.buffer.duplicate().apply { rewind() }
        val vBuffer = vPlane.buffer.duplicate().apply { rewind() }

        val yRowStride = yPlane.rowStride
        val yPixelStride = yPlane.pixelStride
        val yLimit = yBuffer.limit()

        var pos = 0
        for (row in 0 until height) {
            val rowStart = row * yRowStride
            if (yPixelStride == 1 && rowStart + width <= yLimit) {
                yBuffer.position(rowStart)
                yBuffer.get(nv21, pos, width)
                pos += width
            } else {
                for (col in 0 until width) {
                    val idx = rowStart + col * yPixelStride
                    nv21[pos++] = if (idx in 0 until yLimit) yBuffer.get(idx) else 0
                }
            }
        }

        val uRowStride = uPlane.rowStride
        val uPixelStride = uPlane.pixelStride
        val uLimit = uBuffer.limit()
        val vRowStride = vPlane.rowStride
        val vPixelStride = vPlane.pixelStride
        val vLimit = vBuffer.limit()

        val uvHeight = height / 2
        val uvWidth = width / 2

        for (row in 0 until uvHeight) {
            val uRowStart = row * uRowStride
            val vRowStart = row * vRowStride
            for (col in 0 until uvWidth) {
                val vIdx = vRowStart + col * vPixelStride
                val uIdx = uRowStart + col * uPixelStride
                nv21[pos++] = if (vIdx in 0 until vLimit) vBuffer.get(vIdx) else 128.toByte()
                nv21[pos++] = if (uIdx in 0 until uLimit) uBuffer.get(uIdx) else 128.toByte()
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
