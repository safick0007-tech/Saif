package com.example.core.holocanvas

import android.graphics.Bitmap
import androidx.compose.ui.graphics.ImageBitmap

enum class HoloCanvasMode {
    FORMULA_BOARD,
    HOLO_IMAGE,
    MOTION_STORYBOARD,
    LIVE_CAMERA_SCAN,
    YOUTUBE_PLAYER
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
    REALISTIC_4K(
        id = "REALISTIC_4K",
        label = "4K Realistic",
        promptDirective = "ultra-detailed 4K photorealistic natural photography, crisp focus, lifelike natural textures, realistic lighting and proportions, centered subject"
    ),
    BLUE_HOLOGRAM(
        id = "BLUE_HOLOGRAM",
        label = "Blue Hologram",
        promptDirective = "glowing translucent cyan-blue 3D light hologram of the exact subject on a clean dark black background, crisp neon outline, accurate anatomy and shape"
    ),
    STATUE_3D(
        id = "STATUE_3D",
        label = "3D Statue",
        promptDirective = "museum-grade intricately sculpted 3D marble and metallic statue of the exact subject on a sleek dark pedestal, dramatic studio rim lighting, sharp 3D render"
    ),
    BLUEPRINT(
        id = "BLUEPRINT",
        label = "Blueprint",
        promptDirective = "clean technical engineering blueprint schematic of the exact subject on deep midnight-navy background, luminous cyan vector outlines, crisp architectural grid"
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

data class HoloYouTubeVideoItem(
    val videoId: String,
    val title: String,
    val channelName: String = "",
    val durationText: String = "",
    val viewsText: String = "",
    val thumbnailUrl: String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
)

data class HoloYouTubeSession(
    val query: String,
    val videoId: String? = null,
    val title: String = "",
    val watchUrl: String,
    val feedItems: List<HoloYouTubeVideoItem> = emptyList()
)

data class HoloCanvasUiState(
    val isOpen: Boolean = false,
    val mode: HoloCanvasMode = HoloCanvasMode.HOLO_IMAGE,
    val selectedStyle: HoloStyle = HoloStyle.REALISTIC_4K,
    val currentPrompt: String = "",
    val baseVisualPrompt: String = "",
    val isLoading: Boolean = false,
    val loadingStatus: String = "",
    val formulaBoard: HoloFormulaBoard? = null,
    val frames: List<HoloStoryboardFrame> = emptyList(),
    val entityDetails: HoloEntityDetails? = null,
    val youtubeSession: HoloYouTubeSession? = null,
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
    data object ClearMedia : HoloIntent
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
    data class PlayYouTubeInCanvas(val query: String) : HoloIntent
}
