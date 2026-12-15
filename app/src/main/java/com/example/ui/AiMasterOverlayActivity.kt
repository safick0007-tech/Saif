package com.example.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.core.screencast.AiMasterAssistantBridge
import com.example.core.screencast.AiMasterCapturedContext
import com.example.core.screencast.AiMasterRequest
import com.example.core.screencast.AiMasterStandaloneRunner
import com.example.core.screencast.AiMasterUiState
import com.example.core.voice.JarvisWakeWordService
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudCrimsonAlert
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.MarkLviiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private const val OVERLAY_TAG = "AiMasterOverlay"
private const val MIC_SAMPLE_RATE = 16_000
private const val MIC_SILENCE_FINISH_MS = 700L
private const val MIC_NO_SPEECH_TIMEOUT_MS = 6_800L
private const val MIC_MAX_TURN_MS = 14_000L

/**
 * Google Gemini-Style Translucent Foreground **AI Master Assistant** Overlay Activity.
 *
 * Why this architecture works 100% reliably on Xiaomi / MIUI / HyperOS Android 14+:
 * 1. **100% Real Unobstructed Screen Vision**: Direct `AccessibilityService.takeScreenshot()`
 *    captures the underlying app (WhatsApp, YouTube, Facebook, Chrome, Home, etc.) BEFORE this
 *    sheet slides up — ZERO black screens, ZERO MediaProjection popups!
 * 2. **100% Top-Foreground Microphone Priority**: Because this is a real foreground Activity,
 *    MIUI/Android NEVER mutes or zeroes the microphone!
 * 3. **Zero Overlay Interference**: When Gemini returns UI actions (tap, type, scroll, open app),
 *    this Activity finishes cleanly BEFORE actions execute so the target app regains 100% focus!
 */
class AiMasterOverlayActivity : ComponentActivity() {

    companion object {
        const val EXTRA_TRIGGER_SOURCE = "ai_master_trigger_source"
        const val EXTRA_HAS_PRECAPTURE = "ai_master_has_precapture"
        const val EXTRA_DELAY_CAPTURE_MS = "ai_master_delay_capture_ms"
    }

