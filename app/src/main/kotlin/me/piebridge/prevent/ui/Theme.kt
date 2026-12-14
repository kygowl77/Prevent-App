package me.piebridge.prevent.ui

import android.app.Activity
import android.app.UiModeManager
import android.app.WallpaperManager
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Configuration
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.materialkolor.material3.rememberDynamicColorScheme
import me.piebridge.prevent.R

internal data class ColorSeed(val argb: Int, val labelRes: Int)

internal object ThemeSettings {
    const val KEY_MODE = "theme_mode" // 0: follow system, 1: light, 2: dark
    const val KEY_COLOR = "theme_color" // 0: dynamic, otherwise an ARGB seed color

    const val MODE_AUTO = 0
    const val MODE_LIGHT = 1
    const val MODE_DARK = 2

    private const val FALLBACK_SEED = 0xFF6750A4.toInt()

    val COLOR_SEEDS = listOf(
        ColorSeed(0xFF6750A4.toInt(), R.string.color_violet),
        ColorSeed(0xFF0061A4.toInt(), R.string.color_ocean),
        ColorSeed(0xFF006A6A.toInt(), R.string.color_teal),
        ColorSeed(0xFF386A20.toInt(), R.string.color_forest),
        ColorSeed(0xFF7D5700.toInt(), R.string.color_amber),
        ColorSeed(0xFFB3261E.toInt(), R.string.color_crimson),
        ColorSeed(0xFF984061.toInt(), R.string.color_rose),
    )

    val SEEDS: List<Int> = COLOR_SEEDS.map { it.argb }

    /** Android 12+ has Monet; below that "dynamic" means a scheme generated from the wallpaper's primary color. */
    val hasMonet get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun mode(context: Context) = context.prefs().getInt(KEY_MODE, MODE_AUTO)

    fun color(context: Context) = context.prefs().getInt(KEY_COLOR, 0)

    fun setColor(context: Context, color: Int) = context.prefs().edit().putInt(KEY_COLOR, color).apply()

    fun labelResForSeed(seed: Int): Int? = COLOR_SEEDS.firstOrNull { it.argb == seed }?.labelRes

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

@Immutable
internal data class PreventSurfaces(
    val isDark: Boolean,
    val canvas: Color,
    val card: Color,
    val chrome: Color,
    val sectionRunning: Color,
    val sectionRunningContent: Color,
    val sectionStopped: Color,
    val sectionStoppedContent: Color,
    val iconBadge: Color,
    val iconBadgeContent: Color,
    val hairline: Color,
)

internal val LocalPreventSurfaces = staticCompositionLocalOf<PreventSurfaces> {
    error("LocalPreventSurfaces not provided")
}

/**
 * Infuses neutral surface roles with the active theme's primary hue so every surface step
 * forms an unmistakably cohesive Material 3 Expressive tonal hierarchy in both light and dark modes.
 */
private fun ColorScheme.withExpressiveSurfaceTint(dark: Boolean): ColorScheme = if (!dark) {
    val base = Color.White
    val tint = primary
    copy(
        background = lerp(base, tint, 0.028f),
        surface = lerp(base, tint, 0.028f),
        surfaceContainerLowest = lerp(base, tint, 0.045f),
        surfaceContainerLow = lerp(base, tint, 0.072f),
        surfaceContainer = lerp(base, tint, 0.105f),
        surfaceContainerHigh = lerp(base, tint, 0.138f),
        surfaceContainerHighest = lerp(base, tint, 0.180f),
        surfaceVariant = lerp(surfaceVariant, primaryContainer, 0.28f),
        outlineVariant = lerp(outlineVariant, tint, 0.16f),
    )
} else {
    val tint = primary
    copy(
        background = lerp(Color(0xFF0E0F12), tint, 0.040f),
        surface = lerp(Color(0xFF0E0F12), tint, 0.040f),
        surfaceContainerLowest = lerp(Color(0xFF0A0B0D), tint, 0.028f),
        surfaceContainerLow = lerp(Color(0xFF14161A), tint, 0.068f),
        surfaceContainer = lerp(Color(0xFF191B20), tint, 0.095f),
        surfaceContainerHigh = lerp(Color(0xFF1F2228), tint, 0.125f),
        surfaceContainerHighest = lerp(Color(0xFF272B33), tint, 0.165f),
        surfaceVariant = lerp(surfaceVariant, primaryContainer, 0.22f),
        outlineVariant = lerp(outlineVariant, tint, 0.18f),
    )
}

private fun ColorScheme.toPreventSurfaces(dark: Boolean): PreventSurfaces {
    val card = if (dark) surfaceContainerHigh else surfaceContainerLow
    val chrome = if (dark) surfaceContainer else surfaceContainerHigh
    return PreventSurfaces(
        isDark = dark,
        canvas = surface,
        card = card,
        chrome = chrome,
        sectionRunning = if (dark) {
            lerp(primaryContainer, surfaceContainerHighest, 0.45f)
        } else {
            lerp(primaryContainer, secondaryContainer, 0.35f)
        },
        sectionRunningContent = onPrimaryContainer,
        sectionStopped = if (dark) {
            lerp(surfaceContainerHighest, secondaryContainer, 0.28f)
        } else {
            lerp(surfaceContainerHigh, secondaryContainer, 0.35f)
        },
        sectionStoppedContent = onSecondaryContainer,
        iconBadge = if (dark) {
            lerp(primaryContainer, surfaceContainerHighest, 0.42f)
        } else {
            lerp(primaryContainer, card, 0.28f)
        },
        iconBadgeContent = if (dark) onPrimaryContainer else primary,
        hairline = outlineVariant.copy(alpha = if (dark) 0.45f else 0.55f),
    )
}

@Composable
internal fun PreventTheme(color: Int, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val dark = isSystemInDarkTheme()
    val rawScheme = if (color == 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else {
        val seed = if (color != 0) color else remember { ThemeSettings.wallpaperColor(context) }
        rememberDynamicColorScheme(seedColor = Color(seed), isDark = dark)
    }
    val scheme = remember(rawScheme, dark) { rawScheme.withExpressiveSurfaceTint(dark) }
    val surfaces = remember(scheme, dark) { scheme.toPreventSurfaces(dark) }

    if (!view.isInEditMode) {
        SideEffect {
            val activity = generateSequence(view.context) { (it as? ContextWrapper)?.baseContext }
                .filterIsInstance<Activity>()
                .firstOrNull() ?: return@SideEffect
            WindowCompat.getInsetsController(activity.window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    MaterialExpressiveTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive()) {
        CompositionLocalProvider(LocalPreventSurfaces provides surfaces, content = content)
    }
}
