package app.voiceflow

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ink = Color(0xFF0A0A0A)

/** Black on white. Every role is set, so no Material default colour shows through. */
private val light =
    lightColorScheme(
        primary = ink,
        onPrimary = Color.White,
        primaryContainer = Color(0xFFEAEAEC),
        onPrimaryContainer = ink,
        secondary = Color(0xFF3A3A3F),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE2E2E5),
        onSecondaryContainer = ink,
        tertiary = Color(0xFF3A3A3F),
        background = Color.White,
        onBackground = ink,
        surface = Color.White,
        onSurface = ink,
        surfaceTint = Color.White,
        surfaceContainerLow = Color(0xFFF8F8F9),
        surfaceContainer = Color(0xFFF4F4F5),
        surfaceContainerHigh = Color(0xFFF4F4F5),
        surfaceContainerHighest = Color(0xFFEAEAEC),
        surfaceVariant = Color(0xFFEAEAEC),
        onSurfaceVariant = Color(0xFF5F5F66),
        outline = Color(0xFF85858C),
        outlineVariant = Color(0xFFDCDCE0),
    )

private val dark =
    darkColorScheme(
        primary = Color.White,
        onPrimary = ink,
        primaryContainer = Color(0xFF29292D),
        onPrimaryContainer = Color.White,
        secondary = Color(0xFFD0D0D5),
        onSecondary = ink,
        secondaryContainer = Color(0xFF323237),
        onSecondaryContainer = Color.White,
        tertiary = Color(0xFFD0D0D5),
        background = Color.Black,
        onBackground = Color(0xFFFAFAFA),
        surface = Color.Black,
        onSurface = Color(0xFFFAFAFA),
        surfaceTint = Color.Black,
        surfaceContainerLow = Color(0xFF111113),
        surfaceContainer = Color(0xFF161618),
        surfaceContainerHigh = Color(0xFF1C1C1F),
        surfaceContainerHighest = Color(0xFF29292D),
        surfaceVariant = Color(0xFF29292D),
        onSurfaceVariant = Color(0xFFA6A6AD),
        outline = Color(0xFF7C7C84),
        outlineVariant = Color(0xFF323237),
    )

private val defaults = Typography()
private val voiceTypography =
    Typography(
        displayLarge =
            defaults.displayLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-2).sp),
        displaySmall =
            defaults.displaySmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1.2).sp,
                lineHeight = 42.sp,
            ),
        headlineLarge =
            defaults.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-1).sp),
        headlineMedium =
            defaults.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
        titleLarge =
            defaults.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.35).sp),
        titleMedium = defaults.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = defaults.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )

@Composable
fun VoiceFlowTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) dark else light,
        typography = voiceTypography,
        shapes =
            Shapes(
                small = RoundedCornerShape(14.dp),
                medium = RoundedCornerShape(20.dp),
                large = RoundedCornerShape(28.dp),
            ),
        content = content,
    )
}
