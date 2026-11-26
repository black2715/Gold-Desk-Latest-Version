package com.example.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val LightColorScheme = lightColorScheme(
    primary = Navy900,
    onPrimary = Color.White,
    primaryContainer = Navy700,
    onPrimaryContainer = Color.White,
    secondary = Gold600,
    onSecondary = Color.White,
    secondaryContainer = Gold400.copy(alpha = 0.2f),
    onSecondaryContainer = Navy950,
    tertiary = Teal600,
    background = CanvasBg,
    onBackground = Navy800,
    surface = Color.White,
    onSurface = Navy800,
    surfaceVariant = Slate100,
    onSurfaceVariant = Slate600,
    outline = CardBorder,
    error = Rose600,
    onError = Color.White
)

@Composable
fun GoldDeskTheme(
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity
            if (activity != null) {
                val window = activity.window
                @Suppress("DEPRECATION")
                window.statusBarColor = Navy900.toArgb()
                WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = false
            }
        }
    }

    MaterialTheme(
        colorScheme = LightColorScheme,
        typography = Typography,
        content = content
    )
}
