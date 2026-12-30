package mu.koltar.ui.theme

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity

val LocalKoltarColors = staticCompositionLocalOf { LightKoltarColors }
val LocalKoltarType = staticCompositionLocalOf { koltarType(fontScale = 1f, languageTag = "en") }

/** Access point for the theme, like MaterialTheme. */
object Koltar {
    val colors: KoltarColors
        @Composable @ReadOnlyComposable get() = LocalKoltarColors.current

    val type: KoltarType
        @Composable @ReadOnlyComposable get() = LocalKoltarType.current
}

/**
 * Koltar's own theme from the design tokens. Material 3 supplies list structure only, so its
 * colour scheme is built from the same tokens and nothing falls back to Material's own colours.
 * Every scrollable rubber-bands past its ends instead of stretching.
 */
@Composable
fun KoltarTheme(dark: Boolean, reduceMotion: Boolean, content: @Composable () -> Unit) {
    val colors = if (dark) DarkKoltarColors else LightKoltarColors
    val languageTag = LocalConfiguration.current.locales[0].toLanguageTag()
    val fontScale = LocalDensity.current.fontScale
    val type = remember(fontScale, languageTag) { koltarType(fontScale, languageTag) }
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.primary,
            onPrimary = colors.onPrimary,
            secondary = colors.selection,
            background = colors.page,
            onBackground = colors.ink,
            surface = colors.row,
            onSurface = colors.ink,
            surfaceVariant = colors.row,
            onSurfaceVariant = colors.ink2,
            outline = colors.outline,
            outlineVariant = colors.divider,
            error = colors.destructive,
        )
    } else {
        lightColorScheme(
            primary = colors.primary,
            onPrimary = colors.onPrimary,
            secondary = colors.selection,
            background = colors.page,
            onBackground = colors.ink,
            surface = colors.row,
            onSurface = colors.ink,
            surfaceVariant = colors.row,
            onSurfaceVariant = colors.ink2,
            outline = colors.outline,
            outlineVariant = colors.divider,
            error = colors.destructive,
        )
    }
    val selection = TextSelectionColors(handleColor = colors.ink, backgroundColor = colors.primary.copy(alpha = 0.4f))
    val overscroll = remember(reduceMotion) { RubberBandOverscrollFactory(reduceMotion) }
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalKoltarColors provides colors,
            LocalKoltarType provides type,
            LocalReduceMotion provides reduceMotion,
            LocalOverscrollFactory provides overscroll,
            LocalTextSelectionColors provides selection,
            content = content,
        )
    }
}
