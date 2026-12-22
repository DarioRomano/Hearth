package app.hearth.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hearth.R

/** Outlines and text: the ink everything is drawn in. */
val Ink = Color(0xFF20241F)

/** Hand-lettered headings (Shantell Sans); body text stays the system font for legibility. */
val Lettering = FontFamily(
    Font(R.font.shantell_bold, FontWeight.Bold),
    Font(R.font.shantell_extrabold, FontWeight.ExtraBold),
)

private val base = Typography()
private fun TextStyle.lettered(weight: FontWeight = FontWeight.Bold) = copy(fontFamily = Lettering, fontWeight = weight, letterSpacing = 0.sp)

private val HearthTypography = base.copy(
    displayLarge = base.displayLarge.lettered(FontWeight.ExtraBold),
    displayMedium = base.displayMedium.lettered(FontWeight.ExtraBold),
    displaySmall = base.displaySmall.lettered(FontWeight.ExtraBold),
    headlineLarge = base.headlineLarge.lettered(FontWeight.ExtraBold),
    headlineMedium = base.headlineMedium.lettered(FontWeight.ExtraBold),
    headlineSmall = base.headlineSmall.lettered(FontWeight.ExtraBold),
    titleLarge = base.titleLarge.lettered(FontWeight.ExtraBold).copy(fontSize = 26.sp, lineHeight = 32.sp),
    titleMedium = base.titleMedium.lettered(),
)

private val HearthShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

// The same palette as the web app: a mint enamel door, white paper on it, tomato
// for the main button, butter yellow for what ran out at home (tertiary).
/** The light palette; also what text on pastel paper uses in dark mode (see OnPaper). */
val HearthLight = lightColorScheme(
    primary = Color(0xFFA82F16),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFBD3C8),
    onPrimaryContainer = Color(0xFF4A0F05),
    secondary = Color(0xFF485750),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFCFE5DB),
    onSecondaryContainer = Color(0xFF20241F),
    tertiary = Color(0xFF7A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF7C948),
    onTertiaryContainer = Color(0xFF20241F),
    background = Color(0xFFBFDDD0),
    onBackground = Color(0xFF20241F),
    surface = Color(0xFFBFDDD0),
    onSurface = Color(0xFF20241F),
    onSurfaceVariant = Color(0xFF485750),
    surfaceVariant = Color(0xFFD3E0DA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7FAF8),
    surfaceContainer = Color(0xFFF7FAF8),
    surfaceContainerHigh = Color(0xFFF7FAF8),
    surfaceContainerHighest = Color(0xFFE3EFE9),
    outline = Color(0xFF6F877C),
    outlineVariant = Color(0xFFD3E0DA),
    error = Color(0xFFA82A1C),
    errorContainer = Color(0xFFFBD3C8),
    onErrorContainer = Color(0xFF4A0F05),
)

/** The same door with the light off. */
private val Dark = darkColorScheme(
    primary = Color(0xFFFF9A80),
    onPrimary = Color(0xFF4A0F05),
    primaryContainer = Color(0xFF7A2415),
    onPrimaryContainer = Color(0xFFFBD3C8),
    secondary = Color(0xFFA9C0B4),
    onSecondary = Color(0xFF16241E),
    secondaryContainer = Color(0xFF35493F),
    onSecondaryContainer = Color(0xFFEAF4EE),
    tertiary = Color(0xFFF7C948),
    onTertiary = Color(0xFF3D2E00),
    tertiaryContainer = Color(0xFF5C4600),
    onTertiaryContainer = Color(0xFFFDEBA8),
    background = Color(0xFF16241E),
    onBackground = Color(0xFFEAF4EE),
    surface = Color(0xFF16241E),
    onSurface = Color(0xFFEAF4EE),
    onSurfaceVariant = Color(0xFFA9C0B4),
    surfaceVariant = Color(0xFF35493F),
    surfaceContainerLowest = Color(0xFF22332B),
    surfaceContainerLow = Color(0xFF1B2C25),
    surfaceContainer = Color(0xFF0F1A15),
    surfaceContainerHigh = Color(0xFF2B3F36),
    surfaceContainerHighest = Color(0xFF35493F),
    outline = Color(0xFF6D8A7B),
    outlineVariant = Color(0xFF35493F),
    error = Color(0xFFFFB4A6),
    errorContainer = Color(0xFF7A2415),
    onErrorContainer = Color(0xFFFBD3C8),
)

