package com.example.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.state.FullUiTheme

import com.example.theme.ThemeFontFamily

val DisplayFontFamily = FontFamily(
    Font(R.font.space_grotesk, FontWeight.Normal),
    Font(R.font.space_grotesk, FontWeight.SemiBold),
    Font(R.font.space_grotesk, FontWeight.Bold)
)

val BodyFontFamily = FontFamily(
    Font(R.font.inter, FontWeight.Normal),
    Font(R.font.inter, FontWeight.Medium),
    Font(R.font.inter, FontWeight.SemiBold)
)

val MonoFontFamily = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal),
    Font(R.font.jetbrains_mono, FontWeight.Medium),
    Font(R.font.jetbrains_mono, FontWeight.Bold)
)

fun fontFamilyFor(themeFont: ThemeFontFamily): FontFamily = when (themeFont) {
    ThemeFontFamily.INTER -> BodyFontFamily
    ThemeFontFamily.SPACE_GROTESK -> DisplayFontFamily
    ThemeFontFamily.JETBRAINS_MONO -> MonoFontFamily
}

fun buildCockpitTypography(
    headerFont: ThemeFontFamily,
    telemetryFont: ThemeFontFamily
): Typography {
    if (headerFont == ThemeFontFamily.SPACE_GROTESK &&
        telemetryFont == ThemeFontFamily.JETBRAINS_MONO
    ) {
        return RadarHudTypography
    }
    val headerFamily = fontFamilyFor(headerFont)
    val telemetryFamily = fontFamilyFor(telemetryFont)
    return RadarHudTypography.copy(
        displayLarge = RadarHudTypography.displayLarge.copy(fontFamily = headerFamily),
        displayMedium = RadarHudTypography.displayMedium.copy(fontFamily = headerFamily),
        displaySmall = RadarHudTypography.displaySmall.copy(fontFamily = headerFamily),
        headlineLarge = RadarHudTypography.headlineLarge.copy(fontFamily = headerFamily),
        headlineMedium = RadarHudTypography.headlineMedium.copy(fontFamily = headerFamily),
        headlineSmall = RadarHudTypography.headlineSmall.copy(fontFamily = headerFamily),
        titleLarge = RadarHudTypography.titleLarge.copy(fontFamily = headerFamily),
        labelMedium = RadarHudTypography.labelMedium.copy(fontFamily = telemetryFamily),
        labelSmall = RadarHudTypography.labelSmall.copy(fontFamily = telemetryFamily)
    )
}

private fun restyleText(
    style: TextStyle,
    family: FontFamily,
    weight: FontWeight? = null,
    sizeFactor: Float = 1.0f,
    letterSpacingFactor: Float = 1.0f
): TextStyle {
    val scaledSize = if (style.fontSize == TextUnit.Unspecified) style.fontSize else (style.fontSize.value * sizeFactor).sp
    val scaledLineHeight = if (style.lineHeight == TextUnit.Unspecified) style.lineHeight else (style.lineHeight.value * sizeFactor).sp
    val scaledTracking = if (style.letterSpacing == TextUnit.Unspecified) {
        style.letterSpacing
    } else {
        (style.letterSpacing.value * letterSpacingFactor).sp
    }
    return style.copy(
        fontFamily = family,
        fontWeight = weight ?: style.fontWeight,
        fontSize = scaledSize,
        lineHeight = scaledLineHeight,
        letterSpacing = scaledTracking
    )
}

