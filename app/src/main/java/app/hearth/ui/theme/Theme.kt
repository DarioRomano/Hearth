package app.hearth.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// A warm kitchen palette: terracotta, olive and cream.
private val Light = lightColorScheme(
    primary = Color(0xFFA4462B),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCF),
    onPrimaryContainer = Color(0xFF3B0A00),
    secondary = Color(0xFF5D6237),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE2E7B0),
    onSecondaryContainer = Color(0xFF1A1E00),
    tertiary = Color(0xFF8A5A00),
    tertiaryContainer = Color(0xFFFFDDB3),
    onTertiaryContainer = Color(0xFF2C1A00),
    background = Color(0xFFFFF8F5),
    surface = Color(0xFFFFF8F5),
    surfaceContainer = Color(0xFFF8ECE7),
    surfaceContainerLow = Color(0xFFFCF1ED),
    surfaceContainerHigh = Color(0xFFF2E6E1),
    error = Color(0xFFBA1A1A),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFFFB59E),
    onPrimary = Color(0xFF5F1603),
    primaryContainer = Color(0xFF832F16),
    onPrimaryContainer = Color(0xFFFFDBCF),
    secondary = Color(0xFFC6CB96),
    onSecondary = Color(0xFF2F330D),
    secondaryContainer = Color(0xFF454A22),
    onSecondaryContainer = Color(0xFFE2E7B0),
    tertiary = Color(0xFFFFB951),
    tertiaryContainer = Color(0xFF693F00),
    onTertiaryContainer = Color(0xFFFFDDB3),
    background = Color(0xFF1A110E),
    surface = Color(0xFF1A110E),
    surfaceContainer = Color(0xFF271D1A),
    surfaceContainerLow = Color(0xFF231915),
    surfaceContainerHigh = Color(0xFF322824),
)

@Composable
fun HearthTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
