package mu.koltar.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

val LocalKoltarColors = staticCompositionLocalOf { LightKoltarColors }
val LocalKoltarType = staticCompositionLocalOf { DefaultKoltarType }

/** Access point for the theme, like MaterialTheme. */
object Koltar {
    val colors: KoltarColors
        @Composable @ReadOnlyComposable get() = LocalKoltarColors.current

    val type: KoltarType
        @Composable @ReadOnlyComposable get() = LocalKoltarType.current
}

/**
 * Koltar's own theme. Material 3 components underneath get a colour scheme built from the same
 * tokens, so nothing falls back to Material's default purple or dynamic wallpaper colours.
 */
@Composable
fun KoltarTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) DarkKoltarColors else LightKoltarColors
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.primaryAction,
            onPrimary = colors.onPrimaryAction,
            secondary = colors.link,
            background = colors.background,
            onBackground = colors.onSurface,
            surface = colors.surface,
            onSurface = colors.onSurface,
            surfaceVariant = colors.field,
            onSurfaceVariant = colors.onSurfaceSecondary,
            outline = colors.outline,
            error = colors.danger,
        )
    } else {
        lightColorScheme(
            primary = colors.primaryAction,
            onPrimary = colors.onPrimaryAction,
            secondary = colors.link,
            background = colors.background,
            onBackground = colors.onSurface,
            surface = colors.surface,
            onSurface = colors.onSurface,
            surfaceVariant = colors.field,
            onSurfaceVariant = colors.onSurfaceSecondary,
            outline = colors.outline,
            error = colors.danger,
        )
    }
    val selection = TextSelectionColors(
        handleColor = colors.onSurface,
        backgroundColor = colors.primaryAction.copy(alpha = 0.4f),
    )
    MaterialTheme(colorScheme = scheme) {
        CompositionLocalProvider(
            LocalKoltarColors provides colors,
            LocalKoltarType provides DefaultKoltarType,
            LocalTextSelectionColors provides selection,
            content = content,
        )
    }
}
