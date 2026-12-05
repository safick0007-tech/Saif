package com.example.core.holocanvas

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap

enum class HoloCanvasMode {
    FORMULA_BOARD,
    HOLO_IMAGE,
    MOTION_STORYBOARD,
    LIVE_CAMERA_SCAN
}

enum class HoloCameraFacing {
    BACK,
    FRONT
}

enum class HoloStyle(
    val id: String,
    val label: String,
    val promptDirective: String
) {
    BLUE_HOLOGRAM(
        id = "BLUE_HOLOGRAM",
        label = "Blue Hologram",
        promptDirective = "futuristic translucent glowing cyan and neon-blue holographic projection floating in dark pitch-black space, subtle laser wireframe contours, volumetric cyan light beams, Iron Man JARVIS hologram aesthetic, crisp high detail"
    ),
    REALISTIC_4K(
        id = "REALISTIC_4K",
        label = "4K Realistic",
        promptDirective = "ultra-detailed 4K photorealistic cinematic render, dramatic volumetric rim lighting, lifelike textures, crisp focus, rich depth, dark studio atmosphere"
    ),
    STATUE_3D(
        id = "STATUE_3D",
        label = "3D Statue",
        promptDirective = "museum-grade intricately sculpted 3D metallic silver and crystal-blue holographic statue standing on a sleek glowing circular dark pedestal, dramatic rim lighting, 3D Octane render"
    ),
    BLUEPRINT(
        id = "BLUEPRINT",
        label = "Blueprint",
        promptDirective = "clean futuristic CAD engineering blueprint schematic on deep midnight-navy background, luminous electric cyan vector outlines, technical dimension grid, geometric cross-section details"
    )
}

data class HoloFormulaBoard(
    val title: String,
    val subtitle: String,
    val lines: List<String>,
    val explanationSpoken: String
)

data class HoloStoryboardFrame(
    val bitmap: Bitmap,
    val caption: String,
    val scenePrompt: String,
    val imageBitmap: ImageBitmap? = null
) {
    val isRenderable: Boolean
        get() = !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0
}

/**
 * Rich A-to-Z Encyclopedia & Live AR Vision Dossier displayed inside Holo-Canvas
 * and narrated aloud by JARVIS for any living creature, animal, bird, object, material,
 * or real-world item detected through the Front/Back AR camera.
 */
data class HoloEntityDetails(
    val title: String,
    val category: String,
    val shortDescription: String,
    val features: List<String>,
    val usesOrHabitat: String,
    val aToZFacts: List<String>,
    val spokenSummary: String,
    val fromLiveCamera: Boolean = false
)

data class HoloCanvasUiState(
    val isOpen: Boolean = false,
    val mode: HoloCanvasMode = HoloCanvasMode.HOLO_IMAGE,
    val selectedStyle: HoloStyle = HoloStyle.BLUE_HOLOGRAM,
    val currentPrompt: String = "",
    val baseVisualPrompt: String = "",
    val isLoading: Boolean = false,
    val loadingStatus: String = "",
    val formulaBoard: HoloFormulaBoard? = null,
    val frames: List<HoloStoryboardFrame> = emptyList(),
    val entityDetails: HoloEntityDetails? = null,
    val isDetailsExpanded: Boolean = true,
    val isArCameraEnabled: Boolean = false,
    val cameraFacing: HoloCameraFacing = HoloCameraFacing.BACK,
    val isScanningCamera: Boolean = false,
    val isVoiceListening: Boolean = false,
    val voicePartialText: String = "",
    val errorMessage: String? = null,
    val generationToken: Long = 0L
)

sealed interface HoloIntent {
    data class WakeAndReady(val wakeText: String) : HoloIntent
    data object CloseCanvas : HoloIntent
    data class FormulaBoard(val prompt: String) : HoloIntent
    data class SingleProjection(val prompt: String, val preferredStyle: HoloStyle? = null) : HoloIntent
    data class MotionStoryboard(val prompt: String, val preferredStyle: HoloStyle? = null) : HoloIntent
    data class EditCurrentProjection(val editInstruction: String) : HoloIntent
    data class OpenCameraAndDetect(
        val facing: HoloCameraFacing,
        val autoDetect: Boolean,
        val userQuestion: String
    ) : HoloIntent
    data class SwitchCameraFacing(val facing: HoloCameraFacing) : HoloIntent
    data class DetectCameraNow(val userQuestion: String) : HoloIntent
}
