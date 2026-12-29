package com.raceiq.pro.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.raceiq.pro.engine.TrackType

object RaceIQColors {
    val BgDark = Color(0xFF0A0F1A)
    val SurfaceCard = Color(0xFF131B2E)
    val SurfaceElevated = Color(0xFF1B263F)
    val SurfaceBorder = Color(0xFF283552)

    val PrimaryCyan = Color(0xFF38BDF8)
    val OnPrimaryDark = Color(0xFF031926)
    val SecondaryIndigo = Color(0xFF818CF8)

    val TextPrimary = Color(0xFFF1F5F9)
    val TextSecondary = Color(0xFF94A3B8)
    val TextMuted = Color(0xFF64748B)

    val HighConfidence = Color(0xFF10B981)
    val UpsetAlert = Color(0xFFF59E0B)
    val SkipRed = Color(0xFFF43F5E)

    fun trackColor(track: TrackType): Color = when (track) {
        TrackType.EXPRESSWAY -> Color(0xFF38BDF8)
        TrackType.HIGHWAY -> Color(0xFF6366F1)
        TrackType.DIRT -> Color(0xFFD97706)
        TrackType.BUMPY -> Color(0xFFA855F7)
        TrackType.DESERT -> Color(0xFFFBBF24)
        TrackType.POTHOLES -> Color(0xFFEF4444)
        TrackType.UNKNOWN -> Color(0xFF475569)
    }
}

private val DarkColorScheme = darkColorScheme(
    primary = RaceIQColors.PrimaryCyan,
    onPrimary = RaceIQColors.OnPrimaryDark,
    secondary = RaceIQColors.SecondaryIndigo,
    background = RaceIQColors.BgDark,
    surface = RaceIQColors.SurfaceCard,
    surfaceVariant = RaceIQColors.SurfaceElevated,
    onBackground = RaceIQColors.TextPrimary,
    onSurface = RaceIQColors.TextPrimary,
    onSurfaceVariant = RaceIQColors.TextSecondary,
    outline = RaceIQColors.SurfaceBorder,
    error = RaceIQColors.SkipRed
)

private val RaceIQTypography = Typography(
    titleLarge = TextStyle(
        fontSize = 21.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium
    )
)

@Composable
fun RaceIQTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkColorScheme,
        typography = RaceIQTypography,
        content = content
    )
}
