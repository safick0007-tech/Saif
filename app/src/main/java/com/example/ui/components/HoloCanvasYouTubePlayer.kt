package com.example.ui.components

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.example.core.holocanvas.HoloYouTubeFeedFetcher
import com.example.core.holocanvas.HoloYouTubeSession
import com.example.core.holocanvas.HoloYouTubeVideoItem
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val TAG = "HoloCanvasYouTube"
private val YouTubeHoloRed = Color(0xFFFF2B4A)
private val YouTubeHoloCyan = Color(0xFF00E5FF)

private data class YouTubeQuickCategory(
    val id: String,
    val label: String,
    val query: String,
    val isChannel: Boolean = false
)

private val NO_LOGIN_YOUTUBE_CATEGORIES = listOf(
    YouTubeQuickCategory("trending", "🔥 ট্রেন্ডিং", "bangla trending songs music video"),
    YouTubeQuickCategory("bangla_songs", "🎵 বাংলা গান", "new bangla song official music video"),
    YouTubeQuickCategory("coke_studio", "🎬 কোক স্টুডিও", "Coke Studio Bangla", isChannel = true),
    YouTubeQuickCategory("hindi_songs", "🎧 অরিজিৎ সিং", "Arijit Singh latest hit songs"),
    YouTubeQuickCategory("jamuna_tv", "📺 যমুনা টিভি", "Jamuna TV bangla news", isChannel = true),
    YouTubeQuickCategory("shorts", "🎬 শর্টস", "bangla trending music shorts")
)

private enum class EmbedEngineMode {
    NOCOOKIE_IFRAME_API,
    STANDARD_EMBED_DIRECT,
    BLOCKED_FALLBACK
}

/**
 * Custom WebView that keeps touch events inside the 16:9 YouTube player (for scrubber/controls)
 * without letting outer scrollable containers hijack them.
 */
@SuppressLint("ViewConstructor")
private class HoloEmbedWebView(
    context: Context,
    private val onTouchActiveChanged: (Boolean) -> Unit
) : WebView(context) {

    init {
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFocusable = true
        isFocusableInTouchMode = true
    }

    private fun disallowParentsIntercept(disallow: Boolean) {
        var ancestor = parent
        while (ancestor != null) {
            ancestor.requestDisallowInterceptTouchEvent(disallow)
            ancestor = ancestor.parent
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                disallowParentsIntercept(true)
                onTouchActiveChanged(true)
            }
            MotionEvent.ACTION_MOVE -> {
                disallowParentsIntercept(true)
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                disallowParentsIntercept(false)
                onTouchActiveChanged(false)
            }
        }
        return super.dispatchTouchEvent(ev)
    }
}

private fun buildCleanChromeUserAgent(context: Context): String {
    val defaultUa = runCatching { WebSettings.getDefaultUserAgent(context) }.getOrNull().orEmpty()
    val lower = defaultUa.lowercase()
    val hasEmulatorFingerprint = lower.contains("sdk_gphone") ||
        lower.contains("emulator") ||
        lower.contains("android sdk built for") ||
        lower.contains("x86") ||
        lower.contains("generic")
    if (defaultUa.isNotBlank() && !hasEmulatorFingerprint) {
        return defaultUa
            .replace("; wv)", ")")
            .replace("; wv;", ";")
            .replace("Version/4.0 ", "")
    }
    // Standard W3C reduced Chrome Mobile User-Agent (avoids emulator/wv bot-check triggers)
    return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Mobile Safari/537.36"
}

private fun destroyEmbedWebViewSafely(webView: WebView?, immediate: Boolean = false) {
    if (webView == null) return
    runCatching {
        // Detach callbacks & JS bridge first so teardown never triggers renderer-gone callbacks
        webView.webViewClient = WebViewClient()
        webView.webChromeClient = null
        runCatching { webView.removeJavascriptInterface("HoloYTBridge") }
        webView.stopLoading()
        webView.onPause()
        runCatching { webView.clearHistory() }
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        if (immediate) {
            runCatching { webView.destroy() }
        } else {
            // Defer destroy() briefly on normal release so Chromium's in-flight IPC frame drains cleanly
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { webView.destroy() }
            }, 120L)
        }
    }
}

/**
 * Builds the official YouTube IFrame Player API page using the app's own HTTPS package origin
 * (`https://<packageName>`) and `strict-origin-when-cross-origin` referrer policy.
 *
 * Uses lightweight official embed endpoints (youtube.com/embed -> youtube-nocookie.com/embed)
 * instead of the heavy 200MB m.youtube.com SPA, keeping Chromium renderer RAM minimal and
 * preventing Android lmkd renderer crashes (code -1) while playing WITHOUT login.
 */
