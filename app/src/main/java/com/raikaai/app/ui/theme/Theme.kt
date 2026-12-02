package com.raikaai.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.materialkolor.PaletteStyle
import com.materialkolor.rememberDynamicColorScheme

// Default seed color (teal) used for the Material You palette.
val DefaultThemeColor = Color(0xFF00897B)

/**
 * Consistent, high-contrast Material 3 Expressive theme powered by MaterialKolor.
 * Strictly Light or Dark (+ Pure Black OLED) with expressive spring motion.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun RaikaAITheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    pureBlack: Boolean = false,
    themeColor: Color = DefaultThemeColor,
    content: @Composable () -> Unit,
) {
    val seed = if (themeColor == Color.Unspecified) DefaultThemeColor else themeColor

    val colorScheme =
        rememberDynamicColorScheme(
            seedColor = seed,
            isDark = darkTheme,
            isAmoled = (darkTheme && pureBlack),
            style = PaletteStyle.Neutral,
        )

    MaterialExpressiveTheme(
        colorScheme = colorScheme,
        motionScheme = MotionScheme.expressive(),
        typography = AppTypography,
        content = content,
    )
}

/**
 * Semantic "success / active" green adapted to the current light/dark palette.
 * Use instead of hardcoded greens so status dots and badges stay legible in
 * dark and pure-black OLED themes.
 */
val ColorScheme.success: Color
    get() = if (background.luminance() > 0.5f) Color(0xFF2E7D32) else Color(0xFF81C784)
