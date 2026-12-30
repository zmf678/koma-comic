package com.arkreader.comic.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.recyclerview.widget.RecyclerView
import com.arkreader.comic.ArkReaderApp
import com.arkreader.comic.R

/** Only content belongs in this subtree. All sampling controls are siblings. */
class GlassScene @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : FrameLayout(context, attrs) {
    private var wallpaper: ImageView? = null
    private var feed: RecyclerView? = null
    private var header: View? = null
    internal var sectionHeading: View? = null
    private var dock: View? = null
    private val edge = Paint()
    private val bottomEdge = Paint()
    private val base = context.getColor(R.color.surface_bg)
    private var edgeHeight = 0
    private var edgeBottom = 0
    private var travel = 0f
    internal var joinProgress = 0f
        private set
    private var fadeTop = 0
    private var fadeBottom = 0
    private val wallPosition = IntArray(2)
    private val position = IntArray(2)
    internal val enabledGlass = ArkReaderApp.instance.prefs.glassMaterial
    internal var sampling = enabledGlass && !GlassMotion.solid(context)
        private set
    private var removeContrastListener: (() -> Unit)? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (enabledGlass && Build.VERSION.SDK_INT >= 34) watchContrast()
    }

    @RequiresApi(34)
    private fun watchContrast() {
        val manager = context.getSystemService(android.app.UiModeManager::class.java) ?: return
        fun update() {
            sampling = !GlassMotion.solid(context)
            if (!sampling) recorded?.discardDisplayList()
            revision++
            invalidate()
        }
        val listener = android.app.UiModeManager.ContrastChangeListener { update() }
        manager.addContrastChangeListener(context.mainExecutor, listener)
        removeContrastListener = { manager.removeContrastChangeListener(listener) }
        update()
    }

    internal var revision = 0
        private set
    @RequiresApi(31)
    private var recorded: RenderNode? = null

    internal fun bindLibrary(image: ImageView, list: RecyclerView, top: View, bottom: View?) {
        if (!enabledGlass) return
        wallpaper = image
        header = top
        dock = bottom
        if (feed !== list) {
            feed?.removeOnScrollListener(scroll)
            feed = list
            list.addOnScrollListener(scroll)
        }
        revision++
        invalidate()
    }

    private val scroll = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
            val distance = (24 * resources.displayMetrics.density).coerceAtLeast(1f)
            val offset = rv.computeVerticalScrollOffset().coerceAtLeast(0)
            sectionHeading?.let { title ->
                val progress = (offset / (distance * 1.55f)).coerceIn(0f, 1f)
                title.alpha = 1f - progress
                title.translationY = if (GlassMotion.moving) -progress * distance * 1.55f else 0f
            }
            if (!sampling) return
            travel = GlassDynamics.travel(travel, dy / resources.displayMetrics.density, !rv.canScrollVertically(-1))
            joinProgress = GlassDynamics.join(travel)
            val top = (255f * offset / (distance * 1.6f)).toInt().coerceIn(0, 255)
            val remaining = rv.computeVerticalScrollRange() - rv.computeVerticalScrollExtent() -
                rv.computeVerticalScrollOffset()
            val bottom = (255f * remaining / distance).toInt().coerceIn(0, 255)
            if (top != fadeTop || bottom != fadeBottom) {
                fadeTop = top
                fadeBottom = bottom
                invalidate()
            }
            revision++
        }
    }

    override fun onDescendantInvalidated(child: View, target: View) {
        if (sampling) revision++
        super.onDescendantInvalidated(child, target)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!sampling || !canvas.isHardwareAccelerated || Build.VERSION.SDK_INT < 31) {
            super.dispatchDraw(canvas)
            if (sampling) drawEdges(canvas)
            return
        }
        // Display lists reference the same RecyclerView and pager nodes as the screen.
        // They do not read pixels back to the UI thread or rebind visible pages.
        val node = recorded ?: RenderNode("Koma content").also { recorded = it }
        node.setPosition(0, 0, width, height)
        val capture = node.beginRecording()
        try {
            super.dispatchDraw(capture)
            drawEdges(capture)
        } finally {
            node.endRecording()
        }
        canvas.drawRenderNode(node)
    }

    private fun drawEdges(canvas: Canvas) {
        val top = header ?: return
        if (!top.isShown || height == 0) return
        val h = top.height
        val foot = dock?.let { it.height + ((it.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0) } ?: 0
        if (h <= 0 || h + foot >= height) return
        if (h != edgeHeight || foot != edgeBottom || edge.shader == null) {
            edgeHeight = h
            edgeBottom = foot
            bottomEdge.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), base,
                base and 0x00FFFFFF, Shader.TileMode.CLAMP)
            edge.shader = LinearGradient(0f, 0f, 0f, h.toFloat(),
                intArrayOf(base, base and 0x99FFFFFF.toInt(), base and 0x00FFFFFF),
                floatArrayOf(0f, .42f, 1f), Shader.TileMode.CLAMP)
        }
        if (fadeTop > 0) {
            // Leave actual cover colour under the lens. The edge only protects loose content.
            edge.alpha = (fadeTop * .48f).toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), h.toFloat(), edge)
        }
        if (foot > 0 && fadeBottom > 0) {
            val saved = canvas.save()
            canvas.translate(0f, height.toFloat())
            canvas.scale(1f, -foot.toFloat() / h)
            bottomEdge.alpha = (fadeBottom * .38f).toInt()
            canvas.drawRect(0f, 0f, width.toFloat(), h.toFloat(), bottomEdge)
            canvas.restoreToCount(saved)
        }
    }

    internal fun drawBackdrop(canvas: Canvas): Boolean {
        if (!sampling) return false
        val wall = wallpaper
        if (wall != null) {
            canvas.drawColor(base)
            getLocationInWindow(position)
            wall.getLocationInWindow(wallPosition)
            val layer = canvas.save()
            canvas.translate((wallPosition[0] - position[0]).toFloat(), (wallPosition[1] - position[1]).toFloat())
            wall.draw(canvas)
            canvas.restoreToCount(layer)
            canvas.drawColor(Color.argb(((1f - wall.alpha) * 255).toInt(), Color.red(base), Color.green(base), Color.blue(base)))
        } else {
            canvas.drawColor(((parent as? View)?.background as? ColorDrawable)?.color ?: Color.BLACK)
        }
        if (canvas.isHardwareAccelerated && Build.VERSION.SDK_INT >= 31) {
            val node = recorded ?: return false
            if (!node.hasDisplayList()) return false
            canvas.drawRenderNode(node)
        } else {
            draw(canvas)
        }
        return true
    }

    private val inverse = Matrix()
    private val point = FloatArray(2)

    /** Five patches across a strip avoid flipping the entire bar on a single speech balloon. */
    internal fun barLight(x: Int, y: Int, width: Int, height: Int, location: IntArray): Float {
        var valid = 0
        var sum = 0f
        for (i in 0..4) {
            val value = pageLight(x + width * (1 + 2 * i) / 10, y + height / 2, location)
            if (value >= 0f) { valid++; sum += value }
        }
        return if (valid >= 3) sum / valid else -1f
    }

    /** Read decoded page texels, never the window. Use the actual zoom and crop matrix. */
    internal fun pageLight(x: Int, y: Int, location: IntArray, child: View = this): Float {
        if (!child.isShown) return -1f
        child.getLocationInWindow(location)
        val px = x - location[0]
        val py = y - location[1]
        if (px !in 0 until child.width || py !in 0 until child.height) return -1f
        if (child is ViewGroup) {
            for (i in child.childCount - 1 downTo 0) {
                val value = pageLight(x, y, location, child.getChildAt(i))
                if (value >= 0f) return value
            }
        }
        if (child !is ImageView) return -1f
        val picture = child.drawable as? BitmapDrawable ?: return -1f
        val bitmap = picture.bitmap ?: return -1f
        if (bitmap.isRecycled || bitmap.config == Bitmap.Config.HARDWARE ||
            !child.imageMatrix.invert(inverse) || picture.bounds.isEmpty) return -1f
        var sum = 0f
        val step = (resources.displayMetrics.density * 6).toInt()
        for (i in -1..1) for (j in -1..1) {
            point[0] = (px - child.paddingLeft + i * step).toFloat()
            point[1] = (py - child.paddingTop + j * step).toFloat()
            inverse.mapPoints(point)
            val bx = (point[0] * bitmap.width / picture.bounds.width()).toInt().coerceIn(0, bitmap.width - 1)
            val by = (point[1] * bitmap.height / picture.bounds.height()).toInt().coerceIn(0, bitmap.height - 1)
            val pixel = bitmap.getPixel(bx, by)
            sum += .213f * Color.red(pixel) + .715f * Color.green(pixel) + .072f * Color.blue(pixel)
        }
        return sum / (9f * 255)
    }

    override fun onDetachedFromWindow() {
        removeContrastListener?.invoke()
        removeContrastListener = null
        if (Build.VERSION.SDK_INT >= 31) recorded?.discardDisplayList()
        super.onDetachedFromWindow()
    }
}

/** Crop before filtering. The overscan prevents a transparent halo at the rim. */
@RequiresApi(31)
internal class GlassCrop(private val blur: Float) {
    private val pad = (blur * 2f + 2f).toInt()
    private val input = RenderNode("Koma diffusion").apply {
        setRenderEffect(RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.CLAMP))
    }
    private val result = RenderNode("Koma lens")

    fun draw(canvas: Canvas, scene: GlassScene, x: Int, y: Int, w: Int, h: Int,
             effect: RenderEffect?): Boolean {
        input.setPosition(-pad, -pad, w + pad, h + pad)
        val src = input.beginRecording()
        val ready = try {
            src.translate((pad - x).toFloat(), (pad - y).toFloat())
            scene.drawBackdrop(src)
        } finally {
            input.endRecording()
        }
        if (!ready) return false
        if (effect != null) {
            result.setPosition(0, 0, w, h)
            val dst = result.beginRecording()
            dst.drawRenderNode(input)
            result.endRecording()
            result.setRenderEffect(effect)
            canvas.drawRenderNode(result)
        } else {
            canvas.drawRenderNode(input)
        }
        return true
    }
}