private fun buildAppOriginEmbedHtml(
    videoId: String,
    appOrigin: String,
    useNoCookieHost: Boolean = false
): String {
    val safeId = videoId.replace(Regex("[^a-zA-Z0-9_-]"), "")
    val encodedOrigin = Uri.encode(appOrigin)
    val host = if (useNoCookieHost) "www.youtube-nocookie.com" else "www.youtube.com"
    val iframeSrc =
        "https://$host/embed/$safeId?autoplay=1&playsinline=1&controls=1&rel=0&fs=1&modestbranding=1&iv_load_policy=3&enablejsapi=1&origin=$encodedOrigin&widget_referrer=$encodedOrigin"
    return """
        <!DOCTYPE html>
        <html>
        <head>
            <meta charset="utf-8">
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
            <meta name="referrer" content="strict-origin-when-cross-origin">
            <style>
                * { margin: 0; padding: 0; box-sizing: border-box; }
                html, body { width: 100%; height: 100%; background: #000000; overflow: hidden; }
                iframe { width: 100%; height: 100%; border: 0; display: block; }
            </style>
        </head>
        <body>
            <iframe
                id="ytplayer"
                src="$iframeSrc"
                referrerpolicy="strict-origin-when-cross-origin"
                allow="autoplay; encrypted-media; fullscreen; picture-in-picture"
                allowfullscreen>
            </iframe>
            <script>
                var reportedError = false;

                function notifyBridgeError(code) {
                    if (reportedError) return;
                    reportedError = true;
                    try {
                        if (window.HoloYTBridge && window.HoloYTBridge.onPlayerError) {
                            window.HoloYTBridge.onPlayerError(code);
                        }
                    } catch (e) {}
                }

                function onYouTubeIframeAPIReady() {
                    try {
                        new YT.Player('ytplayer', {
                            events: {
                                onReady: function(event) {
                                    try {
                                        if (window.HoloYTBridge && window.HoloYTBridge.onPlayerReady) {
                                            window.HoloYTBridge.onPlayerReady();
                                        }
                                        event.target.playVideo();
                                    } catch (e) {}
                                },
                                onStateChange: function(event) {
                                    try {
                                        if (event.data === YT.PlayerState.PLAYING) {
                                            if (window.HoloYTBridge && window.HoloYTBridge.onPlayerReady) {
                                                window.HoloYTBridge.onPlayerReady();
                                            }
                                        } else if (event.data === YT.PlayerState.ENDED) {
                                            if (window.HoloYTBridge && window.HoloYTBridge.onVideoEnded) {
                                                window.HoloYTBridge.onVideoEnded();
                                            }
                                        }
                                    } catch (e) {}
                                },
                                onError: function(event) {
                                    var code = event ? event.data : -1;
                                    // Only fallback on genuine embed/playback errors (100, 101, 150, 152, 153)
                                    if (code === 100 || code === 101 || code === 150 || code === 152 || code === 153) {
                                        notifyBridgeError(code);
                                    }
                                }
                            }
                        });
                    } catch (err) {}
                }

                // Clear spinner once static iframe finishes loading even if YT API event is delayed
                var frameEl = document.getElementById('ytplayer');
                if (frameEl) {
                    frameEl.addEventListener('load', function() {
                        try {
                            if (window.HoloYTBridge && window.HoloYTBridge.onPlayerReady) {
                                window.HoloYTBridge.onPlayerReady();
                            }
                        } catch (e) {}
                    });
                }
            </script>
            <script src="https://www.youtube.com/iframe_api" referrerpolicy="strict-origin-when-cross-origin"></script>
        </body>
        </html>
    """.trimIndent()
}

/**
 * Embedded 100% No-Login YouTube Holographic Player & Native Scrollable Channel/Video Browser.
 *
 * - ZERO "Sign in" or "Sign in to confirm you're not a bot" pages from m.youtube.com!
 * - Native 60fps Compose scrollable feed of real YouTube videos & tappable channels.
 * - Official No-Cookie YouTube Embed Player at top with automatic dual-engine fallback & fullscreen.
 */
