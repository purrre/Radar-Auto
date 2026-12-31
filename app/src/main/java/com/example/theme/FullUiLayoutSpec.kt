package com.example.theme

import com.example.state.FullUiTheme

/** Structural cockpit ordering independent of colors or legacy community recolors. */
enum class FullUiPhoneCockpitLayout {
    LEGACY,
    HAZARD_FEED,
    NAVIGATION_CARDS,
    MINIMAL_GLANCE,
    COMMAND_DECK
}

/** Structural phone-map chrome/control presentation. */
enum class FullUiPhoneMapChromeLayout {
    LEGACY,
    BUBBLE_CONTROLS,
    MATERIAL_LAYERED_FABS,
    FROSTED_MINIMAL,
    COMMAND_RAIL
}

/** Android Auto bottom-row child ordering. Names are explicit so tests can lock structure. */
enum class FullUiAutoBottomOrder {
    CONTROLS_TICKER_GAUGE,
    GAUGE_TICKER_CONTROLS,
    CONTROLS_GAUGE_TICKER,
    TICKER_CONTROLS_GAUGE,
    GAUGE_CONTROLS_TICKER
}

/** Structural Android Auto HUD presentation. */
enum class FullUiAutoHudLayout(
    val bottomOrder: FullUiAutoBottomOrder,
    val sessionLeadsTopRow: Boolean,
    val minimalChrome: Boolean,
    val commandDeck: Boolean
) {
    LEGACY(
        bottomOrder = FullUiAutoBottomOrder.CONTROLS_TICKER_GAUGE,
        sessionLeadsTopRow = false,
        minimalChrome = false,
        commandDeck = false
    ),
    WAZE_DRIVE(
        bottomOrder = FullUiAutoBottomOrder.GAUGE_TICKER_CONTROLS,
        sessionLeadsTopRow = false,
        minimalChrome = false,
        commandDeck = false
    ),
    GOOGLE_NAV(
        bottomOrder = FullUiAutoBottomOrder.CONTROLS_GAUGE_TICKER,
        sessionLeadsTopRow = false,
        minimalChrome = false,
        commandDeck = false
    ),
    APPLE_MINIMAL(
        bottomOrder = FullUiAutoBottomOrder.TICKER_CONTROLS_GAUGE,
        sessionLeadsTopRow = false,
        minimalChrome = true,
        commandDeck = false
    ),
    SIGNATURE_COMMAND(
        bottomOrder = FullUiAutoBottomOrder.GAUGE_CONTROLS_TICKER,
        sessionLeadsTopRow = true,
        minimalChrome = false,
        commandDeck = true
    )
}

/**
 * Immutable structural layout tokens for the built-in full-UI themes.
 *
 * Color tokens alone cannot express the difference between Waze's playful feed, Google Maps'
 * navigation-first floating cards, Apple Maps' reduced-glance chrome, and Signature's command
 * deck. This object is intentionally small, immutable, and allocation-free after catalog lookup so
 * phone Compose, osmdroid overlays, and Android Auto View layout code can share the same decisions.
 */
data class FullUiLayoutSpec(
    val theme: FullUiTheme,
    val phoneCockpitLayout: FullUiPhoneCockpitLayout,
    val phoneMapChromeLayout: FullUiPhoneMapChromeLayout,
    val autoHudLayout: FullUiAutoHudLayout,
    val phoneHorizontalPaddingDp: Int,
    val phoneSectionSpacingDp: Int,
    val phoneWidePrimaryWeight: Float,
    val phoneWideSecondaryWeight: Float,
    val aaTurnWidthScale: Float,
    val aaSessionWidthScale: Float,
    val aaAlertWidthScale: Float,
    val aaTopInsetExtraDp: Int,
    val aaSideInsetExtraDp: Int,
    val aaBottomInsetExtraDp: Int,
    val routeWidthScale: Float,
    val routeCasingWidthScale: Float,
    val routeUsesButtCap: Boolean,
    val aaGaugeWidthScale: Float = 1.0f,
    val aaGaugeHeightScale: Float = 1.0f
)

object FullUiLayoutCatalog {
    private val OG_SPEC = FullUiLayoutSpec(
        theme = FullUiTheme.OG,
        phoneCockpitLayout = FullUiPhoneCockpitLayout.LEGACY,
        phoneMapChromeLayout = FullUiPhoneMapChromeLayout.LEGACY,
        autoHudLayout = FullUiAutoHudLayout.LEGACY,
        phoneHorizontalPaddingDp = 16,
        phoneSectionSpacingDp = 12,
        phoneWidePrimaryWeight = 1.15f,
        phoneWideSecondaryWeight = 0.85f,
        aaTurnWidthScale = 1.0f,
        aaSessionWidthScale = 1.0f,
        aaAlertWidthScale = 1.0f,
        aaTopInsetExtraDp = 0,
        aaSideInsetExtraDp = 0,
        aaBottomInsetExtraDp = 0,
        routeWidthScale = 1.0f,
        routeCasingWidthScale = 1.0f,
        routeUsesButtCap = false
    )

