package com.example

import android.graphics.Bitmap
import android.graphics.Color
import com.example.service.TileImageBlanknessInspector
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TileImageBlanknessInspectorTest {
    @Test
    fun `fully transparent and tiny bitmaps are blank but opaque uniform tiles are retained`() {
        val transparent = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        transparent.eraseColor(Color.TRANSPARENT)
        assertTrue(TileImageBlanknessInspector.isClearlyBlankBitmap(transparent))

        val tiny = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        tiny.eraseColor(Color.WHITE)
        assertTrue(TileImageBlanknessInspector.isClearlyBlankBitmap(tiny))

        // Uniform opaque ocean/rural tiles are legitimate imagery and must not be purged as blank.
        val opaqueUniform = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        opaqueUniform.eraseColor(Color.rgb(170, 211, 223))
        assertFalse(TileImageBlanknessInspector.isClearlyBlankBitmap(opaqueUniform))
    }
}
