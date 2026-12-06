package app.folio

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val Background = Color(0xFF101217)
    val Card = Color(0xFF1A1D24)
    val CardRaised = Color(0xFF21252D)
    val Lime = Color(0xFFD5F669)
    val Violet = Color(0xFF7646D8)
    val Heading = Color(0xFFF5F5F5)
    val Subtle = Color(0xFFA59DA2)
    val Divider = Color(0xFF2A2F38)
}

private val Scheme = darkColorScheme(
    primary = Palette.Lime,
    onPrimary = Palette.Background,
    primaryContainer = Palette.Lime,
    onPrimaryContainer = Palette.Background,
    secondary = Palette.Violet,
    onSecondary = Palette.Heading,
    secondaryContainer = Palette.Divider,
    onSecondaryContainer = Palette.Heading,
    tertiary = Palette.Violet,
    onTertiary = Palette.Heading,
    background = Palette.Background,
    onBackground = Palette.Heading,
    surface = Palette.Background,
    onSurface = Palette.Heading,
    surfaceVariant = Palette.Card,
    onSurfaceVariant = Palette.Subtle,
    surfaceContainerLowest = Palette.Background,
    surfaceContainerLow = Palette.Card,
    surfaceContainer = Palette.Card,
    surfaceContainerHigh = Palette.Card,
    surfaceContainerHighest = Palette.CardRaised,
    outline = Palette.Subtle,
    outlineVariant = Palette.Divider,
    inverseSurface = Palette.Heading,
    inverseOnSurface = Palette.Background,
    inversePrimary = Palette.Violet,
    scrim = Color.Black,
)

@Composable
fun FolioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}

@Composable
fun deskColor(): Color = Palette.Background
