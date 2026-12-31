package com.example

import com.example.overlays.AlprCameraMarkerDrawables
import com.example.phone.computePhoneRouteOverlaySignature
import com.example.state.DriverMode
import com.example.state.DriverModeSilo
import com.example.state.FullUiTheme
import com.example.state.MapStyleMode
import com.example.state.RadarHudSettings
import com.example.theme.CockpitThemeSpec
import com.example.theme.CockpitThemeState
import com.example.theme.FullUiThemeCatalog
import com.example.theme.PitWallPreferences
import com.example.theme.RuntimeThemeResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pure-JVM coverage for the persisted full-UI theme system: safe enum decoding,
 * token completeness/distinctness, DriverMode profile JSON round-trips, runtime
 * OG/community-pack scoping, Bandit precedence, and route/casing token resolution.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FullUiThemeSystemTest {

    @Test
    fun `FullUiTheme storage parser accepts exact names and falls back safely`() {
        FullUiTheme.entries.forEach { theme ->
            assertEquals(theme, FullUiTheme.fromStorageName(theme.name))
        }
        assertEquals(FullUiTheme.OG, FullUiTheme.fromStorageName(null))
        assertEquals(FullUiTheme.OG, FullUiTheme.fromStorageName(""))
        assertEquals(FullUiTheme.OG, FullUiTheme.fromStorageName("waze_style"))
        assertEquals(FullUiTheme.OG, FullUiTheme.fromStorageName("not_a_theme"))
    }

    @Test
    fun `theme catalog exposes complete distinct day and night tokens for all five themes`() {
        assertEquals(5, FullUiTheme.entries.size)
        val darkRoutes = mutableSetOf<Int>()
        val lightCanvases = mutableSetOf<Int>()
        FullUiTheme.entries.forEach { theme ->
            val dark = FullUiThemeCatalog.tokens(theme, isDark = true)
            val light = FullUiThemeCatalog.tokens(theme, isDark = false)
            assertEquals(theme, dark.theme)
            assertEquals(theme, light.theme)
            assertTrue(dark.isDark)
            assertFalse(light.isDark)
            assertNotEquals(dark.canvasArgb, light.canvasArgb)
            assertNotEquals(0, dark.accentArgb ushr 24)
            assertNotEquals(0, dark.hudSurfaceArgb ushr 24)
            assertTrue(dark.cardCornerRadiusDp in 4..28)
            assertTrue(dark.controlCornerRadiusDp in 4..32)
            assertTrue(dark.cardBorderWidthDp > 0f)
            darkRoutes += dark.routePrimaryArgb
            lightCanvases += light.canvasArgb
        }
        assertEquals("Every built-in theme should have a distinct dark route identity", 5, darkRoutes.size)
        assertEquals("Every built-in theme should have a distinct light canvas identity", 5, lightCanvases.size)
    }

    @Test
    fun `tile treatment matrices preserve satellite-independent theme identity and OG no-op behavior`() {
        assertEquals(null, FullUiThemeCatalog.tokens(FullUiTheme.OG, isDark = true).tileMatrixCopy())
        assertNotNull(FullUiThemeCatalog.tokens(FullUiTheme.WAZE_STYLE, isDark = true).tileMatrixCopy())
        assertNotNull(FullUiThemeCatalog.tokens(FullUiTheme.WAZE_STYLE, isDark = false).tileMatrixCopy())
        assertNotNull(FullUiThemeCatalog.tokens(FullUiTheme.SIGNATURE, isDark = false).tileMatrixCopy())
        assertNotNull(FullUiThemeCatalog.invertedLightTileMatrixValues(FullUiTheme.GOOGLE_MAPS_STYLE))
        assertNotNull(FullUiThemeCatalog.invertedLightTileMatrixValues(FullUiTheme.APPLE_MAPS_STYLE))

        val matrix = FullUiThemeCatalog.tokens(FullUiTheme.WAZE_STYLE, isDark = true).tileMatrixCopy()
        assertNotNull(matrix)
        matrix?.set(0, 999f)
        assertTrue(
            "Catalog matrices must be defensive copies, never mutable shared per-frame state",
            FullUiThemeCatalog.tokens(FullUiTheme.WAZE_STYLE, isDark = true).tileColorMatrixValues?.get(0) != 999f
        )
    }

    @Test
    fun `driver mode profile JSON round-trips fullUiTheme and safely falls back`() {
        val original = RadarHudSettings(fullUiTheme = FullUiTheme.SIGNATURE)
        val encoded = DriverModeSilo.encodeProfileSnapshot(original)
        val decoded = DriverModeSilo.decodeProfileSnapshot(encoded, RadarHudSettings())
        assertEquals(FullUiTheme.SIGNATURE, decoded.fullUiTheme)

        val corrupted = encoded.replace(FullUiTheme.SIGNATURE.name, "corrupt_theme")
        val fallback = RadarHudSettings(fullUiTheme = FullUiTheme.WAZE_STYLE)
        assertEquals(
            FullUiTheme.OG,
            DriverModeSilo.decodeProfileSnapshot(corrupted, fallback).fullUiTheme
        )
        assertEquals(
            fallback.fullUiTheme,
            DriverModeSilo.decodeProfileSnapshot("{}", fallback).fullUiTheme
        )
        assertEquals(
            fallback.fullUiTheme,
            DriverModeSilo.decodeProfileSnapshot(null, fallback).fullUiTheme
        )
    }

    @Test
    fun `runtime resolution keeps community cockpit colors active only for OG`() {
        val pitWallState = CockpitThemeState(activeThemeId = CockpitThemeSpec.PIT_WALL_THEME_ID)
        val ogResolved = RuntimeThemeResolver.resolve(
            driverMode = DriverMode.ENTHUSIAST,
            banditModeEnabled = false,
            themeState = pitWallState,
            pitWallPreferences = PitWallPreferences(),
            fullUiTheme = FullUiTheme.OG
        )
        assertTrue(ogResolved.isCustomOrNonDefaultActive)
        assertFalse(ogResolved.isFullUiThemeActive)
        assertEquals(CockpitThemeSpec.PIT_WALL_THEME_ID, ogResolved.spec.id)
        assertEquals(ogResolved.spec.ui.routeColorPreset.argb, ogResolved.routeColorArgb)

        val wazeResolved = RuntimeThemeResolver.resolve(
            driverMode = DriverMode.ENTHUSIAST,
            banditModeEnabled = false,
            themeState = pitWallState,
            pitWallPreferences = PitWallPreferences(),
            fullUiTheme = FullUiTheme.WAZE_STYLE
        )
        assertTrue(wazeResolved.isFullUiThemeActive)
        assertFalse(wazeResolved.isCustomOrNonDefaultActive)
        assertEquals(CockpitThemeSpec.DEFAULT_THEME_ID, wazeResolved.spec.id)
        assertEquals(
            FullUiThemeCatalog.runtimeTokens(FullUiTheme.WAZE_STYLE).routePrimaryArgb,
            wazeResolved.routeColorArgb
        )
        assertNotEquals(ogResolved.routeColorArgb, wazeResolved.routeColorArgb)
    }

    @Test
    fun `runtime resolution gives Bandit Mode highest precedence over full themes`() {
        val resolved = RuntimeThemeResolver.resolve(
            driverMode = DriverMode.ENTHUSIAST,
            banditModeEnabled = true,
            themeState = CockpitThemeState(activeThemeId = CockpitThemeSpec.PIT_WALL_THEME_ID),
            pitWallPreferences = PitWallPreferences(),
            fullUiTheme = FullUiTheme.SIGNATURE
        )
        assertTrue(resolved.isBanditOverride)
        assertFalse(resolved.isFullUiThemeActive)
        assertFalse(resolved.isCustomOrNonDefaultActive)
        assertEquals(0xFF00E5FF.toInt(), resolved.routeColorArgb)
    }

    @Test
    fun `ALPR marker palette follows full themes while OG and Bandit keep legacy teal`() {
        val ogResolved = RuntimeThemeResolver.resolve(
            driverMode = DriverMode.ENTHUSIAST,
            banditModeEnabled = false,
            themeState = CockpitThemeState(),
            pitWallPreferences = PitWallPreferences(),
            fullUiTheme = FullUiTheme.OG
        )
        assertEquals(
            AlprCameraMarkerDrawables.DEFAULT_PALETTE,
            AlprCameraMarkerDrawables.paletteForRuntimeTheme(ogResolved)
        )

        FullUiTheme.entries.filter { it != FullUiTheme.OG }.forEach { theme ->
            val resolved = RuntimeThemeResolver.resolve(
                driverMode = DriverMode.ENTHUSIAST,
                banditModeEnabled = false,
                themeState = CockpitThemeState(),
                pitWallPreferences = PitWallPreferences(),
                fullUiTheme = theme
            )
            val palette = AlprCameraMarkerDrawables.paletteForRuntimeTheme(resolved)
            assertEquals(FullUiThemeCatalog.runtimeTokens(theme).accentArgb, palette.accentArgb)
            assertEquals(
                FullUiThemeCatalog.tokens(theme, isDark = false).accentContainerArgb,
                palette.plateFillArgb
            )
            assertEquals(
                FullUiThemeCatalog.tokens(theme, isDark = false).onAccentContainerArgb,
                palette.plateTextArgb
            )
            assertEquals(AlprCameraMarkerDrawables.DARK_CONTRAST_ARGB, palette.haloArgb)
        }

        val banditResolved = RuntimeThemeResolver.resolve(
            driverMode = DriverMode.ENTHUSIAST,
            banditModeEnabled = true,
            themeState = CockpitThemeState(),
            pitWallPreferences = PitWallPreferences(),
            fullUiTheme = FullUiTheme.SIGNATURE
        )
        assertEquals(
            AlprCameraMarkerDrawables.DEFAULT_PALETTE,
            AlprCameraMarkerDrawables.paletteForRuntimeTheme(banditResolved)
        )
    }

    @Test
    fun `route and casing colors resolve distinctly for OG and all full themes`() {
        assertEquals(0xFF00E5FF.toInt(), FullUiThemeCatalog.activeRouteArgb(FullUiTheme.OG, isDark = true))
        val routes = FullUiTheme.entries.map { theme ->
            theme to FullUiThemeCatalog.activeRouteArgb(theme, isDark = true)
        }.toMap()
        assertEquals(5, routes.values.toSet().size)
        FullUiTheme.entries.forEach { theme ->
            val casing = FullUiThemeCatalog.routeCasingArgb(theme, isDark = true)
            assertNotEquals("Route casing must contrast with primary route for $theme", routes.getValue(theme), casing)
            val alternate = FullUiThemeCatalog.alternativeRouteArgb(theme, isDark = true)
            assertNotEquals("Alternative routes must remain visually subordinate for $theme", routes.getValue(theme), alternate)
        }
    }


    @Test
    fun `phone route overlay signature invalidates when full theme style key changes`() {
        fun signature(routeStyleKey: Int) = computePhoneRouteOverlaySignature(
            rawActivePts = emptyList(),
            routeAlternatives = emptyList(),
            selectedRouteIndex = 0,
            threatRouteSegments = emptyList(),
            isRouteOverviewMode = true,
            isDarkMap = true,
            mapStyleMode = MapStyleMode.AUTO,
            activeDestination = null,
            density = 2f,
            activeRouteColorArgb = 0xFF33CCFF.toInt(),
            routeStyleKey = routeStyleKey,
            hasActiveRoute = false,
            fallbackStartPoint = null
        )

        assertEquals(signature(routeStyleKey = 0), signature(routeStyleKey = 0))
        assertNotEquals(signature(routeStyleKey = 0), signature(routeStyleKey = 21))
        assertNotEquals(signature(routeStyleKey = 21), signature(routeStyleKey = 31))
    }

    @Test
    fun `layout catalog exposes structurally distinct phone map and Android Auto systems`() {
        val specs = FullUiTheme.entries.map { theme ->
            com.example.theme.FullUiLayoutCatalog.spec(theme)
        }
        assertEquals(5, specs.map { it.phoneCockpitLayout }.toSet().size)
        assertEquals(5, specs.map { it.phoneMapChromeLayout }.toSet().size)
        assertEquals(5, specs.map { it.autoHudLayout }.toSet().size)
        assertEquals(5, specs.map { it.autoHudLayout.bottomOrder }.toSet().size)

        val og = com.example.theme.FullUiLayoutCatalog.spec(FullUiTheme.OG)
        assertEquals(com.example.theme.FullUiPhoneCockpitLayout.LEGACY, og.phoneCockpitLayout)
        assertEquals(com.example.theme.FullUiPhoneMapChromeLayout.LEGACY, og.phoneMapChromeLayout)
        assertEquals(com.example.theme.FullUiAutoHudLayout.LEGACY, og.autoHudLayout)
        assertEquals(1.0f, og.aaTurnWidthScale, 0.0001f)
        assertEquals(1.0f, og.aaSessionWidthScale, 0.0001f)
        assertEquals(1.0f, og.routeWidthScale, 0.0001f)
        assertFalse(og.routeUsesButtCap)

        val apple = com.example.theme.FullUiLayoutCatalog.spec(FullUiTheme.APPLE_MAPS_STYLE)
        assertTrue(apple.autoHudLayout.minimalChrome)
        assertTrue(apple.routeWidthScale < og.routeWidthScale)

        val signature = com.example.theme.FullUiLayoutCatalog.spec(FullUiTheme.SIGNATURE)
        assertTrue(signature.autoHudLayout.commandDeck)
        assertTrue(signature.autoHudLayout.sessionLeadsTopRow)
        assertTrue(signature.routeUsesButtCap)
        assertTrue(signature.aaGaugeWidthScale != og.aaGaugeWidthScale)
        assertTrue(apple.aaGaugeWidthScale < og.aaGaugeWidthScale)
    }

    @Test
    fun `typeface catalog supplies cached theme-specific font roles`() {
        val ogTelemetry = com.example.theme.FullUiTypefaceCatalog.typeface(
            FullUiTheme.OG,
            com.example.theme.FullUiTypefaceRole.TELEMETRY
        )
        val wazeTelemetry = com.example.theme.FullUiTypefaceCatalog.typeface(
            FullUiTheme.WAZE_STYLE,
            com.example.theme.FullUiTypefaceRole.TELEMETRY
        )
        val signatureLabel = com.example.theme.FullUiTypefaceCatalog.typeface(
            FullUiTheme.SIGNATURE,
            com.example.theme.FullUiTypefaceRole.LABEL
        )
        val googleLabel = com.example.theme.FullUiTypefaceCatalog.typeface(
            FullUiTheme.GOOGLE_MAPS_STYLE,
            com.example.theme.FullUiTypefaceRole.LABEL
        )

        assertNotEquals(ogTelemetry, wazeTelemetry)
        assertNotEquals(signatureLabel, googleLabel)
        assertTrue(
            com.example.theme.FullUiTypefaceCatalog.typeface(
                FullUiTheme.APPLE_MAPS_STYLE,
                com.example.theme.FullUiTypefaceRole.PRIMARY
            ) === com.example.theme.FullUiTypefaceCatalog.typeface(
                FullUiTheme.APPLE_MAPS_STYLE,
                com.example.theme.FullUiTypefaceRole.PRIMARY
            )
        )
    }

    @Test
    fun `non-OG themes use measurably different structural geometry rather than palette-only swaps`() {
        val waze = com.example.theme.FullUiLayoutCatalog.spec(FullUiTheme.WAZE_STYLE)
        val google = com.example.theme.FullUiLayoutCatalog.spec(FullUiTheme.GOOGLE_MAPS_STYLE)
        val apple = com.example.theme.FullUiLayoutCatalog.spec(FullUiTheme.APPLE_MAPS_STYLE)
        val signature = com.example.theme.FullUiLayoutCatalog.spec(FullUiTheme.SIGNATURE)

        assertTrue(waze.routeWidthScale > 1.0f)
        assertTrue(google.phoneHorizontalPaddingDp > waze.phoneHorizontalPaddingDp)
        assertTrue(apple.phoneSectionSpacingDp > google.phoneSectionSpacingDp)
        assertTrue(signature.phoneWideSecondaryWeight > signature.phoneWidePrimaryWeight)
        assertNotEquals(waze.autoHudLayout.bottomOrder, google.autoHudLayout.bottomOrder)
        assertNotEquals(google.autoHudLayout.bottomOrder, apple.autoHudLayout.bottomOrder)
        assertNotEquals(apple.autoHudLayout.bottomOrder, signature.autoHudLayout.bottomOrder)
    }

}
