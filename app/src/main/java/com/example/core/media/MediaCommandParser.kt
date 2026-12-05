package com.example.core.media

import java.util.Locale

enum class StreamingProvider(val label: String, val packageName: String) {
    YOUTUBE("YouTube", "com.google.android.youtube"),
    SPOTIFY("Spotify", "com.spotify.music"),
    YOUTUBE_MUSIC("YouTube Music", "com.google.android.apps.youtube.music")
}

enum class MediaControlAction {
    PAUSE,
    PLAY_RESUME,
    NEXT,
    PREVIOUS,
    VOLUME_UP,
    VOLUME_DOWN,
    VOLUME_MUTE,
    VOLUME_UNMUTE
}

sealed interface ParsedMediaIntent {
    data class PlayStreaming(
        val query: String,
        val provider: StreamingProvider,
        val isBangla: Boolean
    ) : ParsedMediaIntent

    data class PlayLocalAudio(
        val query: String,
        val isBangla: Boolean
    ) : ParsedMediaIntent

    data class GlobalControl(
        val action: MediaControlAction,
        val isBangla: Boolean
    ) : ParsedMediaIntent

    data class SetVolumePercent(
        val percent: Int,
        val isBangla: Boolean
    ) : ParsedMediaIntent
}

/**
 * Bilingual Bangla & English parser for:
 * 1. Universal media controls (Pause, Resume, Next, Previous, Volume Up/Down/Mute/Percent)
 * 2. Local offline audio search ("আমার ফোন থেকে [গান] বাজাও", "মিডিয়া প্লেয়ারে [গান] চালাও", "Play local song [Name]")
 * 3. YouTube & Spotify streaming playback ("ইউটিউবে [গান] বাজাও", "YouTube-এ [গান] চালাও", "Play [Song] on YouTube/Spotify")
 */
object MediaCommandParser {

    fun parse(rawInput: String): ParsedMediaIntent? {
        val text = rawInput.trim()
        if (text.isBlank()) return null
        val lower = text.lowercase(Locale.ROOT)
        val isBangla = text.any { it in '\u0980'..'\u09FF' }

        // 1. Universal Playback Controls (Pause / Resume / Next / Previous)
        parseTransportControl(text, lower)?.let { action ->
            return ParsedMediaIntent.GlobalControl(action, isBangla)
        }

        // 2. Universal Volume Controls (Up / Down / Mute / Unmute / Explicit %)
        parseVolumeControl(text, lower, isBangla)?.let { return it }

        // 3. Local Offline Music & Media Player commands
        parseLocalAudioCommand(text, lower, isBangla)?.let { return it }

        // 4. YouTube & Streaming App commands (Bangla + English)
        parseStreamingCommand(text, lower, isBangla)?.let { return it }

        return null
    }

    private fun parseTransportControl(text: String, lower: String): MediaControlAction? {
        val pauseMatches = listOf(
            "গানটা থামাও", "গান থামাও", "গান বন্ধ", "মিউজিক থামাও", "মিউজিক বন্ধ",
            "পজ করো", "পজ কর", "থামাও",
            "pause music", "pause song", "pause the song", "pause the music", "pause video",
            "stop music", "stop the music", "stop song", "stop the song", "stop playing"
        )
        if (lower == "pause" || lower == "pause it" || pauseMatches.any { text.contains(it) || lower.contains(it) }) {
            return MediaControlAction.PAUSE
        }

        val resumeMatches = listOf(
            "গানটা আবার চালাও", "গান আবার চালাও", "আবার চালাও", "গান চালু কর", "গানটা চালাও",
            "রিজিউম করো", "রিজিউম কর", "পুনরায় চালাও", "পুনরায় চালাও",
            "resume music", "resume song", "resume the song", "resume playing", "continue playing",
            "continue music", "unpause", "play again"
        )
        if (lower == "resume" || lower == "play" || lower == "play music" ||
            resumeMatches.any { text.contains(it) || lower.contains(it) }
        ) {
            return MediaControlAction.PLAY_RESUME
        }

        val nextMatches = listOf(
            "পরের গান দাও", "পরের গান", "পরেরটা দাও", "নেক্সট গান", "নেক্সট সং", "পরবর্তী গান",
            "next song", "next track", "next music", "skip song", "skip track", "skip this song", "play next"
        )
        if (lower == "next" || text == "নেক্সট" || nextMatches.any { text.contains(it) || lower.contains(it) }) {
            return MediaControlAction.NEXT
        }

        val prevMatches = listOf(
            "আগের গান দাও", "আগের গান", "আগেরটা দাও", "পূর্বের গান", "প্রিভিয়াস গান", "প্রিভিয়াস গান",
            "previous song", "previous track", "previous music", "last song", "play previous"
        )
        if (lower == "previous" || lower == "prev" || prevMatches.any { text.contains(it) || lower.contains(it) }) {
            return MediaControlAction.PREVIOUS
        }

        return null
    }

