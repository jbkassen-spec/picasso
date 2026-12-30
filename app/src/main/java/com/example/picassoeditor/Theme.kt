package com.example.picassoeditor

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Always dark, with greys that have almost no tint, so the interface does not skew how a photo looks. */
private val colors = darkColorScheme(
    primary = Color(0xFFF2B632),
    onPrimary = Color(0xFF231A00),
    primaryContainer = Color(0xFF4A3A0C),
    onPrimaryContainer = Color(0xFFFFE3A3),
    secondary = Color(0xFFC9C6C0),
    onSecondary = Color(0xFF242321),
    secondaryContainer = Color(0xFF4A3A0C),
    onSecondaryContainer = Color(0xFFFFE3A3),
    background = Color(0xFF141416),
    onBackground = Color(0xFFECECEE),
    surface = Color(0xFF141416),
    onSurface = Color(0xFFECECEE),
    surfaceVariant = Color(0xFF38383C),
    onSurfaceVariant = Color(0xFFB4B4BA),
    surfaceContainerLowest = Color(0xFF0E0E10),
    surfaceContainerLow = Color(0xFF1D1D20),
    surfaceContainer = Color(0xFF1D1D20),
    surfaceContainerHigh = Color(0xFF27272B),
    surfaceContainerHighest = Color(0xFF2E2E33),
    outline = Color(0xFF7C7C84),
    outlineVariant = Color(0xFF46464C),
)

@Composable
fun PicassoTheme(content: @Composable () -> Unit) = MaterialTheme(colors, content = content)
