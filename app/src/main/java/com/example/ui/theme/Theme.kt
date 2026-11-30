package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.dp

val JarvisShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun MarkLviiTheme(
    themeModel: JarvisThemeModel = JarvisThemeModel.CLASSIC_JARVIS,
    content: @Composable () -> Unit
) {
    val palette = themeModel.palette
    val dynamicScheme = darkColorScheme(
        primary = palette.primary,
        onPrimary = palette.bgDeep,
        primaryContainer = palette.panelDark,
        onPrimaryContainer = palette.primaryBright,
        secondary = palette.accent,
        onSecondary = palette.bgDeep,
        secondaryContainer = palette.chassisDark,
        onSecondaryContainer = palette.accentBright,
        tertiary = palette.statusActive,
        onTertiary = palette.bgDeep,
        background = palette.bgDeep,
        onBackground = palette.textPrimary,
        surface = palette.bgMid,
        onSurface = palette.textPrimary,
        surfaceVariant = palette.panelDark,
        onSurfaceVariant = palette.textSecondary,
        outline = palette.borderPrimary,
        outlineVariant = palette.borderAccent,
        error = HudCrimsonAlert,
        onError = palette.bgDeep
    )

    CompositionLocalProvider(LocalJarvisPalette provides palette) {
        MaterialTheme(
            colorScheme = dynamicScheme,
            typography = JarvisTypography,
            shapes = JarvisShapes,
            content = content
        )
    }
}
