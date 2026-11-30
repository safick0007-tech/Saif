package com.example.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.example.data.AssistantSettings

enum class JarvisModelGender(val label: String) {
    MALE("MALE"),
    FEMALE("FEMALE")
}

enum class JarvisVoiceMode(val id: String, val label: String) {
    AUTO("AUTO", "Auto Match Theme"),
    MALE("MALE", "Male"),
    FEMALE("FEMALE", "Female");

    companion object {
        fun fromId(id: String): JarvisVoiceMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AUTO
    }
}

data class JarvisThemePalette(
    val model: JarvisThemeModel,
    // Deep HUD background atmosphere
    val bgCenter: Color,
    val bgMid: Color,
    val bgDeep: Color,
    val panelDark: Color,
    val glassSurface: Color,
    val glassElevated: Color,
    // Primary neon & secondary metallic accent
    val primary: Color,
    val primaryBright: Color,
    val primaryDim: Color,
    val primaryGlow: Color,
    val accent: Color,
    val accentBright: Color,
    val accentDim: Color,
    val accentGlow: Color,
    // Reactor chassis metallic bevel & coil windings
    val chassisDark: Color,
    val chassisMid: Color,
    val chassisLight: Color,
    val chassisSpec: Color,
    val coilDark: Color,
    val coilMid: Color,
    val coilBright: Color,
    // Core plasma & curved holographic captions
    val plasmaCell: Color,
    val plasmaCore: Color,
    val captionStart: Color,
    val captionMid: Color,
    val captionGlint: Color,
    val captionHalo: Color,
    // Borders & readable HUD typography
    val borderPrimary: Color,
    val borderAccent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textMuted: Color,
    val statusActive: Color,
    // Holographic wireframe face & flowing hair colors
    val headBackTop: Color,
    val headBackMid: Color,
    val headWirePrimary: Color,
    val headWireBright: Color,
    val headHairPrimary: Color,
    val headHairSecondary: Color
)

/**
 * The 7 Live Animated Mark-LVII HUD Models (3 Male + 4 Female) with exact color palettes
 * and auto-matched ElevenLabs Multilingual v2 Voice IDs.
 */
