package io.github.eltancex.ftsfilemanager.ui.fluent2

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Immutable
data class FluentColors(
    val isDark: Boolean,
    val layerBase: Color,
    val layerChrome: Color,
    val layerContent: Color,
    val layerElevated: Color,
    val subtleHover: Color,
    val subtleSelected: Color,
    val strokeDefault: Color,
    val strokeDivider: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    val accent: Color,
    val accentSubtle: Color,
    val onAccent: Color,
    val rootBadgeBg: Color,
    val rootBadgeFg: Color,
    val folderAmber: Color,
)

@Immutable
data class FluentTypography(
    val caption: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val subtitle: TextStyle,
    val monoCaption: TextStyle,
    val monoBody: TextStyle,
)

object FluentTokens {
    val CornerSmall = 4.dp
    val CornerMedium = 8.dp
    val CornerTab = 8.dp
    val StrokeWidth = 1.dp

    val LightColors = FluentColors(
        isDark = false,
        layerBase = Color(0xFFEBEBEB),
        layerChrome = Color(0xFFF3F3F3),
        layerContent = Color(0xFFFCFCFC),
        layerElevated = Color(0xFFFFFFFF),
        subtleHover = Color(0x0D000000),
        subtleSelected = Color(0x140067C0),
        strokeDefault = Color(0x14000000),
        strokeDivider = Color(0x12000000),
        textPrimary = Color(0xE4000000),
        textSecondary = Color(0x9E000000),
        textDisabled = Color(0x5C000000),
        accent = Color(0xFF0067C0),
        accentSubtle = Color(0x1A0067C0),
        onAccent = Color(0xFFFFFFFF),
        rootBadgeBg = Color(0x1FC42B1C),
        rootBadgeFg = Color(0xFFC42B1C),
        folderAmber = Color(0xFFE3A018),
    )

    val DarkColors = FluentColors(
        isDark = true,
        layerBase = Color(0xFF1C1C1C),
        layerChrome = Color(0xFF202020),
        layerContent = Color(0xFF272727),
        layerElevated = Color(0xFF2E2E2E),
        subtleHover = Color(0x12FFFFFF),
        subtleSelected = Color(0x264CC2FF),
        strokeDefault = Color(0x16FFFFFF),
        strokeDivider = Color(0x14FFFFFF),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xC5FFFFFF),
        textDisabled = Color(0x5DFFFFFF),
        accent = Color(0xFF4CC2FF),
        accentSubtle = Color(0x224CC2FF),
        onAccent = Color(0xFF001E30),
        rootBadgeBg = Color(0x29FF99A4),
        rootBadgeFg = Color(0xFFFF99A4),
        folderAmber = Color(0xFFF7C948),
    )

    val DefaultTypography = FluentTypography(
        caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
        body = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
        bodyStrong = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
        subtitle = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold),
        monoCaption = TextStyle(
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            fontFamily = FontFamily.Monospace,
        ),
        monoBody = TextStyle(
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            fontFamily = FontFamily.Monospace,
        ),
    )
}

val LocalFluentColors = staticCompositionLocalOf { FluentTokens.DarkColors }
val LocalFluentTypography = staticCompositionLocalOf { FluentTokens.DefaultTypography }

@Composable
fun FluentTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) FluentTokens.DarkColors else FluentTokens.LightColors
    CompositionLocalProvider(
        LocalFluentColors provides colors,
        LocalFluentTypography provides FluentTokens.DefaultTypography,
        content = content,
    )
}

object FluentThemeAccessor {
    val colors: FluentColors
        @Composable get() = LocalFluentColors.current

    val typography: FluentTypography
        @Composable get() = LocalFluentTypography.current
}
