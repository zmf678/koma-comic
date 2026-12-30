package com.arkreader.comic

import com.arkreader.comic.ui.GlassDynamics
import org.junit.Assert.*
import org.junit.Test

class GlassDynamicsTest {
    @Test fun scrollingReversesWithoutGoingBackToTheTop() {
        var t = 0f
        for (delta in listOf(70f, 400f, 500f)) t = GlassDynamics.travel(t, delta, false)
        assertEquals(1f, GlassDynamics.join(t), .0001f)
        t = GlassDynamics.travel(t, -50f, false)
        assertTrue(GlassDynamics.join(t) in 0.2f..0.7f)
        assertEquals(t, GlassDynamics.travel(t, 0f, false), .001f)
        assertEquals(0f, GlassDynamics.travel(t, 10f, true), .001f)
        assertEquals(0f, GlassDynamics.travel(t, -300f, false), .001f)
    }

    @Test fun theInnerSeamDisappearsOnceAndScalesWithDensity() {
        for (density in listOf(1f, 2f, 3.5f)) {
            val r = 24f * density
            var prior = 4f * density
            for (y in 0..96) {
                val d = GlassDynamics.neckDistance(r, 8f * density, GlassDynamics.join(y.toFloat()))
                assertTrue(d <= prior + .001f)
                prior = d
            }
            assertEquals(-r, prior, .001f)
            assertTrue(GlassDynamics.neckDistance(r, 8f * density, 0f) > 0)
        }
    }

    @Test fun delayedFrameCatchesUpAndSmallMovementsFollowImmediately() {
        assertEquals(0f, GlassDynamics.advance(1f, 0f, 180L), .0001f)
        assertEquals(.68f, GlassDynamics.advance(.60f, .68f, 17L), .0001f)
        assertEquals(.5f, GlassDynamics.advance(0f, 1f, 59L), .0001f)
    }

    @Test fun returningToRestRemovesTouchExcursion() {
        assertEquals(0f, GlassDynamics.stretch(0f, .9f), .001f)
        assertTrue(GlassDynamics.stretch(1f, -.7f) > GlassDynamics.stretch(1f, 0f))
        assertEquals(3.8f, GlassDynamics.excursion(800f, 1f), .001f)
        assertTrue(GlassDynamics.excursion(44f, 1f) < 3f)
    }
}