    private fun parseVolumeControl(text: String, lower: String, isBangla: Boolean): ParsedMediaIntent? {
        val mentionsAudioLevel = lower.contains("volume") || lower.contains("sound") ||
            lower.contains("mute") || lower.contains("unmute") ||
            lower.contains("louder") || lower.contains("quieter") ||
            text.contains("সাউন্ড") || text.contains("ভলিউম") ||
            text.contains("আওয়াজ") || text.contains("আওয়াজ") ||
            text.contains("মিউট") || text.contains("আনমিউট")

        if (!mentionsAudioLevel) return null

        // Unmute first (before "mute" substring check)
        if (lower.contains("unmute") || text.contains("আনমিউট")) {
            return ParsedMediaIntent.GlobalControl(MediaControlAction.VOLUME_UNMUTE, isBangla)
        }

        // Explicit percentage e.g. "volume 60%" or "ভলিউম ৫০%"
        val asciiDigitsText = convertBengaliDigitsToAscii(text)
        val pctMatch = Regex("(\\d{1,3})\\s*%?").find(asciiDigitsText)
        if (pctMatch != null && (lower.contains("volume") || lower.contains("sound") ||
                text.contains("সাউন্ড") || text.contains("ভলিউম"))
        ) {
            val pct = pctMatch.groupValues[1].toIntOrNull()?.coerceIn(0, 100)
            if (pct != null) {
                return ParsedMediaIntent.SetVolumePercent(pct, isBangla)
            }
        }

        // Mute
        if (lower.contains("mute") || text.contains("মিউট") ||
            ((text.contains("সাউন্ড") || text.contains("ভলিউম") || text.contains("আওয়াজ") || text.contains("আওয়াজ")) &&
                text.contains("বন্ধ"))
        ) {
            return ParsedMediaIntent.GlobalControl(MediaControlAction.VOLUME_MUTE, isBangla)
        }

        // Volume Up
        if (lower.contains("up") || lower.contains("increase") || lower.contains("raise") ||
            lower.contains("louder") || lower.contains("higher") ||
            text.contains("বাড়াও") || text.contains("বাড়াও") || text.contains("বাড়া") || text.contains("বাড়া") ||
            text.contains("বেশি")
        ) {
            return ParsedMediaIntent.GlobalControl(MediaControlAction.VOLUME_UP, isBangla)
        }

        // Volume Down
        if (lower.contains("down") || lower.contains("decrease") || lower.contains("lower") ||
            lower.contains("quieter") || lower.contains("softer") ||
            text.contains("কমাও") || text.contains("কমা") || text.contains("কম")
        ) {
            return ParsedMediaIntent.GlobalControl(MediaControlAction.VOLUME_DOWN, isBangla)
        }

        return null
    }

