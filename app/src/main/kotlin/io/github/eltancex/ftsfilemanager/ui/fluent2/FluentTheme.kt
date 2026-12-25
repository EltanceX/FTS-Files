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
    val layerSubChrome: Color,
    val layerAddress: Color,
    val layerContent: Color,
    val layerCard: Color,
    val layerElevated: Color,
    val flyoutSurface: Color,
    val subtleHover: Color,
    val subtlePressed: Color,
    val subtleSelected: Color,
    val subtleSelectedHover: Color,
    val marqueeFill: Color,
    val marqueeStroke: Color,
    val strokeDefault: Color,
    val strokeControl: Color,
    val strokeDivider: Color,
    val strokeFocus: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textDisabled: Color,
    val accent: Color,
    val accentHover: Color,
    val accentPressed: Color,
    val accentSubtle: Color,
    val onAccent: Color,
    val dangerBg: Color,
    val dangerFg: Color,
    val rootBadgeBg: Color,
    val rootBadgeFg: Color,
    val shizukuBadgeBg: Color,
    val shizukuBadgeFg: Color,
    val remoteBadgeBg: Color,
    val remoteBadgeFg: Color,
    val readOnlyBadgeBg: Color,
    val readOnlyBadgeFg: Color,
    val folderAmber: Color,
    val folderAmberFront: Color,
    val symlinkCyan: Color,
    val codeBlue: Color,
    val archivePurple: Color,
    val imageGreen: Color,
    val audioRose: Color,
    val videoOrange: Color,
    val apkTeal: Color,
    val pdfRed: Color,
    val fontIndigo: Color,
)

@Immutable
data class FluentTypography(
    val micro: TextStyle,
    val caption: TextStyle,
    val captionStrong: TextStyle,
    val body: TextStyle,
    val bodyStrong: TextStyle,
    val subtitle: TextStyle,
    val title: TextStyle,
    val monoCaption: TextStyle,
    val monoBody: TextStyle,
)

object FluentTokens {
    val CornerSmall = 4.dp
    val CornerMedium = 6.dp
    val CornerLarge = 8.dp
    val CornerFlyout = 8.dp
    val CornerDialog = 10.dp
    val CornerTab = 8.dp
    val StrokeWidth = 1.dp

    val LightColors = FluentColors(
        isDark = false,
        layerBase = Color(0xFFE6E8EC),
        layerChrome = Color(0xFFF3F4F6),
        layerSubChrome = Color(0xFFF9F9FB),
        layerAddress = Color(0xFFFFFFFF),
        layerContent = Color(0xFFFFFFFF),
        layerCard = Color(0xFFFBFBFD),
        layerElevated = Color(0xFFFFFFFF),
        flyoutSurface = Color(0xF5FBFBFB),
        subtleHover = Color(0x0B000000),
        subtlePressed = Color(0x14000000),
        subtleSelected = Color(0x170067C0),
        subtleSelectedHover = Color(0x240067C0),
        marqueeFill = Color(0x240067C0),
        marqueeStroke = Color(0xCC0067C0),
        strokeDefault = Color(0x16000000),
        strokeControl = Color(0x1F000000),
        strokeDivider = Color(0x12000000),
        strokeFocus = Color(0xFF0067C0),
        textPrimary = Color(0xE4000000),
        textSecondary = Color(0x9E000000),
        textDisabled = Color(0x5A000000),
        accent = Color(0xFF0067C0),
        accentHover = Color(0xFF1975C5),
        accentPressed = Color(0xFF005A9E),
        accentSubtle = Color(0x180067C0),
        onAccent = Color(0xFFFFFFFF),
        dangerBg = Color(0x1BC42B1C),
        dangerFg = Color(0xFFC42B1C),
        rootBadgeBg = Color(0x1EC42B1C),
        rootBadgeFg = Color(0xFFB42318),
        shizukuBadgeBg = Color(0x1E6B4EFF),
        shizukuBadgeFg = Color(0xFF5438DC),
        remoteBadgeBg = Color(0x1E00788A),
        remoteBadgeFg = Color(0xFF006778),
        readOnlyBadgeBg = Color(0x1F9D5D00),
        readOnlyBadgeFg = Color(0xFF8A5000),
        folderAmber = Color(0xFFE0A419),
        folderAmberFront = Color(0xFFF7C948),
        symlinkCyan = Color(0xFF0284C7),
        codeBlue = Color(0xFF2563EB),
        archivePurple = Color(0xFF7C3AED),
        imageGreen = Color(0xFF16A34A),
        audioRose = Color(0xFFE11D48),
        videoOrange = Color(0xFFEA580C),
        apkTeal = Color(0xFF0D9488),
        pdfRed = Color(0xFFDC2626),
        fontIndigo = Color(0xFF4F46E5),
    )

