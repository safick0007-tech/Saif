package com.example.core.ai

import android.util.Log
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.LinkedHashMap

private const val ROTATOR_TAG = "GeminiKeyRotator"
private const val PLACEHOLDER_KEY = "GEMINI_API_KEY_DEFAULT_VALUE"

/**
 * Live observable snapshot of the Gemini Multi-Key Rotation pool for Control & HUD badges.
 */
data class GeminiRotatorSnapshot(
    val totalKeys: Int = 0,
    val activeKeys: Int = 0,
    val restingKeys: Int = 0,
    val nextRecoverySec: Int = 0,
    val lastRotationNotice: String? = null
) {
    val allExhausted: Boolean
        get() = totalKeys > 0 && activeKeys == 0
}

/**
 * Centralized thread-safe Singleton for Pure Gemini Multi-Key Auto-Rotation across:
 * - Gemini Studio TTS (`gemini-2.5-flash-preview-tts` / TTS fallback chain)
 * - Live Soul WebSocket (`BidiGenerateContent`)
 * - Direct Gemini REST Chat Fallback (`DirectGeminiRestClient`)
 * - Holo-Canvas Image & Imagen Generation (`HoloCanvasEngine`)
 *
 * Key behavior:
 * - Parses comma- or newline-separated keys, trims whitespace, ignores empty entries, deduplicates.
 * - Tracks each key independently (`active` or `cooldownUntilMs` timestamp).
 * - On HTTP 429 (quota/rate limit) or HTTP 403 (key invalid/blocked):
 *     1) Marks ONLY that specific key on a 5-minute cooldown.
 *     2) Silently advances round-robin cursor to the next active key for immediate auto-retry.
 */
enum class GeminiKeyBucket {
    GENERAL,
    TTS,
    LIVE
}

object GeminiKeyRotator {

    const val COOLDOWN_DURATION_MS: Long = 45L * 1000L // 45s per RPM-limited key (free-tier RPM resets every 60s!)
    const val AUTH_COOLDOWN_DURATION_MS: Long = 5L * 60L * 1000L // 5 min for invalid/403 keys
    const val ALL_KEYS_RESTING_MESSAGE: String =
        "All Gemini keys resting — retrying soon or switch to Live Soul"

    private data class KeyState(
        val key: String,
        var cooldownUntilMs: Long = 0L,
        var lastFailureCode: Int = 0,
        val bucketCooldowns: MutableMap<GeminiKeyBucket, Long> = mutableMapOf()
    ) {
        fun cooldownFor(bucket: GeminiKeyBucket): Long {
            return if (bucket == GeminiKeyBucket.GENERAL) {
                cooldownUntilMs
            } else {
                bucketCooldowns[bucket] ?: 0L
            }
        }

        fun setCooldown(bucket: GeminiKeyBucket, untilMs: Long, code: Int) {
            lastFailureCode = code
            if (code == 403 || code == 401) {
                // Invalid/blocked key fails across all buckets
                cooldownUntilMs = untilMs
                GeminiKeyBucket.entries.forEach { bucketCooldowns[it] = untilMs }
            } else if (bucket == GeminiKeyBucket.GENERAL) {
                cooldownUntilMs = untilMs
                bucketCooldowns[GeminiKeyBucket.GENERAL] = untilMs
            } else {
                // Rate-limit (429) on TTS never bans Live Soul or Chat, and vice versa!
                bucketCooldowns[bucket] = untilMs
            }
        }

        fun clearCooldown(bucket: GeminiKeyBucket) {
            lastFailureCode = 0
            if (bucket == GeminiKeyBucket.GENERAL) {
                cooldownUntilMs = 0L
                bucketCooldowns[GeminiKeyBucket.GENERAL] = 0L
            } else {
                bucketCooldowns[bucket] = 0L
            }
        }
    }

    private val lock = Any()
    private val keyStates = LinkedHashMap<String, KeyState>()
    private var roundRobinCursor: Int = 0
    private var lastNotice: String? = null

    private val _snapshot = MutableStateFlow(GeminiRotatorSnapshot())
    val snapshot: StateFlow<GeminiRotatorSnapshot> = _snapshot.asStateFlow()

    /**
     * Parses a multi-key text field (comma, semicolon, whitespace, or newline separated) into a clean,
     * deduplicated list of non-blank API keys.
     */
    fun parseKeys(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw
            .split(',', '\n', '\r', ';', ' ', '\t')
            .map { token ->
                token.trim()
                    .trim('"', '\'')
                    .replace("\\s+".toRegex(), "")
            }
            .filter { candidate ->
                candidate.isNotBlank() &&
                    !candidate.equals(PLACEHOLDER_KEY, ignoreCase = true)
            }
            .distinct()
    }

