package com.arkreader.comic.ui

import android.animation.ValueAnimator
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.TextView
import android.view.animation.OvershootInterpolator
import androidx.annotation.RequiresApi
import androidx.recyclerview.widget.RecyclerView
import com.arkreader.comic.R
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

internal enum class LiquidGlassPreset {
    FLOATING_DOCK,
    FROSTED_BAR,
    READER_CAPSULE,
    READER_DRAWER,
    CLEAR_LENS,
    SUBTLE_PILL
}

/** Retained display lists on 31+, bounded bitmap fallback on older devices. */
internal class LiquidGlassDrawable(
    private val density: Float,
    private val preset: LiquidGlassPreset,
    private val cornerRadiusDp: Float,
    private var dark: Boolean,
    private val forceDark: Boolean = false
) : Drawable() {

    private var scene: GlassScene? = null
    private var offsetX = 0
    private var offsetY = 0
    private var pressure = 0f
    private var dragX = 0f
    private var dragY = 0f
    private var leading: View? = null
    private var trailing: View? = null
    private var seam = 0f
    private var gap = 0f
    private var flow = 0f
    private var lastFlowTime = 0L
    private val shadowPath = Path()

    fun joinToolbar(search: View, tools: View) {
        leading = search
        trailing = tools
    }

    fun syncToolbar(target: View, progress: Float) {
        val a = leading ?: return
        val b = trailing ?: return
        val left = min(a.right, b.right)
        val right = max(a.left, b.left)
        val centre = (left + right) * .5f
        val space = (right - left).coerceAtLeast(0).toFloat()
        val fraction = if (ValueAnimator.areAnimatorsEnabled()) progress else 0f
        if (centre == seam && space == gap && fraction == flow) {
            lastFlowTime = 0L
            return
        }
        seam = centre
        gap = space
        val now = SystemClock.uptimeMillis()
        val elapsed = if (lastFlowTime == 0L) 17L else now - lastFlowTime
        flow = if (!ValueAnimator.areAnimatorsEnabled()) 0f else GlassDynamics.advance(flow, fraction, elapsed)
        lastFlowTime = if (flow == fraction) 0L else now
        if (lastFlowTime != 0L) target.postInvalidateOnAnimation()
        target.invalidateOutline()
        invalidateSelf()
    }

    fun pull(x: Float, y: Float) {
        dragX = x.coerceIn(-1f, 1f)
        dragY = y.coerceIn(-1f, 1f)
        invalidateSelf()
    }
    private var airy = false
    private var opaque = false
    private val selection = GlassSelection(density, ::invalidateSelf)

    fun setAiry(value: Boolean) {
        if (airy == value) return
        airy = value
        rebuildFallbackPaints()
        invalidateSelf()
    }

    fun setOpaque(value: Boolean) {
        if (opaque == value) return
        opaque = value
        invalidateSelf()
    }

    var onInkChange: ((Boolean) -> Unit)? = null
    var highlightSelection = true
    fun select(rect: Rect?) = selection.move(rect)
    fun stopSelection() = selection.stop()
    private var reveal = 1f
    private var liveFailed = false
    private var rerender: (() -> Unit)? = null
    @RequiresApi(31)
    private var crop: GlassCrop? = null

    fun canDrawLive() = !liveFailed && Build.VERSION.SDK_INT >= 31
    fun setScene(source: GlassScene?, x: Int, y: Int, retry: (() -> Unit)? = null) {
        rerender = retry
        if (source === scene && offsetX == x && offsetY == y) return
        scene = source
        offsetX = x
        offsetY = y
        invalidateSelf()
    }

    fun setReveal(amount: Float) {
        if (amount == reveal) return
        reveal = amount
        invalidateSelf()
    }

    fun setPressure(value: Float) {
        pressure = value.coerceIn(-.15f, 1.12f)
        invalidateSelf()
    }

    private var backdropBitmap: Bitmap? = null
    private var backdropShader: BitmapShader? = null
    private val shaderMatrix = Matrix()

    private val gpuPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()
    private val boundsF = RectF()
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val innerShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val outerLipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fallbackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var lightU = 0.18f
    private var lightV = 0.12f
    private var selectedState = false

    private var meshWidth = -1
    private var meshHeight = -1
    private var meshVerts: FloatArray? = null

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private var runtimeShader: RuntimeShader? = null

    private val effectiveDark: Boolean
        get() = forceDark || dark

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runtimeShader = runCatching { RuntimeShader(LIQUID_GLASS_AGSL) }.getOrNull()
        }
        rebuildFallbackPaints()
    }

    fun setDarkMode(isDark: Boolean) {
        if (dark == isDark) return
        dark = isDark
        rebuildFallbackPaints()
        invalidateSelf()
    }

    fun setSelectedGlow(selected: Boolean) {
        if (selectedState == selected) return
        selectedState = selected
        rebuildFallbackPaints()
        invalidateSelf()
    }

    fun setLightPosition(u: Float, v: Float) {
        val nu = u.coerceIn(0f, 1f)
        val nv = v.coerceIn(0f, 1f)
        if (abs(nu - lightU) > 0.01f || abs(nv - lightV) > 0.01f) {
            lightU = nu
            lightV = nv
            invalidateSelf()
        }
    }

    fun resetLightPosition() {
        pull(0f, 0f)
        setLightPosition(0.18f, 0.12f)
    }

    fun updateBackdrop(bitmap: Bitmap?, invalidate: Boolean = true) {
        if (bitmap == null || bitmap.isRecycled || bitmap.width < 2 || bitmap.height < 2) {
            backdropBitmap = null
            backdropShader = null
            if (invalidate) invalidateSelf()
            return
        }
        if (backdropBitmap !== bitmap) {
            backdropBitmap = bitmap
            backdropShader = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        }
        if (invalidate) invalidateSelf()
    }

    override fun getOutline(outline: Outline) {
        if (bounds.isEmpty) {
            outline.setEmpty()
            return
        }
        val radius = resolvedCornerRadius(bounds.width().toFloat(), bounds.height().toFloat())
        if (Build.VERSION.SDK_INT >= 33 && seam > 0f && !opaque && runtimeShader != null && !liveFailed) {
            // A convex shadow over the two separate caps would paint a grey bridge at rest.
            val inset = 2f * flow * density
            val r = radius - inset
            val neck = GlassDynamics.neckDistance(r, gap, flow)
            shadowPath.rewind()
            if (neck < -r * .72f) {
                shadowPath.addRoundRect(0f, inset, boundsF.width(), boundsF.height() - inset, r, r, Path.Direction.CW)
            } else {
                shadowPath.addRoundRect(0f, inset, seam - neck, boundsF.height() - inset, r, r, Path.Direction.CW)
                shadowPath.addRoundRect(seam + neck, inset, boundsF.width(), boundsF.height() - inset, r, r, Path.Direction.CW)
            }
            outline.setPath(shadowPath)
        } else outline.setRoundRect(bounds, radius)
        outline.alpha = 1f
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        boundsF.set(bounds)
        val radius = resolvedCornerRadius(boundsF.width(), boundsF.height())
        clipPath.reset()
        clipPath.addRoundRect(boundsF, radius, radius, Path.Direction.CW)
        meshWidth = -1
        rebuildFallbackPaints()
    }

    override fun draw(canvas: Canvas) {
        if (opaque) {
            val radius = resolvedCornerRadius(boundsF.width(), boundsF.height())
            canvas.drawRoundRect(boundsF, radius, radius, fallbackBgPaint)
        } else if (pressure != 0f && ValueAnimator.areAnimatorsEnabled() &&
            preset != LiquidGlassPreset.READER_DRAWER && !boundsF.isEmpty) {
            // Move the optical layer only. Keep native targets, type, caret and seek thumb still.
            val w = boundsF.width()
            val h = boundsF.height()
            val ex = GlassDynamics.excursion(w, density)
            val ey = GlassDynamics.excursion(h, density)
            val save = canvas.save()
            canvas.translate(ex * dragX * pressure * .74f, ey * dragY * pressure * .74f)
            canvas.scale(1f + 2f * ex * GlassDynamics.stretch(pressure, dragX) / w,
                1f + 2f * ey * GlassDynamics.stretch(pressure, dragY) / h,
                w * (1f - lightU), h * (1f - lightV))
            drawPlate(canvas)
            canvas.restoreToCount(save)
        } else drawPlate(canvas)
        selection.draw(canvas, effectiveDark, opaque)
    }

    private fun drawPlate(canvas: Canvas) {
        val w = boundsF.width()
        val h = boundsF.height()
        if (w < 2f || h < 2f) return

        val bmp = backdropBitmap
        val bmpShader = backdropShader
        val radius = resolvedCornerRadius(w, h)
        val bevel = resolvedBevelPx(w, h, radius)

        val source = scene
        if (source != null && canvas.isHardwareAccelerated && Build.VERSION.SDK_INT >= 31 && !liveFailed) {
            val save = canvas.save()
            val ready = try {
                canvas.clipPath(clipPath)
                canvas.translate(boundsF.left, boundsF.top)
                val region = crop ?: GlassCrop(diffusionDp() * density).also { crop = it }
                val effect = if (Build.VERSION.SDK_INT >= 33) runtimeShader?.let {
                    configure(it, w, h, radius, bevel)
                    android.graphics.RenderEffect.createRuntimeShaderEffect(it, "backdrop")
                } else null
                region.draw(canvas, source, offsetX, offsetY, w.toInt(), h.toInt(), effect)
            } catch (_: RuntimeException) {
                liveFailed = true
                false
            } finally {
                canvas.restoreToCount(save)
            }
            if (ready) {
                if (Build.VERSION.SDK_INT < 33 || runtimeShader == null)
                    drawOpticalOverlays(canvas, radius, tuningFor(preset, effectiveDark, selectedState, airy))
                return
            }
            rerender?.invoke()
        }
        if (bmp != null && !bmp.isRecycled && bmpShader != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && runtimeShader != null) {
                drawAgsl(canvas, bmp, bmpShader, w, h, radius, bevel)
                return
            }
            drawMeshFallback(canvas, bmp, w, h, radius, bevel)
            return
        }

        drawStaticOpticalGlass(canvas, radius)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawAgsl(
        canvas: Canvas,
        bmp: Bitmap,
        bmpShader: BitmapShader,
        w: Float,
        h: Float,
        radius: Float,
        bevel: Float
    ) {
        val shader = runtimeShader ?: return
        shaderMatrix.reset()
        shaderMatrix.setScale(w / bmp.width.toFloat(), h / bmp.height.toFloat())
        bmpShader.setLocalMatrix(shaderMatrix)
        shader.setInputShader("backdrop", bmpShader)

        configure(shader, w, h, radius, bevel)
        gpuPaint.shader = shader
        val save = canvas.save()
        canvas.translate(boundsF.left, boundsF.top)
        canvas.drawRect(0f, 0f, w, h, gpuPaint)
        canvas.restoreToCount(save)
    }

    private fun diffusionDp() = when (preset) {
        LiquidGlassPreset.CLEAR_LENS -> 1.35f
        LiquidGlassPreset.SUBTLE_PILL -> 2.1f
        LiquidGlassPreset.READER_DRAWER -> 11f
        LiquidGlassPreset.READER_CAPSULE -> 4.6f
        else -> 3.25f
    }

    @RequiresApi(33)
    private fun configure(shader: RuntimeShader, w: Float, h: Float, radius: Float, bevel: Float) {
        val spec = tuningFor(preset, effectiveDark, selectedState, airy)
        shader.setFloatUniform("resolution", w, h)
        shader.setFloatUniform("densityScale", density)
        val shrink = if (seam > 0f) density * 2f * flow else 0f
        val r = max(1f, radius - shrink)
        val k = GlassDynamics.smoothing(r, flow)
        shader.setFloatUniform("cornerRadius", r)
        shader.setFloatUniform("junction", seam, GlassDynamics.span(r, gap, flow), k, shrink)
        shader.setFloatUniform("bevelWidth", bevel)
        val deep = preset == LiquidGlassPreset.READER_DRAWER
        val small = preset == LiquidGlassPreset.CLEAR_LENS || preset == LiquidGlassPreset.SUBTLE_PILL
        val spread = min(min(w, h) * .13f, (if (deep) 9f else if (small) 3.5f else 6f) * density)
        shader.setFloatUniform("spread", spread * .83f, if (airy) .54f else .78f,
            if (deep) .34f else .64f)
        shader.setFloatUniform("strength", bevel * spec.insetFraction *
            (1f + .20f * pressure + .09f * flow) * reveal.coerceIn(0f, 1f))
        shader.setFloatUniform("lightPos", lightU, lightV)
        shader.setFloatUniform("flow", flow)
        shader.setFloatUniform("pressure", pressure)
        shader.setFloatUniform("dark", if (effectiveDark) 1f else 0f)
        shader.setColorUniform("tintColor", spec.tintColor)
    }

    private fun drawMeshFallback(
        canvas: Canvas,
        bmp: Bitmap,
        w: Float,
        h: Float,
        radius: Float,
        bevel: Float
    ) {
        val spec = tuningFor(preset, effectiveDark, selectedState, airy)
        val iw = w.toInt()
        val ih = h.toInt()
        if (meshWidth != iw || meshHeight != ih || meshVerts == null) {
            meshVerts = buildSdfRefractionMesh(w, h, radius, bevel, bevel * spec.insetFraction)
            meshWidth = iw
            meshHeight = ih
        }
        val verts = meshVerts ?: return

        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.translate(boundsF.left, boundsF.top)
        canvas.drawBitmapMesh(bmp, MESH_COLS, MESH_ROWS, verts, 0, null, 0, null)
        canvas.restoreToCount(save)

        drawOpticalOverlays(canvas, radius, spec)
    }

    private fun drawStaticOpticalGlass(canvas: Canvas, radius: Float) {
        val spec = tuningFor(preset, effectiveDark, selectedState, airy)
        canvas.drawRoundRect(boundsF, radius, radius, fallbackBgPaint)
        drawOpticalOverlays(canvas, radius, spec)
    }

    private fun drawOpticalOverlays(
        canvas: Canvas,
        radius: Float,
        spec: GlassTuning
    ) {
        tintPaint.color = spec.tintColor
        canvas.drawRoundRect(boundsF, radius, radius, tintPaint)

        canvas.drawRoundRect(boundsF, radius, radius, innerShadowPaint)
        canvas.drawRoundRect(boundsF, radius, radius, sheenPaint)

        // Subtle outer grazing dark lip (visible on light mode for glass edge separation)
        if (spec.outerDarkLipOpacity > 0.01f) {
            val lipInset = max(0.5f * density, 0.75f)
            outerLipPaint.strokeWidth = max(1.0f * density, 1f)
            outerLipPaint.color = Color.argb(
                (255f * spec.outerDarkLipOpacity * 0.72f).toInt().coerceIn(0, 96),
                12, 24, 48
            )
            val lipRect = RectF(
                boundsF.left + lipInset,
                boundsF.top + lipInset,
                boundsF.right - lipInset,
                boundsF.bottom - lipInset
            )
            canvas.drawRoundRect(lipRect, max(0f, radius - lipInset), max(0f, radius - lipInset), outerLipPaint)
        }

        // Crisp dual-angle Fresnel rim stroke
        val inset = max(0.85f * density, 1f)
        rimPaint.strokeWidth = inset * 1.3f
        val rimRect = RectF(
            boundsF.left + inset * 0.65f,
            boundsF.top + inset * 0.65f,
            boundsF.right - inset * 0.65f,
            boundsF.bottom - inset * 0.65f
        )
        canvas.drawRoundRect(rimRect, max(0f, radius - inset * 0.55f), max(0f, radius - inset * 0.55f), rimPaint)
    }

    private fun rebuildFallbackPaints() {
        val w = max(boundsF.width(), 48f * density)
        val h = max(boundsF.height(), 48f * density)
        val d = effectiveDark
        val spec = tuningFor(preset, d, selectedState, airy)

        fallbackBgPaint.color = when {
            selectedState -> spec.tintColor or 0xFF000000.toInt()
            d -> 0xFF20232B.toInt()
            else -> 0xFFFAFBFD.toInt()
        }

        sheenPaint.shader = LinearGradient(
            boundsF.left, boundsF.top, boundsF.left, boundsF.top + h * 0.58f,
            intArrayOf(
                Color.argb((Color.alpha(spec.specularColor) * spec.sheenStrength).toInt().coerceIn(0, 220), 255, 255, 255),
                0x00FFFFFF
            ),
            null,
            Shader.TileMode.CLAMP
        )

        innerShadowPaint.shader = LinearGradient(
            boundsF.left, boundsF.top + h * 0.52f, boundsF.left, boundsF.top + h,
            intArrayOf(
                0x00000000,
                Color.argb((255f * spec.innerShadowOpacity).toInt().coerceIn(0, 120), 4, 10, 22)
            ),
            null,
            Shader.TileMode.CLAMP
        )

        rimPaint.shader = LinearGradient(
            boundsF.left, boundsF.top, boundsF.left + w, boundsF.top + h,
            intArrayOf(
                spec.specularColor,
                Color.argb(if (d) 40 else 124, 220, 234, 255),
                spec.secondaryRimColor
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    private fun resolvedCornerRadius(w: Float, h: Float): Float {
        return min(cornerRadiusDp * density, min(w, h) * 0.5f)
    }

    private fun resolvedBevelPx(w: Float, h: Float, radius: Float): Float {
        val limit = if (preset == LiquidGlassPreset.READER_DRAWER) 17f else 11f
        return min(min(w, h) * .22f, min(radius * .54f, limit * density))
    }

    override fun setAlpha(alpha: Int) {
        gpuPaint.alpha = alpha
        fallbackBgPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        gpuPaint.colorFilter = colorFilter
        fallbackBgPaint.colorFilter = colorFilter
    }

    @Deprecated("Android drawable compatibility")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    private data class GlassTuning(
        val insetFraction: Float,
        val sheenStrength: Float,
        val innerShadowOpacity: Float,
        val outerDarkLipOpacity: Float,
        val tintColor: Int,
        val specularColor: Int,
        val secondaryRimColor: Int
    )

    companion object {
        private const val MESH_COLS = 16
        private const val MESH_ROWS = 16

        private fun tuningFor(
            preset: LiquidGlassPreset,
            dark: Boolean,
            selected: Boolean,
            airy: Boolean
        ): GlassTuning {
            val deep = preset == LiquidGlassPreset.READER_DRAWER
            val small = preset == LiquidGlassPreset.CLEAR_LENS || preset == LiquidGlassPreset.SUBTLE_PILL
            val coverage = when {
                deep -> .90f
                preset == LiquidGlassPreset.READER_CAPSULE -> .79f
                else -> .77f
            } - if (!airy) 0f else if (deep) .045f else .065f
            val rgb = when {
                selected && dark -> 0x174575
                selected -> 0xCDE6FF
                dark -> 0x0E1014
                else -> 0xFEFEFF
            }
            return GlassTuning(
                insetFraction = if (deep) .54f else if (small) .93f else .84f,
                sheenStrength = if (dark) .025f else .045f,
                innerShadowOpacity = .038f,
                outerDarkLipOpacity = .105f,
                tintColor = rgb or ((coverage * 255 + .5f).toInt() shl 24),
                specularColor = 0xD8FFFFFF.toInt(),
                secondaryRimColor = 0x72FFFFFF
            )
        }

        private fun roundedRectSdf(px: Float, py: Float, halfW: Float, halfH: Float, radius: Float): Float {
            val qx = abs(px) - halfW + radius
            val qy = abs(py) - halfH + radius
            val outX = max(qx, 0f)
            val outY = max(qy, 0f)
            return min(max(qx, qy), 0f) + sqrt(outX * outX + outY * outY) - radius
        }

        private fun buildSdfRefractionMesh(
            w: Float,
            h: Float,
            radius: Float,
            bevel: Float,
            refractionPx: Float
        ): FloatArray {
            val verts = FloatArray((MESH_COLS + 1) * (MESH_ROWS + 1) * 2)
            val halfW = w * 0.5f
            val halfH = h * 0.5f
            var idx = 0
            for (r in 0..MESH_ROWS) {
                val v = r / MESH_ROWS.toFloat()
                val y = v * h
                for (c in 0..MESH_COLS) {
                    val u = c / MESH_COLS.toFloat()
                    val x = u * w
                    val px = x - halfW
                    val py = y - halfH
                    val sdf = roundedRectSdf(px, py, halfW, halfH, radius)
                    val distIn = max(-sdf, 0f)
                    val edgeT = (1f - distIn / max(bevel, 2f)).coerceIn(0f, 1f)
                    val steep = edgeT.toDouble().pow(2.4).toFloat()
                    if (steep > 0.001f) {
                        val eps = 1.5f
                        val gx = roundedRectSdf(px + eps, py, halfW, halfH, radius) -
                            roundedRectSdf(px - eps, py, halfW, halfH, radius)
                        val gy = roundedRectSdf(px, py + eps, halfW, halfH, radius) -
                            roundedRectSdf(px, py - eps, halfW, halfH, radius)
                        val len = sqrt(gx * gx + gy * gy)
                        if (len > 0.0001f) {
                            val disp = refractionPx * steep * 0.72f
                            verts[idx++] = x + (gx / len) * disp
                            verts[idx++] = y + (gy / len) * disp
                        } else {
                            verts[idx++] = x
                            verts[idx++] = y
                        }
                    } else {
                        verts[idx++] = x
                        verts[idx++] = y
                    }
                }
            }
            return verts
        }

        // A fine refracted sample survives at the shoulder. Four surrounding taps
        // attenuate text and screentones under the glyphs, in the same content pass.
        private const val LIQUID_GLASS_AGSL = """
            uniform shader backdrop;
            uniform float2 resolution;
            uniform float4 junction;
            uniform float flow;
            uniform float densityScale;
            uniform float cornerRadius;
            uniform float bevelWidth;
            uniform float strength;
            uniform float3 spread;
            uniform float2 lightPos;
            uniform float pressure;
            uniform float dark;
            layout(color) uniform half4 tintColor;

            half4 main(float2 pixel) {
                float2 p = pixel - resolution * .5;
                float2 q = abs(p) - resolution * .5 + cornerRadius;
                float2 side = sign(p);
                if (junction.x > 0.0) {
                    // Fold the two inner caps around the real gap. Smooth |x| only at
                    // the neck so the far ends are unchanged throughout the merge.
                    q.y += junction.w;
                    float x = pixel.x - junction.x;
                    float m = max(0.0, junction.z - abs(x));
                    float inner = junction.y - abs(x) - .5 * m * m / junction.z;
                    if (inner > q.x) {
                        q.x = inner;
                        side.x = -clamp(x / junction.z, -1.0, 1.0);
                    }
                }
                float2 corner = max(q, 0.0);
                float sd = min(max(q.x, q.y), 0.0) + length(corner) - cornerRadius;
                float mask = clamp(.5 - sd, 0.0, 1.0);
                if (mask == 0.0) return half4(0.0);
                float2 axis = q.x > q.y ? float2(.001, 0) : float2(0, .001);
                float2 n = (corner + axis) * side;
                float2 normal = n / max(length(n), .001);
                float t = clamp(1.0 + sd / max(bevelWidth, 1.0), 0.0, 1.0);
                float2 focus = pixel - normal * (strength * t * t * (1.5 - .5 * t));
                float2 d = float2(spread.x);
                float2 e = float2(d.x, -d.y);
                half3 around = backdrop.eval(pixel + d).rgb + backdrop.eval(pixel - d).rgb
                             + backdrop.eval(pixel + e).rgb + backdrop.eval(pixel - e).rgb;
                float3 scene = mix(float3(backdrop.eval(focus).rgb), float3(around) * .25, spread.y * (1.0 - t));
                float y = dot(scene, float3(.213, .715, .072));
                float safe = mix(y, 1.0 - y, dark);
                float cover = clamp(float(tintColor.a) - .36 * safe - t * t * spread.z, 0.0, 1.0);
                float3 body = mix(scene, float3(tintColor.rgb), cover);

                float2 source = mix(float2(.18 + .20 * flow, .12), lightPos, clamp(pressure * .66, 0.0, 1.0));
                float2 light = (source - .5) * 1.6 + float2(-.32, -.4);
                float incidence = dot(normal, light / max(length(light), .001));
                float gleam = incidence * incidence;
                float dist = -sd / densityScale;
                float rim = clamp(1.28 - dist * 1.13, 0.0, 1.0);
                float shadow = clamp(1.0 - dist * .39, 0.0, 1.0);
                body *= 1.0 - shadow * .19;
                body += rim * (.085 + gleam * gleam * (.82 + pressure * .18));
                float2 touch = (pixel - lightPos * resolution) / (densityScale * (40.0 + 32.0 * pressure));
                float falloff = max(0.0, 1.0 - dot(touch, touch));
                float glow = max(pressure, 0.0) * falloff * falloff;
                body += .12 * glow * (1.0 - .55 * dark);
                body -= .065 * glow * shadow;
                return half4(half3(clamp(body, 0.0, 1.0) * mask), half(mask));
            }
        """
    }
}

/** Keeps a glass background aligned without painting its own ancestors into the input. */
internal class LiquidGlassBinder(
    private val target: View,
    private val backdrop: () -> View?,
    val drawable: LiquidGlassDrawable,
    private val preset: LiquidGlassPreset,
    private val baseColor: Int
) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
    private val at = IntArray(2)
    private val from = IntArray(2)
    private val previous = Rect()
    private var frame: Bitmap? = null
    private var pixels = IntArray(0)
    private var tmp = IntArray(0)
    private var lastTime = 0L
    private var revision = -1
    private var inkRevision = -1
    private var lightInk = true
    private val sample = IntArray(2)
    private var opaque = GlassMotion.solid(target.context)
    private val readerBar = preset == LiquidGlassPreset.READER_CAPSULE
    private var lastSampleX = Int.MIN_VALUE
    private var lastSampleY = Int.MIN_VALUE
    private val adaptiveInk = target is TextView &&
        (target.id == R.id.translationBall || target.id == R.id.tvPageIndicator)
    private var dirty = true
    private val retry: () -> Unit = { if (target.isShown) target.postInvalidateOnAnimation() }
    private val trailing = Runnable { target.invalidate() }
    private val inkDelay = if (readerBar) BarInkDelay() else null
    private val confirmInk = Runnable {
        inkDelay?.reset()
        inkRevision = -1
        target.invalidate()
    }
    private val scheduleInk: () -> Unit = { target.postDelayed(confirmInk, 160L) }
    private val cancelInk: () -> Unit = { target.removeCallbacks(confirmInk) }

    private fun resetInkDelay() {
        if (inkDelay == null) return
        cancelInk()
        inkDelay.reset()
        inkRevision = -1
    }

    fun attach() {
        drawable.setOpaque(opaque)
        drawable.setAiry(com.arkreader.comic.ArkReaderApp.instance.prefs.glassAppearance == 1)
        target.addOnAttachStateChangeListener(this)
        if (target.isAttachedToWindow) onViewAttachedToWindow(target)
    }

    fun detach() {
        target.removeOnAttachStateChangeListener(this)
        onViewDetachedFromWindow(target)
        drawable.setScene(null, 0, 0)
        drawable.updateBackdrop(null, invalidate = false)
        frame = null
    }

    override fun onViewAttachedToWindow(v: View) {
        v.viewTreeObserver.addOnPreDrawListener(this)
        markDirty()
    }

    override fun onViewDetachedFromWindow(v: View) {
        if (v.viewTreeObserver.isAlive) v.viewTreeObserver.removeOnPreDrawListener(this)
        target.removeCallbacks(trailing)
        resetInkDelay()
        drawable.stopSelection()
    }

    fun markDirty() {
        dirty = true
        target.invalidate()
    }

    private val nav = target as? com.google.android.material.navigation.NavigationBarView
    private val itemRect = Rect()

    override fun onPreDraw(): Boolean {
        if (nav != null && nav.isShown) {
            val item = if (drawable.highlightSelection) nav.findViewById<View>(nav.selectedItemId) else null
            if (item != null && item.isLaidOut && item.isShown) {
                item.getDrawingRect(itemRect)
                nav.offsetDescendantRectToMyCoords(item, itemRect)
                val pad = nav.context.px(5)
                itemRect.inset(nav.context.px(3), pad)
                val visible = itemRect.intersect(pad, pad, nav.width - pad, nav.height - pad)
                drawable.select(if (visible) itemRect else null)
            } else drawable.select(null)
        }
        val source = backdrop() ?: return true
        val scene = source as? GlassScene
        val solid = if (scene != null) !scene.sampling else GlassMotion.solid(target.context)
        if (opaque != solid) {
            opaque = solid
            resetInkDelay()
            drawable.setOpaque(opaque)
            drawable.setScene(null, 0, 0)
            drawable.updateBackdrop(null)
            inkRevision = -1
            dirty = true
        }
        if (opaque) return true
        if (!target.isShown || !source.isShown || target.width < 2 || target.height < 2) {
            if (inkRevision != -1) resetInkDelay()
            return true
        }
        drawable.syncToolbar(target, scene?.joinProgress ?: 0f)
        target.getLocationInWindow(at)
        source.getLocationInWindow(from)
        val x = at[0] - from[0]
        val y = at[1] - from[1]
        val w = target.width
        val h = target.height
        if ((adaptiveInk || readerBar) && scene != null &&
            (inkRevision != scene.revision || lastSampleX != x || lastSampleY != y)) {
            inkRevision = scene.revision
            lastSampleX = x
            lastSampleY = y
            val luminance = if (readerBar) scene.barLight(at[0], at[1], w, h, sample)
                else scene.pageLight(at[0] + w / 2, at[1] + h / 2, sample)
            val next = inkDelay?.observe(lightInk, luminance, scheduleInk, cancelInk)
                ?: GlassPolarity.lightInk(lightInk, luminance, false)
            if (next != lightInk) {
                lightInk = next
                drawable.setDarkMode(next)
                if (readerBar) drawable.onInkChange?.invoke(next)
                else (target as TextView).apply {
                    setTextColor(if (next) Color.WHITE else 0xFF151B26.toInt())
                    setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
                }
            }
        }
        if (scene != null && target.isHardwareAccelerated && drawable.canDrawLive()) {
            drawable.setScene(scene, x, y, retry)
            return true
        }
        drawable.setScene(null, 0, 0)
        val changed = previous.left != x || previous.top != y || previous.width() != w || previous.height() != h
        if (!dirty && !changed && revision == (scene?.revision ?: 0)) return true
        // Bound software work on older phones. Schedule the trailing frame even after a short fling.
        val now = SystemClock.uptimeMillis()
        if (!dirty && now - lastTime < 48) {
            target.removeCallbacks(trailing)
            target.postDelayed(trailing, 48 - (now - lastTime))
            return true
        }
        dirty = false
        previous.set(x, y, x + w, y + h)
        lastTime = now
        revision = scene?.revision ?: 0
        val scale = if (preset == LiquidGlassPreset.CLEAR_LENS) .55f else .22f
        val bw = (w * scale).toInt().coerceIn(8, 204)
        val bh = (h * scale).toInt().coerceIn(8, 128)
        val bitmap = frame?.takeIf { it.width == bw && it.height == bh }
            ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { frame = it }
        try {
            bitmap.eraseColor(baseColor)
            val canvas = Canvas(bitmap)
            canvas.scale(bw.toFloat() / w, bh.toFloat() / h)
            canvas.translate(-x.toFloat(), -y.toFloat())
            if (scene != null) scene.drawBackdrop(canvas) else source.draw(canvas)
            if (pixels.size < bw * bh) {
                pixels = IntArray(bw * bh)
                tmp = IntArray(bw * bh)
            }
            fastBoxBlur(bitmap, if (preset == LiquidGlassPreset.CLEAR_LENS) 1 else 3, pixels, tmp)
            drawable.updateBackdrop(bitmap)
        } catch (_: RuntimeException) {
            // A hardware-only bitmap cannot be replayed into a software Canvas.
            drawable.updateBackdrop(null)
        }
        return true
    }

    companion object {
        internal fun blurBitmapInPlace(bitmap: Bitmap, radius: Int) {
            val size = bitmap.width * bitmap.height
            if (size < 9 || radius < 1) return
            fastBoxBlur(bitmap, radius, IntArray(size), IntArray(size))
        }

        private fun fastBoxBlur(bitmap: Bitmap, radius: Int, pixels: IntArray, tmp: IntArray) {
            val w = bitmap.width
            val h = bitmap.height
            if (w < 3 || h < 3 || radius < 1) return
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
            val r = radius.coerceIn(1, min(w, h) / 2)
            val div = r * 2 + 1

            repeat(2) {
                for (y in 0 until h) {
                    val row = y * w
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (i in -r..r) {
                        val c = pixels[row + i.coerceIn(0, w - 1)]
                        rSum += (c shr 16) and 0xFF
                        gSum += (c shr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                    for (x in 0 until w) {
                        tmp[row + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val oldC = pixels[row + (x - r).coerceIn(0, w - 1)]
                        val newC = pixels[row + (x + r + 1).coerceIn(0, w - 1)]
                        rSum += ((newC shr 16) and 0xFF) - ((oldC shr 16) and 0xFF)
                        gSum += ((newC shr 8) and 0xFF) - ((oldC shr 8) and 0xFF)
                        bSum += (newC and 0xFF) - (oldC and 0xFF)
                    }
                }
                for (x in 0 until w) {
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (i in -r..r) {
                        val c = tmp[i.coerceIn(0, h - 1) * w + x]
                        rSum += (c shr 16) and 0xFF
                        gSum += (c shr 8) and 0xFF
                        bSum += c and 0xFF
                    }
                    for (y in 0 until h) {
                        pixels[y * w + x] = (0xFF shl 24) or ((rSum / div) shl 16) or ((gSum / div) shl 8) or (bSum / div)
                        val oldC = tmp[(y - r).coerceIn(0, h - 1) * w + x]
                        val newC = tmp[(y + r + 1).coerceIn(0, h - 1) * w + x]
                        rSum += ((newC shr 16) and 0xFF) - ((oldC shr 16) and 0xFF)
                        gSum += ((newC shr 8) and 0xFF) - ((oldC shr 8) and 0xFF)
                        bSum += (newC and 0xFF) - (oldC and 0xFF)
                    }
                }
            }
            bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }
}

internal class AmbientGlassCanvasDrawable(private val dark: Boolean) : Drawable() {
    private val paint = Paint()

    override fun onBoundsChange(bounds: Rect) {
        paint.shader = LinearGradient(0f, 0f, bounds.width().toFloat(), bounds.height().toFloat(),
            if (dark) 0xFF15181F.toInt() else 0xFFF8F9FC.toInt(),
            if (dark) 0xFF101116.toInt() else 0xFFF0F2F7.toInt(), Shader.TileMode.CLAMP)
    }
    override fun draw(canvas: Canvas) = canvas.drawRect(bounds, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Android drawable compatibility")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/** A non-refracting position indicator, independent of the lens input. */
internal class LiquidGlassScrollbarDecoration(
    private val recyclerView: RecyclerView
) : RecyclerView.ItemDecoration() {

    private val density = recyclerView.resources.displayMetrics.density
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbRect = RectF()
    private var alphaProgress = 0f
    private var fadingOut = false
    private var fadeAnim: ValueAnimator? = null

    private val hideRunnable = Runnable {
        animateAlphaTo(0f, 360L)
    }

    private val scrollListener = object : RecyclerView.OnScrollListener() {
        override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
            if (dy != 0) showThumb()
        }

        override fun onScrollStateChanged(rv: RecyclerView, newState: Int) {
            if (newState != RecyclerView.SCROLL_STATE_IDLE) {
                showThumb()
            } else {
                scheduleHide()
            }
        }
    }

    init {
        recyclerView.addOnScrollListener(scrollListener)
    }

    fun detach() {
        recyclerView.removeCallbacks(hideRunnable)
        fadeAnim?.cancel()
        recyclerView.removeOnScrollListener(scrollListener)
        recyclerView.removeItemDecoration(this)
    }

    private fun showThumb() {
        recyclerView.removeCallbacks(hideRunnable)
        if (alphaProgress < 0.99f && (fadeAnim?.isRunning != true || fadingOut)) {
            animateAlphaTo(1f, 120L)
        } else {
            recyclerView.invalidate()
        }
        scheduleHide()
    }

    private fun scheduleHide() {
        recyclerView.removeCallbacks(hideRunnable)
        recyclerView.postDelayed(hideRunnable, 1100L)
    }

    private fun animateAlphaTo(target: Float, duration: Long) {
        fadingOut = target == 0f
        fadeAnim?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            alphaProgress = target
            recyclerView.invalidate()
            return
        }
        fadeAnim = ValueAnimator.ofFloat(alphaProgress, target).apply {
            this.duration = duration
            addUpdateListener {
                alphaProgress = it.animatedValue as Float
                recyclerView.invalidate()
            }
            start()
        }
    }

    override fun onDrawOver(canvas: Canvas, parent: RecyclerView, state: RecyclerView.State) {
        if (alphaProgress <= 0.01f) return
        val range = parent.computeVerticalScrollRange()
        val extent = parent.computeVerticalScrollExtent()
        if (range <= extent || extent <= 0) return
        val offset = parent.computeVerticalScrollOffset()

        val dark = (parent.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val trackTop = parent.paddingTop + 8f * density
        val trackBottom = (parent.height - parent.paddingBottom - 8f * density).coerceAtLeast(trackTop + 48f * density)
        val trackH = trackBottom - trackTop
        val minThumbH = 38f * density
        val thumbH = max(minThumbH, trackH * (extent.toFloat() / range.toFloat())).coerceAtMost(trackH * 0.72f)
        val scrollable = (range - extent).coerceAtLeast(1)
        val ratio = (offset.toFloat() / scrollable.toFloat()).coerceIn(0f, 1f)
        val top = trackTop + ratio * (trackH - thumbH)

        val thumbW = 4f * density
        val right = parent.width - 4f * density
        thumbRect.set(right - thumbW, top, right, top + thumbH)
        thumbPaint.color = if (dark) Color.WHITE else 0xFF1A1E27.toInt()
        thumbPaint.alpha = (alphaProgress * 145).toInt()
        canvas.drawRoundRect(thumbRect, thumbW / 2f, thumbW / 2f, thumbPaint)
    }
}

internal fun RecyclerView.attachLiquidGlassScrollbar() {
    if (!com.arkreader.comic.ArkReaderApp.instance.prefs.glassMaterial) {
        isVerticalScrollBarEnabled = true
        return
    }
    val existing = getTag(R.id.tag_glass_scrollbar) as? LiquidGlassScrollbarDecoration
    if (existing != null) return
    isVerticalScrollBarEnabled = false
    val deco = LiquidGlassScrollbarDecoration(this)
    addItemDecoration(deco)
    setTag(R.id.tag_glass_scrollbar, deco)
}

internal fun View.applyLiquidGlass(
    backdropProvider: () -> View?,
    preset: LiquidGlassPreset,
    cornerRadiusDp: Float,
    forceDark: Boolean = false,
    elevationDp: Float = 6f
): LiquidGlassDrawable {
    detachLiquidGlass()
    val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val effectiveDark = forceDark || dark
    val drawable = LiquidGlassDrawable(
        density = resources.displayMetrics.density,
        preset = preset,
        cornerRadiusDp = cornerRadiusDp,
        dark = effectiveDark,
        forceDark = forceDark && preset != LiquidGlassPreset.READER_CAPSULE &&
            id != R.id.translationBall && id != R.id.tvPageIndicator
    )
    background = drawable
    elevation = elevationDp * resources.displayMetrics.density * .72f
    outlineAmbientShadowColor = 0x55182435
    outlineSpotShadowColor = 0x8A101B2A.toInt()
    val baseColor = if (effectiveDark) 0xFF0A0F1C.toInt() else 0xFFEAF1FC.toInt()
    val binder = LiquidGlassBinder(this, backdropProvider, drawable, preset, baseColor)
    setTag(R.id.tag_liquid_glass_binder, binder)
    binder.attach()
    return drawable
}

internal fun View.applyLiquidGlass(
    backdropView: View?,
    preset: LiquidGlassPreset,
    cornerRadiusDp: Float,
    forceDark: Boolean = false,
    elevationDp: Float = 6f
): LiquidGlassDrawable = applyLiquidGlass(
    backdropProvider = { backdropView },
    preset = preset,
    cornerRadiusDp = cornerRadiusDp,
    forceDark = forceDark,
    elevationDp = elevationDp
)

internal fun View.detachLiquidGlass() {
    val existing = getTag(R.id.tag_liquid_glass_binder) as? LiquidGlassBinder
    if (existing != null) {
        existing.detach()
        setTag(R.id.tag_liquid_glass_binder, null)
    }
}

internal fun View.refreshLiquidGlassBackdrop() {
    val binder = getTag(R.id.tag_liquid_glass_binder) as? LiquidGlassBinder ?: return
    binder.markDirty()
}

/** Observe the activity's gesture stream. Children keep their own click, scroll and drag handlers. */
internal class GlassTouch {
    private val bounds = Rect()
    private var active: View? = null
    private var animation: ValueAnimator? = null
    private var amount = 0f
    private var startX = 0f
    private var startY = 0f
    private var tracking = false

    fun dispatch(event: MotionEvent, vararg candidates: View?) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            clear()
            active = candidates.firstOrNull {
                it != null && it.background is LiquidGlassDrawable && it.isShown &&
                    it.getGlobalVisibleRect(bounds) && bounds.contains(event.x.toInt(), event.y.toInt())
            }
            if (active != null) {
                tracking = true
                startX = event.x
                startY = event.y
                animate(true)
            }
        }
        if (!tracking) return
        val view = active ?: return
        val glass = view.background as? LiquidGlassDrawable ?: return clear()
        if (!view.getGlobalVisibleRect(bounds)) return clear()
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> if (ValueAnimator.areAnimatorsEnabled()) {
                val range = 36f * view.resources.displayMetrics.density
                glass.setLightPosition((event.x - bounds.left) / max(1, view.width),
                    (event.y - bounds.top) / max(1, view.height))
                glass.pull((event.x - startX) / range, (event.y - startY) / range)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                tracking = false
                animate(false)
            }
        }
    }

    private fun animate(press: Boolean) {
        val view = active ?: return
        val glass = view.background as? LiquidGlassDrawable ?: return
        animation?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled()) {
            if (!press) return clear()
            glass.setLightPosition(.5f, .5f)
            glass.setPressure(.7f)
            return
        }
        // Even a tap shorter than one frame must have a local response.
        if (press) amount = .22f
        glass.setPressure(amount)
        animation = ValueAnimator.ofFloat(amount, if (press) 1f else 0f).apply {
            duration = if (press) 105L else 325L
            interpolator = if (press) GlassMotion.settle else OvershootInterpolator(1.55f)
            addUpdateListener {
                amount = it.animatedValue as Float
                glass.setPressure(amount)
                if (!press && it.currentPlayTime >= it.duration) {
                    glass.resetLightPosition()
                    active = null
                }
            }
            start()
        }
    }

    fun clear() {
        animation?.cancel()
        animation = null
        active?.let { v ->
            (v.background as? LiquidGlassDrawable)?.apply { resetLightPosition(); setPressure(0f) }
        }
        active = null
        tracking = false
        amount = 0f
    }
}
