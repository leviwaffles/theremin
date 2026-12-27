package com.theremin.theme

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.core.view.WindowCompat
import com.theremin.settings.ThemeMode

val Paper = Color(0xFFFCFBF4)
private val Ink = Color(0xFF000000)
private val PaperDark = Color(0xFF121210)
private val InkDark = Color(0xFFEDEBE3)
private val CardDark = Color(0xFF1C1C19)

@Immutable
data class AppColors(
    val isDark: Boolean,
    val background: Color,
    val onBackground: Color,
    val muted: Color,
    val card: Color,
    val divider: Color,
    val guide: Color,
    val guideRoot: Color,
    val accent: Color,
    val onAccent: Color,
)

/**
 * The accent as it should appear: in dark mode a very dark accent (like the default navy)
 * is lifted toward the text color until it reads against the near-black background.
 */
fun visibleAccent(accent: Color, dark: Boolean): Color {
    if (!dark) return accent
    var t = 0f
    var c = accent
    while (c.luminance() < 0.18f && t < 0.9f) {
        t += 0.05f
        c = lerp(accent, InkDark, t)
    }
    return c
}

fun appColors(dark: Boolean, accent: Color): AppColors {
    val bg = if (dark) PaperDark else Paper
    val fg = if (dark) InkDark else Ink
    val a = visibleAccent(accent, dark)
    return AppColors(
        isDark = dark,
        background = bg,
        onBackground = fg,
        muted = lerp(fg, bg, 0.45f),
        card = if (dark) CardDark else Color.White,
        divider = fg.copy(alpha = 0.08f),
        guide = fg.copy(alpha = if (dark) 0.08f else 0.06f),
        guideRoot = fg.copy(alpha = if (dark) 0.2f else 0.16f),
        accent = a,
        onAccent = if (a.luminance() > 0.45f) Color.Black else Color.White,
    )
}

val LocalAppColors = staticCompositionLocalOf { appColors(false, Color(0xFF051436)) }

/**
 * IBM Plex Mono, looked up by resource name so the app still builds if the files are
 * removed; then it falls back to the system monospace.
 */
@SuppressLint("DiscouragedApi")
fun plexMono(context: Context): FontFamily {
    fun id(name: String) = context.resources.getIdentifier(name, "font", context.packageName)
    val regular = id("ibmplexmono_regular")
    if (regular == 0) return FontFamily.Monospace
    val fonts = buildList {
        add(Font(regular, FontWeight.Normal))
        id("ibmplexmono_medium").takeIf { it != 0 }?.let { add(Font(it, FontWeight.Medium)) }
        id("ibmplexmono_semibold").takeIf { it != 0 }?.let { add(Font(it, FontWeight.SemiBold)) }
    }
    return FontFamily(fonts)
}

private fun Typography.withFont(f: FontFamily): Typography {
    fun TextStyle.ff() = copy(fontFamily = f)
    return copy(
        displayLarge = displayLarge.ff(), displayMedium = displayMedium.ff(), displaySmall = displaySmall.ff(),
        headlineLarge = headlineLarge.ff(), headlineMedium = headlineMedium.ff(), headlineSmall = headlineSmall.ff(),
        titleLarge = titleLarge.ff(), titleMedium = titleMedium.ff(), titleSmall = titleSmall.ff(),
        bodyLarge = bodyLarge.ff(), bodyMedium = bodyMedium.ff(), bodySmall = bodySmall.ff(),
        labelLarge = labelLarge.ff(), labelMedium = labelMedium.ff(), labelSmall = labelSmall.ff(),
    )
}

@Composable
fun isDark(mode: ThemeMode) = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun ThereminTheme(mode: ThemeMode, accent: Color, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    val c = appColors(dark, accent)
    val context = LocalContext.current
    val typography = remember { Typography().withFont(plexMono(context)) }
    val scheme = if (dark) {
        darkColorScheme(
            primary = c.accent, onPrimary = c.onAccent,
            secondary = c.accent, onSecondary = c.onAccent,
            background = c.background, onBackground = c.onBackground,
            surface = c.background, onSurface = c.onBackground,
            surfaceVariant = c.card, onSurfaceVariant = c.muted,
            surfaceContainerLow = c.background, surfaceContainer = c.card, surfaceContainerHigh = c.card,
            surfaceContainerHighest = lerp(c.card, c.onBackground, 0.08f),
            outline = c.muted, outlineVariant = c.divider,
        )
    } else {
        lightColorScheme(
            primary = c.accent, onPrimary = c.onAccent,
            secondary = c.accent, onSecondary = c.onAccent,
            background = c.background, onBackground = c.onBackground,
            surface = c.background, onSurface = c.onBackground,
            surfaceVariant = c.card, onSurfaceVariant = c.muted,
            surfaceContainerLow = c.background, surfaceContainer = c.card, surfaceContainerHigh = c.card,
            surfaceContainerHighest = lerp(c.card, c.onBackground, 0.07f),
            outline = c.muted, outlineVariant = c.divider,
        )
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    CompositionLocalProvider(LocalAppColors provides c) {
        MaterialTheme(colorScheme = scheme, typography = typography, content = content)
    }
}
