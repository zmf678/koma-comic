package com.arkreader.comic.ui

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Koma motion and lens geometry, expressed in local units. No screen reads. */
internal object GlassDynamics {
    // Track travel instead of absolute list position: reversing anywhere brings
    // back the grouped actions. Rebinding rows without movement should do nothing.
    fun travel(previous: Float, deltaDp: Float, atTop: Boolean): Float =
        if (atTop) 0f else (previous + deltaDp).coerceIn(0f, 96f)

    // One long frame should catch up with elapsed time, not replay missed frames.
    fun advance(value: Float, goal: Float, elapsedMs: Long): Float {
        val step = (elapsedMs.coerceAtLeast(1L) / 118f).coerceAtMost(1f)
        val delta = goal - value
        return if (abs(delta) <= step) goal else value + step * if (delta > 0f) 1f else -1f
    }

    fun join(offsetDp: Float): Float {
        val x = ((offsetDp - 6f) / 90f).coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }

    // A rounded absolute value keeps the bridge normal continuous when the ends meet.
    // These two coefficients also drive the WPF paired capsule shader.
    fun span(radius: Float, gap: Float, progress: Float) = (radius + gap * .5f) * (1f - progress)
    fun smoothing(radius: Float, progress: Float) = max(.001f, radius * .82f * progress)
    fun neckDistance(radius: Float, gap: Float, progress: Float) =
        max(0f, span(radius, gap, progress) - smoothing(radius, progress) * .5f) - radius

    fun excursion(length: Float, density: Float) = min(3.8f * density, length * .062f)
    fun stretch(pressure: Float, drag: Float) = pressure * (1f + .48f * abs(drag))
}
