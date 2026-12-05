package com.example.core.media

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import com.example.core.accessibility.JarvisAccessibilityBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.URLEncoder

private const val TAG = "JarvisMediaController"

data class MiniPlayerUiState(
    val isVisible: Boolean = false,
    val currentTrack: LocalAudioTrack? = null,
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val queueSize: Int = 0,
    val queueIndex: Int = 0
)

data class MediaLaunchResult(
    val success: Boolean,
    val messageEn: String,
    val messageBn: String,
    val autoPlayArmed: Boolean = false
)

data class VolumeFeedbackResult(
    val percent: Int,
    val isMuted: Boolean,
    val labelEn: String,
    val labelBn: String
)

/**
 * Unified Media & Music Controller for Mark-LVII (JARVIS):
 * 1. Direct streaming playback via `MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH`
 *    + one-shot 8-second `pendingYouTubeAutoPlay` Accessibility fallback.
 * 2. Local offline audio playback in either External Media Player Mode (Default)
 *    or Built-in JARVIS Holographic Mini-Player Mode (`MediaPlayer`).
 * 3. Universal playback & volume controls (`AudioManager.dispatchMediaKeyEvent` + `adjustStreamVolume`)
 *    across YouTube, Spotify, external players, and the built-in mini-player.
 */
class JarvisMediaController(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private val _miniPlayerState = MutableStateFlow(MiniPlayerUiState())
    val miniPlayerState: StateFlow<MiniPlayerUiState> = _miniPlayerState.asStateFlow()

    private val mediaPlayerLock = Any()
    @Volatile
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null
    private var playlist: List<LocalAudioTrack> = emptyList()
    private var currentIndex: Int = 0

    /**
     * Launches YouTube, Spotify, or YouTube Music using `INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH`
     * with `SearchManager.QUERY`, arming a one-time 8-second `pendingYouTubeAutoPlay` flag
     * when targeting YouTube so `JarvisAccessibilityService` can auto-click the first playable video
     * if YouTube lands on search results without starting playback.
     */
    fun playOnStreamingApp(
        query: String,
        provider: StreamingProvider
    ): MediaLaunchResult {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank()) {
            return MediaLaunchResult(
                success = false,
                messageEn = "Please tell me which song or artist to play, Sir.",
                messageBn = "স্যার, কোন গান বা শিল্পীর নাম বাজাবো তা বলুন।"
            )
        }

        // Pause built-in local player if it was playing so audio streams never overlap
        pauseBuiltInIfPlaying()

        val shouldArmYouTubeAutoPlay = provider == StreamingProvider.YOUTUBE &&
            JarvisAccessibilityBridge.state.value.isServiceConnected

        if (shouldArmYouTubeAutoPlay) {
            JarvisAccessibilityBridge.armPendingYouTubeAutoPlay(cleanQuery, timeoutMs = 8_000L)
        } else {
            JarvisAccessibilityBridge.clearPendingYouTubeAutoPlay()
        }

        // 1. Primary: Android direct voice media search intent (INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
        val playFromSearchIntent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
            putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
            putExtra(SearchManager.QUERY, cleanQuery)
            setPackage(provider.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { context.startActivity(playFromSearchIntent); true }.getOrDefault(false)) {
            return MediaLaunchResult(
                success = true,
                autoPlayArmed = shouldArmYouTubeAutoPlay,
                messageEn = "Playing '$cleanQuery' on ${provider.label}, Sir.",
                messageBn = "স্যার, ${provider.label}-এ '$cleanQuery' চালানো হচ্ছে।"
            )
        }

        // 2. Secondary: App-specific search intent (e.g., YouTube app search)
        if (provider == StreamingProvider.YOUTUBE) {
            val ytSearchIntent = Intent(Intent.ACTION_SEARCH).apply {
                setPackage(provider.packageName)
                putExtra(SearchManager.QUERY, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(ytSearchIntent); true }.getOrDefault(false)) {
                return MediaLaunchResult(
                    success = true,
                    autoPlayArmed = shouldArmYouTubeAutoPlay,
                    messageEn = "Opening '$cleanQuery' on YouTube, Sir.",
                    messageBn = "স্যার, ইউটিউবে '$cleanQuery' খোলা হচ্ছে।"
                )
            }

            // 3. Tertiary: Direct YouTube URL (opens in YouTube app if installed, else browser)
            val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
            val ytWebUrl = Uri.parse("https://www.youtube.com/results?search_query=$encoded")
            val ytAppView = Intent(Intent.ACTION_VIEW, ytWebUrl).apply {
                setPackage(provider.packageName)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(ytAppView); true }.getOrDefault(false)) {
                return MediaLaunchResult(
                    success = true,
                    autoPlayArmed = shouldArmYouTubeAutoPlay,
                    messageEn = "Opening '$cleanQuery' on YouTube, Sir.",
                    messageBn = "স্যার, ইউটিউবে '$cleanQuery' খোলা হচ্ছে।"
                )
            }

            JarvisAccessibilityBridge.clearPendingYouTubeAutoPlay()
            val browserFallback = Intent(Intent.ACTION_VIEW, ytWebUrl).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(browserFallback); true }.getOrDefault(false)) {
                return MediaLaunchResult(
                    success = true,
                    messageEn = "Opening YouTube search for '$cleanQuery' in browser, Sir.",
                    messageBn = "স্যার, ব্রাউজারে ইউটিউব সার্চে '$cleanQuery' খোলা হচ্ছে।"
                )
            }
        } else {
            // Secondary for Spotify / YT Music: generic MEDIA_PLAY_FROM_SEARCH without package lock
            val genericSearch = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).apply {
                putExtra(MediaStore.EXTRA_MEDIA_FOCUS, "vnd.android.cursor.item/*")
                putExtra(SearchManager.QUERY, cleanQuery)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(genericSearch); true }.getOrDefault(false)) {
                return MediaLaunchResult(
                    success = true,
                    messageEn = "Playing '$cleanQuery' via available music app, Sir.",
                    messageBn = "স্যার, মিউজিক অ্যাপে '$cleanQuery' চালানো হচ্ছে।"
                )
            }
        }

        JarvisAccessibilityBridge.clearPendingYouTubeAutoPlay()
        return MediaLaunchResult(
            success = false,
            messageEn = "${provider.label} is not installed or could not handle playback, Sir.",
            messageBn = "স্যার, আপনার ডিভাইসে ${provider.label} চালু করা যায়নি।"
        )
    }

    /**
     * External Media Player Mode (Default): opens matched `content://` audio URI
     * in the user's preferred Android media player with `FLAG_GRANT_READ_URI_PERMISSION`.
     */
    fun playTrackInExternalPlayer(track: LocalAudioTrack): MediaLaunchResult {
        pauseBuiltInIfPlaying()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(track.contentUri, "audio/*")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val launched = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)

        return if (launched) {
            MediaLaunchResult(
                success = true,
                messageEn = "Playing '${track.title}' by ${track.cleanArtist} in your media player, Sir.",
                messageBn = "স্যার, আপনার মিডিয়া প্লেয়ারে '${track.title}' চালানো হচ্ছে।"
            )
        } else {
            // Automatically fall back to built-in JARVIS Mini-Player if no external player is installed
            playTrackInBuiltInMiniPlayer(track, listOf(track))
        }
    }

    /**
     * Built-in JARVIS Mini-Player Mode: plays local `content://` track directly inside JARVIS
     * using Android `MediaPlayer` and updates the holographic Now-Playing bar on the HUD.
     */
    fun playTrackInBuiltInMiniPlayer(
        track: LocalAudioTrack,
        queue: List<LocalAudioTrack>
    ): MediaLaunchResult {
        val effectiveQueue = if (queue.isNotEmpty()) queue else listOf(track)
        val idx = effectiveQueue.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        playlist = effectiveQueue
        currentIndex = idx
        return startInternalMediaPlayerAt(idx)
    }

    private fun startInternalMediaPlayerAt(index: Int): MediaLaunchResult {
        if (playlist.isEmpty() || index !in playlist.indices) {
            return MediaLaunchResult(
                success = false,
                messageEn = "No local audio track is queued, Sir.",
                messageBn = "স্যার, কোনো লোকাল গান নির্বাচন করা নেই।"
            )
        }
        val track = playlist[index]
        currentIndex = index
        releaseMediaPlayerOnly()

        return try {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(context, track.contentUri)
                setOnCompletionListener { completed ->
                    runCatching {
                        if (completed !== mediaPlayer) return@setOnCompletionListener
                        if (playlist.size > 1) {
                            val nextIdx = (currentIndex + 1) % playlist.size
                            startInternalMediaPlayerAt(nextIdx)
                        } else {
                            _miniPlayerState.update { it.copy(isPlaying = false, positionMs = it.durationMs) }
                        }
                    }
                }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "Built-in MediaPlayer error ($what, $extra)")
                    _miniPlayerState.update { it.copy(isPlaying = false) }
                    true
                }
                prepare()
                start()
            }
            synchronized(mediaPlayerLock) {
                mediaPlayer = mp
            }
            val dur = runCatching { mp.duration.toLong() }.getOrDefault(track.durationMs).coerceAtLeast(track.durationMs)
            _miniPlayerState.value = MiniPlayerUiState(
                isVisible = true,
                currentTrack = track,
                isPlaying = true,
                positionMs = 0L,
                durationMs = dur,
                queueSize = playlist.size,
                queueIndex = currentIndex
            )
            startProgressTicker()
            MediaLaunchResult(
                success = true,
                messageEn = "Now playing '${track.title}' by ${track.cleanArtist} on JARVIS Mini-Player, Sir.",
                messageBn = "স্যার, জার্ভিস মিনি-প্লেয়ারে '${track.title}' বাজানো হচ্ছে।"
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Built-in MediaPlayer failed for ${track.title}", t)
            releaseMediaPlayerOnly()
            MediaLaunchResult(
                success = false,
                messageEn = "Could not play '${track.title}': ${t.localizedMessage ?: "Unsupported format"}.",
                messageBn = "স্যার, '${track.title}' গানটি চালানো যায়নি।"
            )
        }
    }

    fun toggleBuiltInPlayPause() {
        val mp = mediaPlayer ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                _miniPlayerState.update { it.copy(isPlaying = false) }
            } else {
                mp.start()
                _miniPlayerState.update { it.copy(isPlaying = true) }
                startProgressTicker()
            }
        }
    }

    fun pauseBuiltInIfPlaying() {
        val mp = mediaPlayer ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
                _miniPlayerState.update { it.copy(isPlaying = false) }
            }
        }
    }

    fun nextBuiltInTrack() {
        if (playlist.size <= 1) return
        val nextIdx = (currentIndex + 1) % playlist.size
        startInternalMediaPlayerAt(nextIdx)
    }

    fun previousBuiltInTrack() {
        if (playlist.size <= 1) return
        val prevIdx = if (currentIndex - 1 < 0) playlist.lastIndex else currentIndex - 1
        startInternalMediaPlayerAt(prevIdx)
    }

    fun seekBuiltInTo(positionMs: Long) {
        val mp = mediaPlayer ?: return
        runCatching {
            val safePos = positionMs.coerceIn(0L, _miniPlayerState.value.durationMs.coerceAtLeast(1L))
            mp.seekTo(safePos.toInt())
            _miniPlayerState.update { it.copy(positionMs = safePos) }
        }
    }

    fun closeBuiltInMiniPlayer() {
        releaseMediaPlayerOnly()
        playlist = emptyList()
        currentIndex = 0
        _miniPlayerState.value = MiniPlayerUiState()
    }

    /**
     * Universal Voice Media Controls (`AudioManager`):
     * Works seamlessly for YouTube, Spotify, external players, AND the built-in JARVIS Mini-Player.
     */
    fun dispatchTransportControl(action: MediaControlAction): MediaLaunchResult {
        val builtInActive = _miniPlayerState.value.isVisible && mediaPlayer != null

        when (action) {
            MediaControlAction.PAUSE -> {
                if (builtInActive) pauseBuiltInIfPlaying()
                dispatchHardwareMediaKey(KeyEvent.KEYCODE_MEDIA_PAUSE)
                return MediaLaunchResult(
                    success = true,
                    messageEn = "Playback paused, Sir.",
                    messageBn = "গানটি পজ করা হয়েছে স্যার।"
                )
            }

            MediaControlAction.PLAY_RESUME -> {
                if (builtInActive && !_miniPlayerState.value.isPlaying) {
                    toggleBuiltInPlayPause()
                } else {
                    dispatchHardwareMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY)
                }
                return MediaLaunchResult(
                    success = true,
                    messageEn = "Resuming playback, Sir.",
                    messageBn = "গানটি আবার চালানো হচ্ছে স্যার।"
                )
            }

            MediaControlAction.NEXT -> {
                if (builtInActive && playlist.size > 1) {
                    nextBuiltInTrack()
                } else {
                    dispatchHardwareMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)
                }
                return MediaLaunchResult(
                    success = true,
                    messageEn = "Skipped to the next track, Sir.",
                    messageBn = "পরের গান দেওয়া হয়েছে স্যার।"
                )
            }

            MediaControlAction.PREVIOUS -> {
                if (builtInActive && playlist.size > 1) {
                    previousBuiltInTrack()
                } else {
                    dispatchHardwareMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                }
                return MediaLaunchResult(
                    success = true,
                    messageEn = "Switched to the previous track, Sir.",
                    messageBn = "আগের গান দেওয়া হয়েছে স্যার।"
                )
            }

            else -> {
                return MediaLaunchResult(false, "Unsupported transport command.", "এই কমান্ডটি সমর্থিত নয়।")
            }
        }
    }

    fun adjustVolumeControl(action: MediaControlAction): VolumeFeedbackResult {
        val am = audioManager
        if (am == null) {
            return VolumeFeedbackResult(50, false, "Audio service unavailable", "অডিও সার্ভিস পাওয়া যায়নি")
        }

        runCatching {
            when (action) {
                MediaControlAction.VOLUME_UP -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
                }
                MediaControlAction.VOLUME_DOWN -> {
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                    am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
                }
                MediaControlAction.VOLUME_MUTE -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
                    } else {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
                    }
                }
                MediaControlAction.VOLUME_UNMUTE -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
                    }
                }
                else -> Unit
            }
        }

        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val pct = ((cur * 100) / max).coerceIn(0, 100)
        val muted = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && am.isStreamMute(AudioManager.STREAM_MUSIC)) || cur == 0

        val (en, bn) = when (action) {
            MediaControlAction.VOLUME_UP -> "Volume raised to $pct%" to "সাউন্ড বাড়িয়ে $pct% করা হয়েছে"
            MediaControlAction.VOLUME_DOWN -> "Volume lowered to $pct%" to "ভলিউম কমিয়ে $pct% করা হয়েছে"
            MediaControlAction.VOLUME_MUTE -> "Media muted (0%)" to "সাউন্ড মিউট করা হয়েছে"
            MediaControlAction.VOLUME_UNMUTE -> "Media unmuted ($pct%)" to "সাউন্ড আনমিউট করা হয়েছে ($pct%)"
            else -> "Volume $pct%" to "ভলিউম $pct%"
        }
        return VolumeFeedbackResult(pct, muted, en, bn)
    }

    fun setVolumePercent(percent: Int): VolumeFeedbackResult {
        val am = audioManager
        if (am == null) {
            return VolumeFeedbackResult(percent, false, "Audio service unavailable", "অডিও সার্ভিস পাওয়া যায়নি")
        }
        val clamped = percent.coerceIn(0, 100)
        runCatching {
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = ((clamped / 100f) * max).toInt()
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, 0)
        }
        val muted = clamped == 0
        return VolumeFeedbackResult(
            percent = clamped,
            isMuted = muted,
            labelEn = "Media volume set to $clamped%",
            labelBn = "ভলিউম $clamped% সেট করা হয়েছে"
        )
    }

    private fun dispatchHardwareMediaKey(keyCode: Int) {
        val am = audioManager ?: return
        runCatching {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now + 15L, KeyEvent.ACTION_UP, keyCode, 0))
        }.onFailure { err ->
            Log.w(TAG, "Media key dispatch failed for $keyCode: ${err.message}")
        }
    }

    private fun startProgressTicker() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val mp = mediaPlayer ?: break
                val playing = runCatching { mp.isPlaying }.getOrDefault(false)
                val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(0L)
                _miniPlayerState.update { it.copy(isPlaying = playing, positionMs = pos) }
                if (!playing) break
                delay(500L)
            }
        }
    }

    private fun releaseMediaPlayerOnly() {
        progressJob?.cancel()
        progressJob = null
        synchronized(mediaPlayerLock) {
            val mp = mediaPlayer
            mediaPlayer = null
            if (mp != null) {
                runCatching { if (mp.isPlaying) mp.stop() }
                runCatching { mp.reset() }
                runCatching { mp.release() }
            }
        }
    }

    fun release() {
        closeBuiltInMiniPlayer()
    }
}
