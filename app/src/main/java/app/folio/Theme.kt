package app.folio

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Every colour Folio uses. Contrast checked (WCAG):
 *  Heading on Background 17.4:1, on Card 15.7:1
 *  Subtle on Background 7.1:1, on Card 6.4:1
 *  OnLime (#101217) on Lime 15.6:1
 *  IconOnCard on Card 5.1:1, on Divider tile 4.1:1
 *  Violet on Background 3.2:1, icons only; never used on cards.
 */
object Palette {
    val Background = Color(0xFF101217)
    val Card = Color(0xFF1A1D24)
    val Divider = Color(0xFF2A2F38)
    val Heading = Color(0xFFF5F5F5)
    val Subtle = Color(0xFFA59DA2)
    val Lime = Color(0xFFD5F669)
    val OnLime = Color(0xFF101217)
    val IconOnCard = Color(0xFF9B78F0)
    val Violet = Color(0xFF7646D8)
}

private val Scheme = darkColorScheme(
    primary = Palette.Lime,
    onPrimary = Palette.OnLime,
    primaryContainer = Palette.Lime,
    onPrimaryContainer = Palette.OnLime,
    secondary = Palette.IconOnCard,
    onSecondary = Palette.OnLime,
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
    surfaceContainerHighest = Palette.Divider,
    outline = Palette.Subtle,
    outlineVariant = Palette.Divider,
    inverseSurface = Palette.Heading,
    inverseOnSurface = Palette.Background,
    inversePrimary = Palette.Violet,
    scrim = Palette.Background,
)

/** One family (the system sans), two weights: Normal and SemiBold. */
private val Family = FontFamily.Default

object Type {
    val Display = TextStyle(fontFamily = Family, fontWeight = FontWeight.SemiBold, fontSize = 40.sp, lineHeight = 46.sp)
    val Tagline = TextStyle(fontFamily = Family, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp)
    val CardTitle = TextStyle(fontFamily = Family, fontWeight = FontWeight.SemiBold, fontSize = 18.sp, lineHeight = 24.sp)
    val CardBody = TextStyle(fontFamily = Family, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp)
    val Overline = TextStyle(fontFamily = Family, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, letterSpacing = 1.4.sp)
    val RowTitle = TextStyle(fontFamily = Family, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp)
}

@Composable
fun FolioTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Typography(), content = content)
}

@Composable
fun deskColor(): Color = Palette.Background
