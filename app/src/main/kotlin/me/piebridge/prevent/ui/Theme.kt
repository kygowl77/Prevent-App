package me.piebridge.prevent.ui

import android.app.Activity
import android.app.UiModeManager
import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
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

@Composable
internal fun PreventTheme(color: Int, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = if (color == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        val seed = if (color != 0) color else remember { ThemeSettings.wallpaperColor(context) }
        rememberDynamicColorScheme(seedColor = Color(seed), isDark = dark)
    }
    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), content = content)
}