private fun restyleTypography(
    headerFamily: FontFamily,
    bodyFamily: FontFamily,
    telemetryFamily: FontFamily,
    headerWeight: FontWeight,
    titleWeight: FontWeight,
    labelWeight: FontWeight,
    headerScale: Float = 1.0f,
    bodyScale: Float = 1.0f,
    trackingScale: Float = 1.0f
): Typography {
    val base = RadarHudTypography
    return base.copy(
        displayLarge = restyleText(base.displayLarge, headerFamily, headerWeight, headerScale, trackingScale),
        displayMedium = restyleText(base.displayMedium, headerFamily, headerWeight, headerScale, trackingScale),
        displaySmall = restyleText(base.displaySmall, headerFamily, headerWeight, headerScale, trackingScale),
        headlineLarge = restyleText(base.headlineLarge, headerFamily, headerWeight, headerScale, trackingScale),
        headlineMedium = restyleText(base.headlineMedium, headerFamily, headerWeight, headerScale, trackingScale),
        headlineSmall = restyleText(base.headlineSmall, headerFamily, headerWeight, headerScale, trackingScale),
        titleLarge = restyleText(base.titleLarge, headerFamily, titleWeight, 1.0f, trackingScale),
        titleMedium = restyleText(base.titleMedium, bodyFamily, titleWeight, bodyScale, trackingScale),
        titleSmall = restyleText(base.titleSmall, bodyFamily, titleWeight, bodyScale, trackingScale),
        bodyLarge = restyleText(base.bodyLarge, bodyFamily, null, bodyScale, trackingScale),
        bodyMedium = restyleText(base.bodyMedium, bodyFamily, null, bodyScale, trackingScale),
        bodySmall = restyleText(base.bodySmall, bodyFamily, null, bodyScale, trackingScale),
        labelLarge = restyleText(base.labelLarge, telemetryFamily, labelWeight, 1.0f, trackingScale),
        labelMedium = restyleText(base.labelMedium, telemetryFamily, labelWeight, 1.0f, trackingScale),
        labelSmall = restyleText(base.labelSmall, telemetryFamily, labelWeight, 1.0f, trackingScale)
    )
}

/**
 * Complete typography hierarchy for built-in frontend overhauls. These are intentionally
 * more than font-family swaps: scale, weight, telemetry treatment, and tracking all change.
 * OG returns the untouched legacy RadarHUD typography exactly.
 */
fun buildFullUiTypography(theme: FullUiTheme): Typography = when (theme) {
    FullUiTheme.OG -> RadarHudTypography
    FullUiTheme.WAZE_STYLE -> restyleTypography(
        headerFamily = BodyFontFamily,
        bodyFamily = BodyFontFamily,
        telemetryFamily = BodyFontFamily,
        headerWeight = FontWeight.Bold,
        titleWeight = FontWeight.Bold,
        labelWeight = FontWeight.SemiBold,
        headerScale = 1.06f,
        bodyScale = 1.02f,
        trackingScale = 0.72f
    )
    FullUiTheme.GOOGLE_MAPS_STYLE -> restyleTypography(
        headerFamily = FontFamily.SansSerif,
        bodyFamily = FontFamily.SansSerif,
        telemetryFamily = FontFamily.SansSerif,
        headerWeight = FontWeight.Bold,
        titleWeight = FontWeight.Medium,
        labelWeight = FontWeight.Medium,
        headerScale = 0.98f,
        bodyScale = 1.0f,
        trackingScale = 0.45f
    )
    FullUiTheme.APPLE_MAPS_STYLE -> restyleTypography(
        headerFamily = FontFamily.SansSerif,
        bodyFamily = FontFamily.SansSerif,
        telemetryFamily = FontFamily.SansSerif,
        headerWeight = FontWeight.SemiBold,
        titleWeight = FontWeight.Medium,
        labelWeight = FontWeight.Medium,
        headerScale = 0.94f,
        bodyScale = 0.97f,
        trackingScale = 0.35f
    )
    FullUiTheme.SIGNATURE -> restyleTypography(
        headerFamily = DisplayFontFamily,
        bodyFamily = BodyFontFamily,
        telemetryFamily = MonoFontFamily,
        headerWeight = FontWeight.Bold,
        titleWeight = FontWeight.SemiBold,
        labelWeight = FontWeight.Bold,
        headerScale = 1.02f,
        bodyScale = 1.0f,
        trackingScale = 1.18f
    )
}

val RadarHudTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        lineHeight = 46.sp,
        letterSpacing = (-0.5).sp
    ),
    displayMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 34.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.4).sp
    ),
    displaySmall = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.Bold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.3).sp
    ),
    headlineMedium = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        lineHeight = 32.sp,
        letterSpacing = (-0.25).sp
    ),
    headlineSmall = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.15).sp
    ),
    titleLarge = TextStyle(
        fontFamily = DisplayFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.1.sp
    ),
    titleSmall = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = 0.1.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 17.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 15.5.sp,
        lineHeight = 21.sp
    ),
    bodySmall = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 19.sp
    ),
    labelLarge = TextStyle(
        fontFamily = BodyFontFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.25.sp
    ),
    labelMedium = TextStyle(
        fontFamily = MonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 13.5.sp,
        lineHeight = 18.sp,
        letterSpacing = 0.25.sp
    ),
    labelSmall = TextStyle(
        fontFamily = MonoFontFamily,
        fontWeight = FontWeight.Medium,
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.3.sp
    )
)
