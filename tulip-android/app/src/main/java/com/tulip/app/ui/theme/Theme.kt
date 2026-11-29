package com.tulip.app.ui.theme

import android.app.Activity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.tulip.app.data.model.TulipTheme as AppTheme

data class TulipThemePalette(
    val bg: Color,
    val surface: Color,
    val border: Color,
    val text: Color,
    val muted: Color,
    val accent: Color,
    val onAccent: Color,
    val isLight: Boolean
)

fun paletteFor(theme: AppTheme): TulipThemePalette = when (theme) {
    AppTheme.TULIP_DARK -> TulipThemePalette(
        bg = Color(0xFF0B0C10),
        surface = Color(0xFF12141C),
        border = Color(0xFF232634),
        text = Color(0xFFF4F4F6),
        muted = Color(0xFF94A3B8),
        accent = Color(0xFFA855F7),
        onAccent = Color(0xFFFFFFFF),
        isLight = false
    )
    AppTheme.OBSIDIAN_MONO -> TulipThemePalette(
        bg = Color(0xFF000000),
        surface = Color(0xFF0E0E10),
        border = Color(0xFF222226),
        text = Color(0xFFFAFAFA),
        muted = Color(0xFFA1A1AA),
        accent = Color(0xFFF4F4F5),
        onAccent = Color(0xFF09090B),
        isLight = false
    )
    AppTheme.GRAPHITE -> TulipThemePalette(
        bg = Color(0xFF141416),
        surface = Color(0xFF1E1F24),
        border = Color(0xFF2E3038),
        text = Color(0xFFF1F5F9),
        muted = Color(0xFF9CA3AF),
        accent = Color(0xFF818CF8),
        onAccent = Color(0xFFFFFFFF),
        isLight = false
    )
    AppTheme.MIDNIGHT -> TulipThemePalette(
        bg = Color(0xFF0F172A),
        surface = Color(0xFF1E293B),
        border = Color(0xFF334155),
        text = Color(0xFFF8FAFC),
        muted = Color(0xFF94A3B8),
        accent = Color(0xFF38BDF8),
        onAccent = Color(0xFF09090B),
        isLight = false
    )
    AppTheme.PAPER_LIGHT -> TulipThemePalette(
        bg = Color(0xFFF7F7F5),
        surface = Color(0xFFFFFFFF),
        border = Color(0xFFE4E4E7),
        text = Color(0xFF18181B),
        muted = Color(0xFF71717A),
        accent = Color(0xFF7C3AED),
        onAccent = Color(0xFFFFFFFF),
        isLight = true
    )
}

private fun colorSchemeFor(palette: TulipThemePalette): ColorScheme {
    val primaryContainerColor = palette.accent.copy(alpha = if (palette.isLight) 0.14f else 0.18f)
    val onPrimaryContainerColor = if (palette.isLight) palette.text else palette.text
    return if (palette.isLight) {
        lightColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = primaryContainerColor,
            onPrimaryContainer = onPrimaryContainerColor,
            secondary = palette.accent,
            onSecondary = palette.onAccent,
            secondaryContainer = palette.border,
            onSecondaryContainer = palette.text,
            tertiary = palette.accent,
            onTertiary = palette.onAccent,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = palette.border,
            onSurfaceVariant = palette.muted,
            outline = palette.border
        )
    } else {
        darkColorScheme(
            primary = palette.accent,
            onPrimary = palette.onAccent,
            primaryContainer = primaryContainerColor,
            onPrimaryContainer = onPrimaryContainerColor,
            secondary = palette.accent,
            onSecondary = palette.onAccent,
            secondaryContainer = palette.border,
            onSecondaryContainer = palette.text,
            tertiary = palette.accent,
            onTertiary = palette.onAccent,
            background = palette.bg,
            onBackground = palette.text,
            surface = palette.surface,
            onSurface = palette.text,
            surfaceVariant = palette.border,
            onSurfaceVariant = palette.muted,
            outline = palette.border
        )
    }
}

@Composable
fun TulipTheme(
    theme: AppTheme = AppTheme.TULIP_DARK,
    content: @Composable () -> Unit
) {
    val palette = paletteFor(theme)
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = palette.isLight
                controller.isAppearanceLightNavigationBars = palette.isLight
            }
        }
    }

    MaterialTheme(
        colorScheme = colorSchemeFor(palette),
        typography = Typography,
        content = content
    )
}
