package com.beatwalk.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val SpotifyGreen = Color(0xFF1DB954)
val PaceYellow = Color(0xFFF5C518)
val PaceRed = Color(0xFFE5484D)

private val Colors = darkColorScheme(
    primary = SpotifyGreen,
    onPrimary = Color(0xFF00210B),
    // 時刻選択などで使われる強調色（既定の紫にならないように）
    primaryContainer = Color(0xFF0F5C2E),
    onPrimaryContainer = Color(0xFFB8F5C8),
    secondaryContainer = Color(0xFF243A2C),
    onSecondaryContainer = Color(0xFFD7F3DF),
    secondary = Color(0xFF7DD3FC),
    background = Color(0xFF0E1116),
    surface = Color(0xFF161B22),
    surfaceVariant = Color(0xFF1F2630),
    surfaceContainer = Color(0xFF1A2029),
    surfaceContainerHigh = Color(0xFF222A35),
    onBackground = Color(0xFFE6EDF3),
    onSurface = Color(0xFFE6EDF3),
    onSurfaceVariant = Color(0xFF9DA7B3),
    error = PaceRed,
)

@Composable
fun BeatWalkTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
