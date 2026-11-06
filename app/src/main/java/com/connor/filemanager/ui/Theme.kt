package com.connor.filemanager.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BrandBlue = Color(0xFF2196F3)
val BrandBlueDark = Color(0xFF1976D2)
val BrandYellow = Color(0xFFFFC107)

private val LightColors = lightColorScheme(
    primary = BrandBlue,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE3F2FD),
    onPrimaryContainer = Color(0xFF0D47A1),
    secondary = BrandYellow,
    onSecondary = Color(0xFF3E2723),
    surface = Color(0xFFFAFAFA),
    surfaceVariant = Color(0xFFF2F2F2),
)

private val DarkColors = darkColorScheme(
    primary = BrandBlue,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF0D47A1),
    onPrimaryContainer = Color(0xFFE3F2FD),
    secondary = BrandYellow,
    onSecondary = Color.Black,
)

@Composable
fun FileManagerTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