    private fun parseLocalAudioCommand(text: String, lower: String, isBangla: Boolean): ParsedMediaIntent.PlayLocalAudio? {
        // Bangla Pattern 1: "আমার ফোন থেকে [গান/সিঙ্গার] বাজাও/চালাও" or "ফোন থেকে [গান] বাজাও"
        val bnFromPhone = Regex(
            "^(?:আমার\\s+)?(?:ফোন|মোবাইল|ডিভাইস|স্টোরেজ)\\s+থেকে\\s+(.+?)(?:\\s+(?:গানটা|গান|অডিও|মিউজিক))?\\s*(?:বাজাও|চালাও|প্লে\\s*করো|প্লে\\s*কর|শোনাও|দাও)?$"
        )
        bnFromPhone.find(text)?.let { m ->
            val q = cleanMediaQuery(m.groupValues[1])
            if (q.isNotBlank()) return ParsedMediaIntent.PlayLocalAudio(q, isBangla = true)
        }

        // Bangla Pattern 2: "মিডিয়া প্লেয়ারে [গান] চালাও/বাজাও" (supports both য় and য+়)
        val bnMediaPlayer = Regex(
            "^(?:আমার\\s+)?(?:মিডি[য়য]়?া\\s*প্লে[য়য]়?ারে|মিডিয়া\\s*প্লেয়ারে|মিডিয়া\\s*প্লেয়ারে|অফলাইন\\s*(?:গান|মিউজিক)?|লোকাল\\s*(?:গান|মিউজিক)?)\\s+(.+?)(?:\\s+(?:গানটা|গান))?\\s*(?:বাজাও|চালাও|প্লে\\s*করো|প্লে\\s*কর|দাও)?$"
        )
        bnMediaPlayer.find(text)?.let { m ->
            val q = cleanMediaQuery(m.groupValues[1])
            if (q.isNotBlank()) return ParsedMediaIntent.PlayLocalAudio(q, isBangla = true)
        }

        // English Pattern 1: "Play local/offline song/music/audio [Name]"
        val enLocalPrefix = Regex(
            "^(?:please\\s+)?play\\s+(?:a\\s+|my\\s+)?(?:local|offline|downloaded)\\s+(?:song|music|audio|track|mp3)?\\s*(.+)$",
            RegexOption.IGNORE_CASE
        )
        enLocalPrefix.find(text)?.let { m ->
            val q = cleanMediaQuery(m.groupValues[1])
            if (q.isNotBlank()) return ParsedMediaIntent.PlayLocalAudio(q, isBangla = isBangla)
        }

        // English Pattern 2: "Play [Name] from my phone / on media player / locally / offline"
        val enFromPhone = Regex(
            "^(?:please\\s+)?play\\s+(.+?)\\s+(?:from\\s+(?:my\\s+)?(?:phone|device|storage|local)|on\\s+(?:my\\s+)?(?:media\\s+player|music\\s+player)|locally|offline)$",
            RegexOption.IGNORE_CASE
        )
        enFromPhone.find(text)?.let { m ->
            val q = cleanMediaQuery(m.groupValues[1])
            if (q.isNotBlank()) return ParsedMediaIntent.PlayLocalAudio(q, isBangla = isBangla)
        }

        // English Pattern 3: "Play from phone [Name]"
        val enFromPhonePrefix = Regex(
            "^(?:please\\s+)?play\\s+from\\s+(?:my\\s+)?(?:phone|device|storage|media\\s+player)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        enFromPhonePrefix.find(text)?.let { m ->
            val q = cleanMediaQuery(m.groupValues[1])
            if (q.isNotBlank()) return ParsedMediaIntent.PlayLocalAudio(q, isBangla = isBangla)
        }

        return null
    }

