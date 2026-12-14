package me.piebridge.prevent.ui

import android.app.Activity
import android.app.UiModeManager
import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import com.materialkolor.material3.rememberDynamicColorScheme

internal object ThemeSettings {
    const val KEY_MODE = "theme_mode" // 0: follow system, 1: light, 2: dark
    const val KEY_COLOR = "theme_color" // 0: dynamic, otherwise an ARGB seed color

    const val MODE_AUTO = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2

    private const val FALLBACK_SEED = 0xFF6750A4.toInt()
    val SEEDS = longArrayOf(0xFF6750A4, 0xFF0061A4, 0xFF006A6A, 0xFF386A20, 0xFF7D5700, 0xFFB3261E, 0xFF984061).map { it.toInt() }

    /** Android 12+ has Monet; below that "dynamic" means a scheme generated from the wallpaper's primary color. */
    val hasMonet get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun mode(context: Context) = context.prefs().getInt(KEY_MODE, MODE_AUTO)

    fun color(context: Context) = context.prefs().getInt(KEY_COLOR, 0)

    fun setColor(context: Context, color: Int) = context.prefs().edit().putInt(KEY_COLOR, color).apply()

    /**
     * Light/dark through the platform: per-app night mode (UiModeManager) on 12+,
     * an overridden uiMode configuration on 10/11.
     */
    fun setMode(activity: Activity, mode: Int) {
        activity.prefs().edit().putInt(KEY_MODE, mode).commit()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            activity.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(
                when (mode) {
                    MODE_LIGHT -> UiModeManager.MODE_NIGHT_NO
                    MODE_DARK -> UiModeManager.MODE_NIGHT_YES
                    else -> UiModeManager.MODE_NIGHT_AUTO
                },
            )
        } else {
            activity.recreate()
        }
    }

    /** For Activity.applyOverrideConfiguration() on Android 10/11; null keeps the system setting. */
    fun nightOverride(base: Context): Configuration? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return null
        val night = when (mode(base)) {
            MODE_LIGHT -> Configuration.UI_MODE_NIGHT_NO
            MODE_DARK -> Configuration.UI_MODE_NIGHT_YES
            else -> return null
        }
        return Configuration().apply { uiMode = (base.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night }
    }

    fun wallpaperColor(context: Context): Int = runCatching {
        WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)?.primaryColor?.toArgb()
    }.getOrNull() ?: FALLBACK_SEED
}

/**
 * Infuses neutral surface roles with the active theme's primary hue so the whole UI
 * feels cohesively tinted toward the selected color (MD3 Expressive tonal hierarchy),
 * avoiding sterile pure-white cards in light mode (~#ECF5F8 for blue/cyan themes).
 */
private fun ColorScheme.withExpressiveSurfaceTint(dark: Boolean): ColorScheme = if (!dark) {
    val base = Color.White
    val tint = primary
    copy(
        background = lerp(base, tint, 0.025f),
        surface = lerp(base, tint, 0.025f),
        surfaceContainerLowest = lerp(base, tint, 0.045f),
        surfaceContainerLow = lerp(base, tint, 0.075f),
        surfaceContainer = lerp(base, tint, 0.105f),
        surfaceContainerHigh = lerp(base, tint, 0.135f),
        surfaceContainerHighest = lerp(base, tint, 0.175f),
        surfaceVariant = lerp(surfaceVariant, primaryContainer, 0.25f),
    )
} else {
    val tint = primary
    copy(
        background = lerp(Color(0xFF0E1114), tint, 0.045f),
        surface = lerp(Color(0xFF0E1114), tint, 0.045f),
        surfaceContainerLowest = lerp(Color(0xFF0A0D10), tint, 0.03f),
        surfaceContainerLow = lerp(Color(0xFF14181D), tint, 0.075f),
        surfaceContainer = lerp(Color(0xFF1A2026), tint, 0.105f),
        surfaceContainerHigh = lerp(Color(0xFF202830), tint, 0.135f),
        surfaceContainerHighest = lerp(Color(0xFF27313B), tint, 0.175f),
        surfaceVariant = lerp(surfaceVariant, primaryContainer, 0.20f),
    )
}

@Composable
internal fun PreventTheme(color: Int, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val rawScheme = if (color == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        val seed = if (color != 0) color else remember { ThemeSettings.wallpaperColor(context) }
        rememberDynamicColorScheme(seedColor = Color(seed), isDark = dark)
    }
    val scheme = remember(rawScheme, dark) { rawScheme.withExpressiveSurfaceTint(dark) }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}
