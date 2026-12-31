package com.example.theme

import com.example.state.FullUiTheme

/**
 * Immutable design tokens for the built-in full-UI theme system.
 *
 * These values are deliberately plain ARGB integers and small immutable data objects so
 * phone Compose surfaces, Android Auto canvas renderers, route overlays, and vector tile
 * treatment can share one zero-allocation-per-frame catalog. OG values mirror the legacy
 * RadarHUD palette exactly; the other four systems are complete, opinionated themes rather
 * than accent-only recolors.
 */
data class FullUiThemeTokens(
    val theme: FullUiTheme,
    val isDark: Boolean,
    val canvasArgb: Int,
    val chromeSurfaceArgb: Int,
    val cardArgb: Int,
    val cardElevatedArgb: Int,
    val outlineArgb: Int,
    val dividerArgb: Int,
    val textPrimaryArgb: Int,
    val textSecondaryArgb: Int,
    val textMutedArgb: Int,
    val headerTextArgb: Int,
    val accentArgb: Int,
    val accentContainerArgb: Int,
    val onAccentContainerArgb: Int,
    val routePrimaryArgb: Int,
    val routeCasingArgb: Int,
    val routeAlternativeArgb: Int,
    val routePassedArgb: Int,
    val mapLoadingBackgroundArgb: Int,
    val mapLoadingGridArgb: Int,
    val hudSurfaceArgb: Int,
    val hudInnerSurfaceArgb: Int,
    val hudStrokeArgb: Int,
    val cardCornerRadiusDp: Int,
    val cardBorderWidthDp: Float,
    val controlCornerRadiusDp: Int,
    val tileColorMatrixValues: FloatArray?
) {
    /** Defensive copy is exposed only when applying a tile filter, never during per-frame drawing. */
    fun tileMatrixCopy(): FloatArray? = tileColorMatrixValues?.copyOf()
}

object FullUiThemeCatalog {
    /**
     * Exact legacy phone palette values. Keeping these stable makes OG a true no-op visual default.
     */
    private val OG_DARK = FullUiThemeTokens(
        theme = FullUiTheme.OG,
        isDark = true,
        canvasArgb = 0xFF090E18.toInt(),
        chromeSurfaceArgb = 0xFF101724.toInt(),
        cardArgb = 0xFF161F30.toInt(),
        cardElevatedArgb = 0xFF1E293D.toInt(),
        outlineArgb = 0xFF2B3952.toInt(),
        dividerArgb = 0xFF222E44.toInt(),
        textPrimaryArgb = 0xFFF8FAFC.toInt(),
        textSecondaryArgb = 0xFFB0C1D9.toInt(),
        textMutedArgb = 0xFF7B8FA9.toInt(),
        headerTextArgb = 0xFFF8FAFC.toInt(),
        accentArgb = 0xFF00E5FF.toInt(),
        accentContainerArgb = 0xFF083A47.toInt(),
        onAccentContainerArgb = 0xFF00E5FF.toInt(),
        routePrimaryArgb = 0xFF00E5FF.toInt(),
        routeCasingArgb = 0xFF0F172A.toInt(),
        routeAlternativeArgb = 0xAF869CBA.toInt(),
        routePassedArgb = 0x7064748B.toInt(),
        mapLoadingBackgroundArgb = 0xFF080C14.toInt(),
        mapLoadingGridArgb = 0xFF142034.toInt(),
        hudSurfaceArgb = 0xE60B111E.toInt(),
        hudInnerSurfaceArgb = 0xD7142034.toInt(),
        hudStrokeArgb = 0xB400E5FF.toInt(),
        cardCornerRadiusDp = 12,
        cardBorderWidthDp = 1f,
        controlCornerRadiusDp = 16,
        tileColorMatrixValues = null
    )

