package com.arkreader.comic.ui

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Build
import android.view.View
import android.view.animation.AlphaAnimation
import android.view.animation.Animation
import android.view.animation.AnimationSet
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.view.animation.ScaleAnimation
import android.view.animation.TranslateAnimation
import android.widget.ScrollView
import com.arkreader.comic.ArkReaderApp
import kotlin.math.roundToInt

/** Motion stays on the visual layer. Calling code owns actions, focus and cancellation. */
internal object GlassMotion {
    val enabled get() = ArkReaderApp.instance.prefs.glassMaterial
    val moving get() = enabled && ValueAnimator.areAnimatorsEnabled()
    val settle = PathInterpolator(.18f, .90f, .25f, 1f)
    val spring = OvershootInterpolator(.86f)
    const val PRESS = 86L
    const val RETURN = 235L

    fun solid(context: Context) = ArkReaderApp.instance.prefs.glassAppearance == 2 || highContrast(context)

    fun highContrast(context: Context) = Build.VERSION.SDK_INT >= 34 &&
        (context.getSystemService(UiModeManager::class.java)?.contrast ?: 0f) >= .75f

    fun plate(context: Context, radius: Int, translucent: Boolean): GradientDrawable {
        val night = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES
        val alpha = if (!translucent || solid(context)) 255 else if (night) 249 else 248
        val colors = if (night) intArrayOf(Color.argb(alpha, 44, 46, 53), Color.argb(alpha, 29, 32, 40))
            else intArrayOf(Color.argb(alpha, 255, 255, 255), Color.argb(alpha, 246, 248, 252))
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            cornerRadius = context.px(radius).toFloat()
            setStroke(context.px(1), if (night) 0x42FFFFFF else 0xD8FFFFFF.toInt())
        }
    }

    fun press(view: View, fraction: Float = .966f) {
        if (!moving) return
        fun scale(value: Float, down: Boolean) = ObjectAnimator.ofPropertyValuesHolder(view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, value),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, value)).apply {
            duration = if (down) PRESS else RETURN
            interpolator = if (down) settle else spring
        }
        view.stateListAnimator = StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed, android.R.attr.state_enabled), scale(fraction, true))
            addState(intArrayOf(), scale(1f, false))
        }
    }

    fun row(view: View) {
        if (!enabled) return
        val mask = GradientDrawable().apply {
            cornerRadius = view.context.px(14).toFloat()
            setColor(Color.WHITE)
        }
        view.background = RippleDrawable(ColorStateList.valueOf(0x244D8DF4), null, mask)
        press(view, .985f)
    }

    /** A short reveal, never a delayed click or a layout translation. */
    fun reveal(view: View, delay: Long = 0, scale: Float = .985f, rise: Int = 10,
               pivotX: Float = .5f, pivotY: Float = .45f) {
        view.clearAnimation()
        if (!moving) return
        val relative = Animation.RELATIVE_TO_SELF
        view.startAnimation(AnimationSet(false).apply {
            addAnimation(AlphaAnimation(.28f, 1f).apply {
                duration = 155
                interpolator = settle
            })
            addAnimation(ScaleAnimation(scale, 1f, scale, 1f, relative, pivotX, relative, pivotY).apply {
                duration = 290
                interpolator = spring
            })
            addAnimation(TranslateAnimation(0f, 0f, view.context.px(rise).toFloat(), 0f).apply {
                duration = 260
                interpolator = settle
            })
            startOffset = delay
        })
    }

    fun pulse(view: View) {
        view.clearAnimation()
        if (!moving) return
        view.startAnimation(ScaleAnimation(.88f, 1f, .88f, 1f,
            Animation.RELATIVE_TO_SELF, .5f, Animation.RELATIVE_TO_SELF, .5f).apply {
            duration = 290
            interpolator = OvershootInterpolator(1.7f)
        })
    }
}

internal fun Context.px(value: Int) = (value * resources.displayMetrics.density).roundToInt()

/** Limit a long synopsis without measuring or nesting the virtualized chapter list. */
class DetailSummaryScroll @JvmOverloads constructor(
    context: Context, attrs: android.util.AttributeSet? = null
) : ScrollView(context, attrs) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.AT_MOST) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val available = MeasureSpec.getSize(heightMeasureSpec)
        val limit = maxOf((available * .58f).toInt(), available - context.px(156))
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST))
    }
}