    private val WAZE_SPEC = OG_SPEC.copy(
        theme = FullUiTheme.WAZE_STYLE,
        phoneCockpitLayout = FullUiPhoneCockpitLayout.HAZARD_FEED,
        phoneMapChromeLayout = FullUiPhoneMapChromeLayout.BUBBLE_CONTROLS,
        autoHudLayout = FullUiAutoHudLayout.WAZE_DRIVE,
        phoneHorizontalPaddingDp = 12,
        phoneSectionSpacingDp = 10,
        phoneWidePrimaryWeight = 1.05f,
        phoneWideSecondaryWeight = 0.95f,
        aaTurnWidthScale = 0.96f,
        aaSessionWidthScale = 0.82f,
        aaAlertWidthScale = 1.0f,
        aaTopInsetExtraDp = 2,
        aaSideInsetExtraDp = 2,
        aaBottomInsetExtraDp = 2,
        routeWidthScale = 1.14f,
        routeCasingWidthScale = 1.08f,
        routeUsesButtCap = false,
        aaGaugeWidthScale = 1.08f,
        aaGaugeHeightScale = 1.02f
    )

    private val GOOGLE_SPEC = OG_SPEC.copy(
        theme = FullUiTheme.GOOGLE_MAPS_STYLE,
        phoneCockpitLayout = FullUiPhoneCockpitLayout.NAVIGATION_CARDS,
        phoneMapChromeLayout = FullUiPhoneMapChromeLayout.MATERIAL_LAYERED_FABS,
        autoHudLayout = FullUiAutoHudLayout.GOOGLE_NAV,
        phoneHorizontalPaddingDp = 20,
        phoneSectionSpacingDp = 16,
        phoneWidePrimaryWeight = 1.25f,
        phoneWideSecondaryWeight = 0.75f,
        aaTurnWidthScale = 1.02f,
        aaSessionWidthScale = 0.95f,
        aaAlertWidthScale = 0.92f,
        aaTopInsetExtraDp = 4,
        aaSideInsetExtraDp = 4,
        aaBottomInsetExtraDp = 5,
        routeWidthScale = 1.04f,
        routeCasingWidthScale = 1.12f,
        routeUsesButtCap = false,
        aaGaugeWidthScale = 1.0f,
        aaGaugeHeightScale = 1.0f
    )

    private val APPLE_SPEC = OG_SPEC.copy(
        theme = FullUiTheme.APPLE_MAPS_STYLE,
        phoneCockpitLayout = FullUiPhoneCockpitLayout.MINIMAL_GLANCE,
        phoneMapChromeLayout = FullUiPhoneMapChromeLayout.FROSTED_MINIMAL,
        autoHudLayout = FullUiAutoHudLayout.APPLE_MINIMAL,
        phoneHorizontalPaddingDp = 24,
        phoneSectionSpacingDp = 18,
        phoneWidePrimaryWeight = 1.35f,
        phoneWideSecondaryWeight = 0.65f,
        aaTurnWidthScale = 0.92f,
        aaSessionWidthScale = 0.78f,
        aaAlertWidthScale = 0.82f,
        aaTopInsetExtraDp = 6,
        aaSideInsetExtraDp = 8,
        aaBottomInsetExtraDp = 8,
        routeWidthScale = 0.82f,
        routeCasingWidthScale = 0.88f,
        routeUsesButtCap = false,
        aaGaugeWidthScale = 0.90f,
        aaGaugeHeightScale = 0.88f
    )

    private val SIGNATURE_SPEC = OG_SPEC.copy(
        theme = FullUiTheme.SIGNATURE,
        phoneCockpitLayout = FullUiPhoneCockpitLayout.COMMAND_DECK,
        phoneMapChromeLayout = FullUiPhoneMapChromeLayout.COMMAND_RAIL,
        autoHudLayout = FullUiAutoHudLayout.SIGNATURE_COMMAND,
        phoneHorizontalPaddingDp = 14,
        phoneSectionSpacingDp = 14,
        phoneWidePrimaryWeight = 0.95f,
        phoneWideSecondaryWeight = 1.05f,
        aaTurnWidthScale = 1.0f,
        aaSessionWidthScale = 1.0f,
        aaAlertWidthScale = 1.0f,
        aaTopInsetExtraDp = 3,
        aaSideInsetExtraDp = 3,
        aaBottomInsetExtraDp = 3,
        routeWidthScale = 1.08f,
        routeCasingWidthScale = 1.0f,
        routeUsesButtCap = true,
        aaGaugeWidthScale = 1.06f,
        aaGaugeHeightScale = 0.94f
    )

    fun spec(theme: FullUiTheme): FullUiLayoutSpec = when (theme) {
        FullUiTheme.OG -> OG_SPEC
        FullUiTheme.WAZE_STYLE -> WAZE_SPEC
        FullUiTheme.GOOGLE_MAPS_STYLE -> GOOGLE_SPEC
        FullUiTheme.APPLE_MAPS_STYLE -> APPLE_SPEC
        FullUiTheme.SIGNATURE -> SIGNATURE_SPEC
    }
}