@Composable
fun HoloCanvasYouTubePlayer(
    session: HoloYouTubeSession,
    isArCameraOverlay: Boolean = false,
    onTouchActiveChanged: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier
) {
    var isExpandedDialog by remember { mutableStateOf(false) }

    if (isExpandedDialog) {
        Dialog(
            onDismissRequest = {
                isExpandedDialog = false
                onTouchActiveChanged(false)
            },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = true
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF020914))
                    .padding(horizontal = 6.dp, vertical = 10.dp)
            ) {
                HoloCanvasYouTubePlayerCore(
                    session = session,
                    isArCameraOverlay = false,
                    isExpanded = true,
                    onToggleExpand = { isExpandedDialog = false },
                    onTouchActiveChanged = {},
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF040C16)),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "YouTube বড় স্ক্রিনে চলছে",
                    style = MaterialTheme.typography.labelMedium.copy(
                        color = YouTubeHoloCyan,
                        fontWeight = FontWeight.Bold
                    )
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = { isExpandedDialog = false },
                    border = BorderStroke(1.dp, YouTubeHoloCyan)
                ) {
                    Text("ছোট স্ক্রিনে ফিরুন", color = Color(0xFFE6FCFF), fontSize = 12.sp)
                }
            }
        }
    } else {
        HoloCanvasYouTubePlayerCore(
            session = session,
            isArCameraOverlay = isArCameraOverlay,
            isExpanded = false,
            onToggleExpand = {
                onTouchActiveChanged(false)
                isExpandedDialog = true
            },
            onTouchActiveChanged = onTouchActiveChanged,
            modifier = modifier
        )
    }
}

