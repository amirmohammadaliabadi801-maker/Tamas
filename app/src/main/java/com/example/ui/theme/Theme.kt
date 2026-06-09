package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

private val ElegantDarkColorScheme = darkColorScheme(
    primary = ElegantDarkPrimary,
    onPrimary = ElegantDarkOnPrimary,
    primaryContainer = ElegantDarkCardBg,
    onPrimaryContainer = ElegantDarkText,
    secondary = ElegantDarkPrimary,
    onSecondary = ElegantDarkOnPrimary,
    background = ElegantDarkBg,
    onBackground = ElegantDarkText,
    surface = ElegantDarkCardBg,
    onSurface = ElegantDarkText,
    surfaceVariant = ElegantDarkCardBg,
    onSurfaceVariant = ElegantDarkTextSecondary,
    outline = ElegantDarkOutline,
    outlineVariant = ElegantDarkBorder,
    error = ElegantDarkError,
    onError = ElegantDarkOnError
)

@Composable
fun MyApplicationTheme(
  darkTheme: Boolean = true,
  dynamicColor: Boolean = false,
  content: @Composable () -> Unit,
) {
  val colorScheme = ElegantDarkColorScheme

  MaterialTheme(colorScheme = colorScheme, typography = Typography, content = content)
}