    private fun parseStreamingCommand(text: String, lower: String, isBangla: Boolean): ParsedMediaIntent.PlayStreaming? {
        // 1. Bangla YouTube / Spotify / YT Music prefixes:
        // "ইউটিউবে [গান] বাজাও", "YouTube-এ [গান] চালাও", "স্পটিফাইতে [গান] বাজাও"
        val bnStreamingPrefix = Regex(
            "^(?:(ইউটিউব\\s*মিউজিক(?:ে|-এ|\\s*এ)?|youtube\\s*music(?:ে|-এ|\\s*এ)?)|(স্পটিফাই(?:তে|এ|-এ|-তে)?|spotify(?:তে|-এ|\\s*এ)?)|(ইউটিউব(?:ে|-এ|\\s*এ)?|youtube(?:ে|-এ|\\s*এ)?))\\s+(.+?)(?:\\s+(?:গানটা|গান|ভিডিও))?\\s*(?:বাজাও|চালাও|প্লে\\s*করো|প্লে\\s*কর|শোনাও|দাও|সার্চ\\s*করো)?$",
            RegexOption.IGNORE_CASE
        )
        bnStreamingPrefix.find(text)?.let { m ->
            val provider = when {
                m.groupValues[1].isNotBlank() -> StreamingProvider.YOUTUBE_MUSIC
                m.groupValues[2].isNotBlank() -> StreamingProvider.SPOTIFY
                else -> StreamingProvider.YOUTUBE
            }
            val q = cleanMediaQuery(m.groupValues[4])
            if (q.isNotBlank()) return ParsedMediaIntent.PlayStreaming(q, provider, isBangla = true)
        }

        // 2. Bangla suffix form: "[গান] ইউটিউবে বাজাও" / "[গান] স্পটিফাইতে চালাও"
        val bnStreamingSuffix = Regex(
            "^(.+?)\\s+(?:(ইউটিউব\\s*মিউজিক(?:ে|-এ)?|youtube\\s*music)|(স্পটিফাই(?:তে|-এ)?|spotify)|(ইউটিউব(?:ে|-এ)?|youtube))\\s*(?:বাজাও|চালাও|প্লে\\s*করো|দাও)$",
            RegexOption.IGNORE_CASE
        )
        bnStreamingSuffix.find(text)?.let { m ->
            val provider = when {
                m.groupValues[2].isNotBlank() -> StreamingProvider.YOUTUBE_MUSIC
                m.groupValues[3].isNotBlank() -> StreamingProvider.SPOTIFY
                else -> StreamingProvider.YOUTUBE
            }
            val q = cleanMediaQuery(m.groupValues[1])
            if (q.isNotBlank()) return ParsedMediaIntent.PlayStreaming(q, provider, isBangla = true)
        }

        // 3. English explicit provider: "Play/Watch [Song] on YouTube / Spotify / YouTube Music"
        val enWithProvider = Regex(
            "^(?:please\\s+)?(?:play|watch|listen\\s+to|search)\\s+(.+?)\\s+(?:on|in|via)\\s+(youtube\\s+music|yt\\s+music|spotify|youtube)$",
            RegexOption.IGNORE_CASE
        )
        enWithProvider.find(text)?.let { m ->
            val q = cleanMediaQuery(m.groupValues[1])
            val pRaw = m.groupValues[2].lowercase(Locale.ROOT)
            val provider = when {
                pRaw.contains("music") -> StreamingProvider.YOUTUBE_MUSIC
                pRaw.contains("spotify") -> StreamingProvider.SPOTIFY
                else -> StreamingProvider.YOUTUBE
            }
            if (q.isNotBlank()) return ParsedMediaIntent.PlayStreaming(q, provider, isBangla = isBangla)
        }

        // 4. English provider prefix: "YouTube [Song]" / "Spotify [Song]"
        val enProviderPrefix = Regex(
            "^(youtube\\s+music|spotify|youtube)\\s+(?:play\\s+)?(.+)$",
            RegexOption.IGNORE_CASE
        )
        enProviderPrefix.find(text)?.let { m ->
            val pRaw = m.groupValues[1].lowercase(Locale.ROOT)
            val q = cleanMediaQuery(m.groupValues[2])
            val provider = when {
                pRaw.contains("music") -> StreamingProvider.YOUTUBE_MUSIC
                pRaw.contains("spotify") -> StreamingProvider.SPOTIFY
                else -> StreamingProvider.YOUTUBE
            }
            if (q.isNotBlank() && q.lowercase(Locale.ROOT) !in setOf("open", "app")) {
                return ParsedMediaIntent.PlayStreaming(q, provider, isBangla = isBangla)
            }
        }

        // 5. Generic Bangla play command: "[গান/সিঙ্গার] বাজাও" / "একটা পুরনো দিনের গান শুনিয়ে দাও" / "[গান] শোনাও"
        val isAcapellaSelfSing = text.contains("নিজের গলা") || text.contains("তোমার গলা") ||
            lower.contains("sing me") || lower.contains("your own voice")
        if (!isAcapellaSelfSing) {
            val bnGenericPlay = Regex(
                "^(.+?)(?:\\s+(?:গানটা|গান|সংগীত|সঙ্গীত))?\\s+(?:বাজাও|বাজিয়ে\\s*দাও|বাজিয়ে\\s*দাও|শুনিয়ে\\s*দাও|শুনিয়ে\\s*দাও|শোনাও|শোনাতে\\s*পারো)$"
            )
            bnGenericPlay.find(text)?.let { m ->
                val rawGroup = m.groupValues[1]
                val mentionsSong = text.contains("গান") || text.contains("সংগীত") || text.contains("সঙ্গীত") ||
                    text.contains("বাজাও") || text.contains("বাজিয়ে") || text.contains("বাজিয়ে")
                if (mentionsSong && !rawGroup.contains("কবিতা") && !rawGroup.contains("গল্প") &&
                    !rawGroup.contains("অ্যালার্ম") && !rawGroup.contains("রিমাইন্ডার")
                ) {
                    val cleaned = cleanBanglaSongQuery(rawGroup)
                    if (cleaned.isNotBlank()) {
                        return ParsedMediaIntent.PlayStreaming(cleaned, StreamingProvider.YOUTUBE, isBangla = true)
                    }
                }
            }

            // Catch phrasing like "ঠিক আছে একটা পুরনো দিনের গান চালাও / দাও"
            val bnSongAction = Regex("^(.+?)\\s+(?:গানটা|গান|সংগীত|সঙ্গীত)\\s*(?:চালাও|চালিয়ে\\s*দাও|চালিয়ে\\s*দাও|দাও|প্লে\\s*করো|প্লে\\s*কর)$")
            bnSongAction.find(text)?.let { m ->
                val cleaned = cleanBanglaSongQuery(m.groupValues[1])
                if (cleaned.isNotBlank()) {
                    return ParsedMediaIntent.PlayStreaming(cleaned, StreamingProvider.YOUTUBE, isBangla = true)
                }
            }
        }

        // 6. Generic English play command: "Play [Artist/Song]" (defaults to YouTube direct play)
        val enGenericPlay = Regex("^(?:please\\s+)?(?:play|watch)\\s+(.+)$", RegexOption.IGNORE_CASE)
        enGenericPlay.find(text)?.let { m ->
            val q = cleanMediaQuery(m.groupValues[1])
            if (q.isNotBlank()) {
                return ParsedMediaIntent.PlayStreaming(q, StreamingProvider.YOUTUBE, isBangla = isBangla)
            }
        }

        return null
    }

