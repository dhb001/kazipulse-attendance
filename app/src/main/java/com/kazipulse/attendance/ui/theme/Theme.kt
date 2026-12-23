package com.kazipulse.attendance.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kazipulse.attendance.R

/** KaziPulse palette: ink black, site-ticket concrete, hi-vis lime, flare orange, blueprint blue. */
object Kp {
    val Ink = Color(0xFF15201C)
    val InkSoft = Color(0xFF23322C)
    val InkLine = Color(0xFF34443D)
    val Concrete = Color(0xFFF1EFE9)
    val ConcreteDeep = Color(0xFFE6E2D8)
    val Card = Color(0xFFFFFFFF)
    val Border = Color(0xFFE3E0D8)
    val HiVis = Color(0xFFD6F25A)
    val HiVisDeep = Color(0xFFB5D22F)
    val Flare = Color(0xFFFF5B2E)
    val FlareDeep = Color(0xFFC23A16)
    val FlareSoft = Color(0xFFFFE7DF)
    val Blueprint = Color(0xFF2D6CDF)
    val BlueprintSoft = Color(0xFFE4ECFC)
    val Muted = Color(0xFF68736D)
    val MutedLight = Color(0xFF9AA69F)
    val White = Color(0xFFFFFFFF)
}

val Barlow = FontFamily(
    Font(R.font.barlow_regular, FontWeight.Normal),
    Font(R.font.barlow_medium, FontWeight.Medium),
    Font(R.font.barlow_semibold, FontWeight.SemiBold),
    Font(R.font.barlow_bold, FontWeight.Bold)
)

val BarlowCondensed = FontFamily(
    Font(R.font.barlowcondensed_semibold, FontWeight.SemiBold),
    Font(R.font.barlowcondensed_bold, FontWeight.Bold),
    Font(R.font.barlowcondensed_extrabold, FontWeight.ExtraBold)
)

private fun display(size: Int, weight: FontWeight = FontWeight.ExtraBold, lineHeight: Int = size, spacing: Double = -0.2) = TextStyle(
    fontFamily = BarlowCondensed,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = spacing.sp
)

private fun text(size: Int, weight: FontWeight = FontWeight.Normal, lineHeight: Int = (size * 1.4f).toInt(), spacing: Double = 0.0) = TextStyle(
    fontFamily = Barlow,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = lineHeight.sp,
    letterSpacing = spacing.sp
)

private val KpTypography = Typography(
    displayLarge = display(58, lineHeight = 56),
    displayMedium = display(46, lineHeight = 46),
    displaySmall = display(36, lineHeight = 38),
    headlineLarge = display(30, FontWeight.Bold, 32),
    headlineMedium = display(26, FontWeight.Bold, 28),
    headlineSmall = display(22, FontWeight.Bold, 24, 0.1),
    titleLarge = text(20, FontWeight.Bold, 26),
    titleMedium = text(16, FontWeight.SemiBold, 22),
    titleSmall = text(14, FontWeight.SemiBold, 20),
    bodyLarge = text(16, lineHeight = 23),
    bodyMedium = text(14, lineHeight = 20),
    bodySmall = text(12, lineHeight = 17),
    labelLarge = text(15, FontWeight.SemiBold, 20, 0.1),
    labelMedium = text(12, FontWeight.SemiBold, 16, 0.4),
    labelSmall = text(11, FontWeight.SemiBold, 14, 0.6)
)

private val KpShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val KpColors = lightColorScheme(
    primary = Kp.Ink,
    onPrimary = Kp.White,
    primaryContainer = Kp.HiVis,
    onPrimaryContainer = Kp.Ink,
    secondary = Kp.Blueprint,
    onSecondary = Kp.White,
    secondaryContainer = Kp.BlueprintSoft,
    onSecondaryContainer = Color(0xFF12316B),
    tertiary = Kp.Flare,
    onTertiary = Kp.White,
    tertiaryContainer = Kp.FlareSoft,
    onTertiaryContainer = Color(0xFF6B1E07),
    background = Kp.Concrete,
    onBackground = Kp.Ink,
    surface = Kp.Concrete,
    onSurface = Kp.Ink,
    surfaceVariant = Kp.ConcreteDeep,
    onSurfaceVariant = Kp.Muted,
    surfaceContainerLowest = Kp.White,
    surfaceContainerLow = Kp.Card,
    surfaceContainer = Kp.Card,
    surfaceContainerHigh = Kp.Card,
    surfaceContainerHighest = Kp.ConcreteDeep,
    surfaceTint = Color.Transparent,
    outline = Kp.Border,
    outlineVariant = Color(0xFFEDEAE2),
    error = Kp.FlareDeep,
    onError = Kp.White,
    errorContainer = Kp.FlareSoft,
    onErrorContainer = Color(0xFF5C1A05),
    scrim = Color(0x99000000)
)

@Composable
fun KaziPulseTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KpColors,
        typography = KpTypography,
        shapes = KpShapes,
        content = content
    )
}
