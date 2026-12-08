package app.hearth.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hearth.R

/** Outlines and text: the ink everything is drawn in. */
val Ink = Color(0xFF2B1B24)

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

// The same palette as the web app: aubergine to hold it together, butter
// yellow for what ran out at home (tertiary), warm blush paper, tomato for errors.
private val Light = lightColorScheme(
    primary = Color(0xFF4B2142),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF2DCEB),
    onPrimaryContainer = Color(0xFF2B0B25),
    secondary = Color(0xFF76616B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF9E4D8),
    onSecondaryContainer = Color(0xFF2B1B24),
    tertiary = Color(0xFF7A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF7C948),
    onTertiaryContainer = Color(0xFF2B1B24),
    background = Color(0xFFFFF6EE),
    onBackground = Color(0xFF2B1B24),
    surface = Color(0xFFFFF6EE),
    onSurface = Color(0xFF2B1B24),
    onSurfaceVariant = Color(0xFF76616B),
    surfaceVariant = Color(0xFFF0DDD2),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFFFF0E4),
    surfaceContainer = Color(0xFFFCE9DC),
    surfaceContainerHigh = Color(0xFFF9E4D8),
    surfaceContainerHighest = Color(0xFFF4DCCE),
    outline = Color(0xFFA38D97),
    outlineVariant = Color(0xFFF0DDD2),
    error = Color(0xFFC4372E),
    errorContainer = Color(0xFFFBD3C8),
    onErrorContainer = Color(0xFF4A0F05),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFE7B6DA),
    onPrimary = Color(0xFF3A1833),
    primaryContainer = Color(0xFF4B2142),
    onPrimaryContainer = Color(0xFFF2DCEB),
    secondary = Color(0xFFD9C2CC),
    onSecondary = Color(0xFF3B2A33),
    secondaryContainer = Color(0xFF52404A),
    onSecondaryContainer = Color(0xFFF9E4D8),
    tertiary = Color(0xFFF7C948),
    onTertiary = Color(0xFF3D2E00),
    tertiaryContainer = Color(0xFF5C4600),
    onTertiaryContainer = Color(0xFFFDEBA8),
    background = Color(0xFF1D1419),
    onBackground = Color(0xFFF2E3E9),
    surface = Color(0xFF1D1419),
    onSurface = Color(0xFFF2E3E9),
    onSurfaceVariant = Color(0xFFD9C2CC),
    surfaceContainerLow = Color(0xFF241A20),
    surfaceContainer = Color(0xFF2B1F26),
    surfaceContainerHigh = Color(0xFF362930),
    surfaceContainerHighest = Color(0xFF41333A),
    error = Color(0xFFFFB4A6),
    errorContainer = Color(0xFF7A2415),
    onErrorContainer = Color(0xFFFBD3C8),
)

@Composable
fun HearthTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) Dark else Light,
        typography = HearthTypography,
        shapes = HearthShapes,
        content = content,
    )
}