@Composable
private fun HoloCanvasYouTubePlayerCore(
    session: HoloYouTubeSession,
    isArCameraOverlay: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onTouchActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current

    var feedItems by remember(session.watchUrl, session.query) {
        mutableStateOf(session.feedItems)
    }
    var activeVideo by remember(session.watchUrl, session.query) {
        mutableStateOf(
            session.videoId?.let { vid ->
                session.feedItems.firstOrNull { it.videoId == vid }
                    ?: HoloYouTubeVideoItem(
                        videoId = vid,
                        title = session.title.ifBlank { session.query.ifBlank { "YouTube Video" } },
                        channelName = "YouTube"
                    )
            } ?: session.feedItems.firstOrNull()
        )
    }
    var searchDraft by remember(session.query) { mutableStateOf("") }
    var activeCategoryId by remember(session.query) { mutableStateOf("trending") }
    var activeFeedLabel by remember(session.query) {
        mutableStateOf(session.query.ifBlank { "ট্রেন্ডিং ভিডিও ও গান" })
    }
    var isFeedLoading by remember(session.watchUrl, session.query) {
        mutableStateOf(session.feedItems.isEmpty())
    }
    var feedError by remember(session.watchUrl, session.query) { mutableStateOf<String?>(null) }

    // Fetch live no-login YouTube feed automatically if session came in without pre-fetched items
    LaunchedEffect(session.watchUrl, session.query) {
        if (feedItems.isEmpty()) {
            isFeedLoading = true
            feedError = null
            val fetched = HoloYouTubeFeedFetcher.fetchVideos(
                query = session.query.ifBlank { "bangla trending songs music video" },
                maxItems = 20
            )
            isFeedLoading = false
            if (fetched.isNotEmpty()) {
                feedItems = fetched
                if (activeVideo == null) {
                    activeVideo = fetched.first()
                }
            } else if (activeVideo == null) {
                feedError = "ভিডিও তালিকা লোড করা যায়নি। ইন্টারনেট চেক করে আবার চেষ্টা করুন।"
            }
        }
    }

    val loadFeedQuery: (String, String, Boolean, String) -> Unit = { query, label, isChannel, catId ->
        activeCategoryId = catId
        activeFeedLabel = label
        isFeedLoading = true
        feedError = null
        scope.launch {
            val fetched = if (isChannel) {
                HoloYouTubeFeedFetcher.fetchChannelVideos(query, maxItems = 20)
            } else {
                HoloYouTubeFeedFetcher.fetchVideos(query, maxItems = 20)
            }
            isFeedLoading = false
            if (fetched.isNotEmpty()) {
                feedItems = fetched
                activeVideo = fetched.first()
            } else {
                feedError = "কোনো ভিডিও পাওয়া যায়নি। অন্য নাম লিখে সার্চ করুন।"
            }
        }
    }

    val playAdjacentVideo: (Int) -> Unit = { delta ->
        if (feedItems.isNotEmpty()) {
            val curIdx = feedItems.indexOfFirst { it.videoId == activeVideo?.videoId }
            val nextIdx = if (curIdx < 0) 0 else (curIdx + delta + feedItems.size) % feedItems.size
            activeVideo = feedItems[nextIdx]
        }
    }

    val openInExternalYouTube: (String) -> Unit = remember(context) {
        { videoId ->
            runCatching {
                val url = "https://m.youtube.com/watch?v=$videoId"
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF040C16))
            .testTag("holo_canvas_youtube_player")
    ) {
        // 1. Slim glowing Holo-YouTube Header (NO LOGIN badge • Prev/Next • Expand Fullscreen)
        Surface(
            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp),
            color = if (isArCameraOverlay) Color(0xCC051120) else Color(0xEE051120),
            border = BorderStroke(0.8.dp, YouTubeHoloCyan.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = YouTubeHoloRed,
                    modifier = Modifier.size(width = 22.dp, height = 16.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "YouTube",
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = activeVideo?.title ?: activeFeedLabel,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = Color(0xFFE6FCFF),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.sp
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(4.dp))

                if (feedItems.size > 1) {
                    Surface(
                        shape = CircleShape,
                        color = Color(0x2200E5FF),
                        modifier = Modifier
                            .size(25.dp)
                            .testTag("holo_youtube_prev_button")
                            .clickable { playAdjacentVideo(-1) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.SkipPrevious,
                                contentDescription = "Previous video",
                                tint = YouTubeHoloCyan,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    Surface(
                        shape = CircleShape,
                        color = Color(0x2200E5FF),
                        modifier = Modifier
                            .size(25.dp)
                            .testTag("holo_youtube_next_button")
                            .clickable { playAdjacentVideo(1) }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.SkipNext,
                                contentDescription = "Next video",
                                tint = YouTubeHoloCyan,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                    Spacer(Modifier.width(5.dp))
                }

                // Expand / Close Fullscreen Holo-YouTube toggle
                Surface(
                    shape = CircleShape,
                    color = if (isExpanded) YouTubeHoloRed.copy(alpha = 0.25f) else Color(0x2200E5FF),
                    border = BorderStroke(
                        0.8.dp,
                        if (isExpanded) YouTubeHoloRed else YouTubeHoloCyan.copy(alpha = 0.65f)
                    ),
                    modifier = Modifier
                        .size(26.dp)
                        .testTag("holo_youtube_expand_button")
                        .clickable { onToggleExpand() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isExpanded) Icons.Default.Close else Icons.Default.Fullscreen,
                            contentDescription = if (isExpanded) "Exit Fullscreen YouTube" else "Expand YouTube Fullscreen",
                            tint = if (isExpanded) Color(0xFFFFC4CE) else YouTubeHoloCyan,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        // 2. Inline No-Login YouTube Search Bar (Search songs, videos, or channels directly!)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xEE040F1F))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xFF081A2E),
                border = BorderStroke(0.8.dp, YouTubeHoloCyan.copy(alpha = 0.35f)),
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = "Search YouTube",
                        tint = YouTubeHoloCyan.copy(alpha = 0.8f),
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchDraft.isEmpty()) {
                            Text(
                                text = "গান, ভিডিও বা চ্যানেল খুঁজুন (লগইন ছাড়াই)...",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = Color(0x88A7DCE8),
                                    fontSize = 10.5.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchDraft,
                            onValueChange = { searchDraft = it },
                            singleLine = true,
                            textStyle = TextStyle(
                                color = Color(0xFFE8FDFF),
                                fontSize = 11.5.sp
                            ),
                            cursorBrush = SolidColor(YouTubeHoloCyan),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(
                                onSearch = {
                                    val q = searchDraft.trim()
                                    if (q.isNotEmpty()) {
                                        keyboardController?.hide()
                                        loadFeedQuery(q, q, false, "search")
                                    }
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("holo_youtube_search_input")
                        )
                    }
                    if (searchDraft.isNotEmpty()) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Clear search",
                            tint = Color(0xFFA7DCE8),
                            modifier = Modifier
                                .size(15.dp)
                                .clickable { searchDraft = "" }
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = YouTubeHoloRed,
                modifier = Modifier
                    .height(32.dp)
                    .testTag("holo_youtube_search_submit")
                    .clickable {
                        val q = searchDraft.trim()
                        if (q.isNotEmpty()) {
                            keyboardController?.hide()
                            loadFeedQuery(q, q, false, "search")
                        }
                    }
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "খুঁজুন",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp
                        )
                    )
                }
            }
        }

        // 3. Quick No-Login Category & Channel Chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xE6040E1C))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            NO_LOGIN_YOUTUBE_CATEGORIES.forEach { cat ->
                val selected = activeCategoryId == cat.id
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (selected) YouTubeHoloRed.copy(alpha = 0.30f) else Color(0x2000E5FF),
                    border = BorderStroke(
                        0.8.dp,
                        if (selected) YouTubeHoloRed else YouTubeHoloCyan.copy(alpha = 0.35f)
                    ),
                    modifier = Modifier
                        .testTag("holo_youtube_cat_${cat.id}")
                        .clickable {
                            loadFeedQuery(cat.query, cat.label, cat.isChannel, cat.id)
                        }
                ) {
                    Text(
                        text = cat.label,
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (selected) Color(0xFFFFE5EA) else Color(0xFFC8F7FF),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.sp
                        ),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
        }

        // 4. Active 16:9 No-Login YouTube Embed Video Player Stage
        val playing = activeVideo
        if (playing != null) {
            HoloYouTubeEmbedStage(
                video = playing,
                onVideoEnded = { playAdjacentVideo(1) },
                onPlayNext = { playAdjacentVideo(1) },
                onOpenExternal = { openInExternalYouTube(playing.videoId) },
                onTouchActiveChanged = onTouchActiveChanged,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
            )
        }

        // 5. Native 60fps Scrollable Feed of Videos & Tappable Channels (ZERO login required!)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(Color(0xFF030A14))
        ) {
            when {
                isFeedLoading && feedItems.isEmpty() -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            color = YouTubeHoloRed,
                            strokeWidth = 2.4.dp,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "ইউটিউব ভিডিও লোড হচ্ছে...",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = YouTubeHoloCyan,
                                fontSize = 11.sp
                            )
                        )
                    }
                }

                feedError != null && feedItems.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = feedError.orEmpty(),
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = Color(0xFFD6F7FF),
                                fontSize = 11.5.sp
                            ),
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                loadFeedQuery(
                                    activeFeedLabel.ifBlank { "bangla trending songs" },
                                    activeFeedLabel,
                                    false,
                                    activeCategoryId
                                )
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = YouTubeHoloCyan,
                                contentColor = Color(0xFF02111E)
                            )
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Retry", modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(5.dp))
                            Text("আবার চেষ্টা করুন", fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("holo_youtube_video_feed"),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        itemsIndexed(
                            items = feedItems,
                            key = { idx, item -> "${item.videoId}_$idx" }
                        ) { _, item ->
                            val isNowPlaying = item.videoId == activeVideo?.videoId
                            HoloYouTubeVideoRowCard(
                                item = item,
                                isPlaying = isNowPlaying,
                                onPlayVideo = { activeVideo = item },
                                onOpenChannel = { chName ->
                                    if (chName.isNotBlank() && chName != "YouTube" && chName != "YouTube Shorts") {
                                        loadFeedQuery(chName, "📺 $chName", true, "channel")
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HoloYouTubeEmbedStage(
    video: HoloYouTubeVideoItem,
    onVideoEnded: () -> Unit,
    onPlayNext: () -> Unit,
    onOpenExternal: () -> Unit,
    onTouchActiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainHandler = remember { Handler(Looper.getMainLooper()) }

    // Keep ONE persistent MutableState instance for each field so long-lived WebView callbacks
    // inside AndroidView.factory never write to a stale state instance after switching videos!
    var lastVideoId by remember { mutableStateOf(video.videoId) }
    var engineMode by remember { mutableStateOf(EmbedEngineMode.NOCOOKIE_IFRAME_API) }
    var isPlayerLoading by remember { mutableStateOf(true) }
    var activeWebView by remember { mutableStateOf<WebView?>(null) }
    var webViewRecoveryKey by remember { mutableIntStateOf(0) }
    var lastLoadedRequestKey by remember { mutableStateOf("") }
    var isCustomVideoFullscreen by remember { mutableStateOf(false) }
    var exitFullscreenCallback by remember { mutableStateOf<(() -> Unit)?>(null) }

    if (lastVideoId != video.videoId) {
        lastVideoId = video.videoId
        engineMode = EmbedEngineMode.NOCOOKIE_IFRAME_API
        isPlayerLoading = true
    }

    // Failsafe: never allow the red loading spinner to linger over an already-playing video
    LaunchedEffect(video.videoId, engineMode, isPlayerLoading) {
        if (isPlayerLoading) {
            delay(2_000L)
            isPlayerLoading = false
        }
    }

    val latestEngineMode by rememberUpdatedState(engineMode)
    val latestOnVideoEnded by rememberUpdatedState(onVideoEnded)
    val latestOnOpenExternal by rememberUpdatedState(onOpenExternal)

    BackHandler(enabled = isCustomVideoFullscreen) {
        exitFullscreenCallback?.invoke()
    }

    DisposableEffect(lifecycleOwner, activeWebView) {
        val observer = LifecycleEventObserver { _, event ->
            val wv = activeWebView ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching {
                    wv.onResume()
                    wv.resumeTimers()
                }
                Lifecycle.Event.ON_PAUSE -> runCatching {
                    wv.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            onTouchActiveChanged(false)
        }
    }

    var webViewDead by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .background(Color.Black)
            .testTag("holo_youtube_embed_stage")
    ) {
        // Keep ONE persistent WebView mounted across video & fallback transitions
        // (never unmount/destroy WebView mid-JS when showing fallback — prevents aw_browser_terminator code -1!)
        if (!webViewDead) {
            key(webViewRecoveryKey) {
                AndroidView(
                    factory = { ctx ->
                        val rootContainer = FrameLayout(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(AndroidColor.BLACK)
                        }
                        val fullscreenContainer = FrameLayout(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                            setBackgroundColor(AndroidColor.BLACK)
                            visibility = View.GONE
                        }

                        val created = runCatching {
                            HoloEmbedWebView(ctx, onTouchActiveChanged).apply {
                                layoutParams = FrameLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    ViewGroup.LayoutParams.MATCH_PARENT
                                )
                                setBackgroundColor(AndroidColor.BLACK)
                                setLayerType(View.LAYER_TYPE_NONE, null)

                                // Keep Chromium renderer process important without waiving priority to prevent lmkd SIGKILL (code -1)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    runCatching {
                                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                    }
                                }

                                runCatching {
                                    val cm = CookieManager.getInstance()
                                    cm.setAcceptCookie(true)
                                    cm.setAcceptThirdPartyCookies(this, true)
                                }

                                settings.apply {
                                    javaScriptEnabled = true
                                    domStorageEnabled = true
                                    mediaPlaybackRequiresUserGesture = false
                                    loadsImagesAutomatically = true
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    builtInZoomControls = false
                                    displayZoomControls = false
                                    allowFileAccess = false
                                    allowContentAccess = false
                                    setGeolocationEnabled(false)
                                    javaScriptCanOpenWindowsAutomatically = false
                                    setSupportMultipleWindows(false)
                                    mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                                    cacheMode = WebSettings.LOAD_NO_CACHE
                                    userAgentString = buildCleanChromeUserAgent(ctx)
                                }

                                val jsBridge = object {
                                    @JavascriptInterface
                                    fun onPlayerReady() {
                                        mainHandler.post { isPlayerLoading = false }
                                    }

                                    @JavascriptInterface
                                    fun onVideoEnded() {
                                        mainHandler.post { latestOnVideoEnded() }
                                    }

                                    @JavascriptInterface
                                    fun onPlayerError(code: Int) {
                                        Log.w(TAG, "YouTube embed error code=$code in mode=$latestEngineMode")
                                        mainHandler.post {
                                            engineMode = when (latestEngineMode) {
                                                EmbedEngineMode.NOCOOKIE_IFRAME_API ->
                                                    EmbedEngineMode.STANDARD_EMBED_DIRECT
                                                EmbedEngineMode.STANDARD_EMBED_DIRECT ->
                                                    EmbedEngineMode.BLOCKED_FALLBACK
                                                EmbedEngineMode.BLOCKED_FALLBACK ->
                                                    EmbedEngineMode.BLOCKED_FALLBACK
                                            }
                                        }
                                    }
                                }
                                addJavascriptInterface(jsBridge, "HoloYTBridge")

                                var customViewRef: View? = null
                                var customCallbackRef: WebChromeClient.CustomViewCallback? = null

                                val hideFullscreen = {
                                    runCatching {
                                        customViewRef?.let { fullscreenContainer.removeView(it) }
                                        customViewRef = null
                                        fullscreenContainer.visibility = View.GONE
                                        this@apply.visibility = View.VISIBLE
                                        customCallbackRef?.onCustomViewHidden()
                                        customCallbackRef = null
                                        isCustomVideoFullscreen = false
                                        exitFullscreenCallback = null
                                    }
                                    Unit
                                }

                                webChromeClient = object : WebChromeClient() {
                                    override fun getDefaultVideoPoster(): Bitmap {
                                        return Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                                    }

                                    override fun onShowCustomView(
                                        view: View?,
                                        callback: CustomViewCallback?
                                    ) {
                                        if (view == null) {
                                            callback?.onCustomViewHidden()
                                            return
                                        }
                                        if (customViewRef != null) hideFullscreen()
                                        customViewRef = view
                                        customCallbackRef = callback
                                        fullscreenContainer.removeAllViews()
                                        fullscreenContainer.addView(
                                            view,
                                            FrameLayout.LayoutParams(
                                                ViewGroup.LayoutParams.MATCH_PARENT,
                                                ViewGroup.LayoutParams.MATCH_PARENT
                                            )
                                        )
                                        fullscreenContainer.visibility = View.VISIBLE
                                        this@apply.visibility = View.INVISIBLE
                                        isCustomVideoFullscreen = true
                                        exitFullscreenCallback = hideFullscreen
                                    }

                                    override fun onHideCustomView() {
                                        hideFullscreen()
                                    }

                                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                        if (newProgress >= 75) {
                                            isPlayerLoading = false
                                        }
                                    }

                                    override fun onPermissionRequest(request: PermissionRequest?) {
                                        runCatching { request?.deny() }
                                    }
                                }

                                webViewClient = object : WebViewClient() {
                                    override fun onPageCommitVisible(view: WebView?, url: String?) {
                                        isPlayerLoading = false
                                    }

                                    override fun onPageFinished(view: WebView?, url: String?) {
                                        isPlayerLoading = false
                                    }

                                    override fun onReceivedError(
                                        view: WebView?,
                                        request: WebResourceRequest?,
                                        error: WebResourceError?
                                    ) {
                                        if (request?.isForMainFrame == true) {
                                            engineMode = if (latestEngineMode == EmbedEngineMode.NOCOOKIE_IFRAME_API) {
                                                EmbedEngineMode.STANDARD_EMBED_DIRECT
                                            } else {
                                                EmbedEngineMode.BLOCKED_FALLBACK
                                            }
                                        }
                                    }

                                    override fun onRenderProcessGone(
                                        view: WebView?,
                                        detail: RenderProcessGoneDetail?
                                    ): Boolean {
                                        Log.w(TAG, "WebView renderer exited (didCrash=${detail?.didCrash()}); switching to safe fallback.")
                                        destroyEmbedWebViewSafely(view, immediate = true)
                                        if (activeWebView === view) activeWebView = null
                                        lastLoadedRequestKey = ""
                                        webViewDead = true
                                        engineMode = EmbedEngineMode.BLOCKED_FALLBACK
                                        return true
                                    }

                                    override fun shouldOverrideUrlLoading(
                                        view: WebView?,
                                        request: WebResourceRequest?
                                    ): Boolean {
                                        val uri = request?.url ?: return false
                                        val scheme = uri.scheme?.lowercase().orEmpty()
                                        val host = uri.host?.lowercase().orEmpty()
                                        if (scheme != "http" && scheme != "https") return true
                                        if (host.contains("accounts.google.com") || host.contains("accounts.youtube.com")) {
                                            return true
                                        }
                                        if (latestEngineMode != EmbedEngineMode.BLOCKED_FALLBACK &&
                                            request.isForMainFrame && request.hasGesture() &&
                                            host.contains("youtube.com") && uri.path.orEmpty().startsWith("/watch")
                                        ) {
                                            mainHandler.post { latestOnOpenExternal() }
                                            return true
                                        }
                                        return false
                                    }
                                }
                            }
                        }.onFailure { err ->
                            Log.e(TAG, "Embed WebView init failed: ${err.message}")
                            webViewDead = true
                            engineMode = EmbedEngineMode.BLOCKED_FALLBACK
                        }.getOrNull()

                        if (created != null) {
                            rootContainer.addView(created)
                            rootContainer.addView(fullscreenContainer)
                            activeWebView = created
                        }
                        rootContainer
                    },
                    update = { rootContainer ->
                        val wv = rootContainer.getChildAt(0) as? WebView ?: return@AndroidView
                        val requestKey = "${video.videoId}_${engineMode.name}"
                        if (lastLoadedRequestKey != requestKey) {
                            lastLoadedRequestKey = requestKey
                            if (engineMode == EmbedEngineMode.BLOCKED_FALLBACK) {
                                isPlayerLoading = false
                                runCatching {
                                    wv.stopLoading()
                                    wv.onPause()
                                }
                            } else {
                                isPlayerLoading = true
                                val appPackageHost = rootContainer.context.packageName
                                    .lowercase()
                                    .ifBlank { "com.aistudio.marklvii.jrvxpk" }
                                val appOrigin = "https://$appPackageHost"
                                runCatching {
                                    wv.onResume()
                                    wv.resumeTimers()
                                    wv.stopLoading()
                                    runCatching { wv.clearHistory() }
                                    when (engineMode) {
                                        EmbedEngineMode.NOCOOKIE_IFRAME_API -> {
                                            wv.loadDataWithBaseURL(
                                                appOrigin,
                                                buildAppOriginEmbedHtml(
                                                    videoId = video.videoId,
                                                    appOrigin = appOrigin,
                                                    useNoCookieHost = false
                                                ),
                                                "text/html",
                                                "UTF-8",
                                                null
                                            )
                                        }
                                        EmbedEngineMode.STANDARD_EMBED_DIRECT -> {
                                            wv.loadDataWithBaseURL(
                                                appOrigin,
                                                buildAppOriginEmbedHtml(
                                                    videoId = video.videoId,
                                                    appOrigin = appOrigin,
                                                    useNoCookieHost = true
                                                ),
                                                "text/html",
                                                "UTF-8",
                                                null
                                            )
                                        }
                                        EmbedEngineMode.BLOCKED_FALLBACK -> Unit
                                    }
                                }.onFailure {
                                    engineMode = EmbedEngineMode.BLOCKED_FALLBACK
                                }
                            }
                        }
                    },
                    onRelease = { rootContainer ->
                        onTouchActiveChanged(false)
                        val wv = rootContainer.getChildAt(0) as? WebView
                        if (activeWebView === wv) activeWebView = null
                        destroyEmbedWebViewSafely(wv)
                        rootContainer.removeAllViews()
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        if (engineMode == EmbedEngineMode.BLOCKED_FALLBACK) {
            // Overlay fallback card cleanly on top without tearing down the live WebView process
            Box(modifier = Modifier.fillMaxSize()) {
                AsyncImage(
                    model = video.thumbnailUrl,
                    contentDescription = video.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xD6030B16))
                )
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "এই প্রিভিউ সার্ভারের IP-তে ইউটিউব বট-চেক দেখাচ্ছে। APK আপনার আসল ফোনে চালালে লগইন ছাড়াই সব গান ও চ্যানেল সরাসরি চলবে।",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = Color(0xFFE6FCFF),
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 10.5.sp,
                            lineHeight = 14.sp
                        ),
                        textAlign = TextAlign.Center
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                lastLoadedRequestKey = ""
                                if (webViewDead) {
                                    webViewDead = false
                                    webViewRecoveryKey += 1
                                }
                                engineMode = EmbedEngineMode.NOCOOKIE_IFRAME_API
                            },
                            border = BorderStroke(1.dp, YouTubeHoloCyan.copy(alpha = 0.7f)),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("holo_youtube_fallback_retry")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = "Retry", tint = YouTubeHoloCyan, modifier = Modifier.size(15.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("আবার", color = YouTubeHoloCyan, fontSize = 11.sp)
                        }
                        Button(
                            onClick = {
                                lastLoadedRequestKey = ""
                                if (webViewDead) {
                                    webViewDead = false
                                    webViewRecoveryKey += 1
                                }
                                onPlayNext()
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = YouTubeHoloCyan,
                                contentColor = Color(0xFF02111E)
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("holo_youtube_fallback_next")
                        ) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Next", modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("পরের ভিডিও", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = onOpenExternal,
                            border = BorderStroke(1.dp, YouTubeHoloRed),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.testTag("holo_youtube_fallback_external")
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = "Open in YouTube App",
                                tint = YouTubeHoloRed,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text("YouTube", color = Color(0xFFFFD6DC), fontSize = 11.sp)
                        }
                    }
                }
            }
        } else if (isPlayerLoading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x99020A14)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    color = YouTubeHoloRed,
                    strokeWidth = 2.4.dp,
                    modifier = Modifier.size(30.dp)
                )
            }
        }
    }
}