enum class JarvisThemeModel(
    val id: String,
    val displayName: String,
    val tagline: String,
    val gender: JarvisModelGender,
    val defaultElevenLabsVoiceId: String,
    val voiceDescription: String,
    val swatchPrimary: Color,
    val swatchAccent: Color
) {
    CLASSIC_JARVIS(
        id = "CLASSIC_JARVIS",
        displayName = "Classic JARVIS",
        tagline = "Tech Blue & Brushed Gold",
        gender = JarvisModelGender.MALE,
        defaultElevenLabsVoiceId = "pNInz6obpgDQGcFmaJgB",
        voiceDescription = "Deep, authoritative Iron Man JARVIS tone",
        swatchPrimary = Color(0xFF00F0FF),
        swatchAccent = Color(0xFFFFD700)
    ),
    CRIMSON_ARMOR(
        id = "CRIMSON_ARMOR",
        displayName = "Crimson Armor",
        tagline = "Fiery Iron Red & Armored Gold",
        gender = JarvisModelGender.MALE,
        defaultElevenLabsVoiceId = "VR6AewLTigWG4xSOukaG",
        voiceDescription = "Powerful, commanding deep male armor AI",
        swatchPrimary = Color(0xFFFF0909),
        swatchAccent = Color(0xFFFFB000)
    ),
    STEALTH_SHADOW(
        id = "STEALTH_SHADOW",
        displayName = "Stealth Shadow",
        tagline = "Obsidian & Neon Emerald Matrix",
        gender = JarvisModelGender.MALE,
        defaultElevenLabsVoiceId = "TxGEqnHWrfWFTfGW9XjX",
        voiceDescription = "Deep, calm tactical stealth male voice",
        swatchPrimary = Color(0xFF00FF66),
        swatchAccent = Color(0xFF9BB83E)
    ),
    FRIDAY_ROSE(
        id = "FRIDAY_ROSE",
        displayName = "FRIDAY Rose",
        tagline = "Rose Gold & Pink Neon Crystal",
        gender = JarvisModelGender.FEMALE,
        defaultElevenLabsVoiceId = "EXAVITQu4vr4xnSDxMaL",
        voiceDescription = "Warm, enchanting FRIDAY female voice",
        swatchPrimary = Color(0xFFFF007F),
        swatchAccent = Color(0xFFE2A19E)
    ),
    NOVA_VIOLET(
        id = "NOVA_VIOLET",
        displayName = "Nova Violet",
        tagline = "Cosmic Violet & Cyber Cyan Galaxy",
        gender = JarvisModelGender.FEMALE,
        defaultElevenLabsVoiceId = "21m00Tcm4TlvDq8ikWAM",
        voiceDescription = "Crisp, expressive futuristic female voice",
        swatchPrimary = Color(0xFF8A2BE2),
        swatchAccent = Color(0xFF00FFFF)
    ),
    AURORA_PEARL(
        id = "AURORA_PEARL",
        displayName = "Aurora Pearl",
        tagline = "Frost Silver, Ice Blue & Diamond",
        gender = JarvisModelGender.FEMALE,
        defaultElevenLabsVoiceId = "AZnzlk1XvdvUeBnXmlld",
        voiceDescription = "Soft, serene crystalline female voice",
        swatchPrimary = Color(0xFFA5F3FC),
        swatchAccent = Color(0xFFEAF4FF)
    ),
    AERO_GLOW(
        id = "AERO_GLOW",
        displayName = "Aero Glow",
        tagline = "Rose Gold, Sapphire & Glossy Bubbles",
        gender = JarvisModelGender.FEMALE,
        defaultElevenLabsVoiceId = "MF3mGyEYCl7XYWbV9V6O",
        voiceDescription = "Lively, sweet, enchanting iridescent voice",
        swatchPrimary = Color(0xFF007FFF),
        swatchAccent = Color(0xFFE8A4A0)
    );

    val palette: JarvisThemePalette
        get() = when (this) {
            CLASSIC_JARVIS -> JarvisThemePalette(
                model = this,
                bgCenter = Color(0xFF0A243B),
                bgMid = Color(0xFF071322),
                bgDeep = Color(0xFF040B14),
                panelDark = Color(0xFF0A1B2E),
                glassSurface = Color(0xCC0D2238),
                glassElevated = Color(0xE0112C48),
                primary = Color(0xFF00F0FF),
                primaryBright = Color(0xFFB8F8FF),
                primaryDim = Color(0xFF008BA3),
                primaryGlow = Color(0x4400F0FF),
                accent = Color(0xFFFFD700),
                accentBright = Color(0xFFFFE57F),
                accentDim = Color(0xFF8C6B1F),
                accentGlow = Color(0x44FFD700),
                chassisDark = Color(0xFF5C4514),
                chassisMid = Color(0xFFDAB655),
                chassisLight = Color(0xFFFFF0B3),
                chassisSpec = Color(0xFFFFF7D6),
                coilDark = Color(0xFF563F10),
                coilMid = Color(0xFFB58E35),
                coilBright = Color(0xFFFFE07A),
                plasmaCell = Color(0xFFC2FBFF),
                plasmaCore = Color(0xFFE8FDFF),
                captionStart = Color(0xFFE0FFFF),
                captionMid = Color(0xFF00F0FF),
                captionGlint = Color(0xFFFFF1C2),
                captionHalo = Color(0xFF00F0FF),
                borderPrimary = Color(0x5500F0FF),
                borderAccent = Color(0x88FFD700),
                textPrimary = Color(0xFFEAF7FF),
                textSecondary = Color(0xFF96BED4),
                textMuted = Color(0xFF5D849C),
                statusActive = Color(0xFF00E676),
                headBackTop = Color(0xEB041320),
                headBackMid = Color(0xD8030F1B),
                headWirePrimary = Color(0xFF00F0FF),
                headWireBright = Color(0xFFC8FDFF),
                headHairPrimary = Color(0xFF00F0FF),
                headHairSecondary = Color(0xFFFFD700)
            )

            CRIMSON_ARMOR -> JarvisThemePalette(
                model = this,
                bgCenter = Color(0xFF33090E),
                bgMid = Color(0xFF1A0508),
                bgDeep = Color(0xFF0D0204),
                panelDark = Color(0xFF23080B),
                glassSurface = Color(0xCC2A0B0F),
                glassElevated = Color(0xE03A1015),
                primary = Color(0xFFFF1A1A),
                primaryBright = Color(0xFFFF9E8C),
                primaryDim = Color(0xFF990707),
                primaryGlow = Color(0x48FF0909),
                accent = Color(0xFFFFB000),
                accentBright = Color(0xFFFFE07A),
                accentDim = Color(0xFF8C5B00),
                accentGlow = Color(0x48FFB000),
                chassisDark = Color(0xFF5A1008),
                chassisMid = Color(0xFFD98E14),
                chassisLight = Color(0xFFFFDC73),
                chassisSpec = Color(0xFFFFF4C4),
                coilDark = Color(0xFF5E2B00),
                coilMid = Color(0xFFD48806),
                coilBright = Color(0xFFFFD15C),
                plasmaCell = Color(0xFFFF8870),
                plasmaCore = Color(0xFFFFF0D8),
                captionStart = Color(0xFFFFE6D6),
                captionMid = Color(0xFFFF2424),
                captionGlint = Color(0xFFFFD15C),
                captionHalo = Color(0xFFFF1A1A),
                borderPrimary = Color(0x66FF2929),
                borderAccent = Color(0x99FFB000),
                textPrimary = Color(0xFFFFF2EE),
                textSecondary = Color(0xFFE0A99B),
                textMuted = Color(0xFF9E665A),
                statusActive = Color(0xFFFFB000),
                headBackTop = Color(0xEB1E0507),
                headBackMid = Color(0xD8140305),
                headWirePrimary = Color(0xFFFF2A2A),
                headWireBright = Color(0xFFFFC95C),
                headHairPrimary = Color(0xFFFF2A2A),
                headHairSecondary = Color(0xFFFFB000)
            )

            STEALTH_SHADOW -> JarvisThemePalette(
                model = this,
                bgCenter = Color(0xFF072114),
                bgMid = Color(0xFF04120B),
                bgDeep = Color(0xFF020805),
                panelDark = Color(0xFF071A10),
                glassSurface = Color(0xCC0A2215),
                glassElevated = Color(0xE00F2F1E),
                primary = Color(0xFF00FF66),
                primaryBright = Color(0xFF9EFFC6),
                primaryDim = Color(0xFF008F39),
                primaryGlow = Color(0x4400FF66),
                accent = Color(0xFF9BB83E),
                accentBright = Color(0xFFD5F06C),
                accentDim = Color(0xFF475718),
                accentGlow = Color(0x449BB83E),
                chassisDark = Color(0xFF141D18),
                chassisMid = Color(0xFF2E4235),
                chassisLight = Color(0xFF577360),
                chassisSpec = Color(0xFFB2FFD2),
                coilDark = Color(0xFF3E4B16),
                coilMid = Color(0xFF839C2E),
                coilBright = Color(0xFFCAE063),
                plasmaCell = Color(0xFF7BFFB3),
                plasmaCore = Color(0xFFE6FFF0),
                captionStart = Color(0xFFE4FFF0),
                captionMid = Color(0xFF00FF66),
                captionGlint = Color(0xFFD5F06C),
                captionHalo = Color(0xFF00FF66),
                borderPrimary = Color(0x5500FF66),
                borderAccent = Color(0x889BB83E),
                textPrimary = Color(0xFFE8FFF1),
                textSecondary = Color(0xFF8BCAA4),
                textMuted = Color(0xFF4E8264),
                statusActive = Color(0xFF00FF66),
                headBackTop = Color(0xEB04150C),
                headBackMid = Color(0xD8020D07),
                headWirePrimary = Color(0xFF00FF66),
                headWireBright = Color(0xFFB5FFD4),
                headHairPrimary = Color(0xFF00FF66),
                headHairSecondary = Color(0xFF9BB83E)
            )

            FRIDAY_ROSE -> JarvisThemePalette(
                model = this,
                bgCenter = Color(0xFF2D0E23),
                bgMid = Color(0xFF180713),
                bgDeep = Color(0xFF0E040B),
                panelDark = Color(0xFF220B1B),
                glassSurface = Color(0xCC2C1024),
                glassElevated = Color(0xE03A162F),
                primary = Color(0xFFFF3399),
                primaryBright = Color(0xFFFFB8DE),
                primaryDim = Color(0xFFA60053),
                primaryGlow = Color(0x48FF007F),
                accent = Color(0xFFD48E92),
                accentBright = Color(0xFFFFD5CE),
                accentDim = Color(0xFF7B4A51),
                accentGlow = Color(0x48B76E79),
                chassisDark = Color(0xFF6B3E44),
                chassisMid = Color(0xFFC48085),
                chassisLight = Color(0xFFF3C0B8),
                chassisSpec = Color(0xFFFFEFEA),
                coilDark = Color(0xFF683D43),
                coilMid = Color(0xFFC68287),
                coilBright = Color(0xFFF7C9C0),
                plasmaCell = Color(0xFFFF9BD2),
                plasmaCore = Color(0xFFFFEFF8),
                captionStart = Color(0xFFFFEBF6),
                captionMid = Color(0xFFFF2A94),
                captionGlint = Color(0xFFFFD5CE),
                captionHalo = Color(0xFFFF007F),
                borderPrimary = Color(0x66FF4DA6),
                borderAccent = Color(0x88E09FA3),
                textPrimary = Color(0xFFFFF0F7),
                textSecondary = Color(0xFFE0ACC6),
                textMuted = Color(0xFF9C6B84),
                statusActive = Color(0xFFFF66B2),
                headBackTop = Color(0xEB1D0716),
                headBackMid = Color(0xD8140410),
                headWirePrimary = Color(0xFFFF72B8),
                headWireBright = Color(0xFFFFD8EC),
                headHairPrimary = Color(0xFFFF8EC6),
                headHairSecondary = Color(0xFFF3C0B8)
            )

            NOVA_VIOLET -> JarvisThemePalette(
                model = this,
                bgCenter = Color(0xFF1D0E42),
                bgMid = Color(0xFF100826),
                bgDeep = Color(0xFF070414),
                panelDark = Color(0xFF150B33),
                glassSurface = Color(0xCC1C1042),
                glassElevated = Color(0xE0251654),
                primary = Color(0xFF9D4BFF),
                primaryBright = Color(0xFFE0C0FF),
                primaryDim = Color(0xFF5A17A8),
                primaryGlow = Color(0x488A2BE2),
                accent = Color(0xFF00FFFF),
                accentBright = Color(0xFFA8FFFF),
                accentDim = Color(0xFF008C9E),
                accentGlow = Color(0x4800FFFF),
                chassisDark = Color(0xFF28174A),
                chassisMid = Color(0xFF6642A8),
                chassisLight = Color(0xFFAE8AFF),
                chassisSpec = Color(0xFFEAF7FF),
                coilDark = Color(0xFF2D1954),
                coilMid = Color(0xFF7B4FD1),
                coilBright = Color(0xFFC5A3FF),
                plasmaCell = Color(0xFFC882FF),
                plasmaCore = Color(0xFFF3EBFF),
                captionStart = Color(0xFFE8FDFF),
                captionMid = Color(0xFF00FFFF),
                captionGlint = Color(0xFFD29BFF),
                captionHalo = Color(0xFF9D4BFF),
                borderPrimary = Color(0x669D4BFF),
                borderAccent = Color(0x8800FFFF),
                textPrimary = Color(0xFFF2EEFF),
                textSecondary = Color(0xFFB7A6E6),
                textMuted = Color(0xFF7766A6),
                statusActive = Color(0xFF00FFFF),
                headBackTop = Color(0xEB13082E),
                headBackMid = Color(0xD80C0520),
                headWirePrimary = Color(0xFFB56CFF),
                headWireBright = Color(0xFF72FFFF),
                headHairPrimary = Color(0xFF9D4BFF),
                headHairSecondary = Color(0xFF00FFFF)
            )

            AURORA_PEARL -> JarvisThemePalette(
                model = this,
                bgCenter = Color(0xFF0F2D49),
                bgMid = Color(0xFF081A2E),
                bgDeep = Color(0xFF040E1A),
                panelDark = Color(0xFF0C2136),
                glassSurface = Color(0xCC122C47),
                glassElevated = Color(0xE0183A5C),
                primary = Color(0xFFA5F3FC),
                primaryBright = Color(0xFFFFFFFF),
                primaryDim = Color(0xFF4CA7BA),
                primaryGlow = Color(0x44A5F3FC),
                accent = Color(0xFFDCE7F2),
                accentBright = Color(0xFFFFFFFF),
                accentDim = Color(0xFF7C95AD),
                accentGlow = Color(0x44DCE7F2),
                chassisDark = Color(0xFF5A738C),
                chassisMid = Color(0xFFB9CDE0),
                chassisLight = Color(0xFFF0F8FF),
                chassisSpec = Color(0xFFFFFFFF),
                coilDark = Color(0xFF66839E),
                coilMid = Color(0xFFC2D8EB),
                coilBright = Color(0xFFFFFFFF),
                plasmaCell = Color(0xFFD4FAFF),
                plasmaCore = Color(0xFFFFFFFF),
                captionStart = Color(0xFFFFFFFF),
                captionMid = Color(0xFFA5F3FC),
                captionGlint = Color(0xFFEAF4FF),
                captionHalo = Color(0xFF67E8F9),
                borderPrimary = Color(0x66A5F3FC),
                borderAccent = Color(0x88DCE7F2),
                textPrimary = Color(0xFFF4FBFF),
                textSecondary = Color(0xFFB4D3E6),
                textMuted = Color(0xFF6E92AB),
                statusActive = Color(0xFFA5F3FC),
                headBackTop = Color(0xEB071B2E),
                headBackMid = Color(0xD8051322),
                headWirePrimary = Color(0xFFA5F3FC),
                headWireBright = Color(0xFFFFFFFF),
                headHairPrimary = Color(0xFFE6FAFF),
                headHairSecondary = Color(0xFF8BE8F5)
            )

            AERO_GLOW -> JarvisThemePalette(
                model = this,
                bgCenter = Color(0xFF1A1B4D),
                bgMid = Color(0xFF0C1030),
                bgDeep = Color(0xFF06081C),
                panelDark = Color(0xFF13163D),
                glassSurface = Color(0xCC191D4D),
                glassElevated = Color(0xE0232863),
                primary = Color(0xFF2896FF),
                primaryBright = Color(0xFFA8DCFF),
                primaryDim = Color(0xFF0055B3),
                primaryGlow = Color(0x48007FFF),
                accent = Color(0xFFE8A2A0),
                accentBright = Color(0xFFFFD8D6),
                accentDim = Color(0xFF8F595D),
                accentGlow = Color(0x48E8A2A0),
                chassisDark = Color(0xFF7D4B4F),
                chassisMid = Color(0xFFD99895),
                chassisLight = Color(0xFFFFD5CF),
                chassisSpec = Color(0xFFFFF4F2),
                coilDark = Color(0xFF7C4D52),
                coilMid = Color(0xFFDDA19D),
                coilBright = Color(0xFFFFDCD6),
                plasmaCell = Color(0xFFFF8AE0),
                plasmaCore = Color(0xFFFFF2FB),
                captionStart = Color(0xFFE6F4FF),
                captionMid = Color(0xFF3DA6FF),
                captionGlint = Color(0xFFFFC5D9),
                captionHalo = Color(0xFF007FFF),
                borderPrimary = Color(0x663DA6FF),
                borderAccent = Color(0x88F0ADA9),
                textPrimary = Color(0xFFF5F3FF),
                textSecondary = Color(0xFFBDC4EB),
                textMuted = Color(0xFF7C83B0),
                statusActive = Color(0xFF5CE1FF),
                headBackTop = Color(0xEB101136),
                headBackMid = Color(0xD80A0B26),
                headWirePrimary = Color(0xFFEC96FF),
                headWireBright = Color(0xFF9EE6FF),
                headHairPrimary = Color(0xFFFFB2DC),
                headHairSecondary = Color(0xFF66C7FF)
            )
        }

    companion object {
        fun fromId(id: String): JarvisThemeModel =
            entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: CLASSIC_JARVIS

        fun resolveEffectiveVoiceId(settings: AssistantSettings): String {
            val activeModel = fromId(settings.selectedThemeModelId)
            val mode = JarvisVoiceMode.fromId(settings.voiceGenderMode)

            return when (mode) {
                JarvisVoiceMode.MALE -> {
                    val customMale = settings.customMaleVoiceId.trim()
                    if (customMale.isNotBlank()) customMale
                    else if (activeModel.gender == JarvisModelGender.MALE) {
                        settings.elevenLabsVoiceId.trim().ifBlank { activeModel.defaultElevenLabsVoiceId }
                    } else {
                        CLASSIC_JARVIS.defaultElevenLabsVoiceId
                    }
                }
                JarvisVoiceMode.FEMALE -> {
                    val customFemale = settings.customFemaleVoiceId.trim()
                    if (customFemale.isNotBlank()) customFemale
                    else if (activeModel.gender == JarvisModelGender.FEMALE) {
                        settings.elevenLabsVoiceId.trim().ifBlank { activeModel.defaultElevenLabsVoiceId }
                    } else {
                        FRIDAY_ROSE.defaultElevenLabsVoiceId
                    }
                }
                JarvisVoiceMode.AUTO -> {
                    val direct = settings.elevenLabsVoiceId.trim()
                    if (direct.isNotBlank()) direct else activeModel.defaultElevenLabsVoiceId
                }
            }
        }
    }
}

val LocalJarvisPalette = staticCompositionLocalOf {
    JarvisThemeModel.CLASSIC_JARVIS.palette
}
