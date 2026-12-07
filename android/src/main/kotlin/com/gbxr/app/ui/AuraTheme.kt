package com.gbxr.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/**
 * High contrast for additive see-through optics (Project Aura).
 *
 * The display only adds light, so a black panel is a hole onto the room.
 * This theme is a bright field with dark lettering, and white text on the
 * blue buttons. Dark avatar outfits still look faint: the glasses cannot
 * draw a shadow or a black coat.
 */
private val AuraColors = lightColorScheme(
    primary = Color(0xFF0B57D0),
    onPrimary = Color.White,
    secondary = Color(0xFFB45309),
    onSecondary = Color.White,
    background = Color(0xFFF4F8FF),
    onBackground = Color(0xFF0B1220),
    surface = Color.White,
    onSurface = Color(0xFF0B1220),
    surfaceVariant = Color(0xFFE7F0FF),
    onSurfaceVariant = Color(0xFF1B2838),
    error = Color(0xFFB3261E),
    onError = Color.White,
)

@Composable
fun AuraTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = AuraColors) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize()) { content() }
        }
    }
}