    private var launchNonce by mutableStateOf(0)
    private var currentTriggerSource by mutableStateOf("ASSIST")
    private var hasPreCaptureExtra by mutableStateOf(false)
    private var delayCaptureMsExtra by mutableStateOf(0L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        readLaunchIntent(intent)

        setContent {
            MarkLviiTheme {
                AiMasterOverlayRoot(
                    launchNonce = launchNonce,
                    triggerSource = currentTriggerSource,
                    hasPreCapture = hasPreCaptureExtra,
                    delayCaptureMs = delayCaptureMsExtra,
                    onDismiss = { finishWithoutAnimation() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readLaunchIntent(intent)
        launchNonce++
    }

    private fun readLaunchIntent(inIntent: Intent?) {
        val action = inIntent?.action.orEmpty()
        currentTriggerSource = inIntent?.getStringExtra(EXTRA_TRIGGER_SOURCE)?.takeIf { it.isNotBlank() }
            ?: if (action == Intent.ACTION_ASSIST || action == "android.intent.action.VOICE_ASSIST") {
                "SYSTEM_ASSIST"
            } else {
                "APP_BUTTON"
            }
        hasPreCaptureExtra = inIntent?.getBooleanExtra(EXTRA_HAS_PRECAPTURE, false) ?: false
        delayCaptureMsExtra = inIntent?.getLongExtra(
            EXTRA_DELAY_CAPTURE_MS,
            if (currentTriggerSource == "QUICK_TILE") 340L else 0L
        ) ?: 0L
    }

    private fun finishWithoutAnimation() {
        AiMasterAssistantBridge.notifyOverlayClosed()
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    override fun onDestroy() {
        AiMasterAssistantBridge.notifyOverlayClosed()
        super.onDestroy()
    }
}

@Composable
private fun AiMasterOverlayRoot(
    launchNonce: Int,
    triggerSource: String,
    hasPreCapture: Boolean,
    delayCaptureMs: Long,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uiState by AiMasterAssistantBridge.state.collectAsStateWithLifecycle()

    var sheetVisible by remember { mutableStateOf(false) }
    var capturedCtx by remember { mutableStateOf<AiMasterCapturedContext?>(null) }
    var typedInput by remember { mutableStateOf("") }
    var micJob by remember { mutableStateOf<Job?>(null) }
    var speechDetectedInTurn by remember { mutableStateOf(false) }
    var liveMicLevel by remember { mutableFloatStateOf(0f) }
    var micPermissionMissing by remember { mutableStateOf(false) }

    val forceSendNowFlag = remember { AtomicBoolean(false) }

    fun stopMicCapture() {
        forceSendNowFlag.set(false)
        micJob?.cancel()
        micJob = null
        speechDetectedInTurn = false
        liveMicLevel = 0f
        AiMasterAssistantBridge.setListening(false, 0f)
    }

    fun dispatchRequest(transcript: String = "", audioPcm: ByteArray? = null) {
        stopMicCapture()
        val ctx = capturedCtx ?: AiMasterAssistantBridge.peekCapturedContext() ?: AiMasterCapturedContext(
            isAccessibilityReady = JarvisAccessibilityBridge.state.value.isServiceConnected,
            triggerSource = triggerSource
        )
        val req = AiMasterRequest(
            transcript = transcript.trim(),
            audioPcm16 = audioPcm,
            capturedContext = ctx
        )
        AiMasterAssistantBridge.submitRequest(req)
        // If MainActivity/JarvisViewModel is not running (cold start via Volume/Home/Tile),
        // run immediately via standalone application-scoped runner so AI Master NEVER hangs!
        if (!AiMasterAssistantBridge.isViewModelAttached()) {
            AiMasterStandaloneRunner.executeStandalone(context.applicationContext, req)
        }
    }

    fun startForegroundMicListening() {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            micPermissionMissing = true
            AiMasterAssistantBridge.setListening(false, 0f, "মাইকের অনুমতি প্রয়োজন")
            return
        }
        micPermissionMissing = false
        AiMasterAssistantBridge.requestStopSpeaking()
        AiMasterStandaloneRunner.stopSpeaking()
        stopMicCapture()
        forceSendNowFlag.set(false)

        micJob = scope.launch {
            JarvisWakeWordService.releaseMicrophoneSync(context.applicationContext)
            AiMasterAssistantBridge.setListening(true, 0.08f, "🎙️ শুনছি... সরাসরি বলুন")
            val recorded = captureForegroundSpeechPcm(
                forceSendFlag = forceSendNowFlag,
                onLevel = { lvl, heardSpeech ->
                    liveMicLevel = lvl
                    if (heardSpeech && !speechDetectedInTurn) {
                        speechDetectedInTurn = true
                        AiMasterAssistantBridge.setListening(true, lvl, "🎙️ কথা শুনছি... শেষ হলে পাঠান")
                    } else {
                        AiMasterAssistantBridge.setListening(true, lvl)
                    }
                }
            )
            liveMicLevel = 0f
            speechDetectedInTurn = false
            AiMasterAssistantBridge.setListening(false, 0f)

            if (!isActive) return@launch
            if (recorded != null && recorded.size >= 3_200) {
                dispatchRequest(audioPcm = recorded)
            } else {
                AiMasterAssistantBridge.updateState {
                    it.copy(
                        isListening = false,
                        liveStatusText = "মাইকে ট্যাপ করে বলুন অথবা নিচে লিখুন"
                    )
                }
            }
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        micPermissionMissing = !granted
        if (granted) {
            startForegroundMicListening()
        } else {
            AiMasterAssistantBridge.updateState {
                it.copy(liveStatusText = "মাইকের অনুমতি দেওয়া হয়নি—নিচে লিখে বলুন")
            }
        }
    }

    // Listen for dismiss signal (fired right BEFORE UI actions tap/type on the underlying app!)
    LaunchedEffect(Unit) {
        AiMasterAssistantBridge.overlayDismissSignal.collect {
            stopMicCapture()
            sheetVisible = false
            onDismiss()
        }
    }

    // On open (or re-trigger): capture unobstructed screenshot FIRST if needed, then slide up & auto-listen!
    LaunchedEffect(launchNonce) {
        stopMicCapture()
        sheetVisible = false
        AiMasterAssistantBridge.requestStopSpeaking()
        AiMasterStandaloneRunner.stopSpeaking()

        val ctx = if (hasPreCapture) {
            AiMasterAssistantBridge.peekCapturedContext(maxAgeMs = 10_000L)
                ?: JarvisAccessibilityBridge.captureFullAiMasterContext(triggerSource)
        } else {
            if (delayCaptureMs > 0L) {
                // Allow Quick Settings shade to finish collapsing before screenshot!
                delay(delayCaptureMs)
            } else {
                delay(80L)
            }
            JarvisAccessibilityBridge.captureFullAiMasterContext(triggerSource)
        }

        capturedCtx = ctx
        AiMasterAssistantBridge.notifyOverlayOpened(triggerSource)
        sheetVisible = true

        if (ctx.safetyShieldBlocked) {
            AiMasterAssistantBridge.updateState {
                it.copy(
                    liveStatusText = "🛡️ সেফটি শিল্ড: ব্যাংক/পাসওয়ার্ড স্ক্রিন সুরক্ষিত আছে"
                )
            }
        } else {
            delay(140L)
            val hasMic = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                startForegroundMicListening()
            } else {
                micPermissionMissing = true
                micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            stopMicCapture()
            AiMasterAssistantBridge.notifyOverlayClosed()
        }
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.BottomCenter
    ) {
        // Dimmed translucent backdrop (tapping outside dismisses cleanly)
        AnimatedVisibility(
            visible = sheetVisible,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(140))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x78020710))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        stopMicCapture()
                        AiMasterAssistantBridge.requestStopSpeaking()
                        AiMasterStandaloneRunner.stopSpeaking()
                        onDismiss()
                    }
            )
        }

        // Sleek Google Gemini-Style Bottom Sheet
        AnimatedVisibility(
            visible = sheetVisible,
            enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
            exit = slideOutVertically(tween(150)) { it } + fadeOut(tween(120))
        ) {
            AiMasterGeminiSheet(
                uiState = uiState,
                capturedCtx = capturedCtx,
                liveMicLevel = liveMicLevel,
                speechDetected = speechDetectedInTurn,
                typedInput = typedInput,
                micPermissionMissing = micPermissionMissing,
                onTypedInputChange = { typedInput = it },
                onSubmitTyped = {
                    val clean = typedInput.trim()
                    if (clean.isNotEmpty()) {
                        typedInput = ""
                        dispatchRequest(transcript = clean)
                    }
                },
                onQuickChipClick = { prompt ->
                    typedInput = ""
                    dispatchRequest(transcript = prompt)
                },
                onMicButtonClick = {
                    if (micPermissionMissing) {
                        micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    } else if (uiState.isListening) {
                        if (speechDetectedInTurn) {
                            // User tapped mic/send while speaking -> send immediately!
                            forceSendNowFlag.set(true)
                        } else {
                            stopMicCapture()
                        }
                    } else {
                        startForegroundMicListening()
                    }
                },
                onSendVoiceNowClick = {
                    forceSendNowFlag.set(true)
                },
                onStopSpeakingClick = {
                    AiMasterAssistantBridge.requestStopSpeaking()
                    AiMasterStandaloneRunner.stopSpeaking()
                },
                onOpenAccessibility = {
                    stopMicCapture()
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    }
                    onDismiss()
                },
                onCopyReply = { reply ->
                    runCatching {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        cm?.setPrimaryClip(ClipData.newPlainText("AI Master", reply))
                        Toast.makeText(context, "কপি করা হয়েছে", Toast.LENGTH_SHORT).show()
                    }
                },
                onClose = {
                    stopMicCapture()
                    AiMasterAssistantBridge.requestStopSpeaking()
                    AiMasterStandaloneRunner.stopSpeaking()
                    onDismiss()
                }
            )
        }
    }
}

