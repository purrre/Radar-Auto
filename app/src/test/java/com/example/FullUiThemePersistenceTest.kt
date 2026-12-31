package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.state.FullUiTheme
import com.example.state.SettingsStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Robolectric-backed DataStore persistence verification for the app-wide full UI theme.
 * Kept SDK-pinned at 34 per project guidance for newly introduced Robolectric tests.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FullUiThemePersistenceTest {

    @Test
    fun `settings store persists and restores every full UI theme selection`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val store = SettingsStore(context)
        val baseline = store.settingsFlow.first()
        try {
            FullUiTheme.entries.forEach { theme ->
                store.saveSettings(baseline.copy(fullUiTheme = theme))
                assertEquals(theme, store.settingsFlow.first().fullUiTheme)
            }
        } finally {
            store.saveSettings(baseline)
        }
    }
}