    /**
     * Normalizes a raw multi-key user input for clean multi-line persistence (one key per line).
     */
    fun normalizeStorageString(raw: String?): String {
        return parseKeys(raw).joinToString("\n")
    }

    /**
     * Parses optional build-time `BuildConfig.GEMINI_API_KEY` (supports single or comma-separated keys).
     */
    fun parseBuildConfigKeys(): List<String> {
        val fromBuild = runCatching { BuildConfig.GEMINI_API_KEY.trim() }.getOrDefault("")
        return parseKeys(fromBuild)
    }

    /**
     * Syncs the active key pool from a raw multi-key string (or falls back to BuildConfig if blank).
     * Preserves existing cooldown timestamps for keys that remain in the pool so cooldowns are never
     * accidentally wiped when settings re-emit.
     */
    fun syncFromRaw(rawKeys: String?, includeBuildFallback: Boolean = true): List<String> {
        val parsedUser = parseKeys(rawKeys)
        val effective = when {
            parsedUser.isNotEmpty() -> parsedUser
            includeBuildFallback -> parseBuildConfigKeys()
            else -> emptyList()
        }
        synchronized(lock) {
            updatePoolLocked(effective)
            refreshSnapshotLocked()
            return keyStates.keys.toList()
        }
    }

    /**
     * Replaces the pool explicitly (e.g., when user clicks Save or Clear in the Control tab).
     * Clears previous cooldowns when the user explicitly re-saves keys.
     */
    fun replaceKeys(rawKeys: String?, resetCooldowns: Boolean = false): List<String> {
        val parsed = parseKeys(rawKeys)
        val effective = if (parsed.isNotEmpty()) parsed else parseBuildConfigKeys()
        synchronized(lock) {
            if (resetCooldowns) {
                keyStates.clear()
                roundRobinCursor = 0
                lastNotice = null
            }
            updatePoolLocked(effective)
            refreshSnapshotLocked()
            return keyStates.keys.toList()
        }
    }

    /**
     * Returns a single currently active key (or the earliest-recovering key if all are resting),
     * without advancing the retry loop. Always guarantees a SINGLE key (never comma/newline joined).
     */
    fun peekActiveKey(rawKeys: String? = null, includeBuildFallback: Boolean = true): String {
        synchronized(lock) {
            ensureSyncedForCallLocked(rawKeys, includeBuildFallback)
            val now = System.currentTimeMillis()
            val ordered = buildRoundRobinActiveListLocked(now, GeminiKeyBucket.GENERAL)
            refreshSnapshotLocked(now)
            if (ordered.isNotEmpty()) return ordered.first()
            return keyStates.values.minByOrNull { it.cooldownUntilMs }?.key.orEmpty()
        }
    }

    /**
     * Returns all currently ACTIVE (non-cooldown) keys in round-robin order for the given service bucket,
     * and advances the cursor by 1 so consecutive requests spread evenly across all configured keys.
     */
    fun acquireCandidateOrder(
        rawKeys: String? = null,
        includeBuildFallback: Boolean = true,
        bucket: GeminiKeyBucket = GeminiKeyBucket.GENERAL
    ): List<String> {
        synchronized(lock) {
            ensureSyncedForCallLocked(rawKeys, includeBuildFallback)
            val now = System.currentTimeMillis()
            val ordered = buildRoundRobinActiveListLocked(now, bucket)
            if (ordered.isNotEmpty() && keyStates.size > 1) {
                roundRobinCursor = (roundRobinCursor + 1) % keyStates.size
            }
            refreshSnapshotLocked(now)
            return ordered
        }
    }

    /**
     * Returns ALL configured keys ordered by earliest cooldown recovery (active keys first, then
     * soonest-recovering keys) so high-priority services like TTS/Live can still attempt a fresh
     * model or fallback channel instead of giving up early.
     */
    fun acquireAllKeysPrioritized(
        rawKeys: String? = null,
        includeBuildFallback: Boolean = true,
        bucket: GeminiKeyBucket = GeminiKeyBucket.GENERAL
    ): List<String> {
        synchronized(lock) {
            ensureSyncedForCallLocked(rawKeys, includeBuildFallback)
            val now = System.currentTimeMillis()
            val active = buildRoundRobinActiveListLocked(now, bucket)
            val activeSet = active.toHashSet()
            val resting = keyStates.values
                .filter { it.key !in activeSet }
                .sortedBy { it.cooldownFor(bucket) }
                .map { it.key }
            if (active.isNotEmpty() && keyStates.size > 1) {
                roundRobinCursor = (roundRobinCursor + 1) % keyStates.size
            }
            refreshSnapshotLocked(now)
            return active + resting
        }
    }

