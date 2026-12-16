package com.example.core.screencast

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs

private const val OVERLAY_TAG = "GeminiLiveOverlay"

/**
 * Google Gemini Live Screen-Sharing Cast Overlay running via `TYPE_ACCESSIBILITY_OVERLAY`
 * inside `JarvisAccessibilityService` (ZERO extra SYSTEM_ALERT_WINDOW dialog required).
 *
 * Mirrors both states from the user's Gemini Live design:
 * 1. **Collapsed Mode**: Draggable & tappable top-right glowing white-blue orb that bursts into
 *    multi-color swirling Gemini aurora colors whenever the user speaks, paired with a top
 *    dark translucent Bengali reply/status bubble that fades cleanly after ~5.5s.
 * 2. **Expanded Mode**: Bottom 5-button frosted control dock (`+`, `Screen Share`, living multi-color
 *    `Gemini Pill`, `Mic`, `X`), frosted light live Bengali caption card, and top-right `[CC]` &
 *    `[Speaker]` quick circular toggles.
 */
class GeminiLiveFloatingOverlay(private val context: Context) {

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val density = context.resources.displayMetrics.density

    private var collectJob: Job? = null
    private var pausedByConfirmationGate: Boolean = false
    private var plusMenuVisible: Boolean = false

    // Collapsed windows
    private var orbWindowView: FrameLayout? = null
    private var orbWindowParams: WindowManager.LayoutParams? = null
    private var collapsedOrbView: GeminiGlowingOrbView? = null

    private var topBubbleWindowView: LinearLayout? = null
    private var topBubbleTextView: TextView? = null
    private var lastShownBubbleKey: String = ""
    private var bubbleDismissToken: Long = 0L

    // Expanded windows
    private var topQuickWindowView: LinearLayout? = null
    private var captionsGlyph: GeminiOverlayGlyphView? = null
    private var captionsBtnContainer: FrameLayout? = null
    private var speakerGlyph: GeminiOverlayGlyphView? = null
    private var speakerBtnContainer: FrameLayout? = null

    private var bottomDockWindowView: LinearLayout? = null
    private var plusQuickMenuCard: LinearLayout? = null
    private var lightCaptionCard: LinearLayout? = null
    private var lightCaptionTextView: TextView? = null
    private var shareBtnContainer: FrameLayout? = null
    private var shareGlyph: GeminiOverlayGlyphView? = null
    private var pillOrbView: GeminiGlowingOrbView? = null
    private var micBtnContainer: FrameLayout? = null
    private var micGlyph: GeminiOverlayGlyphView? = null

    private var currentState: AiMasterUiState = AiMasterUiState()
    private var lastRenderedCaptionsEnabled: Boolean? = null
    private var lastRenderedSpeakerMuted: Boolean? = null
    private var lastRenderedScreenSharing: Boolean? = null
    private var lastRenderedMicMuted: Boolean? = null
    private var lastRenderedCaptionText: String? = null

    fun startObserving() {
        if (collectJob != null) return
        collectJob = scope.launch {
            AiMasterAssistantBridge.state.collect { state ->
                applyStateOnMain(state)
            }
        }
    }

    fun setPausedForConfirmationGate(paused: Boolean) {
        mainHandler.post {
            pausedByConfirmationGate = paused
            if (paused) {
                removeAllWindowsInternal()
            } else if (currentState.isLiveActive || currentState.isConnecting) {
                applyStateOnMain(currentState)
            }
        }
    }

    fun destroy() {
        collectJob?.cancel()
        collectJob = null
        mainHandler.post { removeAllWindowsInternal() }
        scope.cancel()
    }

    private fun dp(value: Int): Int = (value * density).toInt()
    private fun dpF(value: Float): Float = value * density

    private fun screenWidthPx(): Int = context.resources.displayMetrics.widthPixels.coerceAtLeast(360)
    private fun screenHeightPx(): Int = context.resources.displayMetrics.heightPixels.coerceAtLeast(640)

