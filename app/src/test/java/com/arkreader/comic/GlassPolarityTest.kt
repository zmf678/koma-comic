package com.arkreader.comic

import com.arkreader.comic.ui.BarInkDelay
import com.arkreader.comic.ui.GlassPolarity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassPolarityTest {
    @Test fun preservesPolarityOnNoiseAndMissingPixels() {
        for (bar in listOf(false, true)) for (previous in listOf(false, true)) {
            for (v in listOf(-1f, .43f, .55f, .73f, Float.NaN)) {
                assertEquals(previous, GlassPolarity.lightInk(previous, v, bar))
            }
            assertFalse(GlassPolarity.lightInk(previous, .98f, bar))
            assertTrue(GlassPolarity.lightInk(previous, .02f, bar))
        }
    }

    @Test fun shortFlashesCancelAndTheLastFrameIsResampled() {
        val state = BarInkDelay()
        var waiting = 0
        fun sample(v: Float) = state.observe(true, v, { waiting++ }, { waiting-- })
        assertTrue(sample(-1f))
        assertTrue(sample(.12f))
        assertTrue(sample(.96f))
        assertTrue(sample(.90f))
        assertEquals(1, waiting)
        assertTrue(sample(.50f))
        assertEquals(0, waiting)
        assertTrue(sample(.99f))
        assertEquals(1, waiting)
        state.reset()
        assertFalse(sample(.95f))
    }

    @Test fun longBarsResistFlippingOnPartialBackgroundChanges() {
        val levels = listOf(.95f, .42f, .36f, .28f, .64f, .74f, .81f)
        fun trace(bar: Boolean) = levels.runningFold(true) { current, brightness ->
            GlassPolarity.lightInk(current, brightness, bar)
        }.drop(1)
        assertEquals(listOf(false, false, false, true, true, true, false), trace(true))
        assertEquals(listOf(false, true, true, true, true, false, false), trace(false))
    }
}
