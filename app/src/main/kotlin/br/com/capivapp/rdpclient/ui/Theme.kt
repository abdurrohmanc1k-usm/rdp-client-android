package br.com.capivapp.rdpclient.ui

import android.content.Context
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import br.com.capivapp.rdpclient.ponte

/**
 * CapivApp's colors: deep indigo (#201050, #200060) as the base, purple #3000A0 and blue-violet
 * #2020C0 as primary and secondary, orange #F0A030 (and #E06020) as the accent. Every text and
 * container pair keeps at least WCAG AA contrast (4.5:1).
 */
private val BRAND_LIGHT = lightColorScheme(
    primary = Color(0xFF3000A0),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE5DEFF),
    onPrimaryContainer = Color(0xFF1B0068),
    inversePrimary = Color(0xFFC7BEFF),
    secondary = Color(0xFF2020C0),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0E0FF),
    onSecondaryContainer = Color(0xFF0A0A6E),
    tertiary = Color(0xFF9A4A00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFF0A030),
    onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFFFCF8FF),
    onBackground = Color(0xFF1C1A24),
    surface = Color(0xFFFCF8FF),
    onSurface = Color(0xFF1C1A24),
    surfaceVariant = Color(0xFFE6E0F0),
    onSurfaceVariant = Color(0xFF47454F),
    surfaceTint = Color(0xFF3000A0),
    inverseSurface = Color(0xFF312E3A),
    inverseOnSurface = Color(0xFFF4EFFB),
    outline = Color(0xFF787582),
    outlineVariant = Color(0xFFC9C4D4),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF7F2FD),
    surfaceContainer = Color(0xFFF2EDFA),
    surfaceContainerHigh = Color(0xFFECE6F5),
    surfaceContainerHighest = Color(0xFFE6E0F0),
    error = Color(0xFFBA1A1A),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
)

private val BRAND_DARK = darkColorScheme(
    primary = Color(0xFFC7BEFF),
    onPrimary = Color(0xFF26007E),
    primaryContainer = Color(0xFF3000A0),
    onPrimaryContainer = Color(0xFFE5DEFF),
    inversePrimary = Color(0xFF3000A0),
    secondary = Color(0xFFBFC1FF),
    onSecondary = Color(0xFF0E0E86),
    secondaryContainer = Color(0xFF2020C0),
    onSecondaryContainer = Color(0xFFE0E0FF),
    tertiary = Color(0xFFF0A030),
    onTertiary = Color(0xFF2C1600),
    tertiaryContainer = Color(0xFFE06020),
    onTertiaryContainer = Color(0xFF1F0800),
    background = Color(0xFF140A36),
    onBackground = Color(0xFFE9E3F7),
    surface = Color(0xFF140A36),
    onSurface = Color(0xFFE9E3F7),
    surfaceVariant = Color(0xFF33246A),
    onSurfaceVariant = Color(0xFFCAC3DD),
    surfaceTint = Color(0xFFC7BEFF),
    inverseSurface = Color(0xFFE9E3F7),
    inverseOnSurface = Color(0xFF201050),
    outline = Color(0xFF948DAA),
    outlineVariant = Color(0xFF46406A),
    surfaceContainerLowest = Color(0xFF0E0628),
    surfaceContainerLow = Color(0xFF1A0F40),
    surfaceContainer = Color(0xFF201050),
    surfaceContainerHigh = Color(0xFF2A1A5E),
    surfaceContainerHighest = Color(0xFF33246A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val BRAND: Map<Boolean, ColorScheme> = mapOf(false to BRAND_LIGHT, true to BRAND_DARK)

private val WALLPAPER: Map<Boolean, (Context) -> ColorScheme> = mapOf(
    false to ::dynamicLightColorScheme,
    true to ::dynamicDarkColorScheme,
)

/** The brand colors; the wallpaper's (Material You, Android 12 and later) when the user picks them. */
@Composable
fun PonteTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val prefs by context.ponte.settings.preferences.collectAsState()
    val wallpaper = prefs.wallpaperColors && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val scheme = if (wallpaper) WALLPAPER.getValue(dark)(context) else BRAND.getValue(dark)
    MaterialTheme(colorScheme = scheme, content = content)
}