    private fun statusBarInsetPx(): Int {
        val winMgr = wm
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && winMgr != null) {
            val top = runCatching {
                winMgr.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top
            }.getOrDefault(0)
            if (top > 0) return top
        }
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else dp(28)
    }

    private fun navBarBottomInsetPx(): Int {
        val winMgr = wm
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && winMgr != null) {
            val bot = runCatching {
                winMgr.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom
            }.getOrDefault(0)
            if (bot > 0) return bot
        }
        val id = context.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else dp(20)
    }

    private fun applyStateOnMain(state: AiMasterUiState) {
        currentState = state
        if (pausedByConfirmationGate || (!state.isLiveActive && !state.isConnecting)) {
            removeAllWindowsInternal()
            return
        }

        if (state.isOverlayExpanded) {
            removeCollapsedWindows()
            ensureExpandedWindows()
            updateExpandedWindows(state)
        } else {
            removeExpandedWindows()
            ensureCollapsedWindows()
            updateCollapsedWindows(state)
        }
    }

    // -------------------------------------------------------------------------
    // MODE 1: COLLAPSED FLOATING ORB + TOP DARK TRANSLUCENT BUBBLE
    // -------------------------------------------------------------------------

    @SuppressLint("ClickableViewAccessibility")
    private fun ensureCollapsedWindows() {
        val windowManager = wm ?: return
        if (orbWindowView == null) {
            val orbSize = dp(64)
            val orbView = GeminiGlowingOrbView(context, isPillShape = false)
            val container = FrameLayout(context).apply {
                contentDescription = "Live with JARVIS Floating Orb"
                addView(orbView, FrameLayout.LayoutParams(orbSize, orbSize))
            }

            val topMargin = statusBarInsetPx() + dp(10)
            val startX = (screenWidthPx() - orbSize - dp(12)).coerceAtLeast(0)
            val params = WindowManager.LayoutParams(
                orbSize,
                orbSize,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = startX
                y = topMargin
            }

            // Draggable with edge snap + clean tap-to-expand distinction
            var downRawX = 0f
            var downRawY = 0f
            var startParamX = 0
            var startParamY = 0
            var isDragging = false
            val touchSlopPx = dp(8)

            container.setOnTouchListener { _, ev ->
                val lp = orbWindowParams ?: return@setOnTouchListener false
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startParamX = lp.x
                        startParamY = lp.y
                        isDragging = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = (ev.rawX - downRawX).toInt()
                        val dy = (ev.rawY - downRawY).toInt()
                        if (!isDragging && (abs(dx) > touchSlopPx || abs(dy) > touchSlopPx)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            val maxX = (screenWidthPx() - orbSize).coerceAtLeast(0)
                            val maxY = (screenHeightPx() - navBarBottomInsetPx() - orbSize - dp(12)).coerceAtLeast(0)
                            lp.x = (startParamX + dx).coerceIn(0, maxX)
                            lp.y = (startParamY + dy).coerceIn(statusBarInsetPx(), maxY)
                            runCatching { windowManager.updateViewLayout(container, lp) }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (isDragging) {
                            val midX = screenWidthPx() / 2
                            val snapX = if (lp.x + orbSize / 2 >= midX) {
                                (screenWidthPx() - orbSize - dp(12)).coerceAtLeast(0)
                            } else {
                                dp(12)
                            }
                            lp.x = snapX
                            runCatching { windowManager.updateViewLayout(container, lp) }
                        } else {
                            // Tapping the orb opens the full Bottom Control Dock + Live Captions!
                            plusMenuVisible = false
                            AiMasterAssistantBridge.setOverlayExpanded(true)
                        }
                        true
                    }
                    else -> false
                }
            }

            runCatching {
                windowManager.addView(container, params)
                orbWindowView = container
                orbWindowParams = params
                collapsedOrbView = orbView
            }.onFailure {
                Log.w(OVERLAY_TAG, "Failed adding collapsed orb overlay: ${it.message}")
            }
        }
    }

    private fun updateCollapsedWindows(state: AiMasterUiState) {
        collapsedOrbView?.updateLiveVisualState(
            voice = state.voiceLevel,
            micMuted = state.isMicMuted,
            jarvisSpeaking = state.isJarvisSpeaking,
            executing = state.isExecutingAction,
            safetyShield = state.safetyShieldPaused
        )

        val candidateText = when {
            !state.isCaptionsEnabled -> ""
            state.safetyShieldPaused -> "🛡️ সেফটি শিল্ড চালু — প্রাইভেট স্ক্রিন সুরক্ষিত।"
            state.lastJarvisReply.isNotBlank() -> state.lastJarvisReply
            state.isConnecting -> "Live with JARVIS সংযুক্ত হচ্ছে..."
            else -> ""
        }.trim()

        if (candidateText.isBlank()) {
            removeTopBubbleWindow()
            return
        }

        val changed = candidateText != lastShownBubbleKey
        if (changed || (topBubbleWindowView == null && (state.isJarvisSpeaking || state.safetyShieldPaused))) {
            lastShownBubbleKey = candidateText
            showOrUpdateTopDarkBubble(candidateText, sticky = state.isJarvisSpeaking || state.safetyShieldPaused)
        } else if (state.isJarvisSpeaking && topBubbleWindowView != null) {
            // Keep bubble alive while JARVIS continues speaking
            bubbleDismissToken++
            scheduleTopBubbleAutoHide(bubbleDismissToken)
        }
    }

    private fun showOrUpdateTopDarkBubble(text: String, sticky: Boolean) {
        val windowManager = wm ?: return
        if (topBubbleWindowView == null) {
            val tv = TextView(context).apply {
                setTextColor(Color.parseColor("#F5F8FD"))
                textSize = 15f
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dpF(2f), 1.1f)
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#D6171B22"))
                    cornerRadius = dpF(22f)
                    setStroke(dp(1), Color.argb(40, 255, 255, 255))
                }
                elevation = dpF(8f)
                addView(tv)
                setOnClickListener {
                    // Tapping the dark bubble opens full controls
                    AiMasterAssistantBridge.setOverlayExpanded(true)
                }
            }

            val wrapper = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(16), 0, dp(16), 0)
                addView(
                    card,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = statusBarInsetPx() + dp(80)
            }

            runCatching {
                windowManager.addView(wrapper, params)
                topBubbleWindowView = wrapper
                topBubbleTextView = tv
            }.onFailure {
                Log.w(OVERLAY_TAG, "Failed adding top bubble overlay: ${it.message}")
            }
        }
        topBubbleTextView?.text = text
        bubbleDismissToken++
        val token = bubbleDismissToken
        if (!sticky) {
            scheduleTopBubbleAutoHide(token)
        }
    }

    private fun scheduleTopBubbleAutoHide(token: Long) {
        mainHandler.postDelayed({
            if (bubbleDismissToken == token && !currentState.isJarvisSpeaking && !currentState.safetyShieldPaused) {
                removeTopBubbleWindow()
            }
        }, 5_500L)
    }

    private fun removeTopBubbleWindow() {
        val v = topBubbleWindowView ?: return
        topBubbleWindowView = null
        topBubbleTextView = null
        runCatching { wm?.removeViewImmediate(v) }
    }

    private fun removeCollapsedWindows() {
        orbWindowView?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
        orbWindowView = null
        orbWindowParams = null
        collapsedOrbView = null
        removeTopBubbleWindow()
    }

    // -------------------------------------------------------------------------
    // MODE 2: EXPANDED CONTROL DOCK + FROSTED CAPTION CARD + TOP-RIGHT MINI TOOLS
    // -------------------------------------------------------------------------

    private fun buildCircleButton(
        glyph: GeminiOverlayGlyphView,
        sizeDp: Int = 48,
        bgColor: Int = Color.parseColor("#F5FFFFFF"),
        contentDesc: String,
        onClick: () -> Unit
    ): FrameLayout {
        val btnPx = dp(sizeDp)
        val iconPx = dp(24)
        return FrameLayout(context).apply {
            contentDescription = contentDesc
            isClickable = true
            isFocusable = true
            background = createPillRippleDrawable(bgColor, btnPx * 0.5f)
            elevation = dpF(5f)
            val iconLp = FrameLayout.LayoutParams(iconPx, iconPx).apply {
                gravity = Gravity.CENTER
            }
            addView(glyph, iconLp)
            setOnClickListener { onClick() }
        }
    }

    private fun createPillRippleDrawable(fillColor: Int, radiusPx: Float): RippleDrawable {
        val shape = GradientDrawable().apply {
            setColor(fillColor)
            cornerRadius = radiusPx
            setStroke(dp(1), Color.argb(28, 15, 23, 42))
        }
        return RippleDrawable(
            ColorStateList.valueOf(Color.argb(44, 66, 133, 244)),
            shape,
            shape
        )
    }

    private fun ensureExpandedWindows() {
        val windowManager = wm ?: return

        // 1) Top-Right Quick Actions ([Captions] + [Speaker])
        if (topQuickWindowView == null) {
            val ccGlyph = GeminiOverlayGlyphView(context, GeminiOverlayGlyphView.GlyphType.CAPTIONS)
            val ccBtn = buildCircleButton(
                glyph = ccGlyph,
                sizeDp = 48,
                contentDesc = "Toggle live captions"
            ) {
                AiMasterAssistantBridge.toggleCaptions()
            }

            val spGlyph = GeminiOverlayGlyphView(context, GeminiOverlayGlyphView.GlyphType.SPEAKER_ON)
            val spBtn = buildCircleButton(
                glyph = spGlyph,
                sizeDp = 48,
                contentDesc = "Toggle JARVIS speaker mute"
            ) {
                LiveWithJarvisService.toggleSpeakerMute(context)
            }

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(ccBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(10) })
                addView(spBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.END
                x = dp(12)
                y = statusBarInsetPx() + dp(8)
            }

            runCatching {
                windowManager.addView(row, params)
                topQuickWindowView = row
                captionsGlyph = ccGlyph
                captionsBtnContainer = ccBtn
                speakerGlyph = spGlyph
                speakerBtnContainer = spBtn
            }.onFailure {
                Log.w(OVERLAY_TAG, "Failed adding top quick actions: ${it.message}")
            }
        }

        // 2) Bottom Dock (Quick '+' Menu + Light Frosted Caption Card + 5-Button Control Dock)
        if (bottomDockWindowView == null) {
            val plusMenu = buildPlusQuickMenuCard()
            val captionTv = TextView(context).apply {
                setTextColor(Color.parseColor("#1B1F26"))
                textSize = 15.5f
                maxLines = 4
                ellipsize = TextUtils.TruncateAt.END
                setLineSpacing(dpF(2.5f), 1.12f)
            }
            val captionCard = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(14), dp(18), dp(14))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#ECF2F6FC"))
                    cornerRadius = dpF(22f)
                    setStroke(dp(1), Color.argb(65, 255, 255, 255))
                }
                elevation = dpF(8f)
                visibility = View.GONE
                addView(captionTv)
            }

            // 5-button Bottom Dock Row
            val plusBtn = buildCircleButton(
                glyph = GeminiOverlayGlyphView(context, GeminiOverlayGlyphView.GlyphType.PLUS),
                sizeDp = 48,
                contentDesc = "More live options"
            ) {
                plusMenuVisible = !plusMenuVisible
                plusQuickMenuCard?.visibility = if (plusMenuVisible) View.VISIBLE else View.GONE
            }

            val shGlyph = GeminiOverlayGlyphView(context, GeminiOverlayGlyphView.GlyphType.SCREEN_SHARE)
            val shBtn = FrameLayout(context).apply {
                contentDescription = "Toggle screen sharing"
                isClickable = true
                isFocusable = true
                background = createPillRippleDrawable(Color.parseColor("#D8E4FA"), dpF(24f))
                elevation = dpF(5f)
                val iconLp = FrameLayout.LayoutParams(dp(24), dp(24)).apply { gravity = Gravity.CENTER }
                addView(shGlyph, iconLp)
                setOnClickListener {
                    LiveWithJarvisService.toggleScreenSharing(context)
                }
            }

            val centerPill = GeminiGlowingOrbView(context, isPillShape = true)
            val centerPillWrapper = FrameLayout(context).apply {
                contentDescription = "Minimize Live controls to floating orb"
                isClickable = true
                isFocusable = true
                addView(
                    centerPill,
                    FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                )
                setOnClickListener {
                    plusMenuVisible = false
                    AiMasterAssistantBridge.setOverlayExpanded(false)
                }
            }

            val mGlyph = GeminiOverlayGlyphView(context, GeminiOverlayGlyphView.GlyphType.MIC_ON)
            val mBtn = buildCircleButton(
                glyph = mGlyph,
                sizeDp = 48,
                contentDesc = "Toggle microphone mute"
            ) {
                LiveWithJarvisService.toggleMute(context)
            }

            val closeBtn = buildCircleButton(
                glyph = GeminiOverlayGlyphView(context, GeminiOverlayGlyphView.GlyphType.CLOSE_X),
                sizeDp = 48,
                contentDesc = "End Live with JARVIS"
            ) {
                plusMenuVisible = false
                LiveWithJarvisService.stop(context)
            }

            val dockRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(4))
                // Match Screenshot 2 spaced clean dock
                addView(plusBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(8) })
                addView(shBtn, LinearLayout.LayoutParams(dp(56), dp(48)).apply { marginEnd = dp(10) })
                addView(
                    centerPillWrapper,
                    LinearLayout.LayoutParams(0, dp(54), 1f).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                    }
                )
                addView(mBtn, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(10); marginEnd = dp(8) })
                addView(closeBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
            }

            val rootCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(12), dp(4), dp(12), dp(4))
                addView(
                    plusMenu,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        gravity = Gravity.START
                        marginStart = dp(8)
                        bottomMargin = dp(8)
                    }
                )
                addView(
                    captionCard,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        marginStart = dp(4)
                        marginEnd = dp(4)
                        bottomMargin = dp(10)
                    }
                )
                addView(
                    dockRow,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                )
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = navBarBottomInsetPx() + dp(10)
            }

            runCatching {
                windowManager.addView(rootCol, params)
                bottomDockWindowView = rootCol
                plusQuickMenuCard = plusMenu
                lightCaptionCard = captionCard
                lightCaptionTextView = captionTv
                shareBtnContainer = shBtn
                shareGlyph = shGlyph
                pillOrbView = centerPill
                micBtnContainer = mBtn
                micGlyph = mGlyph
            }.onFailure {
                Log.w(OVERLAY_TAG, "Failed adding bottom dock overlay: ${it.message}")
            }
        }
    }

    private fun buildPlusQuickMenuCard(): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5FFFFFF"))
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(30, 15, 23, 42))
            }
            elevation = dpF(8f)
            visibility = View.GONE
        }

        fun makeActionRow(label: String, onTap: () -> Unit): TextView = TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#1B1F26"))
            textSize = 14f
            setPadding(dp(14), dp(12), dp(16), dp(12))
            minHeight = dp(48)
            gravity = Gravity.CENTER_VERTICAL
            background = createPillRippleDrawable(Color.TRANSPARENT, dpF(12f))
            setOnClickListener {
                plusMenuVisible = false
                card.visibility = View.GONE
                onTap()
            }
        }

        card.addView(
            makeActionRow("স্ক্রিন পড়ে বুঝিয়ে বলো") {
                LiveWithJarvisService.triggerReadScreenNow(context)
            }
        )
        card.addView(
            makeActionRow("ভাসমান অর্ব ছোট করো") {
                AiMasterAssistantBridge.setOverlayExpanded(false)
            }
        )
        return card
    }

    private fun updateExpandedWindows(state: AiMasterUiState) {
        // Animate center Gemini glowing pill (zero allocation!)
        pillOrbView?.updateLiveVisualState(
            voice = state.voiceLevel,
            micMuted = state.isMicMuted,
            jarvisSpeaking = state.isJarvisSpeaking,
            executing = state.isExecutingAction,
            safetyShield = state.safetyShieldPaused
        )

        // Rebuild button backgrounds ONLY when their toggle state changes (never every 50ms voice tick!)
        if (lastRenderedCaptionsEnabled != state.isCaptionsEnabled) {
            lastRenderedCaptionsEnabled = state.isCaptionsEnabled
            captionsBtnContainer?.background = createPillRippleDrawable(
                if (state.isCaptionsEnabled) Color.parseColor("#D8E4FA") else Color.parseColor("#F5FFFFFF"),
                dpF(24f)
            )
            captionsGlyph?.setGlyph(
                GeminiOverlayGlyphView.GlyphType.CAPTIONS,
                if (state.isCaptionsEnabled) Color.parseColor("#1A56DB") else Color.parseColor("#5A6577")
            )
        }

        if (lastRenderedSpeakerMuted != state.isSpeakerMuted) {
            lastRenderedSpeakerMuted = state.isSpeakerMuted
            speakerBtnContainer?.background = createPillRippleDrawable(
                if (state.isSpeakerMuted) Color.parseColor("#FCE4E4") else Color.parseColor("#F5FFFFFF"),
                dpF(24f)
            )
            speakerGlyph?.setGlyph(
                if (state.isSpeakerMuted) GeminiOverlayGlyphView.GlyphType.SPEAKER_OFF else GeminiOverlayGlyphView.GlyphType.SPEAKER_ON,
                if (state.isSpeakerMuted) Color.parseColor("#C62828") else Color.parseColor("#1D222B")
            )
        }

        if (lastRenderedScreenSharing != state.isScreenSharing) {
            lastRenderedScreenSharing = state.isScreenSharing
            shareBtnContainer?.background = createPillRippleDrawable(
                if (state.isScreenSharing) Color.parseColor("#D8E4FA") else Color.parseColor("#F5FFFFFF"),
                dpF(24f)
            )
            shareGlyph?.setGlyph(
                GeminiOverlayGlyphView.GlyphType.SCREEN_SHARE,
                if (state.isScreenSharing) Color.parseColor("#1A56DB") else Color.parseColor("#5A6577")
            )
        }

        if (lastRenderedMicMuted != state.isMicMuted) {
            lastRenderedMicMuted = state.isMicMuted
            micBtnContainer?.background = createPillRippleDrawable(
                if (state.isMicMuted) Color.parseColor("#FCE4E4") else Color.parseColor("#F5FFFFFF"),
                dpF(24f)
            )
            micGlyph?.setGlyph(
                if (state.isMicMuted) GeminiOverlayGlyphView.GlyphType.MIC_OFF else GeminiOverlayGlyphView.GlyphType.MIC_ON,
                if (state.isMicMuted) Color.parseColor("#C62828") else Color.parseColor("#1D222B")
            )
        }

        // Update Light Frosted Live Caption Card only when text changes
        val captionText = when {
            !state.isCaptionsEnabled -> ""
            state.safetyShieldPaused -> "🛡️ সেফটি শিল্ড চালু: প্রাইভেট স্ক্রিন সুরক্ষিত আছে।"
            state.lastJarvisReply.isNotBlank() -> state.lastJarvisReply
            state.lastUserSpeech.isNotBlank() -> "আপনি: ${state.lastUserSpeech}"
            state.isConnecting -> "Live with JARVIS সংযুক্ত হচ্ছে..."
            else -> ""
        }.trim()

        if (captionText != lastRenderedCaptionText) {
            lastRenderedCaptionText = captionText
            if (captionText.isBlank()) {
                lightCaptionCard?.visibility = View.GONE
            } else {
                lightCaptionTextView?.text = captionText
                lightCaptionCard?.visibility = View.VISIBLE
            }
        }
    }

    private fun removeExpandedWindows() {
        plusMenuVisible = false
        lastRenderedCaptionsEnabled = null
        lastRenderedSpeakerMuted = null
        lastRenderedScreenSharing = null
        lastRenderedMicMuted = null
        lastRenderedCaptionText = null
        topQuickWindowView?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
        topQuickWindowView = null
        captionsGlyph = null
        captionsBtnContainer = null
        speakerGlyph = null
        speakerBtnContainer = null

        bottomDockWindowView?.let { v -> runCatching { wm?.removeViewImmediate(v) } }
        bottomDockWindowView = null
        plusQuickMenuCard = null
        lightCaptionCard = null
        lightCaptionTextView = null
        shareBtnContainer = null
        shareGlyph = null
        pillOrbView = null
        micBtnContainer = null
        micGlyph = null
    }

    private fun removeAllWindowsInternal() {
        removeCollapsedWindows()
        removeExpandedWindows()
    }
}
