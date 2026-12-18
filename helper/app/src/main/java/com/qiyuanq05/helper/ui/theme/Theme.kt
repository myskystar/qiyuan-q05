package com.qiyuanq05.helper.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color

/**
 * Automatically follows the system Light/Dark appearance (per Apple HIG dark-mode.md:
 * no app-specific manual appearance toggle).
 */
@Composable
fun CarAdbInstallerTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val appleColors = if (darkTheme) DarkAppleColors else LightAppleColors
    val m3Scheme = if (darkTheme) {
        darkColorScheme(
            primary = appleColors.accent,
            onPrimary = Color.White,
            background = appleColors.groupedBackground,
            onBackground = appleColors.labelPrimary,
            surface = appleColors.cardBackground,
            onSurface = appleColors.labelPrimary,
            surfaceVariant = appleColors.tertiarySurface,
            onSurfaceVariant = appleColors.labelSecondary,
            outline = appleColors.separator,
            error = appleColors.signalRed
        )
    } else {
        lightColorScheme(
            primary = appleColors.accent,
            onPrimary = Color.White,
            background = appleColors.groupedBackground,
            onBackground = appleColors.labelPrimary,
            surface = appleColors.cardBackground,
            onSurface = appleColors.labelPrimary,
            surfaceVariant = appleColors.tertiarySurface,
            onSurfaceVariant = appleColors.labelSecondary,
            outline = appleColors.separator,
            error = appleColors.signalRed
        )
    }

    CompositionLocalProvider(LocalAppleColors provides appleColors) {
        MaterialTheme(
            colorScheme = m3Scheme,
            typography = AppleTypography,
            content = content
        )
    }
}
