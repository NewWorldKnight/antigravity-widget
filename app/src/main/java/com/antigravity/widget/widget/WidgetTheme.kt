package com.antigravity.widget.widget

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.glance.material3.ColorProviders
import com.antigravity.widget.data.HealthState

object AntigravityPalette {
    val OuterContainerDark = Color(0xFF262936)
    val TopPillDark = Color(0xFF4A3F5F)
    val ActionTileDark = Color(0xFF383C4B)
    val ForegroundDark = Color(0xFFE6E1E5)
    val MutedForegroundDark = Color(0xFFB8B4C2)

    val StatusOnline = Color(0xFF81C995)
    val StatusStale = Color(0xFFFDD663)
    val StatusOffline = Color(0xFF9AA0A6)

    val AttentionBadgeBg = Color(0xFFFDD663)
    val AttentionBadgeFg = Color(0xFF262936)

    val DarkColorScheme = darkColorScheme(
        primary = Color(0xFFD0BCFF),
        onPrimary = Color(0xFF381E72),
        primaryContainer = TopPillDark,
        onPrimaryContainer = ForegroundDark,
        secondary = Color(0xFFCCC2DC),
        onSecondary = Color(0xFF332D41),
        secondaryContainer = TopPillDark,
        onSecondaryContainer = ForegroundDark,
        tertiary = StatusOnline,
        onTertiary = OuterContainerDark,
        background = OuterContainerDark,
        onBackground = ForegroundDark,
        surface = OuterContainerDark,
        onSurface = ForegroundDark,
        surfaceVariant = ActionTileDark,
        onSurfaceVariant = ForegroundDark,
        surfaceContainer = OuterContainerDark,
        surfaceContainerHigh = ActionTileDark,
        surfaceContainerHighest = Color(0xFF45495C),
        outline = Color(0xFF565A6E),
        outlineVariant = Color(0xFF3E4254)
    )

    val DarkGlanceColorProviders = ColorProviders(
        light = DarkColorScheme,
        dark = DarkColorScheme
    )

    fun statusDotColor(health: HealthState): Color = when (health) {
        HealthState.ONLINE -> StatusOnline
        HealthState.STALE_OR_ERROR -> StatusStale
        HealthState.OFFLINE -> StatusOffline
    }
}
