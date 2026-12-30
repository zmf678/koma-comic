package com.arkreader.comic.ui

/** Decoded image brightness is a style signal, not a text contrast measurement. */
internal object GlassPolarity {
    fun lightInk(current: Boolean, brightness: Float, bar: Boolean): Boolean {
        if (brightness !in 0f..1f) return current
        val high = if (bar) .76f else .73f
        val low = if (bar) .34f else .43f
        return when {
            brightness > high -> false
            brightness < low -> true
            else -> current
        }
    }
}

/** Require a sustained change before flipping an entire toolbar. One delayed resample
 * also handles a fling that lands on a different colour and produces no more frames. */
internal class BarInkDelay {
    private var seen = false
    private var pending = false

    fun observe(current: Boolean, brightness: Float, schedule: () -> Unit, cancel: () -> Unit): Boolean {
        val next = GlassPolarity.lightInk(current, brightness, true)
        if (!seen) {
            seen = brightness in 0f..1f
            return next
        }
        if (next == current) {
            if (pending) cancel()
            pending = false
        } else if (!pending) {
            pending = true
            schedule()
        }
        return current
    }

    fun reset() {
        seen = false
        pending = false
    }
}
