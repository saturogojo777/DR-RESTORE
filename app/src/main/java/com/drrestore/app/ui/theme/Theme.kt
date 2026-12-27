package com.drrestore.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

/**
 * One theme, two palettes. No dynamic colour: the app's colour carries meaning (mint = access is
 * fine, amber = partial, lime = evidence), and wallpaper-derived colours would wash that out.
 */
@Composable
fun DrRestoreTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    CompositionLocalProvider(LocalDrPalette provides palette) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = DrTypography,
            shapes = DrShapes,
            content = content,
        )
    }
}

/** Shorthand for the extra palette inside composables. */
val drPalette: DrPalette
    @Composable get() = LocalDrPalette.current