    val DarkColors = FluentColors(
        isDark = true,
        layerBase = Color(0xFF18191B),
        layerChrome = Color(0xFF242629),
        layerSubChrome = Color(0xFF202225),
        layerAddress = Color(0xFF2C2E32),
        layerContent = Color(0xFF1E1F22),
        layerCard = Color(0xFF26282C),
        layerElevated = Color(0xFF2C2E33),
        flyoutSurface = Color(0xF52B2D31),
        subtleHover = Color(0x12FFFFFF),
        subtlePressed = Color(0x1CFFFFFF),
        subtleSelected = Color(0x294CC2FF),
        subtleSelectedHover = Color(0x384CC2FF),
        marqueeFill = Color(0x2E4CC2FF),
        marqueeStroke = Color(0xD94CC2FF),
        strokeDefault = Color(0x1AFFFFFF),
        strokeControl = Color(0x24FFFFFF),
        strokeDivider = Color(0x14FFFFFF),
        strokeFocus = Color(0xFF4CC2FF),
        textPrimary = Color(0xFFFFFFFF),
        textSecondary = Color(0xC2FFFFFF),
        textDisabled = Color(0x5CFFFFFF),
        accent = Color(0xFF4CC2FF),
        accentHover = Color(0xFF69CCFF),
        accentPressed = Color(0xFF33B4F5),
        accentSubtle = Color(0x244CC2FF),
        onAccent = Color(0xFF001E30),
        dangerBg = Color(0x2EFF99A4),
        dangerFg = Color(0xFFFF99A4),
        rootBadgeBg = Color(0x2EFF99A4),
        rootBadgeFg = Color(0xFFFF99A4),
        shizukuBadgeBg = Color(0x2EB7A6FF),
        shizukuBadgeFg = Color(0xFFC7B8FF),
        remoteBadgeBg = Color(0x2E38BDF8),
        remoteBadgeFg = Color(0xFF7DD3FC),
        readOnlyBadgeBg = Color(0x2EFCD34D),
        readOnlyBadgeFg = Color(0xFFFDE68A),
        folderAmber = Color(0xFFD99B16),
        folderAmberFront = Color(0xFFF7C948),
        symlinkCyan = Color(0xFF38BDF8),
        codeBlue = Color(0xFF60A5FA),
        archivePurple = Color(0xFFA78BFA),
        imageGreen = Color(0xFF4ADE80),
        audioRose = Color(0xFFFB7185),
        videoOrange = Color(0xFFFB923C),
        apkTeal = Color(0xFF2DD4BF),
        pdfRed = Color(0xFFF87171),
        fontIndigo = Color(0xFF818CF8),
    )

    val DefaultTypography = FluentTypography(
        micro = TextStyle(fontSize = 10.5.sp, lineHeight = 14.sp, fontWeight = FontWeight.Medium),
        caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Normal),
        captionStrong = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold),
        body = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
        bodyStrong = TextStyle(fontSize = 13.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold),
        subtitle = TextStyle(fontSize = 15.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold),
        title = TextStyle(fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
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
