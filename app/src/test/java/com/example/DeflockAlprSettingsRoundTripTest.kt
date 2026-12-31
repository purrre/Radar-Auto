package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.state.RadarHudSettings
import com.example.state.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeflockAlprSettingsRoundTripTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `ALPR layer alert radius and beep settings round trip with normalized radius`() = runBlocking {
        val store = SettingsStore(context)
        val original = RadarHudSettings(
            showAlprCamerasEnabled = false,
            alprCameraAlertsEnabled = false,
            alprCameraAlertRadiusMeters = 1250,
            alprCameraBeepEnabled = true
        )

        store.saveSettings(original)
        val restored = store.settingsFlow.first()

        assertFalse(restored.showAlprCamerasEnabled)
        assertFalse(restored.alprCameraAlertsEnabled)
        assertEquals(1200, restored.alprCameraAlertRadiusMeters)
        assertTrue(restored.alprCameraBeepEnabled)
    }

    @Test
    fun `ALPR defaults are privacy-conscious visible layer and optional silent alerts`() {
        val defaults = RadarHudSettings()
        assertTrue(defaults.showAlprCamerasEnabled)
        assertTrue(defaults.alprCameraAlertsEnabled)
        assertEquals(RadarHudSettings.DEFAULT_ALPR_CAMERA_ALERT_RADIUS_METERS, defaults.alprCameraAlertRadiusMeters)
        assertFalse("The synthesized ALPR beep must remain opt-in", defaults.alprCameraBeepEnabled)
        assertEquals(400, RadarHudSettings.normalizeAlprCameraAlertRadiusMeters(399))
        assertEquals(800, RadarHudSettings.normalizeAlprCameraAlertRadiusMeters(999))
        assertEquals(1200, RadarHudSettings.normalizeAlprCameraAlertRadiusMeters(5000))
    }
}
