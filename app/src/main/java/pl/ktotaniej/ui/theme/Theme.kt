package pl.ktotaniej.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF1E7D45),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB6F0C6),
    onPrimaryContainer = Color(0xFF00210E),
    secondary = Color(0xFF4F6354),
    secondaryContainer = Color(0xFFD2E8D5),
    tertiary = Color(0xFFB45309),
    tertiaryContainer = Color(0xFFFFDDB8),
    onTertiaryContainer = Color(0xFF2C1600),
    background = Color(0xFFF7FAF5),
    surface = Color(0xFFF7FAF5),
    surfaceVariant = Color(0xFFDDE5DB),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF1F5EF),
    surfaceContainer = Color(0xFFEBF0E9),
    surfaceContainerHigh = Color(0xFFE5EAE3),
    outlineVariant = Color(0xFFC1C9BF),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8BD8A1),
    onPrimary = Color(0xFF00391B),
    primaryContainer = Color(0xFF00522A),
    onPrimaryContainer = Color(0xFFB6F0C6),
    secondary = Color(0xFFB6CCB9),
    secondaryContainer = Color(0xFF384B3D),
    tertiary = Color(0xFFFFB870),
    tertiaryContainer = Color(0xFF6B3A00),
    onTertiaryContainer = Color(0xFFFFDDB8),
    background = Color(0xFF101510),
    surface = Color(0xFF101510),
    surfaceContainerLowest = Color(0xFF0B0F0B),
    surfaceContainerLow = Color(0xFF181D18),
    surfaceContainer = Color(0xFF1C211C),
    surfaceContainerHigh = Color(0xFF262B26),
)

/** Dodatkowe kolory: najtańsza cena, promocja. */
@Immutable
data class PriceColors(
    val cheapBg: Color,
    val cheapFg: Color,
    val promoBg: Color,
    val promoFg: Color,
    val stale: Color,
)

val LocalPriceColors = staticCompositionLocalOf {
    PriceColors(Color(0xFFD5F5DE), Color(0xFF0B6B32), Color(0xFFFFE8CC), Color(0xFF8A3B00), Color(0xFF8A938A))
}

@Composable
fun KtoTaniejTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val priceColors = if (dark) {
        PriceColors(Color(0xFF0F3D22), Color(0xFF9BE8B2), Color(0xFF4A2A00), Color(0xFFFFC98A), Color(0xFF7D867D))
    } else {
        PriceColors(Color(0xFFD5F5DE), Color(0xFF0B6B32), Color(0xFFFFE8CC), Color(0xFF8A3B00), Color(0xFF8A938A))
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalPriceColors provides priceColors) {
        MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
    }
}
