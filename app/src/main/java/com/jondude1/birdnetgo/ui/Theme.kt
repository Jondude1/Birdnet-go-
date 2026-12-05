package com.jondude1.birdnetgo.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Light = lightColorScheme(
    primary = Color(0xFF2E7D32),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFC8E6C9),
    onPrimaryContainer = Color(0xFF0B3D0E),
    secondary = Color(0xFF5B7B5E),
    secondaryContainer = Color(0xFFDDEBDD),
    onSecondaryContainer = Color(0xFF16301A),
    tertiary = Color(0xFFB26A00),
    background = Color(0xFFFFFBF8),
    surface = Color(0xFFFFFBF8),
    surfaceVariant = Color(0xFFE6EBDD),
    onSurfaceVariant = Color(0xFF444B40),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF81C784),
    onPrimary = Color(0xFF003A07),
    primaryContainer = Color(0xFF1B5E20),
    onPrimaryContainer = Color(0xFFC8E6C9),
    secondary = Color(0xFFA5C8A8),
    secondaryContainer = Color(0xFF2B4A2F),
    onSecondaryContainer = Color(0xFFDDEBDD),
    tertiary = Color(0xFFFFB74D),
    background = Color(0xFF10140F),
    surface = Color(0xFF10140F),
    surfaceVariant = Color(0xFF2C332A),
    onSurfaceVariant = Color(0xFFC4CABD),
    error = Color(0xFFF2B8B5),
)

@Composable
fun BirdTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