    /**
     * Marks ONLY the specified key on cooldown in the requested service bucket after HTTP 429 or 403.
     */
    fun markKeyCooldown(
        key: String,
        httpCode: Int,
        reason: String = "",
        cooldownMs: Long = if (httpCode == 403 || httpCode == 401) AUTH_COOLDOWN_DURATION_MS else COOLDOWN_DURATION_MS,
        bucket: GeminiKeyBucket = GeminiKeyBucket.GENERAL
    ) {
        val clean = key.trim()
        if (clean.isBlank()) return
        synchronized(lock) {
            val now = System.currentTimeMillis()
            val state = keyStates.getOrPut(clean) { KeyState(clean) }
            state.setCooldown(bucket, now + cooldownMs, httpCode)

            val keysList = keyStates.keys.toList()
            val failedIdx = keysList.indexOf(clean)
            if (failedIdx >= 0 && keysList.isNotEmpty()) {
                roundRobinCursor = (failedIdx + 1) % keysList.size
            }

            val activeLeft = keyStates.values.count { now >= it.cooldownFor(bucket) }
            lastNotice = if (activeLeft > 0) {
                "Switched Gemini key automatically ($activeLeft/${keyStates.size} active)"
            } else {
                ALL_KEYS_RESTING_MESSAGE
            }
            Log.w(
                ROTATOR_TAG,
                "Key #${failedIdx + 1} [${bucket.name}] placed on ${cooldownMs / 1000}s cooldown (HTTP $httpCode). Active remaining: $activeLeft/${keyStates.size}. Detail: ${reason.take(120)}"
            )
            refreshSnapshotLocked(now)
        }
    }

    /**
     * Clears any cooldown on a key that just succeeded.
     */
    fun markKeySuccess(key: String, bucket: GeminiKeyBucket = GeminiKeyBucket.GENERAL) {
        val clean = key.trim()
        if (clean.isBlank()) return
        synchronized(lock) {
            val state = keyStates[clean]
            state?.clearCooldown(bucket)
            lastNotice = null
            refreshSnapshotLocked()
        }
    }

    fun hasAnyConfiguredKeys(rawKeys: String? = null, includeBuildFallback: Boolean = true): Boolean {
        synchronized(lock) {
            ensureSyncedForCallLocked(rawKeys, includeBuildFallback)
            refreshSnapshotLocked()
            return keyStates.isNotEmpty()
        }
    }

    fun isAllKeysExhausted(
        rawKeys: String? = null,
        includeBuildFallback: Boolean = true,
        bucket: GeminiKeyBucket = GeminiKeyBucket.GENERAL
    ): Boolean {
        synchronized(lock) {
            ensureSyncedForCallLocked(rawKeys, includeBuildFallback)
            val now = System.currentTimeMillis()
            refreshSnapshotLocked(now)
            return keyStates.isNotEmpty() && keyStates.values.none { now >= it.cooldownFor(bucket) }
        }
    }

    fun getTotalKeyCount(rawKeys: String? = null, includeBuildFallback: Boolean = true): Int {
        synchronized(lock) {
            ensureSyncedForCallLocked(rawKeys, includeBuildFallback)
            refreshSnapshotLocked()
            return keyStates.size
        }
    }

    fun getActiveKeyCount(
        rawKeys: String? = null,
        includeBuildFallback: Boolean = true,
        bucket: GeminiKeyBucket = GeminiKeyBucket.GENERAL
    ): Int {
        synchronized(lock) {
            ensureSyncedForCallLocked(rawKeys, includeBuildFallback)
            val now = System.currentTimeMillis()
            refreshSnapshotLocked(now)
            return keyStates.values.count { now >= it.cooldownFor(bucket) }
        }
    }

    /**
     * Formats the clean Control tab status badge text showing loaded/active key count.
     */
    fun formatControlStatusBadge(rawInput: String?, hasBuildKey: Boolean): String {
        val parsed = parseKeys(rawInput)
        val total = parsed.size
        val now = System.currentTimeMillis()
        synchronized(lock) {
            val active = if (total > 0) {
                parsed.count { k ->
                    val st = keyStates[k]
                    st == null || now >= st.cooldownUntilMs
                }
            } else {
                0
            }
            return when {
                total > 1 && active == total ->
                    "$total Gemini Keys Active • Auto-Rotation Ready"
                total > 1 && active > 0 ->
                    "$active/$total Gemini Keys Active • Auto-Rotation Ready"
                total > 1 && active == 0 ->
                    "$total Gemini Keys Loaded • Resting (Retrying Soon)"
                total == 1 && active == 1 ->
                    "1 Gemini Key Active • Add 2+ Keys for Auto-Rotation"
                total == 1 && active == 0 ->
                    "1 Gemini Key Resting • Add More Keys for Zero-Wait Rotation"
                hasBuildKey ->
                    "1 Build Gemini Key Active • Paste Extra Keys for Auto-Rotation"
                else ->
                    "0 Gemini Keys Loaded • Paste keys separated by commas or new lines"
            }
        }
    }

