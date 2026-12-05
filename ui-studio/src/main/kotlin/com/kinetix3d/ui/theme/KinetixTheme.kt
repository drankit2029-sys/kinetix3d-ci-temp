package com.kinetix3d.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

val ObsidianCanvas = Color(0xFF090B0E)
val ObsidianPanel = Color(0xFF12151B)
val ObsidianCard = Color(0xFF1A1F28)
val ObsidianElevated = Color(0xFF222834)
val ObsidianHairline = Color(0xFF262D3A)
val KinetixCyan = Color(0xFF22D3EE)
val KinetixOnCyan = Color(0xFF041318)
val KinetixAmber = Color(0xFFF59E0B)
val KinetixDanger = Color(0xFFEF4444)
val InkPrimary = Color(0xFFF1F5F9)
val InkSecondary = Color(0xFF94A3B8)
val InkMuted = Color(0xFF64748B)

private val ObsidianColorScheme =
    darkColorScheme(
        primary = KinetixCyan,
        onPrimary = KinetixOnCyan,
        primaryContainer = ObsidianElevated,
        onPrimaryContainer = InkPrimary,
        secondary = KinetixAmber,
        onSecondary = Color(0xFF1A1200),
        secondaryContainer = ObsidianCard,
        onSecondaryContainer = InkPrimary,
        tertiary = KinetixCyan,
        onTertiary = KinetixOnCyan,
        background = ObsidianCanvas,
        onBackground = InkPrimary,
        surface = ObsidianPanel,
        onSurface = InkPrimary,
        surfaceVariant = ObsidianCard,
        onSurfaceVariant = InkSecondary,
        surfaceContainer = ObsidianCard,
        surfaceContainerHigh = ObsidianElevated,
        surfaceContainerHighest = ObsidianElevated,
        surfaceContainerLow = ObsidianPanel,
        surfaceContainerLowest = ObsidianCanvas,
        outline = ObsidianHairline,
        outlineVariant = ObsidianHairline,
        error = KinetixDanger,
        onError = Color.White,
        errorContainer = Color(0xFF3A1212),
        onErrorContainer = InkPrimary,
        inverseSurface = InkPrimary,
        inverseOnSurface = ObsidianCanvas,
        inversePrimary = Color(0xFF0A6B7A),
        scrim = Color(0xCC000000),
    )

val KinetixTypography =
    Typography(
        headlineSmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 20.sp,
                lineHeight = 26.sp,
                color = InkPrimary,
            ),
        titleMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                color = InkPrimary,
            ),
        bodyMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = InkPrimary,
            ),
        bodySmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.Normal,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = InkSecondary,
            ),
        labelLarge =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 13.sp,
                lineHeight = 16.sp,
                letterSpacing = 0.2.sp,
            ),
        labelMedium =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                letterSpacing = 0.8.sp,
                color = InkSecondary,
            ),
        labelSmall =
            TextStyle(
                fontFamily = FontFamily.SansSerif,
                fontWeight = FontWeight.SemiBold,
                fontSize = 10.sp,
                lineHeight = 12.sp,
                letterSpacing = 0.8.sp,
                color = InkSecondary,
            ),
    )

val KinetixTimecodeStyle =
    TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        fontFeatureSettings = "tnum",
        color = InkPrimary,
    )

val KinetixShapes =
    Shapes(
        extraSmall =
            androidx.compose.foundation.shape
                .RoundedCornerShape(4.dp),
        small =
            androidx.compose.foundation.shape
                .RoundedCornerShape(6.dp),
        medium =
            androidx.compose.foundation.shape
                .RoundedCornerShape(10.dp),
        large =
            androidx.compose.foundation.shape
                .RoundedCornerShape(14.dp),
        extraLarge =
            androidx.compose.foundation.shape
                .RoundedCornerShape(18.dp),
    )

@Composable
fun KinetixTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = ObsidianColorScheme,
        typography = KinetixTypography,
        shapes = KinetixShapes,
        content = content,
    )
}
