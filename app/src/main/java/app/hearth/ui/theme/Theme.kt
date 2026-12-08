package app.hearth.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// The same palette as the web app: herb green, with butter yellow kept for
// what ran out at home (tertiary), and tomato only for errors.
private val Light = lightColorScheme(
    primary = Color(0xFF2E4A3B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE5DA),
    onPrimaryContainer = Color(0xFF14251C),
    secondary = Color(0xFF5D6A62),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE3E9E1),
    onSecondaryContainer = Color(0xFF1F2622),
    tertiary = Color(0xFF7A5A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF3C54B),
    onTertiaryContainer = Color(0xFF2A1E00),
    background = Color(0xFFF7F8F3),
    onBackground = Color(0xFF1F2622),
    surface = Color(0xFFF7F8F3),
    onSurface = Color(0xFF1F2622),
    onSurfaceVariant = Color(0xFF5D6A62),
    surfaceVariant = Color(0xFFDDE3DA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F3EC),
    surfaceContainer = Color(0xFFEBEFE7),
    surfaceContainerHigh = Color(0xFFE5EAE1),
    surfaceContainerHighest = Color(0xFFDFE5DB),
    outline = Color(0xFF8A968E),
    outlineVariant = Color(0xFFDDE3DA),
    error = Color(0xFFC4432E),
    errorContainer = Color(0xFFFBDAD3),
    onErrorContainer = Color(0xFF4A0F05),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA9CDB6),
    onPrimary = Color(0xFF103022),
    primaryContainer = Color(0xFF2E4A3B),
    onPrimaryContainer = Color(0xFFDCE5DA),
    secondary = Color(0xFFBCC8BF),
    onSecondary = Color(0xFF26322B),
    secondaryContainer = Color(0xFF3C4941),
    onSecondaryContainer = Color(0xFFDCE5DA),
    tertiary = Color(0xFFF3C54B),
    onTertiary = Color(0xFF3D2E00),
    tertiaryContainer = Color(0xFF5C4600),
    onTertiaryContainer = Color(0xFFFBE9B2),
    background = Color(0xFF151A17),
    onBackground = Color(0xFFE1E6DF),
    surface = Color(0xFF151A17),
    onSurface = Color(0xFFE1E6DF),
    onSurfaceVariant = Color(0xFFBCC8BF),
    surfaceContainerLow = Color(0xFF1B211D),
    surfaceContainer = Color(0xFF1F2622),
    surfaceContainerHigh = Color(0xFF29302C),
    surfaceContainerHighest = Color(0xFF343B37),
    error = Color(0xFFFFB4A6),
    errorContainer = Color(0xFF7A2415),
    onErrorContainer = Color(0xFFFBDAD3),
)

@Composable
fun HearthTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