@Composable
private fun AiMasterGeminiSheet(
    uiState: AiMasterUiState,
    capturedCtx: AiMasterCapturedContext?,
    liveMicLevel: Float,
    speechDetected: Boolean,
    typedInput: String,
    micPermissionMissing: Boolean,
    onTypedInputChange: (String) -> Unit,
    onSubmitTyped: () -> Unit,
    onQuickChipClick: (String) -> Unit,
    onMicButtonClick: () -> Unit,
    onSendVoiceNowClick: () -> Unit,
    onStopSpeakingClick: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onCopyReply: (String) -> Unit,
    onClose: () -> Unit
) {
    val infiniteTransition = rememberInfiniteTransition(label = "gemini_glow")
    val glowShift by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "glow_shift"
    )
    val wavePhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (Math.PI * 2.0).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(900, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    val topGlowBrush = Brush.linearGradient(
        colors = listOf(ArcCyan, HudEmerald, JarvisGoldBright, ArcCyanBright, ArcCyan),
        start = Offset(glowShift * 600f - 300f, 0f),
        end = Offset(glowShift * 600f + 500f, 0f)
    )

    val isA11yReady = capturedCtx?.isAccessibilityReady
        ?: JarvisAccessibilityBridge.state.value.isServiceConnected
    val hasShot = capturedCtx?.hasScreenshot == true || uiState.hasScreenshot
    val shieldBlocked = capturedCtx?.safetyShieldBlocked == true || uiState.safetyShieldBlocked

    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = Color(0xF607111F),
        border = BorderStroke(1.2.dp, ArcCyan.copy(alpha = 0.55f)),
        shadowElevation = 24.dp,
        modifier = Modifier
            .fillMaxWidth()
            .widthIn(max = 600.dp)
            .imePadding()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* absorb clicks inside sheet */ }
            .testTag("ai_master_gemini_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // Signature glowing Gemini-Stark top light ribbon
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .background(topGlowBrush)
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Header Row: AI Master Badge + Live Vision Status Pill + Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    Brush.radialGradient(
                                        listOf(ArcCyan.copy(alpha = 0.35f), HudPanelDark)
                                    )
                                ),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = "AI Master",
                                tint = ArcCyanBright,
                                modifier = Modifier.size(19.dp)
                            )
                        }

                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "AI MASTER",
                                    style = MaterialTheme.typography.titleSmall.copy(
                                        color = HudTextPrimary,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 1.sp
                                    )
                                )
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = when {
                                        shieldBlocked -> JarvisGold.copy(alpha = 0.2f)
                                        hasShot -> HudEmerald.copy(alpha = 0.18f)
                                        !isA11yReady -> JarvisGold.copy(alpha = 0.2f)
                                        else -> ArcCyan.copy(alpha = 0.16f)
                                    },
                                    border = BorderStroke(
                                        1.dp,
                                        when {
                                            shieldBlocked -> JarvisGold
                                            hasShot -> HudEmerald.copy(alpha = 0.8f)
                                            !isA11yReady -> JarvisGold
                                            else -> ArcCyan.copy(alpha = 0.65f)
                                        }
                                    ),
                                    modifier = if (!isA11yReady) {
                                        Modifier.clickable { onOpenAccessibility() }
                                    } else Modifier
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        if (shieldBlocked) {
                                            Icon(
                                                imageVector = Icons.Default.Shield,
                                                contentDescription = null,
                                                tint = JarvisGoldBright,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                        }
                                        Text(
                                            text = when {
                                                shieldBlocked -> "সেফটি শিল্ড"
                                                hasShot -> "স্ক্রিন দেখা যাচ্ছে ✓"
                                                !isA11yReady -> "Accessibility চালু করুন"
                                                else -> "ভয়েস প্রস্তুত"
                                            },
                                            style = MaterialTheme.typography.labelSmall.copy(
                                                color = when {
                                                    shieldBlocked -> JarvisGoldBright
                                                    hasShot -> HudEmerald
                                                    !isA11yReady -> JarvisGoldBright
                                                    else -> ArcCyanBright
                                                },
                                                fontWeight = FontWeight.Bold
                                            ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Text(
                                text = uiState.liveStatusText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = if (uiState.isListening) HudEmerald else HudTextSecondary
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    IconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("ai_master_overlay_close")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "AI Master বন্ধ করুন",
                            tint = HudTextSecondary
                        )
                    }
                }

                // Dynamic Center Stage: Listening Wave / Thinking / Bengali Answer Card
                when {
                    uiState.isThinking || uiState.isExecutingAction -> {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = HudPanelDark,
                            border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = ArcCyanBright,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(24.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (uiState.isExecutingAction) {
                                            uiState.liveStatusText
                                        } else if (hasShot) {
                                            "AI Master আপনার স্ক্রিন ও কথা বিশ্লেষণ করছে..."
                                        } else {
                                            "AI Master আপনার কথা বিশ্লেষণ করছে..."
                                        },
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = ArcCyanBright,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    )
                                    if (uiState.lastUserSpeech.isNotBlank()) {
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            text = "আপনি: ${uiState.lastUserSpeech}",
                                            style = MaterialTheme.typography.labelSmall.copy(color = HudTextSecondary),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }

                    uiState.lastJarvisReply.isNotBlank() && !uiState.isListening -> {
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = HudPanelDark,
                            border = BorderStroke(
                                1.dp,
                                if (uiState.isJarvisSpeaking) HudEmerald.copy(alpha = 0.8f)
                                else HudBorderCyan.copy(alpha = 0.5f)
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (uiState.lastUserSpeech.isNotBlank()) {
                                    Text(
                                        text = "আপনি: ${uiState.lastUserSpeech}",
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            color = ArcCyanBright,
                                            fontWeight = FontWeight.SemiBold
                                        ),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(max = 170.dp)
                                        .verticalScroll(rememberScrollState())
                                ) {
                                    Text(
                                        text = uiState.lastJarvisReply,
                                        style = MaterialTheme.typography.bodyMedium.copy(
                                            color = HudTextPrimary,
                                            lineHeight = 22.sp
                                        )
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (uiState.isJarvisSpeaking) {
                                        OutlinedButton(
                                            onClick = onStopSpeakingClick,
                                            border = BorderStroke(1.dp, JarvisGold),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                            modifier = Modifier
                                                .heightIn(min = 48.dp)
                                                .testTag("ai_master_stop_speak_btn")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Stop,
                                                contentDescription = "থামান",
                                                tint = JarvisGoldBright,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Text("থামান", color = JarvisGoldBright, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { onCopyReply(uiState.lastJarvisReply) },
                                        border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.6f)),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("ai_master_copy_reply_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "কপি করুন",
                                            tint = ArcCyanBright,
                                            modifier = Modifier.size(15.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("কপি", color = ArcCyanBright, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(Modifier.weight(1f))
                                    Button(
                                        onClick = onMicButtonClick,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = ArcCyan,
                                            contentColor = HudDeepSpace
                                        ),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("ai_master_followup_mic_btn")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Mic,
                                            contentDescription = "আবার বলুন",
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("আবার বলুন", fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }

                    uiState.isListening -> {
                        // Sleek Gemini Live Foreground Soundwave Bar + Instant "পাঠান" Button
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = HudEmerald.copy(alpha = 0.09f),
                            border = BorderStroke(1.dp, HudEmerald.copy(alpha = 0.55f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    for (i in 0 until 9) {
                                        val wave = abs(sin(wavePhase + i * 0.65f))
                                        val energy = (0.22f + liveMicLevel * 0.95f * (0.45f + 0.55f * wave))
                                            .coerceIn(0.18f, 1f)
                                        Box(
                                            modifier = Modifier
                                                .width(4.dp)
                                                .height((32.dp * energy).coerceAtLeast(6.dp))
                                                .clip(RoundedCornerShape(999.dp))
                                                .background(
                                                    if (speechDetected) HudEmerald else ArcCyanBright
                                                )
                                        )
                                    }
                                }

                                Spacer(Modifier.width(12.dp))
                                Text(
                                    text = if (speechDetected) "শুনছি... শেষ হলে বলুন" else "কথা বলুন...",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        color = HudTextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )

                                if (speechDetected) {
                                    Button(
                                        onClick = onSendVoiceNowClick,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = HudEmerald,
                                            contentColor = HudDeepSpace
                                        ),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .testTag("ai_master_send_voice_now_btn")
                                    ) {
                                        Text("পাঠান", fontWeight = FontWeight.ExtraBold)
                                    }
                                }
                            }
                        }
                    }

                    uiState.errorMessage != null -> {
                        Text(
                            text = uiState.errorMessage,
                            style = MaterialTheme.typography.bodySmall.copy(color = HudCrimsonAlert)
                        )
                    }
                }

                // 4 One-Tap Bengali Quick Action Chips
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val quickChips = listOf(
                        "স্ক্রিনে কী আছে?" to "এই স্ক্রিনে কী দেখছো সংক্ষেপে বাংলায় বলো",
                        "আইডিয়া দাও" to "এই স্ক্রিনটা দেখে আমার জন্য দারুণ একটা আইডিয়া দাও",
                        "পড়ে শোনাও" to "এই স্ক্রিনে যা লেখা আছে সহজ বাংলায় পড়ে শোনাও",
                        "রিপ্লাই লেখো" to "এই স্ক্রিনের মেসেজের জন্য সুন্দর একটা বাংলা উত্তর লিখে দাও"
                    )
                    quickChips.forEachIndexed { idx, (label, prompt) ->
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = HudPanelDark,
                            border = BorderStroke(1.dp, ArcCyan.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .heightIn(min = 42.dp)
                                .clickable(enabled = !uiState.isThinking && !uiState.isExecutingAction) {
                                    onQuickChipClick(prompt)
                                }
                                .testTag("ai_master_quick_chip_$idx")
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = ArcCyanBright,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            }
                        }
                    }
                }

                // Bottom Input Bar: Text Field + Glowing Mic / Send
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = typedInput,
                        onValueChange = onTypedInputChange,
                        placeholder = {
                            Text(
                                text = "বলুন অথবা লিখুন...",
                                style = MaterialTheme.typography.bodyMedium.copy(color = HudTextSecondary)
                            )
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(24.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ArcCyan,
                            unfocusedBorderColor = HudBorderCyan.copy(alpha = 0.55f),
                            focusedContainerColor = HudPanelDark,
                            unfocusedContainerColor = HudPanelDark,
                            focusedTextColor = HudTextPrimary,
                            unfocusedTextColor = HudTextPrimary,
                            cursorColor = ArcCyanBright
                        ),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { onSubmitTyped() }),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("ai_master_text_input")
                    )

                    if (typedInput.isNotBlank()) {
                        Surface(
                            shape = CircleShape,
                            color = ArcCyan,
                            modifier = Modifier
                                .size(50.dp)
                                .clickable { onSubmitTyped() }
                                .testTag("ai_master_text_send_btn")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.Send,
                                    contentDescription = "পাঠান",
                                    tint = HudDeepSpace,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    } else {
                        Surface(
                            shape = CircleShape,
                            color = when {
                                uiState.isListening -> HudEmerald
                                micPermissionMissing -> JarvisGold
                                else -> ArcCyan
                            },
                            modifier = Modifier
                                .size(50.dp)
                                .clickable(enabled = !uiState.isThinking && !uiState.isExecutingAction) {
                                    onMicButtonClick()
                                }
                                .testTag("ai_master_mic_orb_btn")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = if (uiState.isListening && speechDetected) {
                                        Icons.AutoMirrored.Filled.Send
                                    } else if (uiState.isJarvisSpeaking) {
                                        Icons.Default.VolumeUp
                                    } else {
                                        Icons.Default.Mic
                                    },
                                    contentDescription = if (uiState.isListening) "কথা পাঠান" else "মাইক চালু করুন",
                                    tint = HudDeepSpace,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Top-foreground `AudioRecord` speech capture.
 * Runs exclusively inside `AiMasterOverlayActivity` so MIUI / HyperOS / Android 14+ NEVER mutes
 * or zeroes the microphone!
 */
@SuppressLint("MissingPermission")
private suspend fun captureForegroundSpeechPcm(
    forceSendFlag: AtomicBoolean,
    onLevel: (level: Float, speechDetected: Boolean) -> Unit
): ByteArray? = withContext(Dispatchers.IO) {
    val minBuf = AudioRecord.getMinBufferSize(
        MIC_SAMPLE_RATE,
        AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT
    ).coerceAtLeast(3200)
    val bufferSize = max(minBuf * 2, 6400)

    val candidates = intArrayOf(
        MediaRecorder.AudioSource.MIC,
        MediaRecorder.AudioSource.VOICE_RECOGNITION
    )
    var recorder: AudioRecord? = null
    for (src in candidates) {
        val candidate = runCatching {
            AudioRecord(
                src,
                MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
        }.getOrNull()
        if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
            val started = runCatching { candidate.startRecording(); true }.getOrDefault(false)
            if (started) {
                recorder = candidate
                break
            } else {
                runCatching { candidate.release() }
            }
        } else {
            runCatching { candidate?.release() }
        }
    }

    val activeRecorder = recorder ?: run {
        Log.w(OVERLAY_TAG, "Could not initialize foreground AudioRecord")
        return@withContext null
    }

    val chunkShorts = ShortArray(640) // 40ms frames @ 16kHz
    val preRoll = ArrayDeque<ByteArray>(10)
    val pcmOut = ByteArrayOutputStream(96_000)

    var prevRaw = 0f
    var prevHp = 0f
    val hpAlpha = 0.968f

    var noiseFloor = 140.0
    var speechStarted = false
    var speechStartedAtMs = 0L
    var lastVoiceAtMs = 0L
    var consecutiveVoiceFrames = 0
    val listenStartedAtMs = System.currentTimeMillis()

    try {
        while (isActive) {
            val read = activeRecorder.read(chunkShorts, 0, chunkShorts.size)
            if (read <= 0) {
                delay(15L)
                continue
            }

            val bytes = ByteArray(read * 2)
            var sumSq = 0.0
            for (i in 0 until read) {
                val x = chunkShorts[i].toFloat()
                val hp = hpAlpha * (prevHp + x - prevRaw)
                prevRaw = x
                prevHp = hp
                val clamped = hp.toInt().coerceIn(-32768, 32767)
                sumSq += clamped.toDouble() * clamped.toDouble()
                bytes[i * 2] = (clamped and 0xFF).toByte()
                bytes[i * 2 + 1] = ((clamped ushr 8) and 0xFF).toByte()
            }
            val rms = sqrt(sumSq / read.coerceAtLeast(1))
            val now = System.currentTimeMillis()
            val elapsed = now - listenStartedAtMs

            val normLevel = ((rms - 40.0) / 1400.0).toFloat().coerceIn(0.06f, 1f)

            if (!speechStarted) {
                if (preRoll.size >= 8) preRoll.removeFirst()
                preRoll.addLast(bytes)

                // Calibrate ambient noise during first 220ms
                if (elapsed < 220L) {
                    noiseFloor = noiseFloor * 0.75 + rms * 0.25
                    withContext(Dispatchers.Main) { onLevel(normLevel * 0.35f, false) }
                    continue
                }

                val threshold = max(170.0, min(noiseFloor * 2.15, 950.0))
                if (rms >= threshold) {
                    consecutiveVoiceFrames++
                    if (consecutiveVoiceFrames >= 2) {
                        speechStarted = true
                        speechStartedAtMs = now
                        lastVoiceAtMs = now
                        while (preRoll.isNotEmpty()) {
                            pcmOut.write(preRoll.removeFirst())
                        }
                        withContext(Dispatchers.Main) { onLevel(normLevel, true) }
                    }
                } else {
                    consecutiveVoiceFrames = 0
                    noiseFloor = noiseFloor * 0.94 + rms * 0.06
                    withContext(Dispatchers.Main) { onLevel(normLevel * 0.45f, false) }
                    if (elapsed >= MIC_NO_SPEECH_TIMEOUT_MS) {
                        return@withContext null
                    }
                }
            } else {
                pcmOut.write(bytes)
                val keepThreshold = max(125.0, noiseFloor * 1.55)
                if (rms >= keepThreshold) {
                    lastVoiceAtMs = now
                }
                withContext(Dispatchers.Main) { onLevel(normLevel, true) }

                val silenceFor = now - lastVoiceAtMs
                val turnDur = now - speechStartedAtMs
                if (forceSendFlag.getAndSet(false) ||
                    (silenceFor >= MIC_SILENCE_FINISH_MS && turnDur >= 420L) ||
                    turnDur >= MIC_MAX_TURN_MS
                ) {
                    break
                }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (t: Throwable) {
        Log.w(OVERLAY_TAG, "Foreground mic loop stopped: ${t.message}")
    } finally {
        runCatching { activeRecorder.stop() }
        runCatching { activeRecorder.release() }
    }

    val finalBytes = pcmOut.toByteArray()
    if (speechStarted && finalBytes.size >= 3_200) finalBytes else null
}
