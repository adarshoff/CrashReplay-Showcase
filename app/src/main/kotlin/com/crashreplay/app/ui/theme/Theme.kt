package com.crashreplay.app.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * An iQOO-style look for the hackathon build: performance black, electric blue, and
 * the blue / indigo / red "Legend" racing stripe as the signature. These are our own
 * approximations of that style -- no logo or brand asset is used.
 *
 * Dark only, on purpose. It is the look, and it is also the right default for an app
 * opened at a roadside, often at night. The PDF report is unaffected: evidence stays
 * black on white paper.
 *
 * Colour roles keep their meaning across the app, which matters more than the hue:
 * - error (racing red) is reserved for the impact -- markers, the struck side, alerts;
 * - tertiary (amber) is for cautions such as Demo Mode and low-confidence notes;
 * - primary (electric blue) is the vehicle, the travelled path and every action.
 */

object IqooColors {
    val Black = Color(0xFF0B0B0F)
    val ElectricBlue = Color(0xFF4C94FF)
    val Indigo = Color(0xFF2B3FBF)
    val RacingRed = Color(0xFFFF4655)
}

private val IqooDark = darkColorScheme(
    primary = IqooColors.ElectricBlue,
    onPrimary = Color(0xFF001433),
    primaryContainer = Color(0xFF0F3A7A),
    onPrimaryContainer = Color(0xFFD8E6FF),

    secondary = Color(0xFF8E9BFF),
    onSecondary = Color(0xFF0E1550),
    secondaryContainer = Color(0xFF1F2A73),
    onSecondaryContainer = Color(0xFFDDE1FF),

    tertiary = Color(0xFFFFB547),
    onTertiary = Color(0xFF3A2500),
    tertiaryContainer = Color(0xFF4A3300),
    onTertiaryContainer = Color(0xFFFFE0B0),

    error = IqooColors.RacingRed,
    onError = Color(0xFF3B0008),
    errorContainer = Color(0xFF5C0F18),
    onErrorContainer = Color(0xFFFFD9DC),

    background = IqooColors.Black,
    onBackground = Color(0xFFF2F3F7),
    surface = IqooColors.Black,
    onSurface = Color(0xFFF2F3F7),
    surfaceVariant = Color(0xFF1C1D24),
    onSurfaceVariant = Color(0xFFA7AAB8),
    surfaceContainerLowest = Color(0xFF08080B),
    surfaceContainerLow = Color(0xFF121318),
    surfaceContainer = Color(0xFF17181E),
    surfaceContainerHigh = Color(0xFF1E1F27),
    surfaceContainerHighest = Color(0xFF262731),
    outline = Color(0xFF474A57),
    outlineVariant = Color(0xFF2C2E38),
)

// Bolder, tighter headings for the performance feel; body text is left alone so
// readings and evidence stay easy to read.
private val IqooTypography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
        headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
        headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.3).sp),
        headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.2).sp),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
        titleSmall = base.titleSmall.copy(fontWeight = FontWeight.Bold),
        // Weight only, default spacing: wider spacing pushed "Save last 30 s" onto two lines.
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

// Tighter corners than Material's defaults: sharper, more angular.
private val IqooShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
    extraLarge = RoundedCornerShape(20.dp),
)

@Composable
fun CrashReplayTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = IqooDark,
        typography = IqooTypography,
        shapes = IqooShapes,
        content = content,
    )
}

/** The three-colour racing stripe: blue, indigo, red. Decoration only, carries no data. */
@Composable
fun LegendStripe(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().height(3.dp)) {
        listOf(IqooColors.ElectricBlue, IqooColors.Indigo, IqooColors.RacingRed).forEach {
            Box(Modifier.weight(1f).height(3.dp).background(it))
        }
    }
}