    private val OG_LIGHT = OG_DARK.copy(
        isDark = false,
        canvasArgb = 0xFFF3F6FA.toInt(),
        chromeSurfaceArgb = 0xFFFFFFFF.toInt(),
        cardArgb = 0xFFFFFFFF.toInt(),
        cardElevatedArgb = 0xFFEFF4FA.toInt(),
        outlineArgb = 0xFFCBD5E1.toInt(),
        dividerArgb = 0xFFE2E8F0.toInt(),
        textPrimaryArgb = 0xFF0F172A.toInt(),
        textSecondaryArgb = 0xFF334155.toInt(),
        textMutedArgb = 0xFF64748B.toInt(),
        headerTextArgb = 0xFF0F172A.toInt(),
        accentArgb = 0xFF0284C7.toInt(),
        accentContainerArgb = 0xFFE0F2FE.toInt(),
        onAccentContainerArgb = 0xFF0284C7.toInt(),
        routePrimaryArgb = 0xFF00E5FF.toInt(),
        routeCasingArgb = 0xFF0F172A.toInt(),
        routeAlternativeArgb = 0x8F64748B.toInt(),
        routePassedArgb = 0x7064748B.toInt(),
        mapLoadingBackgroundArgb = 0xFFE2E8F0.toInt(),
        mapLoadingGridArgb = 0xFFCBD5E1.toInt(),
        hudSurfaceArgb = 0xF2FFFFFF.toInt(),
        hudInnerSurfaceArgb = 0xEBE2E8F0.toInt(),
        hudStrokeArgb = 0xB90F172A.toInt()
    )

