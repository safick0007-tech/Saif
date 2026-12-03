package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.core.holocanvas.HoloCanvasMode
import com.example.core.holocanvas.HoloCanvasUiState
import com.example.core.holocanvas.HoloFormulaBoard
import com.example.core.holocanvas.HoloStyle
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGoldBright
import kotlinx.coroutines.delay
import kotlin.math.sin

private val HoloNeonCyan = Color(0xFF00E5FF)
private val HoloElectricBlue = Color(0xFF2979FF)
private val HoloObsidian = Color(0xE6040D1A)

/**
 * Interactive Holographic Projection Screen ("Holo-Canvas"):
 * - Animated Formula & Study Whiteboard (line-by-line glowing reveal + Bengali explanation)
 * - Voice-to-Hologram Image & 3D Statue Generator with laser scanline reveal
 * - Motion Storyboard player with Ken Burns pan/zoom & drifting holographic particles
 * - Pinch-to-zoom, drag/pan, 3D perspective tilt, AR Back-Camera overlay, Style Switcher,
 *   Follow-up Voice Edit, and one-tap Save to Gallery / Share.
 */
@Composable
fun HoloCanvasOverlay(
    state: HoloCanvasUiState,
    onSubmitPromptOrEdit: (String) -> Unit,
    onVoiceEditClick: () -> Unit,
    onSelectStyle: (HoloStyle) -> Unit,
    onToggleArCamera: (Boolean) -> Unit,
    onSpeakText: (String) -> Unit,
    onSaveToGallery: (activeFrameIndex: Int) -> Unit,
    onShareProjection: (activeFrameIndex: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = state.isOpen) {
        onClose()
    }

    val context = LocalContext.current
    val density = LocalDensity.current.density

    var promptDraft by remember { mutableStateOf("") }
    var activeFrameIndex by remember(state.generationToken) { mutableIntStateOf(0) }
    var isPlayingStoryboard by remember(state.generationToken) { mutableStateOf(true) }

    // Interactive pinch-to-zoom, pan & 3D tilt state
    var zoomScale by remember(state.generationToken) { mutableFloatStateOf(1f) }
    var panOffsetX by remember(state.generationToken) { mutableFloatStateOf(0f) }
    var panOffsetY by remember(state.generationToken) { mutableFloatStateOf(0f) }
    var tiltRotX by remember(state.generationToken) { mutableFloatStateOf(0f) }
    var tiltRotY by remember(state.generationToken) { mutableFloatStateOf(0f) }

    // Futuristic scanline reveal progress on every fresh generation
    val scanReveal = remember(state.generationToken) { Animatable(0f) }
    LaunchedEffect(state.generationToken, state.frames.size, state.formulaBoard) {
        if (state.frames.isNotEmpty() || state.formulaBoard != null) {
            scanReveal.snapTo(0f)
            scanReveal.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 1150, easing = FastOutSlowInEasing)
            )
        }
    }

    // Storyboard automatic playback loop (cycles every 4.2s with Ken Burns pan/zoom)
    LaunchedEffect(state.frames.size, isPlayingStoryboard, state.generationToken) {
        if (state.frames.size > 1 && isPlayingStoryboard) {
            while (true) {
                delay(4_200L)
                activeFrameIndex = (activeFrameIndex + 1) % state.frames.size
            }
        } else if (state.frames.isNotEmpty() && activeFrameIndex >= state.frames.size) {
            activeFrameIndex = 0
        }
    }

    // Camera permission launcher for AR Camera overlay
    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onToggleArCamera(true)
    }

    val infiniteTransition = rememberInfiniteTransition(label = "holo_canvas_fx")
    val particlePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "particles"
    )
    val kenBurnsProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "ken_burns"
    )

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = if (state.isArCameraEnabled) 0.35f else 0.72f))
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("holo_canvas_overlay")
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .border(
                    width = 1.4.dp,
                    brush = Brush.linearGradient(
                        listOf(
                            HoloNeonCyan.copy(alpha = 0.9f),
                            HoloElectricBlue.copy(alpha = 0.65f),
                            HoloNeonCyan.copy(alpha = 0.85f)
                        )
                    ),
                    shape = RoundedCornerShape(22.dp)
                ),
            shape = RoundedCornerShape(22.dp),
            color = if (state.isArCameraEnabled) Color(0x66040D1A) else HoloObsidian
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // 1. HEADER BAR: Title + AR Camera Toggle + Reset + Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(HoloNeonCyan.copy(alpha = 0.16f))
                                .border(1.dp, HoloNeonCyan, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.ViewInAr,
                                contentDescription = "Holo-Canvas",
                                tint = HoloNeonCyan,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(
                                text = "HOLO-CANVAS PROJECTION",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = HoloNeonCyan,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    letterSpacing = 1.sp
                                ),
                                maxLines = 1
                            )
                            Text(
                                text = when {
                                    state.isLoading -> state.loadingStatus.ifBlank { "PROJECTING HOLOGRAM..." }
                                    state.mode == HoloCanvasMode.FORMULA_BOARD -> "ANIMATED FORMULA & STUDY BOARD"
                                    state.mode == HoloCanvasMode.MOTION_STORYBOARD -> "MOTION STORYBOARD • ${state.frames.size} FRAMES"
                                    state.frames.isNotEmpty() -> "${state.selectedStyle.label.uppercase()} • PINCH / TILT 3D"
                                    else -> "VOICE & TEXT HOLOGRAPHIC EMITTER"
                                },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = HudTextSecondary,
                                    fontSize = 10.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // AR Camera Toggle Chip
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = if (state.isArCameraEnabled) HoloNeonCyan.copy(alpha = 0.24f) else HudDeepSpace.copy(alpha = 0.85f),
                        border = BorderStroke(1.dp, if (state.isArCameraEnabled) HoloNeonCyan else HoloNeonCyan.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .testTag("holo_canvas_ar_toggle")
                            .clickable {
                                if (state.isArCameraEnabled) {
                                    onToggleArCamera(false)
                                } else {
                                    val hasCam = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (hasCam) onToggleArCamera(true) else cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "Toggle AR Camera",
                                tint = if (state.isArCameraEnabled) HoloNeonCyan else HudTextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (state.isArCameraEnabled) "AR ON" else "AR CAM",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (state.isArCameraEnabled) HoloNeonCyan else HudTextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                )
                            )
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("holo_canvas_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Holo-Canvas",
                            tint = HudTextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // 2. STYLE SWITCHER CHIPS (for visual hologram / statue / storyboard modes)
                if (state.mode != HoloCanvasMode.FORMULA_BOARD) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HoloStyle.entries.forEach { style ->
                            val selected = state.selectedStyle == style
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) HoloNeonCyan.copy(alpha = 0.22f) else HudDeepSpace.copy(alpha = 0.78f),
                                border = BorderStroke(
                                    1.dp,
                                    if (selected) HoloNeonCyan else HoloNeonCyan.copy(alpha = 0.28f)
                                ),
                                modifier = Modifier
                                    .testTag("holo_style_${style.id.lowercase()}")
                                    .clickable(enabled = !state.isLoading) { onSelectStyle(style) }
                            ) {
                                Text(
                                    text = style.label,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = if (selected) HoloNeonCyan else HudTextSecondary,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        fontSize = 11.sp
                                    ),
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }

                // 3. MAIN HOLOGRAPHIC PROJECTION STAGE (Supports AR Camera, Pinch-Zoom, Pan, 3D Tilt, Scanline, Particles)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(16.dp))
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    Color(0xFF071E34),
                                    Color(0xFF030B16),
                                    Color(0xFF01060D)
                                )
                            )
                        )
                        .border(1.dp, HoloNeonCyan.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .pointerInput(state.generationToken) {
                            detectTapGestures(
                                onDoubleTap = {
                                    zoomScale = 1f
                                    panOffsetX = 0f
                                    panOffsetY = 0f
                                    tiltRotX = 0f
                                    tiltRotY = 0f
                                }
                            )
                        }
                        .pointerInput(state.generationToken) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                zoomScale = (zoomScale * zoom).coerceIn(0.8f, 3.2f)
                                panOffsetX = (panOffsetX + pan.x).coerceIn(-280f, 280f)
                                panOffsetY = (panOffsetY + pan.y).coerceIn(-280f, 280f)
                                tiltRotY = (tiltRotY + pan.x * 0.08f).coerceIn(-24f, 24f)
                                tiltRotX = (tiltRotX - pan.y * 0.08f).coerceIn(-20f, 20f)
                            }
                        }
                ) {
                    // Live Back-Camera AR Background when AR Camera is ON
                    if (state.isArCameraEnabled) {
                        HoloArBackCameraPreview(modifier = Modifier.fillMaxSize())
                        // Subtle dark cyan tint scrim for futuristic AR contrast
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(Color(0x28001A2B))
                        )
                    }

                    // Futuristic Holographic Stage Content (with 3D Tilt, Pinch-Zoom, Drag & AR transparency)
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = zoomScale
                                scaleY = zoomScale
                                translationX = panOffsetX
                                translationY = panOffsetY
                                rotationX = tiltRotX
                                rotationY = tiltRotY
                                cameraDistance = 12f * density
                            }
                            .alpha(if (state.isArCameraEnabled) 0.78f else 1f),
                        contentAlignment = Alignment.Center
                    ) {
                        when {
                            state.mode == HoloCanvasMode.FORMULA_BOARD && state.formulaBoard != null -> {
                                AnimatedFormulaWhiteboard(
                                    board = state.formulaBoard,
                                    onReplayExplanation = { onSpeakText(state.formulaBoard.explanationSpoken) }
                                )
                            }

                            state.frames.isNotEmpty() -> {
                                val safeIdx = activeFrameIndex.coerceIn(0, state.frames.lastIndex)
                                val currentFrame = state.frames[safeIdx]
                                val isStoryboard = state.frames.size > 1
                                val kbScale = if (isStoryboard && isPlayingStoryboard) {
                                    1.04f + (kenBurnsProgress * 0.11f)
                                } else 1f
                                val kbPanX = if (isStoryboard && isPlayingStoryboard) {
                                    val dir = if (safeIdx % 2 == 0) 1f else -1f
                                    dir * (kenBurnsProgress - 0.5f) * 28f
                                } else 0f
                                val kbPanY = if (isStoryboard && isPlayingStoryboard) {
                                    (kenBurnsProgress - 0.5f) * 14f
                                } else 0f

                                AnimatedContent(
                                    targetState = safeIdx,
                                    transitionSpec = {
                                        fadeIn(tween(650)) togetherWith fadeOut(tween(450))
                                    },
                                    label = "holo_storyboard_frame"
                                ) { idx ->
                                    val frame = state.frames[idx.coerceIn(0, state.frames.lastIndex)]
                                    Image(
                                        bitmap = frame.bitmap.asImageBitmap(),
                                        contentDescription = frame.caption.ifBlank { state.currentPrompt },
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .padding(8.dp)
                                            .graphicsLayer {
                                                scaleX = kbScale
                                                scaleY = kbScale
                                                translationX = kbPanX
                                                translationY = kbPanY
                                            }
                                    )
                                }

                                // Storyboard caption overlay at bottom of stage
                                if (currentFrame.caption.isNotBlank()) {
                                    Surface(
                                        shape = RoundedCornerShape(12.dp),
                                        color = Color(0xCC030F1E),
                                        border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.55f)),
                                        modifier = Modifier
                                            .align(Alignment.BottomCenter)
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        Text(
                                            text = currentFrame.caption,
                                            style = MaterialTheme.typography.bodySmall.copy(
                                                color = Color(0xFFE6FCFF),
                                                fontWeight = FontWeight.SemiBold
                                            ),
                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            state.isLoading -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(24.dp)
                                ) {
                                    CircularProgressIndicator(
                                        color = HoloNeonCyan,
                                        strokeWidth = 2.5.dp,
                                        modifier = Modifier.size(40.dp)
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    Text(
                                        text = state.loadingStatus.ifBlank { "Synthesizing Hologram..." },
                                        style = MaterialTheme.typography.labelLarge.copy(
                                            color = HoloNeonCyan,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    )
                                }
                            }

                            state.errorMessage != null -> {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                    modifier = Modifier.padding(20.dp)
                                ) {
                                    Text(
                                        text = state.errorMessage,
                                        style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert)
                                    )
                                }
                            }

                            else -> {
                                // Empty Holo-Canvas starter state with quick one-tap Bengali/English demos
                                HoloCanvasEmptyStarter(
                                    onPickDemo = { demoPrompt ->
                                        onSubmitPromptOrEdit(demoPrompt)
                                    }
                                )
                            }
                        }
                    }

                    // Futuristic Holographic Scanline Reveal + Floating Cyan Particles + Corner Brackets
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height

                        // Subtle horizontal scanline texture
                        val lineStep = 14f
                        var ly = 0f
                        while (ly < h) {
                            drawLine(
                                color = HoloNeonCyan.copy(alpha = 0.045f),
                                start = Offset(0f, ly),
                                end = Offset(w, ly),
                                strokeWidth = 1f
                            )
                            ly += lineStep
                        }

                        // Active laser scanline sweep during reveal or loading
                        val sweepFraction = if (state.isLoading) particlePhase else scanReveal.value
                        if (state.isLoading || sweepFraction < 0.99f) {
                            val beamY = h * sweepFraction
                            drawRect(
                                brush = Brush.verticalGradient(
                                    colors = listOf(
                                        Color.Transparent,
                                        HoloNeonCyan.copy(alpha = 0.34f),
                                        Color.Transparent
                                    ),
                                    startY = (beamY - 26f).coerceAtLeast(0f),
                                    endY = (beamY + 26f).coerceAtMost(h)
                                ),
                                topLeft = Offset(0f, (beamY - 26f).coerceAtLeast(0f)),
                                size = androidx.compose.ui.geometry.Size(w, 52f)
                            )
                            drawLine(
                                color = HoloNeonCyan.copy(alpha = 0.85f),
                                start = Offset(0f, beamY),
                                end = Offset(w, beamY),
                                strokeWidth = 2.2f
                            )
                        }

                        // Drifting holographic particles
                        for (i in 0 until 18) {
                            val seedX = ((i * 73 + 19) % 100) / 100f
                            val seedY = ((i * 41 + 7) % 100) / 100f
                            val yNorm = (seedY - particlePhase + 1f) % 1f
                            val xWobble = sin((particlePhase * 6.283f) + i) * 8f
                            drawCircle(
                                color = HoloNeonCyan.copy(alpha = 0.25f + (i % 3) * 0.12f),
                                radius = (1.6f + (i % 3) * 0.9f),
                                center = Offset((w * seedX + xWobble).coerceIn(6f, w - 6f), h * yNorm),
                                blendMode = BlendMode.Plus
                            )
                        }

                        // Glowing HUD corner telemetry brackets
                        val bLen = 22f
                        val pad = 10f
                        val stroke = 2.6f
                        val c = HoloNeonCyan.copy(alpha = 0.85f)
                        drawLine(c, Offset(pad, pad), Offset(pad + bLen, pad), stroke)
                        drawLine(c, Offset(pad, pad), Offset(pad, pad + bLen), stroke)
                        drawLine(c, Offset(w - pad, pad), Offset(w - pad - bLen, pad), stroke)
                        drawLine(c, Offset(w - pad, pad), Offset(w - pad, pad + bLen), stroke)
                        drawLine(c, Offset(pad, h - pad), Offset(pad + bLen, h - pad), stroke)
                        drawLine(c, Offset(pad, h - pad), Offset(pad, h - pad - bLen), stroke)
                        drawLine(c, Offset(w - pad, h - pad), Offset(w - pad - bLen, h - pad), stroke)
                        drawLine(c, Offset(w - pad, h - pad), Offset(w - pad, h - pad - bLen), stroke)
                    }

                    // Storyboard Play/Pause + Frame Indicator overlay (top-right inside stage)
                    if (state.frames.size > 1) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xBB030E1C),
                                border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.5f))
                            ) {
                                Text(
                                    text = "${activeFrameIndex + 1}/${state.frames.size}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = HoloNeonCyan,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                            Surface(
                                shape = CircleShape,
                                color = Color(0xBB030E1C),
                                border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.6f)),
                                modifier = Modifier
                                    .size(30.dp)
                                    .clickable { isPlayingStoryboard = !isPlayingStoryboard }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = if (isPlayingStoryboard) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (isPlayingStoryboard) "Pause storyboard" else "Play storyboard",
                                        tint = HoloNeonCyan,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Quick 3D Reset chip when zoomed/tilted
                    if (zoomScale != 1f || tiltRotX != 0f || tiltRotY != 0f) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = Color(0xBB030E1C),
                            border = BorderStroke(1.dp, JarvisGoldBright.copy(alpha = 0.65f)),
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(10.dp)
                                .clickable {
                                    zoomScale = 1f
                                    panOffsetX = 0f
                                    panOffsetY = 0f
                                    tiltRotX = 0f
                                    tiltRotY = 0f
                                }
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Reset 3D view",
                                    tint = JarvisGoldBright,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "RESET 3D",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        color = JarvisGoldBright,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                        }
                    }
                }

                // 4. FOLLOW-UP VOICE EDIT & PROMPT INPUT BAR
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = CircleShape,
                        color = HoloNeonCyan.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, HoloNeonCyan),
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("holo_canvas_voice_edit_button")
                            .clickable(enabled = !state.isLoading) { onVoiceEditClick() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = "Voice Edit Hologram",
                                tint = HoloNeonCyan,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = promptDraft,
                        onValueChange = { promptDraft = it },
                        placeholder = {
                            Text(
                                text = if (state.frames.isNotEmpty()) {
                                    "Edit hologram (e.g. বাঘটার পাশে জলপ্রপাত দাও)..."
                                } else {
                                    "Formula, statue, or moving scene..."
                                },
                                style = MaterialTheme.typography.bodySmall.copy(color = HudTextMuted),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodySmall.copy(color = HudTextPrimary),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = HoloNeonCyan,
                            unfocusedBorderColor = HoloNeonCyan.copy(alpha = 0.35f),
                            focusedContainerColor = HudDeepSpace.copy(alpha = 0.85f),
                            unfocusedContainerColor = HudDeepSpace.copy(alpha = 0.7f),
                            cursorColor = HoloNeonCyan
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                val clean = promptDraft.trim()
                                if (clean.isNotBlank() && !state.isLoading) {
                                    promptDraft = ""
                                    onSubmitPromptOrEdit(clean)
                                }
                            }
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holo_canvas_prompt_input")
                    )

                    Surface(
                        shape = CircleShape,
                        color = HoloNeonCyan,
                        modifier = Modifier
                            .size(44.dp)
                            .testTag("holo_canvas_send_button")
                            .clickable(enabled = promptDraft.isNotBlank() && !state.isLoading) {
                                val clean = promptDraft.trim()
                                if (clean.isNotBlank()) {
                                    promptDraft = ""
                                    onSubmitPromptOrEdit(clean)
                                }
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Project on Holo-Canvas",
                                tint = HudDeepSpace,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                    }
                }

                // 5. ACTION FOOTER: Save to Gallery + Share + Loading indicator
                val hasExportableContent = state.frames.isNotEmpty() || state.formulaBoard != null
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (hasExportableContent) HudEmerald.copy(alpha = 0.16f) else HudDeepSpace.copy(alpha = 0.5f),
                        border = BorderStroke(
                            1.dp,
                            if (hasExportableContent) HudEmerald else HudTextMuted.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holo_canvas_save_button")
                            .clickable(enabled = hasExportableContent) {
                                onSaveToGallery(activeFrameIndex)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Save to Gallery",
                                tint = if (hasExportableContent) HudEmerald else HudTextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Save to Gallery",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = if (hasExportableContent) HudEmerald else HudTextMuted,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (hasExportableContent) HoloNeonCyan.copy(alpha = 0.16f) else HudDeepSpace.copy(alpha = 0.5f),
                        border = BorderStroke(
                            1.dp,
                            if (hasExportableContent) HoloNeonCyan else HudTextMuted.copy(alpha = 0.3f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("holo_canvas_share_button")
                            .clickable(enabled = hasExportableContent) {
                                onShareProjection(activeFrameIndex)
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share Hologram",
                                tint = if (hasExportableContent) HoloNeonCyan else HudTextMuted,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "Share",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    color = if (hasExportableContent) HoloNeonCyan else HudTextMuted,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Inline HUD Center-Stage Holo-Canvas ("Arc Reactor <-> Holo-Canvas" seamless morph):
 * Renders directly inside the exact HUD center stage occupied by the Iron Man Arc Reactor
 * and 3D Holographic Face, keeping the top telemetry bar, Live Soul active banner,
 * bottom circular LIVE SOUL button, and bottom text input bar visible and usable at all times.
 */
@Composable
fun InlineHoloCanvasStage(
    state: HoloCanvasUiState,
    onSubmitPromptOrEdit: (String) -> Unit,
    onSelectStyle: (HoloStyle) -> Unit,
    onToggleArCamera: (Boolean) -> Unit,
    onSpeakText: (String) -> Unit,
    onSaveToGallery: (activeFrameIndex: Int) -> Unit,
    onShareProjection: (activeFrameIndex: Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(enabled = state.isOpen) {
        onClose()
    }

    val context = LocalContext.current
    val density = LocalDensity.current.density

    var activeFrameIndex by remember(state.generationToken) { mutableIntStateOf(0) }
    var isPlayingStoryboard by remember(state.generationToken) { mutableStateOf(true) }

    // Interactive pinch-to-zoom, pan & 3D perspective tilt state
    var zoomScale by remember(state.generationToken) { mutableFloatStateOf(1f) }
    var panOffsetX by remember(state.generationToken) { mutableFloatStateOf(0f) }
    var panOffsetY by remember(state.generationToken) { mutableFloatStateOf(0f) }
    var tiltRotX by remember(state.generationToken) { mutableFloatStateOf(0f) }
    var tiltRotY by remember(state.generationToken) { mutableFloatStateOf(0f) }

    // Laser scanline reveal on every new projection
    val scanReveal = remember(state.generationToken) { Animatable(0f) }
    LaunchedEffect(state.generationToken, state.frames.size, state.formulaBoard) {
        if (state.frames.isNotEmpty() || state.formulaBoard != null) {
            scanReveal.snapTo(0f)
            scanReveal.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 1050, easing = FastOutSlowInEasing)
            )
        }
    }

    // Automatic storyboard playback loop
    LaunchedEffect(state.frames.size, isPlayingStoryboard, state.generationToken) {
        if (state.frames.size > 1 && isPlayingStoryboard) {
            while (true) {
                delay(4_000L)
                activeFrameIndex = (activeFrameIndex + 1) % state.frames.size
            }
        } else if (state.frames.isNotEmpty() && activeFrameIndex >= state.frames.size) {
            activeFrameIndex = 0
        }
    }

    val cameraPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) onToggleArCamera(true)
    }

    val infiniteTransition = rememberInfiniteTransition(label = "inline_holo_fx")
    val particlePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inline_particles"
    )
    val kenBurnsProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "inline_ken_burns"
    )
    val reticlePulse by infiniteTransition.animateFloat(
        initialValue = 0.72f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "inline_reticle_pulse"
    )

    val hasExportableContent = state.frames.isNotEmpty() || state.formulaBoard != null

    Surface(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .border(
                width = 1.4.dp,
                brush = Brush.linearGradient(
                    listOf(
                        HoloNeonCyan.copy(alpha = 0.92f),
                        HoloElectricBlue.copy(alpha = 0.7f),
                        HoloNeonCyan.copy(alpha = 0.9f)
                    )
                ),
                shape = RoundedCornerShape(20.dp)
            )
            .testTag("inline_holo_canvas_stage"),
        shape = RoundedCornerShape(20.dp),
        color = if (state.isArCameraEnabled) Color(0x55040D1A) else HoloObsidian
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 9.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // 1. COMPACT FLOATING CONTROL BAR: Badge + AR Cam + Save + Share + Close X
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Default.ViewInAr,
                        contentDescription = "Holo-Canvas Active",
                        tint = HoloNeonCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = when {
                            state.isLoading -> state.loadingStatus.ifBlank { "PROJECTING..." }
                            state.mode == HoloCanvasMode.FORMULA_BOARD -> "FORMULA BOARD"
                            state.mode == HoloCanvasMode.MOTION_STORYBOARD -> "STORYBOARD (${state.frames.size})"
                            state.frames.isNotEmpty() -> state.selectedStyle.label.uppercase()
                            else -> "HOLO-CANVAS ARMED"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = HoloNeonCyan,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.7.sp,
                            fontSize = 10.sp
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Compact AR Camera chip
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (state.isArCameraEnabled) HoloNeonCyan.copy(alpha = 0.26f) else HudDeepSpace.copy(alpha = 0.85f),
                        border = BorderStroke(
                            1.dp,
                            if (state.isArCameraEnabled) HoloNeonCyan else HoloNeonCyan.copy(alpha = 0.4f)
                        ),
                        modifier = Modifier
                            .testTag("inline_holo_ar_toggle")
                            .clickable {
                                if (state.isArCameraEnabled) {
                                    onToggleArCamera(false)
                                } else {
                                    val hasCam = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.CAMERA
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (hasCam) onToggleArCamera(true) else cameraPermLauncher.launch(Manifest.permission.CAMERA)
                                }
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.CameraAlt,
                                contentDescription = "Toggle AR Camera",
                                tint = if (state.isArCameraEnabled) HoloNeonCyan else HudTextSecondary,
                                modifier = Modifier.size(13.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = if (state.isArCameraEnabled) "AR" else "AR CAM",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (state.isArCameraEnabled) HoloNeonCyan else HudTextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.5.sp
                                )
                            )
                        }
                    }

                    // Compact Save icon
                    Surface(
                        shape = CircleShape,
                        color = if (hasExportableContent) HudEmerald.copy(alpha = 0.16f) else HudDeepSpace.copy(alpha = 0.6f),
                        border = BorderStroke(
                            1.dp,
                            if (hasExportableContent) HudEmerald.copy(alpha = 0.85f) else HudTextMuted.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("inline_holo_save_button")
                            .clickable(enabled = hasExportableContent) {
                                onSaveToGallery(activeFrameIndex)
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Download,
                                contentDescription = "Save Hologram to Gallery",
                                tint = if (hasExportableContent) HudEmerald else HudTextMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    // Compact Share icon
                    Surface(
                        shape = CircleShape,
                        color = if (hasExportableContent) HoloNeonCyan.copy(alpha = 0.16f) else HudDeepSpace.copy(alpha = 0.6f),
                        border = BorderStroke(
                            1.dp,
                            if (hasExportableContent) HoloNeonCyan.copy(alpha = 0.85f) else HudTextMuted.copy(alpha = 0.25f)
                        ),
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("inline_holo_share_button")
                            .clickable(enabled = hasExportableContent) {
                                onShareProjection(activeFrameIndex)
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Share,
                                contentDescription = "Share Hologram",
                                tint = if (hasExportableContent) HoloNeonCyan else HudTextMuted,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    // Compact Close X button
                    Surface(
                        shape = CircleShape,
                        color = HudCrimsonAlert.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, HudCrimsonAlert.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .size(28.dp)
                            .testTag("inline_holo_canvas_close_button")
                            .clickable { onClose() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Holo-Canvas and return to Arc Reactor",
                                tint = HudTextPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }

            // 2. COMPACT STYLE CHIPS ROW (when not on Formula Whiteboard)
            if (state.mode != HoloCanvasMode.FORMULA_BOARD) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    HoloStyle.entries.forEach { style ->
                        val selected = state.selectedStyle == style
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (selected) HoloNeonCyan.copy(alpha = 0.22f) else HudDeepSpace.copy(alpha = 0.78f),
                            border = BorderStroke(
                                1.dp,
                                if (selected) HoloNeonCyan else HoloNeonCyan.copy(alpha = 0.28f)
                            ),
                            modifier = Modifier
                                .testTag("inline_holo_style_${style.id.lowercase()}")
                                .clickable(enabled = !state.isLoading) { onSelectStyle(style) }
                        ) {
                            Text(
                                text = style.label,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (selected) HoloNeonCyan else HudTextSecondary,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    fontSize = 10.sp
                                ),
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            // 3. INLINE HOLOGRAPHIC PROJECTION STAGE
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.radialGradient(
                            listOf(
                                Color(0xFF071E34),
                                Color(0xFF030B16),
                                Color(0xFF01060D)
                            )
                        )
                    )
                    .border(1.dp, HoloNeonCyan.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .pointerInput(state.generationToken) {
                        detectTapGestures(
                            onDoubleTap = {
                                zoomScale = 1f
                                panOffsetX = 0f
                                panOffsetY = 0f
                                tiltRotX = 0f
                                tiltRotY = 0f
                            }
                        )
                    }
                    .pointerInput(state.generationToken) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            zoomScale = (zoomScale * zoom).coerceIn(0.8f, 3.2f)
                            panOffsetX = (panOffsetX + pan.x).coerceIn(-240f, 240f)
                            panOffsetY = (panOffsetY + pan.y).coerceIn(-240f, 240f)
                            tiltRotY = (tiltRotY + pan.x * 0.08f).coerceIn(-24f, 24f)
                            tiltRotX = (tiltRotX - pan.y * 0.08f).coerceIn(-20f, 20f)
                        }
                    }
            ) {
                if (state.isArCameraEnabled) {
                    HoloArBackCameraPreview(modifier = Modifier.fillMaxSize())
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color(0x28001A2B))
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            scaleX = zoomScale
                            scaleY = zoomScale
                            translationX = panOffsetX
                            translationY = panOffsetY
                            rotationX = tiltRotX
                            rotationY = tiltRotY
                            cameraDistance = 12f * density
                        }
                        .alpha(if (state.isArCameraEnabled) 0.8f else 1f),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        state.mode == HoloCanvasMode.FORMULA_BOARD && state.formulaBoard != null -> {
                            AnimatedFormulaWhiteboard(
                                board = state.formulaBoard,
                                onReplayExplanation = { onSpeakText(state.formulaBoard.explanationSpoken) }
                            )
                        }

                        state.frames.isNotEmpty() -> {
                            val safeIdx = activeFrameIndex.coerceIn(0, state.frames.lastIndex)
                            val currentFrame = state.frames[safeIdx]
                            val isStoryboard = state.frames.size > 1
                            val kbScale = if (isStoryboard && isPlayingStoryboard) {
                                1.04f + (kenBurnsProgress * 0.10f)
                            } else 1f
                            val kbPanX = if (isStoryboard && isPlayingStoryboard) {
                                val dir = if (safeIdx % 2 == 0) 1f else -1f
                                dir * (kenBurnsProgress - 0.5f) * 24f
                            } else 0f
                            val kbPanY = if (isStoryboard && isPlayingStoryboard) {
                                (kenBurnsProgress - 0.5f) * 12f
                            } else 0f

                            AnimatedContent(
                                targetState = safeIdx,
                                transitionSpec = {
                                    fadeIn(tween(600)) togetherWith fadeOut(tween(420))
                                },
                                label = "inline_storyboard_frame"
                            ) { idx ->
                                val frame = state.frames[idx.coerceIn(0, state.frames.lastIndex)]
                                Image(
                                    bitmap = frame.bitmap.asImageBitmap(),
                                    contentDescription = frame.caption.ifBlank { state.currentPrompt },
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .padding(6.dp)
                                        .graphicsLayer {
                                            scaleX = kbScale
                                            scaleY = kbScale
                                            translationX = kbPanX
                                            translationY = kbPanY
                                        }
                                )
                            }

                            if (currentFrame.caption.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = Color(0xCC030F1E),
                                    border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = currentFrame.caption,
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = Color(0xFFE6FCFF),
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 11.sp
                                        ),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        state.isLoading -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(16.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = HoloNeonCyan,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(34.dp)
                                )
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = state.loadingStatus.ifBlank { "Synthesizing Hologram..." },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = HoloNeonCyan,
                                        fontFamily = FontFamily.Monospace
                                    )
                                )
                            }
                        }

                        state.errorMessage != null -> {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                                modifier = Modifier.padding(16.dp)
                            ) {
                                Text(
                                    text = state.errorMessage,
                                    style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert)
                                )
                            }
                        }

                        else -> {
                            // Armed standby holographic reticle ready for live voice or text commands
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(54.dp)
                                        .clip(CircleShape)
                                        .background(HoloNeonCyan.copy(alpha = 0.12f * reticlePulse))
                                        .border(1.4.dp, HoloNeonCyan.copy(alpha = reticlePulse), CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = "Holo-Canvas Armed",
                                        tint = HoloNeonCyan,
                                        modifier = Modifier.size(26.dp)
                                    )
                                }
                                Text(
                                    text = "HOLO-CANVAS ARMED • SPEAK OR TYPE",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = HoloNeonCyan,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        letterSpacing = 0.8.sp
                                    )
                                )
                                Text(
                                    text = "Say or type a formula, 3D statue, or moving forest scene",
                                    style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val quickDemos = listOf(
                                        "a²+b² সূত্র" to "a^2 + b^2 এর সূত্র দেখাও",
                                        "বাঘের মূর্তি" to "একটা বাঘের মূর্তি দেখাও",
                                        "বাঘ ও নদী" to "একটা বাঘ জঙ্গলের দিকে ছুটছে আর নদীতে জল খাচ্ছে"
                                    )
                                    quickDemos.forEach { (chipLabel, fullPrompt) ->
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = HoloNeonCyan.copy(alpha = 0.13f),
                                            border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.45f)),
                                            modifier = Modifier.clickable { onSubmitPromptOrEdit(fullPrompt) }
                                        ) {
                                            Text(
                                                text = "✦ $chipLabel",
                                                style = MaterialTheme.typography.labelSmall.copy(
                                                    color = ArcCyanBright,
                                                    fontWeight = FontWeight.SemiBold,
                                                    fontSize = 10.5.sp
                                                ),
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Scanline reveal, floating cyan particles & HUD corner brackets
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val lineStep = 14f
                    var ly = 0f
                    while (ly < h) {
                        drawLine(
                            color = HoloNeonCyan.copy(alpha = 0.045f),
                            start = Offset(0f, ly),
                            end = Offset(w, ly),
                            strokeWidth = 1f
                        )
                        ly += lineStep
                    }
                    val sweepFraction = if (state.isLoading) particlePhase else scanReveal.value
                    if (state.isLoading || (hasExportableContent && sweepFraction < 0.99f)) {
                        val beamY = h * sweepFraction
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    HoloNeonCyan.copy(alpha = 0.34f),
                                    Color.Transparent
                                ),
                                startY = (beamY - 22f).coerceAtLeast(0f),
                                endY = (beamY + 22f).coerceAtMost(h)
                            ),
                            topLeft = Offset(0f, (beamY - 22f).coerceAtLeast(0f)),
                            size = androidx.compose.ui.geometry.Size(w, 44f)
                        )
                        drawLine(
                            color = HoloNeonCyan.copy(alpha = 0.85f),
                            start = Offset(0f, beamY),
                            end = Offset(w, beamY),
                            strokeWidth = 2f
                        )
                    }
                    for (i in 0 until 14) {
                        val seedX = ((i * 73 + 19) % 100) / 100f
                        val seedY = ((i * 41 + 7) % 100) / 100f
                        val yNorm = (seedY - particlePhase + 1f) % 1f
                        val xWobble = sin((particlePhase * 6.283f) + i) * 7f
                        drawCircle(
                            color = HoloNeonCyan.copy(alpha = 0.24f + (i % 3) * 0.12f),
                            radius = (1.5f + (i % 3) * 0.8f),
                            center = Offset((w * seedX + xWobble).coerceIn(6f, w - 6f), h * yNorm),
                            blendMode = BlendMode.Plus
                        )
                    }
                    val bLen = 18f
                    val pad = 8f
                    val stroke = 2.2f
                    val c = HoloNeonCyan.copy(alpha = 0.85f)
                    drawLine(c, Offset(pad, pad), Offset(pad + bLen, pad), stroke)
                    drawLine(c, Offset(pad, pad), Offset(pad, pad + bLen), stroke)
                    drawLine(c, Offset(w - pad, pad), Offset(w - pad - bLen, pad), stroke)
                    drawLine(c, Offset(w - pad, pad), Offset(w - pad, pad + bLen), stroke)
                    drawLine(c, Offset(pad, h - pad), Offset(pad + bLen, h - pad), stroke)
                    drawLine(c, Offset(pad, h - pad), Offset(pad, h - pad - bLen), stroke)
                    drawLine(c, Offset(w - pad, h - pad), Offset(w - pad - bLen, h - pad), stroke)
                    drawLine(c, Offset(w - pad, h - pad), Offset(w - pad, h - pad - bLen), stroke)
                }

                // Storyboard play/pause + counter overlay
                if (state.frames.size > 1) {
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Color(0xBB030E1C),
                            border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.5f))
                        ) {
                            Text(
                                text = "${activeFrameIndex + 1}/${state.frames.size}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = HoloNeonCyan,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                ),
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                        Surface(
                            shape = CircleShape,
                            color = Color(0xBB030E1C),
                            border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .size(26.dp)
                                .clickable { isPlayingStoryboard = !isPlayingStoryboard }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (isPlayingStoryboard) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = if (isPlayingStoryboard) "Pause storyboard" else "Play storyboard",
                                    tint = HoloNeonCyan,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                if (zoomScale != 1f || tiltRotX != 0f || tiltRotY != 0f) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = Color(0xBB030E1C),
                        border = BorderStroke(1.dp, JarvisGoldBright.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp)
                            .clickable {
                                zoomScale = 1f
                                panOffsetX = 0f
                                panOffsetY = 0f
                                tiltRotX = 0f
                                tiltRotY = 0f
                            }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Reset 3D view",
                                tint = JarvisGoldBright,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = "RESET",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = JarvisGoldBright,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnimatedFormulaWhiteboard(
    board: HoloFormulaBoard,
    onReplayExplanation: () -> Unit
) {
    var visibleCount by remember(board) { mutableIntStateOf(0) }
    LaunchedEffect(board) {
        visibleCount = 0
        for (i in 1..board.lines.size) {
            delay(280L)
            visibleCount = i
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = board.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        color = Color.White,
                        fontWeight = FontWeight.Bold
                    )
                )
                Text(
                    text = board.subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = HoloNeonCyan,
                        fontFamily = FontFamily.Monospace
                    )
                )
            }
            Surface(
                shape = CircleShape,
                color = HoloNeonCyan.copy(alpha = 0.16f),
                border = BorderStroke(1.dp, HoloNeonCyan),
                modifier = Modifier
                    .size(36.dp)
                    .clickable { onReplayExplanation() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.VolumeUp,
                        contentDescription = "Explain aloud in Bengali",
                        tint = HoloNeonCyan,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        Spacer(Modifier.height(2.dp))

        board.lines.forEachIndexed { index, line ->
            AnimatedVisibility(
                visible = index < visibleCount,
                enter = fadeIn(tween(340)) + slideInVertically(tween(340)) { it / 3 }
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0x99062438),
                    border = BorderStroke(
                        1.dp,
                        if (index == 0) HoloNeonCyan else HoloNeonCyan.copy(alpha = 0.45f)
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = line,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = if (index == 0) Color(0xFFFFFFFF) else Color(0xFFD6FAFF),
                            fontWeight = if (index == 0) FontWeight.Bold else FontWeight.Medium,
                            fontSize = if (index == 0) 15.sp else 13.5.sp,
                            lineHeight = 20.sp
                        ),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }

        if (board.explanationSpoken.isNotBlank() && visibleCount >= board.lines.size) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = JarvisGoldBright.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, JarvisGoldBright.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = board.explanationSpoken,
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = HudTextPrimary,
                        lineHeight = 18.sp
                    ),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun HoloCanvasEmptyStarter(
    onPickDemo: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Icon(
            imageVector = Icons.Default.AutoAwesome,
            contentDescription = null,
            tint = HoloNeonCyan,
            modifier = Modifier.size(34.dp)
        )
        Text(
            text = "HOLO-CANVAS READY",
            style = MaterialTheme.typography.labelLarge.copy(
                color = HoloNeonCyan,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold
            )
        )
        Text(
            text = "Ask for math formulas, 3D statues, or moving stories in Bengali or English:",
            style = MaterialTheme.typography.bodySmall.copy(color = HudTextSecondary)
        )
        val demos = listOf(
            "a^2 + b^2 এর সূত্র দেখাও",
            "একটা বাঘের মূর্তি দেখাও",
            "একটা বাঘ জঙ্গলের দিকে ছুটছে আর নদীতে জল খাচ্ছে"
        )
        demos.forEach { sample ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = HoloNeonCyan.copy(alpha = 0.1f),
                border = BorderStroke(1.dp, HoloNeonCyan.copy(alpha = 0.4f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPickDemo(sample) }
            ) {
                Text(
                    text = "✦  $sample",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = ArcCyanBright,
                        fontWeight = FontWeight.Medium
                    ),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun HoloArBackCameraPreview(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FILL_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }

    DisposableEffect(lifecycleOwner) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        val executor = ContextCompat.getMainExecutor(context)
        var providerRef: ProcessCameraProvider? = null
        cameraProviderFuture.addListener(
            {
                runCatching {
                    val provider = cameraProviderFuture.get()
                    providerRef = provider
                    val preview = Preview.Builder().build().also {
                        it.surfaceProvider = previewView.surfaceProvider
                    }
                    provider.unbindAll()
                    provider.bindToLifecycle(
                        lifecycleOwner,
                        CameraSelector.DEFAULT_BACK_CAMERA,
                        preview
                    )
                }
            },
            executor
        )
        onDispose {
            runCatching { providerRef?.unbindAll() }
        }
    }

    AndroidView(
        factory = { previewView },
        modifier = modifier
    )
}
