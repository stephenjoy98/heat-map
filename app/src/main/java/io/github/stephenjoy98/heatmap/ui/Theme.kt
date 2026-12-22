package io.github.stephenjoy98.heatmap.ui

import io.github.stephenjoy98.common.winter.ProvideSnow
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.stephenjoy98.common.theme.AppTheme
import io.github.stephenjoy98.common.theme.dynamicColorSupported
import io.github.stephenjoy98.heatmap.data.MapTheme
import io.github.stephenjoy98.heatmap.data.Prefs

// The theme itself (dark scheme, type, shapes, motion) lives in app-common's AppTheme, shared by every app by
// @stephenjoy98. This file keeps heat-map's own colours: the map/chart colours that never follow the Material theme,
// and the orange light scheme.

val HeatOrange = Color(0xFFFF7A1A)
val RecordRed = Color(0xFFE53935)
val FriendBlue = Color(0xFF3D9BFF)

/**
 * Colours for graphs (storage, battery), in the same bright family as the travel-mode bars, so charts read
 * at a glance in light and dark themes. Like map colours, they don't follow the Material theme.
 */
object ChartColors {
    val Blue = Color(0xFF2883FF)
    val Green = Color(0xFF43A047)
    val Amber = Color(0xFFE5A635)
    val Orange = Color(0xFFFB8C00)
    val Red = Color(0xFFE53935)
    val Magenta = Color(0xFFE535E5)
    val Grey = Color(0xFF8A8A8A)
}

/** Lines, dots and rings drawn on maps: the map's own orange, kept apart from the app's Material theme. */
val MapAccent = HeatOrange

// heat-map's own light theme (orange accent, white surfaces), kept when the shared theme moved to app-common;
// AppTheme still gives it white cards on a grey page.
private val orangeLight = lightColorScheme(
    primary = Color(0xFFE8590C),
    onPrimary = Color.White,
    secondary = Color(0xFF3E4A59),
    background = Color(0xFFF7F7F7),
    surface = Color.White,
    surfaceVariant = Color(0xFFEFEFEF),
    surfaceContainer = Color(0xFFF4F4F6),
    surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color(0xFFEDEDEF),
    onSurface = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFF6B6B70),
)

/** Whether the map (and so the whole app) is currently dark. */
@Composable
fun isDarkTheme(): Boolean {
    val theme by Prefs.mapTheme.collectAsStateWithLifecycle()
    return when (theme) {
        MapTheme.DARK -> true
        MapTheme.LIGHT -> false
        MapTheme.SYSTEM -> isSystemInDarkTheme()
    }
}

/** Colours from the wallpaper need Android 12's Monet engine (the old name, kept for the settings code). */
val expressiveSupported: Boolean get() = dynamicColorSupported

/**
 * heat-map's theme: app-common's [AppTheme] with the theme, "Colours from wallpaper" and "Material expressive"
 * settings, and heat-map's orange light scheme. The heat ramps and map colours never change with it.
 */
@Composable
fun TickerTheme(dark: Boolean = isDarkTheme(), content: @Composable () -> Unit) {
    val wanted by Prefs.dynamicColor.collectAsStateWithLifecycle()
    val expressive by Prefs.expressive.collectAsStateWithLifecycle()
    AppTheme(dark = dark, dynamicColor = wanted, expressive = expressive, lightScheme = orangeLight) { ProvideSnow(content) }
}