// Ledger: neutral and calm, for people who like their numbers plain.
private val Ledger = lightColorScheme(
    primary = Color(0xFF2F3437),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE6E8EB),
    onPrimaryContainer = Color(0xFF1C1D1F),
    secondary = Color(0xFF686B70),
    secondaryContainer = Color(0xFFEEEEEB),
    onSecondaryContainer = Color(0xFF1C1D1F),
    tertiary = Color(0xFF8A6A12),
    tertiaryContainer = Color(0xFFF6ECD2),
    onTertiaryContainer = Color(0xFF1C1D1F),
    background = Color(0xFFF6F6F4),
    onBackground = Color(0xFF1C1D1F),
    surface = Color(0xFFF6F6F4),
    onSurface = Color(0xFF1C1D1F),
    onSurfaceVariant = Color(0xFF686B70),
    surfaceVariant = Color(0xFFE2E2DF),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F1EF),
    surfaceContainer = Color(0xFFEDEDEA),
    surfaceContainerHigh = Color(0xFFE8E8E5),
    surfaceContainerHighest = Color(0xFFE2E2DF),
    outline = Color(0xFF9A9CA0),
    outlineVariant = Color(0xFFE2E2DF),
    error = Color(0xFFB3261E),
)

// Strawberry milkshake: soft pastels and flowers, no bold lines or shadows.
private val Strawberry = lightColorScheme(
    primary = Color(0xFFE889A9),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFDE4EE),
    onPrimaryContainer = Color(0xFF6B3A52),
    secondary = Color(0xFFA27A8C),
    secondaryContainer = Color(0xFFFDEBF1),
    onSecondaryContainer = Color(0xFF6B3A52),
    tertiary = Color(0xFFB98A1E),
    tertiaryContainer = Color(0xFFFFF1C1),
    onTertiaryContainer = Color(0xFF6B3A52),
    background = Color(0xFFFFF6F9),
    onBackground = Color(0xFF6B3A52),
    surface = Color(0xFFFFF6F9),
    onSurface = Color(0xFF6B3A52),
    onSurfaceVariant = Color(0xFFA27A8C),
    surfaceVariant = Color(0xFFF6D6E1),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFF0F5),
    surfaceContainer = Color(0xFFFDEBF1),
    surfaceContainerHigh = Color(0xFFFCE4EC),
    surfaceContainerHighest = Color(0xFFFADDE7),
    outline = Color(0xFFE9A3BD),
    outlineVariant = Color(0xFFF6D6E1),
    error = Color(0xFFC94D6A),
)

/** What sets the themes apart beyond colour. */
data class HearthStyle(
    /** Tilted sticky notes, tape and hard sticker shadows. */
    val playful: Boolean = true,
    /** The colour of sticker shadows. */
    val shadow: Color = Ink,
    /** Outline colour and width for cards and stickers. */
    val outline: Color = Ink,
    val outlineWidth: Float = 2f,
    /** Dashed, stitched edges and little flowers in the corners (Strawberry). */
    val flowers: Boolean = false,
    /** Paper held by magnets: cards lift off the door with a soft shadow, and only buttons are outlined (Fridge door). */
    val magnets: Boolean = false,
)

val LocalHearthStyle = staticCompositionLocalOf { HearthStyle() }

@Composable
fun HearthTheme(theme: String? = null, content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val (scheme, typography, style) = when (theme) {
        "ledger" -> Triple(
            Ledger,
            base.copy(titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold), titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold)),
            HearthStyle(playful = false, shadow = Color.Transparent, outline = Color(0xFFE2E2DF), outlineWidth = 1f),
        )
        "strawberry" -> Triple(
            Strawberry,
            HearthTypography.copy(
                headlineSmall = HearthTypography.headlineSmall.copy(fontWeight = FontWeight.Bold, color = Color(0xFFB9577F)),
                titleLarge = HearthTypography.titleLarge.copy(fontWeight = FontWeight.Bold, color = Color(0xFFB9577F)),
                titleMedium = HearthTypography.titleMedium.copy(color = Color(0xFF9A4A6C)),
            ),
            HearthStyle(shadow = Color.Transparent, outline = Color(0xFFF2C2D3), outlineWidth = 1.5f, flowers = true),
        )
        else -> Triple(if (dark) Dark else HearthLight, HearthTypography, HearthStyle(magnets = true))
    }
    CompositionLocalProvider(LocalHearthStyle provides style) {
        MaterialTheme(colorScheme = scheme, typography = typography, shapes = HearthShapes, content = content)
    }
}
