package com.arkreader.comic.ui

import android.animation.ValueAnimator
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.min

/** One moving fill below native labels. It has no background input and no hit area. */
internal class GlassSelection(private val density: Float, private val redraw: () -> Unit) {
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val destination = Rect()
    private val visible = RectF()
    private var motion: ValueAnimator? = null

    fun stop() {
        motion?.cancel()
        motion = null
        visible.set(destination)
    }

    fun move(item: Rect?) {
        if (item == null || item.isEmpty) {
            if (destination.isEmpty) return
            destination.setEmpty()
            stop()
            redraw()
            return
        }
        if (item == destination) return
        val from = RectF(visible)
        val animate = !from.isEmpty && abs(destination.width() - item.width()) < 3 * density &&
            abs(destination.height() - item.height()) < 3 * density && ValueAnimator.areAnimatorsEnabled()
        destination.set(item)
        stop()
        if (!animate) return redraw()
        visible.set(from)
        val dx = item.exactCenterX() - from.centerX()
        val dy = item.exactCenterY() - from.centerY()
        motion = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 285
            interpolator = GlassMotion.settle
            addUpdateListener {
                val t = it.animatedValue as Float
                val stretch = 4f * t * (1f - t)
                val w = (from.width() + t * (destination.width() - from.width())) * .5f
                val h = (from.height() + t * (destination.height() - from.height())) * .5f
                val x = from.centerX() + dx * t
                val y = from.centerY() + dy * t
                val sx = w + min(abs(dx) * .12f, 11f * density) * stretch
                val sy = h + min(abs(dy) * .12f, 9f * density) * stretch
                visible.set(x - sx, y - sy, x + sx, y + sy)
                redraw()
            }
            start()
        }
    }

    fun draw(canvas: Canvas, dark: Boolean, opaque: Boolean) {
        if (visible.isEmpty) return
        val radius = min(visible.width(), visible.height()) * .5f
        body.color = when {
            opaque && dark -> 0xFF2C4057.toInt()
            opaque -> 0xFFDCEBFF.toInt()
            dark -> 0x46497BB6
            else -> 0x64B2D5FF
        }
        canvas.drawRoundRect(visible, radius, radius, body)
        outline.color = if (dark) 0x2BFFFFFF else 0x63FFFFFF
        canvas.drawRoundRect(visible, radius, radius, outline)
    }
}
