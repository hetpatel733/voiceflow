package app.voiceflow

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val light =
    lightColorScheme(
        primary = Color(0xFF0A6156),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFCEF3E6),
        onPrimaryContainer = Color(0xFF083D35),
        secondary = Color(0xFF43645B),
        secondaryContainer = Color(0xFFDBEFE8),
        onSecondaryContainer = Color(0xFF193D33),
        background = Color(0xFFF6F8F5),
        onBackground = Color(0xFF132622),
        surface = Color(0xFFF6F8F5),
        onSurface = Color(0xFF132622),
        surfaceContainer = Color(0xFFEBF1ED),
        surfaceContainerHigh = Color(0xFFE3EBE6),
        surfaceVariant = Color(0xFFDFEBE5),
        onSurfaceVariant = Color(0xFF405750),
        outline = Color(0xFF6D837B),
        outlineVariant = Color(0xFFBDCEC5),
    )

private val dark =
    darkColorScheme(
        primary = Color(0xFF8BE1C4),
        onPrimary = Color(0xFF093C34),
        primaryContainer = Color(0xFF174A40),
        onPrimaryContainer = Color(0xFFC0F7E1),
        secondary = Color(0xFFACD4C4),
        secondaryContainer = Color(0xFF223E36),
        onSecondaryContainer = Color(0xFFC8EBDE),
        background = Color(0xFF111C1A),
        onBackground = Color(0xFFE3F1EA),
        surface = Color(0xFF111C1A),
        onSurface = Color(0xFFE3F1EA),
        surfaceContainer = Color(0xFF192925),
        surfaceContainerHigh = Color(0xFF22352E),
        surfaceVariant = Color(0xFF263B34),
        onSurfaceVariant = Color(0xFFB6CBC2),
        outline = Color(0xFF87A097),
        outlineVariant = Color(0xFF40574F),
    )

private val defaults = Typography()
private val voiceTypography =
    Typography(
        headlineLarge =
            defaults.headlineLarge.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.7).sp,
            ),
        headlineMedium =
            defaults.headlineMedium.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.5).sp,
            ),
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
                small = RoundedCornerShape(12.dp),
                medium = RoundedCornerShape(18.dp),
                large = RoundedCornerShape(24.dp),
            ),
        content = content,
    )
}