    /**
     * Helper to check whether an HTTP status code or error message indicates quota/rate-limit (429)
     * or invalid/blocked key (403) that should trigger immediate key cooldown + auto-rotation.
     */
    fun isRotatableHttpCode(code: Int?): Boolean = code == 429 || code == 403

    fun isRotatableErrorDetail(code: Int?, detail: String?): Boolean {
        if (code == 429 || code == 403) return true
        val lower = detail.orEmpty().lowercase()
        return lower.contains("429") ||
            lower.contains("resource_exhausted") ||
            lower.contains("quota") ||
            lower.contains("rate limit") ||
            lower.contains("too many requests") ||
            lower.contains("http 403") ||
            lower.contains("permission_denied") ||
            lower.contains("api_key_invalid") ||
            lower.contains("api key not valid") ||
            lower.contains("api key expired")
    }

    /**
     * Syncs the pool smartly when a caller supplies `rawKeys`:
     * - If `rawKeys` has 2+ keys, sync the full pool from it.
     * - If `rawKeys` has 1 key that is ALREADY in our multi-key pool, keep the full multi-key pool
     *   intact (so callers that passed a single resolved key still rotate across ALL saved keys!).
     * - If `rawKeys` has 1 brand-new key not in the pool, sync it into the pool.
     * - If `rawKeys` is blank and pool is empty, try BuildConfig fallback if enabled.
     */
    private fun ensureSyncedForCallLocked(rawKeys: String?, includeBuildFallback: Boolean) {
        val parsed = parseKeys(rawKeys)
        when {
            parsed.size >= 2 -> updatePoolLocked(parsed)
            parsed.size == 1 -> {
                val single = parsed.first()
                if (!keyStates.containsKey(single)) {
                    if (keyStates.isEmpty()) {
                        updatePoolLocked(parsed)
                    } else {
                        // Add the override key to the pool without discarding saved sibling keys
                        keyStates[single] = KeyState(single)
                    }
                }
            }
            keyStates.isEmpty() && includeBuildFallback -> {
                val buildKeys = parseBuildConfigKeys()
                if (buildKeys.isNotEmpty()) {
                    updatePoolLocked(buildKeys)
                }
            }
        }
    }

    private fun updatePoolLocked(newKeys: List<String>) {
        val previous = LinkedHashMap(keyStates)
        keyStates.clear()
        for (k in newKeys) {
            val existing = previous[k]
            keyStates[k] = existing ?: KeyState(k)
        }
        if (keyStates.isEmpty()) {
            roundRobinCursor = 0
        } else if (roundRobinCursor >= keyStates.size) {
            roundRobinCursor = 0
        }
    }

    private fun buildRoundRobinActiveListLocked(
        now: Long,
        bucket: GeminiKeyBucket = GeminiKeyBucket.GENERAL
    ): List<String> {
        if (keyStates.isEmpty()) return emptyList()
        val all = keyStates.values.toList()
        val size = all.size
        val start = roundRobinCursor.coerceIn(0, size - 1)
        val result = ArrayList<String>(size)
        for (offset in 0 until size) {
            val slot = all[(start + offset) % size]
            val until = slot.cooldownFor(bucket)
            if (now >= until) {
                slot.clearCooldown(bucket)
                result.add(slot.key)
            }
        }
        return result
    }

    private fun refreshSnapshotLocked(now: Long = System.currentTimeMillis()) {
        val total = keyStates.size
        var active = 0
        var soonestRecoveryMs = Long.MAX_VALUE
        for (slot in keyStates.values) {
            if (now >= slot.cooldownUntilMs) {
                slot.cooldownUntilMs = 0L
                active++
            } else {
                val remain = slot.cooldownUntilMs - now
                if (remain < soonestRecoveryMs) soonestRecoveryMs = remain
            }
        }
        val resting = (total - active).coerceAtLeast(0)
        val nextSec = if (active == 0 && total > 0 && soonestRecoveryMs < Long.MAX_VALUE) {
            ((soonestRecoveryMs + 999L) / 1000L).toInt().coerceAtLeast(1)
        } else {
            0
        }
        _snapshot.value = GeminiRotatorSnapshot(
            totalKeys = total,
            activeKeys = active,
            restingKeys = resting,
            nextRecoverySec = nextSec,
            lastRotationNotice = lastNotice
        )
    }
}