    private fun cleanBanglaSongQuery(raw: String): String {
        val stripped = raw
            .replace(Regex("^(?:ঠিক\\s*আছে|আচ্ছা|হ্যাঁ|ওকে|জার্ভিস|হে\\s*জার্ভিস|প্লিজ|আমাকে|আমার\\s*জন্য|তোমার|তুমি)\\s*[,।-]?\\s*"), "")
            .replace(Regex("^(?:ঠিক\\s*আছে|আচ্ছা|হ্যাঁ|ওকে|আমাকে|আমার\\s*জন্য)\\s*[,।-]?\\s*"), "")
            .replace(Regex("\\b(?:একটা|একটি|কোনো|কোন|ভালো)\\b"), "")
            .replace(Regex("একটা|একটি"), "")
            .replace(Regex("\\s+"), " ")
            .trim(' ', '-', ',', '.', '।', ':', '"', '\'')
        return when {
            stripped.isBlank() -> "পুরনো দিনের বাংলা গান"
            stripped.contains("গান") || stripped.contains("সংগীত") || stripped.contains("সঙ্গীত") -> stripped
            else -> "$stripped বাংলা গান"
        }
    }

    private fun cleanMediaQuery(raw: String): String {
        return raw.trim()
            .removePrefix("song ")
            .removePrefix("the song ")
            .removePrefix("music ")
            .removePrefix("video ")
            .removePrefix("for ")
            .trim(' ', '-', ',', '.', ':', '"', '\'', '“', '”')
    }

    private fun convertBengaliDigitsToAscii(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            if (ch in '\u09E6'..'\u09EF') {
                sb.append(('0'.code + (ch.code - '\u09E6'.code)).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }
}
