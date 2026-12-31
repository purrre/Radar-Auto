package com.example.theme

import android.graphics.Typeface
import com.example.state.FullUiTheme

/** Android-platform typeface roles used by the custom-drawn Android Auto HUD. */
enum class FullUiTypefaceRole {
    PRIMARY,
    EMPHASIS,
    LABEL,
    TELEMETRY
}

/**
 * Cached platform typefaces for complete full-UI frontend systems.
 *
 * Android Auto's HUD is View/Canvas-based rather than Compose-based, so these map the same
 * structural typography intent onto available platform families without loading font resources
 * in draw paths. OG intentionally preserves the existing default/monospace cockpit treatment.
 */
object FullUiTypefaceCatalog {
    private val typefaces: Map<FullUiTheme, Map<FullUiTypefaceRole, Typeface>> =
        FullUiTheme.entries.associateWith { theme ->
            FullUiTypefaceRole.entries.associateWith { role -> create(theme, role) }
        }

    fun typeface(theme: FullUiTheme, role: FullUiTypefaceRole): Typeface =
        typefaces.getValue(theme).getValue(role)

    private fun create(theme: FullUiTheme, role: FullUiTypefaceRole): Typeface = when (theme) {
        FullUiTheme.OG -> when (role) {
            FullUiTypefaceRole.PRIMARY,
            FullUiTypefaceRole.EMPHASIS -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            FullUiTypefaceRole.LABEL -> Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            FullUiTypefaceRole.TELEMETRY -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        FullUiTheme.WAZE_STYLE -> when (role) {
            FullUiTypefaceRole.PRIMARY -> Typeface.create("sans-serif-black", Typeface.BOLD)
            FullUiTypefaceRole.EMPHASIS -> Typeface.create("sans-serif-black", Typeface.BOLD)
            FullUiTypefaceRole.LABEL -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            FullUiTypefaceRole.TELEMETRY -> Typeface.create("sans-serif-black", Typeface.BOLD)
        }
        FullUiTheme.GOOGLE_MAPS_STYLE -> when (role) {
            FullUiTypefaceRole.PRIMARY -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            FullUiTypefaceRole.EMPHASIS -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            FullUiTypefaceRole.LABEL -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            FullUiTypefaceRole.TELEMETRY -> Typeface.create("sans-serif-medium", Typeface.BOLD)
        }
        FullUiTheme.APPLE_MAPS_STYLE -> when (role) {
            FullUiTypefaceRole.PRIMARY -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            FullUiTypefaceRole.EMPHASIS -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            FullUiTypefaceRole.LABEL -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            FullUiTypefaceRole.TELEMETRY -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        FullUiTheme.SIGNATURE -> when (role) {
            FullUiTypefaceRole.PRIMARY -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            FullUiTypefaceRole.EMPHASIS -> Typeface.create("sans-serif-condensed", Typeface.BOLD)
            FullUiTypefaceRole.LABEL -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            FullUiTypefaceRole.TELEMETRY -> Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
    }
}