    private val WAZE_DARK = FullUiThemeTokens(
        theme = FullUiTheme.WAZE_STYLE,
        isDark = true,
        canvasArgb = 0xFF151D24.toInt(),
        chromeSurfaceArgb = 0xFF202B34.toInt(),
        cardArgb = 0xFF25313B.toInt(),
        cardElevatedArgb = 0xFF2F3D49.toInt(),
        outlineArgb = 0xFF4A5B68.toInt(),
        dividerArgb = 0xFF35434E.toInt(),
        textPrimaryArgb = 0xFFF7FBFF.toInt(),
        textSecondaryArgb = 0xFFC5D5DF.toInt(),
        textMutedArgb = 0xFF8CA1AF.toInt(),
        headerTextArgb = 0xFFFFFFFF.toInt(),
        accentArgb = 0xFF33CCFF.toInt(),
        accentContainerArgb = 0xFF174A5C.toInt(),
        onAccentContainerArgb = 0xFF33CCFF.toInt(),
        routePrimaryArgb = 0xFF33CCFF.toInt(),
        routeCasingArgb = 0xFF0B1117.toInt(),
        routeAlternativeArgb = 0x9E9AA8B2.toInt(),
        routePassedArgb = 0x78697876.toInt(),
        mapLoadingBackgroundArgb = 0xFF151D24.toInt(),
        mapLoadingGridArgb = 0xFF2E3C47.toInt(),
        hudSurfaceArgb = 0xF225313B.toInt(),
        hudInnerSurfaceArgb = 0xE6202B34.toInt(),
        hudStrokeArgb = 0xCC33CCFF.toInt(),
        cardCornerRadiusDp = 18,
        cardBorderWidthDp = 1.4f,
        controlCornerRadiusDp = 22,
        // Deep-charcoal Waze-like cartography: darken neutrals while preserving water/green separation.
        tileColorMatrixValues = floatArrayOf(
            0.70f, 0.08f, 0.04f, 0f, 7f,
            0.04f, 0.78f, 0.05f, 0f, 10f,
            0.03f, 0.07f, 0.88f, 0f, 15f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val WAZE_LIGHT = WAZE_DARK.copy(
        isDark = false,
        canvasArgb = 0xFFF3F7F8.toInt(),
        chromeSurfaceArgb = 0xFFFFFFFF.toInt(),
        cardArgb = 0xFFFFFFFF.toInt(),
        cardElevatedArgb = 0xFFE7F3F7.toInt(),
        outlineArgb = 0xFFB9CFDA.toInt(),
        dividerArgb = 0xFFD7E5EA.toInt(),
        textPrimaryArgb = 0xFF12232D.toInt(),
        textSecondaryArgb = 0xFF405764.toInt(),
        textMutedArgb = 0xFF6E8391.toInt(),
        headerTextArgb = 0xFF12232D.toInt(),
        accentArgb = 0xFF00A8D6.toInt(),
        accentContainerArgb = 0xFFDFF6FB.toInt(),
        onAccentContainerArgb = 0xFF007A99.toInt(),
        routePrimaryArgb = 0xFF33CCFF.toInt(),
        routeCasingArgb = 0xFF0B1117.toInt(),
        routeAlternativeArgb = 0x936E8391.toInt(),
        routePassedArgb = 0x706E8391.toInt(),
        mapLoadingBackgroundArgb = 0xFF202A32.toInt(),
        mapLoadingGridArgb = 0xFF354550.toInt(),
        hudSurfaceArgb = 0xF2FFFFFF.toInt(),
        hudInnerSurfaceArgb = 0xEBE7F3F7.toInt(),
        hudStrokeArgb = 0xB400A8D6.toInt(),
        // Waze's reference projection keeps roads charcoal even in bright UI; invert day tiles
        // into a cool charcoal canvas rather than merely dimming them.
        tileColorMatrixValues = floatArrayOf(
            -0.78f, 0.08f, 0.04f, 0f, 224f,
            0.04f, -0.72f, 0.06f, 0f, 228f,
            0.03f, 0.06f, -0.66f, 0f, 240f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val GOOGLE_DARK = FullUiThemeTokens(
        theme = FullUiTheme.GOOGLE_MAPS_STYLE,
        isDark = true,
        canvasArgb = 0xFF202124.toInt(),
        chromeSurfaceArgb = 0xFF292A2D.toInt(),
        cardArgb = 0xFF2D2E31.toInt(),
        cardElevatedArgb = 0xFF3C4043.toInt(),
        outlineArgb = 0xFF5F6368.toInt(),
        dividerArgb = 0xFF3C4043.toInt(),
        textPrimaryArgb = 0xFFE8EAED.toInt(),
        textSecondaryArgb = 0xFFBDC1C6.toInt(),
        textMutedArgb = 0xFF9AA0A6.toInt(),
        headerTextArgb = 0xFFE8EAED.toInt(),
        accentArgb = 0xFF8AB4F8.toInt(),
        accentContainerArgb = 0xFF334155.toInt(),
        onAccentContainerArgb = 0xFF8AB4F8.toInt(),
        routePrimaryArgb = 0xFF8AB4F8.toInt(),
        routeCasingArgb = 0xFF111827.toInt(),
        routeAlternativeArgb = 0x989AA0A6.toInt(),
        routePassedArgb = 0x70788085.toInt(),
        mapLoadingBackgroundArgb = 0xFF202124.toInt(),
        mapLoadingGridArgb = 0xFF3C4043.toInt(),
        hudSurfaceArgb = 0xF22D2E31.toInt(),
        hudInnerSurfaceArgb = 0xE6202124.toInt(),
        hudStrokeArgb = 0xB48AB4F8.toInt(),
        cardCornerRadiusDp = 20,
        cardBorderWidthDp = 1f,
        controlCornerRadiusDp = 24,
        // Cool, crisp dark-map contrast without color inversion artifacts.
        tileColorMatrixValues = floatArrayOf(
            0.78f, 0.08f, 0.04f, 0f, 5f,
            0.04f, 0.82f, 0.05f, 0f, 6f,
            0.03f, 0.06f, 0.92f, 0f, 10f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val GOOGLE_LIGHT = GOOGLE_DARK.copy(
        isDark = false,
        canvasArgb = 0xFFF8F9FA.toInt(),
        chromeSurfaceArgb = 0xFFFFFFFF.toInt(),
        cardArgb = 0xFFFFFFFF.toInt(),
        cardElevatedArgb = 0xFFF1F3F4.toInt(),
        outlineArgb = 0xFFDADCE0.toInt(),
        dividerArgb = 0xFFE0E3E6.toInt(),
        textPrimaryArgb = 0xFF202124.toInt(),
        textSecondaryArgb = 0xFF5F6368.toInt(),
        textMutedArgb = 0xFF757575.toInt(),
        headerTextArgb = 0xFF202124.toInt(),
        accentArgb = 0xFF1A73E8.toInt(),
        accentContainerArgb = 0xFFE8F0FE.toInt(),
        onAccentContainerArgb = 0xFF1A73E8.toInt(),
        routePrimaryArgb = 0xFF1A73E8.toInt(),
        routeCasingArgb = 0xFF1558B0.toInt(),
        routeAlternativeArgb = 0x985F6368.toInt(),
        routePassedArgb = 0x70808085.toInt(),
        mapLoadingBackgroundArgb = 0xFFF8F9FA.toInt(),
        mapLoadingGridArgb = 0xFFE0E3E6.toInt(),
        hudSurfaceArgb = 0xF2FFFFFF.toInt(),
        hudInnerSurfaceArgb = 0xEBF1F3F4.toInt(),
        hudStrokeArgb = 0xB41A73E8.toInt(),
        // Slightly desaturate and warm day imagery so parks read sage and cards remain crisp.
        tileColorMatrixValues = floatArrayOf(
            0.90f, 0.07f, 0.02f, 0f, 2f,
            0.04f, 0.91f, 0.04f, 0f, 2f,
            0.02f, 0.05f, 0.88f, 0f, 3f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val APPLE_DARK = FullUiThemeTokens(
        theme = FullUiTheme.APPLE_MAPS_STYLE,
        isDark = true,
        canvasArgb = 0xFF1C1C1E.toInt(),
        chromeSurfaceArgb = 0xE62C2C2E.toInt(),
        cardArgb = 0xE62C2C2E.toInt(),
        cardElevatedArgb = 0xF23A3A3C.toInt(),
        outlineArgb = 0xFF48484A.toInt(),
        dividerArgb = 0xFF3A3A3C.toInt(),
        textPrimaryArgb = 0xFFF2F2F7.toInt(),
        textSecondaryArgb = 0xFFC7C7CC.toInt(),
        textMutedArgb = 0xFF8E8E93.toInt(),
        headerTextArgb = 0xFFF2F2F7.toInt(),
        accentArgb = 0xFF0A84FF.toInt(),
        accentContainerArgb = 0xFF243B55.toInt(),
        onAccentContainerArgb = 0xFF64A8FF.toInt(),
        routePrimaryArgb = 0xFF0A84FF.toInt(),
        routeCasingArgb = 0xFF07111F.toInt(),
        routeAlternativeArgb = 0x8F8E8E93.toInt(),
        routePassedArgb = 0x706E6E73.toInt(),
        mapLoadingBackgroundArgb = 0xFF1C1C1E.toInt(),
        mapLoadingGridArgb = 0xFF3A3A3C.toInt(),
        hudSurfaceArgb = 0xE62C2C2E.toInt(),
        hudInnerSurfaceArgb = 0xD91C1C1E.toInt(),
        hudStrokeArgb = 0x993A3A3C.toInt(),
        cardCornerRadiusDp = 17,
        cardBorderWidthDp = 0.8f,
        controlCornerRadiusDp = 22,
        // Subtle neutral dark treatment; restrained contrast feels closer to Apple cartography.
        tileColorMatrixValues = floatArrayOf(
            0.82f, 0.07f, 0.04f, 0f, 6f,
            0.04f, 0.84f, 0.04f, 0f, 6f,
            0.03f, 0.05f, 0.88f, 0f, 9f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val APPLE_LIGHT = APPLE_DARK.copy(
        isDark = false,
        canvasArgb = 0xFFF6F1E6.toInt(),
        chromeSurfaceArgb = 0xF2FFFFFF.toInt(),
        cardArgb = 0xEBFFFFFF.toInt(),
        cardElevatedArgb = 0xF5FFFFFF.toInt(),
        outlineArgb = 0xFFD8D2C4.toInt(),
        dividerArgb = 0xFFE7E0D2.toInt(),
        textPrimaryArgb = 0xFF1C1C1E.toInt(),
        textSecondaryArgb = 0xFF4E4E52.toInt(),
        textMutedArgb = 0xFF8E8E93.toInt(),
        headerTextArgb = 0xFF1C1C1E.toInt(),
        accentArgb = 0xFF007AFF.toInt(),
        accentContainerArgb = 0xDCE8F2FF.toInt(),
        onAccentContainerArgb = 0xFF0066CC.toInt(),
        routePrimaryArgb = 0xFF0A84FF.toInt(),
        routeCasingArgb = 0xFFFFFFFF.toInt(),
        routeAlternativeArgb = 0x8A8E8E93.toInt(),
        routePassedArgb = 0x708E8E93.toInt(),
        mapLoadingBackgroundArgb = 0xFFF6F1E6.toInt(),
        mapLoadingGridArgb = 0xFFE0D8C8.toInt(),
        hudSurfaceArgb = 0xEBFFFFFF.toInt(),
        hudInnerSurfaceArgb = 0xDFF6F1E6.toInt(),
        hudStrokeArgb = 0x66D8D2C4.toInt(),
        // Warm, muted, low-saturation day treatment inspired by modern Apple cartography.
        tileColorMatrixValues = floatArrayOf(
            0.88f, 0.09f, 0.03f, 0f, 5f,
            0.04f, 0.89f, 0.04f, 0f, 4f,
            0.02f, 0.05f, 0.82f, 0f, 7f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val SIGNATURE_DARK = FullUiThemeTokens(
        theme = FullUiTheme.SIGNATURE,
        isDark = true,
        canvasArgb = 0xFF070B16.toInt(),
        chromeSurfaceArgb = 0xFF0D1424.toInt(),
        cardArgb = 0xFF121B2E.toInt(),
        cardElevatedArgb = 0xFF1A2440.toInt(),
        outlineArgb = 0xFF31405F.toInt(),
        dividerArgb = 0xFF202C47.toInt(),
        textPrimaryArgb = 0xFFF4F7FF.toInt(),
        textSecondaryArgb = 0xFFB8C3E4.toInt(),
        textMutedArgb = 0xFF7E8CAF.toInt(),
        headerTextArgb = 0xFFB7A6FF.toInt(),
        accentArgb = 0xFF9D7CFF.toInt(),
        accentContainerArgb = 0xFF2A2150.toInt(),
        onAccentContainerArgb = 0xFFB7A6FF.toInt(),
        routePrimaryArgb = 0xFF8B5CF6.toInt(),
        routeCasingArgb = 0xFF06101F.toInt(),
        routeAlternativeArgb = 0x977E8CAF.toInt(),
        routePassedArgb = 0x706B7280.toInt(),
        mapLoadingBackgroundArgb = 0xFF070B16.toInt(),
        mapLoadingGridArgb = 0xFF1A2440.toInt(),
        hudSurfaceArgb = 0xF2121B2E.toInt(),
        hudInnerSurfaceArgb = 0xE60D1424.toInt(),
        hudStrokeArgb = 0xC09D7CFF.toInt(),
        cardCornerRadiusDp = 16,
        cardBorderWidthDp = 1.6f,
        controlCornerRadiusDp = 20,
        // Aurora-night tile treatment: deep blue-violet neutrals with restrained land color.
        tileColorMatrixValues = floatArrayOf(
            0.70f, 0.07f, 0.10f, 0f, 5f,
            0.04f, 0.73f, 0.07f, 0f, 8f,
            0.08f, 0.09f, 0.95f, 0f, 18f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val SIGNATURE_LIGHT = SIGNATURE_DARK.copy(
        isDark = false,
        canvasArgb = 0xFFF4F2FF.toInt(),
        chromeSurfaceArgb = 0xFFFFFFFF.toInt(),
        cardArgb = 0xFFFFFFFF.toInt(),
        cardElevatedArgb = 0xFFEDE9FE.toInt(),
        outlineArgb = 0xFFC4B5FD.toInt(),
        dividerArgb = 0xFFDDD6FE.toInt(),
        textPrimaryArgb = 0xFF18122B.toInt(),
        textSecondaryArgb = 0xFF4C4568.toInt(),
        textMutedArgb = 0xFF6E6890.toInt(),
        headerTextArgb = 0xFF6D28D9.toInt(),
        accentArgb = 0xFF6D28D9.toInt(),
        accentContainerArgb = 0xFFEDE9FE.toInt(),
        onAccentContainerArgb = 0xFF6D28D9.toInt(),
        routePrimaryArgb = 0xFF7C3AED.toInt(),
        routeCasingArgb = 0xFFF8FAFC.toInt(),
        routeAlternativeArgb = 0x956E6890.toInt(),
        routePassedArgb = 0x706E6890.toInt(),
        mapLoadingBackgroundArgb = 0xFF11162A.toInt(),
        mapLoadingGridArgb = 0xFF2C2A55.toInt(),
        hudSurfaceArgb = 0xF2FFFFFF.toInt(),
        hudInnerSurfaceArgb = 0xEBEDE9FE.toInt(),
        hudStrokeArgb = 0xB46D28D9.toInt(),
        // Signature projection keeps a premium dark aurora map beneath light floating chrome.
        tileColorMatrixValues = floatArrayOf(
            -0.72f, 0.07f, 0.10f, 0f, 218f,
            0.04f, -0.68f, 0.07f, 0f, 224f,
            0.08f, 0.09f, -0.58f, 0f, 246f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    // Inversion matrices are used only for keyless light OSM fallback tiles. Waze and
    // Signature intentionally retain their charcoal/aurora map identity even in fallback mode.
    private val GOOGLE_INVERTED_LIGHT_TILE_MATRIX = floatArrayOf(
        -0.78f, 0.07f, 0.04f, 0f, 226f,
        0.04f, -0.76f, 0.05f, 0f, 229f,
        0.03f, 0.06f, -0.70f, 0f, 238f,
        0f, 0f, 0f, 1f, 0f
    )
    private val APPLE_INVERTED_LIGHT_TILE_MATRIX = floatArrayOf(
        -0.76f, 0.08f, 0.04f, 0f, 224f,
        0.04f, -0.74f, 0.05f, 0f, 225f,
        0.03f, 0.05f, -0.68f, 0f, 232f,
        0f, 0f, 0f, 1f, 0f
    )

    // Separate Enum-keyed maps avoid allocating Pair keys in draw-loop lookups.
    private val DARK_TOKENS: Map<FullUiTheme, FullUiThemeTokens> = mapOf(
        FullUiTheme.OG to OG_DARK,
        FullUiTheme.WAZE_STYLE to WAZE_DARK,
        FullUiTheme.GOOGLE_MAPS_STYLE to GOOGLE_DARK,
        FullUiTheme.APPLE_MAPS_STYLE to APPLE_DARK,
        FullUiTheme.SIGNATURE to SIGNATURE_DARK
    )
    private val LIGHT_TOKENS: Map<FullUiTheme, FullUiThemeTokens> = mapOf(
        FullUiTheme.OG to OG_LIGHT,
        FullUiTheme.WAZE_STYLE to WAZE_LIGHT,
        FullUiTheme.GOOGLE_MAPS_STYLE to GOOGLE_LIGHT,
        FullUiTheme.APPLE_MAPS_STYLE to APPLE_LIGHT,
        FullUiTheme.SIGNATURE to SIGNATURE_LIGHT
    )

    fun tokens(theme: FullUiTheme, isDark: Boolean): FullUiThemeTokens =
        (if (isDark) DARK_TOKENS else LIGHT_TOKENS)[theme]
            ?: if (isDark) OG_DARK else OG_LIGHT

    /**
     * Runtime/canvas overlays historically use dark-oriented brand accents even when callers
     * apply glare-safe day surfaces. Expose that stable accent set independently of tile mode.
     */
    fun runtimeTokens(theme: FullUiTheme): FullUiThemeTokens = tokens(theme, isDark = true)

    fun invertedLightTileMatrixValues(theme: FullUiTheme): FloatArray? = when (theme) {
        FullUiTheme.OG -> null
        FullUiTheme.WAZE_STYLE -> WAZE_LIGHT.tileMatrixCopy()
        FullUiTheme.GOOGLE_MAPS_STYLE -> GOOGLE_INVERTED_LIGHT_TILE_MATRIX.copyOf()
        FullUiTheme.APPLE_MAPS_STYLE -> APPLE_INVERTED_LIGHT_TILE_MATRIX.copyOf()
        FullUiTheme.SIGNATURE -> SIGNATURE_LIGHT.tileMatrixCopy()
    }

    fun activeRouteArgb(theme: FullUiTheme, isDark: Boolean): Int =
        tokens(theme, isDark).routePrimaryArgb

    fun routeCasingArgb(theme: FullUiTheme, isDark: Boolean): Int =
        tokens(theme, isDark).routeCasingArgb

    fun alternativeRouteArgb(theme: FullUiTheme, isDark: Boolean): Int =
        tokens(theme, isDark).routeAlternativeArgb

    fun passedRouteArgb(theme: FullUiTheme, isDark: Boolean): Int =
        tokens(theme, isDark).routePassedArgb

    fun withAlpha(argbValue: Int, alpha: Int): Int =
        ((alpha.coerceIn(0, 255) and 0xFF) shl 24) or (argbValue and 0x00FFFFFF)
}
