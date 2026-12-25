package net.maxeo.casadoc.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// La palette: blu petrolio con l'accento che va dall'azzurro al verde. Il tema chiaro
// tiene gli stessi toni, più scuri dove devono fare da testo.
private val Dark = darkColorScheme(
    primary = Color(0xFF50C7E9), onPrimary = Color(0xFF04202C),
    primaryContainer = Color(0xFF123F52), onPrimaryContainer = Color(0xFFC4ECF9),
    secondary = Color(0xFF6DE789), onSecondary = Color(0xFF04202C),
    secondaryContainer = Color(0xFF153C2F), onSecondaryContainer = Color(0xFFC4F5CF),
    tertiary = Color(0xFFF0B849), onTertiary = Color(0xFF2A1D00),
    tertiaryContainer = Color(0xFF3A3018), onTertiaryContainer = Color(0xFFFBE3B0),
    error = Color(0xFFFF8A80), onError = Color(0xFF3B0906),
    errorContainer = Color(0xFF4A1F1F), onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF08171F), onBackground = Color(0xFFEAF2F6),
    surface = Color(0xFF08171F), onSurface = Color(0xFFEAF2F6),
    surfaceVariant = Color(0xFF163040), onSurfaceVariant = Color(0xFFA3B7C2),
    surfaceContainerLowest = Color(0xFF061219), surfaceContainerLow = Color(0xFF0F222D),
    surfaceContainer = Color(0xFF122833), surfaceContainerHigh = Color(0xFF163040), surfaceContainerHighest = Color(0xFF1D3D50),
    surfaceTint = Color(0xFF50C7E9), outline = Color(0xFF4F778C), outlineVariant = Color(0xFF1F3B4B),
    inverseSurface = Color(0xFFEAF2F6), inverseOnSurface = Color(0xFF10242E), inversePrimary = Color(0xFF0B6B88),
)

private val Light = lightColorScheme(
    primary = Color(0xFF0B6B88), onPrimary = Color.White,
    primaryContainer = Color(0xFFD0EDF7), onPrimaryContainer = Color(0xFF053445),
    secondary = Color(0xFF1E7446), onSecondary = Color.White,
    secondaryContainer = Color(0xFFD5F3DE), onSecondaryContainer = Color(0xFF0B3B22),
    tertiary = Color(0xFF7D5700), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFCEBC8), onTertiaryContainer = Color(0xFF3D2A00),
    error = Color(0xFFB3261E), onError = Color.White,
    errorContainer = Color(0xFFFCE0DD), onErrorContainer = Color(0xFF410E0B),
    background = Color(0xFFF3F7F9), onBackground = Color(0xFF10242E),
    surface = Color(0xFFF3F7F9), onSurface = Color(0xFF10242E),
    surfaceVariant = Color(0xFFE2EBEF), onSurfaceVariant = Color(0xFF4A606B),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White,
    surfaceContainer = Color(0xFFFBFDFE), surfaceContainerHigh = Color(0xFFE9F0F3), surfaceContainerHighest = Color(0xFFDFE9ED),
    surfaceTint = Color(0xFF0B6B88), outline = Color(0xFF708792), outlineVariant = Color(0xFFD6E1E6),
    inverseSurface = Color(0xFF1B313C), inverseOnSurface = Color(0xFFEAF2F6), inversePrimary = Color(0xFF50C7E9),
)

private val Type = Typography().run {
    copy(
        headlineLarge = headlineLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.4).sp),
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold, fontSize = 27.sp, lineHeight = 34.sp, letterSpacing = (-0.3).sp),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = 23.sp, lineHeight = 30.sp),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
        bodyLarge = bodyLarge.copy(lineHeight = 25.sp, letterSpacing = 0.1.sp),
        bodyMedium = bodyMedium.copy(lineHeight = 21.sp, letterSpacing = 0.1.sp),
    )
}

@Composable
fun CasadocTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) = MaterialTheme(
    colorScheme = if (dark) Dark else Light,
    typography = Type,
    shapes = Shapes(small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(16.dp), large = RoundedCornerShape(22.dp), extraLarge = RoundedCornerShape(28.dp)),
    // fuori dalle schede il testo prende il colore dello sfondo, non il nero
    content = { CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground, content = content) },
)

/** Il colore schiarito o scurito quanto basta per leggersi come testo su [background] (contrasto 4,5). */
fun Color.readableOn(background: Color): Color {
    val goal = if (background.luminance() < 0.3f) Color.White else Color.Black
    var c = this
    repeat(12) {
        val (a, b) = c.luminance() + 0.05f to background.luminance() + 0.05f
        if (maxOf(a, b) / minOf(a, b) >= 4.6f) return c
        c = lerp(c, goal, 0.14f)
    }
    return c
}
