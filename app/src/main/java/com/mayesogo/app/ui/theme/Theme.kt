package com.mayesogo.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme = darkColorScheme(
    primary = Green80,
    onPrimary = Ink,
    secondary = Red80,
    tertiary = Sand80,
    background = Ink,
)

private val LightColorScheme = lightColorScheme(
    primary = Green40,
    onPrimary = Paper,
    secondary = Red40,
    onSecondary = Paper,
    tertiary = Sand40,
    background = Paper,
)

@Composable
fun MayesoGoTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // MayesoGo keeps its own colours so screens look the same on every phone.
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }

        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