@Composable
private fun HoloYouTubeVideoRowCard(
    item: HoloYouTubeVideoItem,
    isPlaying: Boolean,
    onPlayVideo: () -> Unit,
    onOpenChannel: (String) -> Unit
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isPlaying) Color(0xFF0C2238) else Color(0xFF071424),
        border = BorderStroke(
            width = if (isPlaying) 1.2.dp else 0.7.dp,
            color = if (isPlaying) YouTubeHoloRed else YouTubeHoloCyan.copy(alpha = 0.25f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("holo_youtube_item_${item.videoId}")
            .clickable { onPlayVideo() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Real HD YouTube Thumbnail + Duration / Now-Playing Badge
            Box(
                modifier = Modifier
                    .width(106.dp)
                    .height(62.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(Color(0xFF030B16))
            ) {
                AsyncImage(
                    model = item.thumbnailUrl,
                    contentDescription = item.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                if (isPlaying) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = YouTubeHoloRed,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(3.dp)
                    ) {
                        Text(
                            text = "▶ চলছে",
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                fontSize = 8.5.sp
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                if (item.durationText.isNotBlank()) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color(0xCC000000),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(3.dp)
                    ) {
                        Text(
                            text = item.durationText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = Color.White,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 8.5.sp
                            ),
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.width(8.dp))

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelSmall.copy(
                        color = if (isPlaying) Color(0xFFFFFFFF) else Color(0xFFE4F8FF),
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.5.sp,
                        lineHeight = 14.5.sp
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    // Tappable Channel pill -> opens that YouTube channel's videos directly without login!
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0x2200E5FF),
                        border = BorderStroke(0.6.dp, YouTubeHoloCyan.copy(alpha = 0.4f)),
                        modifier = Modifier
                            .testTag("holo_youtube_channel_${item.videoId}")
                            .clickable { onOpenChannel(item.channelName) }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tv,
                                contentDescription = "Open Channel",
                                tint = YouTubeHoloCyan,
                                modifier = Modifier.size(10.dp)
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                text = item.channelName.ifBlank { "YouTube" },
                                style = MaterialTheme.typography.labelSmall.copy(
                                    color = YouTubeHoloCyan,
                                    fontWeight = FontWeight.Medium,
                                    fontSize = 9.5.sp
                                ),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (item.viewsText.isNotBlank()) {
                        Text(
                            text = item.viewsText,
                            style = MaterialTheme.typography.labelSmall.copy(
                                color = Color(0x99B4DAE6),
                                fontSize = 9.5.sp
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
