package com.arkreader.comic.ui

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.content.res.Configuration
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.transition.TransitionValues
import android.transition.Visibility
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.PopupWindow
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.doOnPreDraw
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.arkreader.comic.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Keep AlertDialog's native button, multi-choice, IME and cancel semantics.
 * Decorating create() also covers builders that configure listeners after show().
 */
internal class KomaDialogBuilder(context: Context, private val anchor: View? = null) :
    MaterialAlertDialogBuilder(context) {
    override fun create(): AlertDialog {
        if (!GlassMotion.enabled) return super.create()
        val blur = Build.VERSION.SDK_INT >= 31 && !GlassMotion.solid(context) &&
            context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true
        setBackground(GlassMotion.plate(context, 28, blur))
        val dialog = super.create()
        val window = dialog.window ?: return dialog
        window.setDimAmount(if (blur) .30f else .39f)
        if (Build.VERSION.SDK_INT >= 31 && blur) window.setBackgroundBlurRadius(context.px(22))
        window.setWindowAnimations(if (GlassMotion.moving) android.R.style.Animation_Dialog else 0)
        val decor = window.decorView
        decor.doOnPreDraw {
            if (decor.isAttachedToWindow) {
                // The platform owns window dismissal. The content settles toward its source.
                val origin = anchor?.takeIf { it.isAttachedToWindow }?.screenRect()
                val frame = decor.screenRect()
                val x = origin?.let { ((it.exactCenterX() - frame.left) / frame.width().coerceAtLeast(1)).coerceIn(.08f, .92f) }
                val y = origin?.let { ((it.exactCenterY() - frame.top) / frame.height().coerceAtLeast(1)).coerceIn(.08f, .92f) }
                val body = decor.findViewById<View>(android.R.id.content) ?: decor
                GlassMotion.reveal(body, scale = .925f, rise = if ((y ?: .5f) < .5f) -9 else 9,
                    pivotX = x ?: .5f, pivotY = y ?: .5f)
                for (which in intArrayOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL)) {
                    dialog.getButton(which)?.let { button ->
                        button.minHeight = context.px(48)
                        GlassMotion.press(button)
                    }
                }
                dialog.listView?.apply {
                    divider = null
                    selector = selection(context)
                    setPadding(context.px(10), paddingTop, context.px(10), paddingBottom)
                }
            }
        }
        return dialog
    }
}

private fun View.screenRect(): Rect {
    val p = IntArray(2)
    getLocationOnScreen(p)
    return Rect(p[0], p[1], p[0] + width, p[1] + height)
}

// PopupWindow and its anchor use different window coordinates. Read only the content
// scene, once at opening. Never snapshot the application window or a login field.
private fun menuSurface(anchor: View, list: ListView) {
    if (GlassMotion.solid(anchor.context) || !anchor.isShown || !list.isShown) return
    val root = anchor.rootView
    val scene = root.findViewById<GlassScene>(R.id.libraryScene)
        ?: root.findViewById<GlassScene>(R.id.readerScene) ?: return
    if (!scene.sampling || !scene.isShown || list.width < 2 || list.height < 2) return
    val area = list.screenRect()
    val origin = scene.screenRect()
    val w = (area.width() / 4).coerceIn(8, 170)
    val h = (area.height() / 4).coerceIn(8, 220)
    try {
        val slice = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(slice)
        canvas.scale(w.toFloat() / area.width(), h.toFloat() / area.height())
        canvas.translate((origin.left - area.left).toFloat(), (origin.top - area.top).toFloat())
        if (!scene.drawBackdrop(canvas)) return
        LiquidGlassBinder.blurBitmapInPlace(slice, 6)
        val night = anchor.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val glass = LiquidGlassDrawable(anchor.resources.displayMetrics.density,
            LiquidGlassPreset.READER_DRAWER, 23f, night)
        glass.setAiry(com.arkreader.comic.ArkReaderApp.instance.prefs.glassAppearance == 1)
        glass.updateBackdrop(slice, false)
        list.background = glass
        list.clipToOutline = true
    } catch (_: RuntimeException) {
        // Hardware-only source, or a scene already leaving. Keep the opaque plate.
    }
}

private fun selection(context: Context) = GradientDrawable().apply {
    cornerRadius = context.px(13).toFloat()
    setColor(0x304789EC)
}

/** Project the anchor center into the final popup, including a flip above the anchor. */
private class MenuReveal(private val anchor: Rect) : Visibility() {
    private fun transition(view: View, entering: Boolean): Animator {
        val frame = view.screenRect()
        view.pivotX = (anchor.exactCenterX() - frame.left).coerceIn(0f, view.width.toFloat())
        view.pivotY = (anchor.exactCenterY() - frame.top).coerceIn(0f, view.height.toFloat())
        fun range(a: Float, b: Float) = if (entering) floatArrayOf(a, b) else floatArrayOf(b, a)
        return ObjectAnimator.ofPropertyValuesHolder(view,
            PropertyValuesHolder.ofFloat(View.SCALE_X, *range(if (entering) .76f else .9f, 1f)),
            PropertyValuesHolder.ofFloat(View.SCALE_Y, *range(if (entering) .64f else .9f, 1f)),
            PropertyValuesHolder.ofFloat(View.ALPHA, *range(0f, 1f))).apply {
            duration = if (entering) 235 else 115
            interpolator = if (entering) GlassMotion.spring else GlassMotion.settle
        }
    }

    override fun onAppear(root: ViewGroup, view: View, start: TransitionValues?, end: TransitionValues?) =
        transition(view, true)
    override fun onDisappear(root: ViewGroup, view: View, start: TransitionValues?, end: TransitionValues?) =
        transition(view, false)
}

internal fun showActionMenu(anchor: View, labels: List<String>, title: String? = null, choose: (Int) -> Unit) {
    if (!anchor.isAttachedToWindow || labels.isEmpty()) return
    val existing = anchor.getTag(R.id.tag_action_popup) as? PopupWindow
    if (existing?.isShowing == true) return
    val context = anchor.context
    if (!GlassMotion.enabled) {
        if (title != null) {
            KomaDialogBuilder(context).setTitle(title).setItems(labels.toTypedArray()) { _, i -> choose(i) }.show()
        } else {
            val menu = PopupMenu(context, anchor)
            labels.forEachIndexed { i, label -> menu.menu.add(0, i, i, label) }
            menu.setOnMenuItemClickListener { choose(it.itemId); true }
            menu.show()
        }
        return
    }
    val frame = Rect().also(anchor::getWindowVisibleDisplayFrame)
    val gap = context.px(6)
    val inset = context.px(7)
    val width = minOf(context.px(242), frame.width() - 2 * gap).coerceAtLeast(1)
    val list = ListView(context).apply {
        divider = null
        background = GlassMotion.plate(context, 23, false)
        selector = selection(context)
        setPadding(inset, inset, inset, inset)
        clipToPadding = true
        isVerticalScrollBarEnabled = true
        contentDescription = title ?: anchor.contentDescription
    }
    if (title != null) {
        list.addHeaderView(TextView(context).apply {
            text = title
            textSize = 13f
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setTextColor(context.getColor(R.color.text_secondary))
            setPadding(context.px(15), context.px(9), context.px(15), context.px(9))
        }, null, false)
    }
    list.adapter = object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, labels) {
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val text = convertView as? TextView ?: TextView(context).apply {
                setTextColor(context.getColor(R.color.text_primary))
                gravity = Gravity.CENTER_VERTICAL
                textSize = 15f
                minHeight = context.px(48)
                setPadding(context.px(15), gap, context.px(15), gap)
                GlassMotion.press(this, .976f)
            }
            text.text = getItem(position)
            return text
        }
    }
    val popup = PopupWindow(list, width, ViewGroup.LayoutParams.WRAP_CONTENT, true).apply {
        setBackgroundDrawable(GradientDrawable().apply { setColor(Color.TRANSPARENT); cornerRadius = context.px(23).toFloat() })
        elevation = context.px(14).toFloat()
        isOutsideTouchable = true
        isClippingEnabled = true
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        animationStyle = 0
        enterTransition = if (GlassMotion.moving) MenuReveal(anchor.screenRect()) else null
        exitTransition = if (GlassMotion.moving) MenuReveal(anchor.screenRect()) else null
    }
    val height = (frame.height() - 2 * gap).coerceAtLeast(context.px(48))
    list.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.AT_MOST))
    popup.height = minOf(height, list.measuredHeight)
    val owner = anchor.findViewTreeLifecycleOwner()
    val guard = object : DefaultLifecycleObserver, View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) = popup.dismiss()
        override fun onStop(owner: LifecycleOwner) = popup.dismiss()
    }
    var committed = false
    list.setOnItemClickListener { _, _, position, _ ->
        val index = position - list.headerViewsCount
        if (!committed && popup.isShowing && index in labels.indices) {
            committed = true
            popup.dismiss()
            choose(index)
        }
    }
    list.setOnKeyListener { _, code, event ->
        if (code != KeyEvent.KEYCODE_ESCAPE) false
        else {
            if (event.action == KeyEvent.ACTION_UP) popup.dismiss()
            true
        }
    }
    popup.setOnDismissListener {
        if (anchor.getTag(R.id.tag_action_popup) === popup) anchor.setTag(R.id.tag_action_popup, null)
        anchor.removeOnAttachStateChangeListener(guard)
        owner?.lifecycle?.removeObserver(guard)
    }
    list.doOnPreDraw { menuSurface(anchor, list) }
    val bounds = anchor.screenRect()
    val available = maxOf(frame.bottom - bounds.bottom, bounds.top - frame.top) - gap
    if (popup.height <= available) {
        popup.showAsDropDown(anchor, 0, gap, Gravity.END)
    } else {
        // A tall cover may leave almost no room above or below it in landscape.
        val left = when {
            bounds.right + gap + width <= frame.right -> bounds.right + gap
            bounds.left - gap - width >= frame.left -> bounds.left - gap - width
            else -> frame.centerX() - width / 2
        }
        val top = (bounds.centerY() - popup.height / 2).coerceIn(frame.top + gap,
            maxOf(frame.top + gap, frame.bottom - gap - popup.height))
        val pos = IntArray(2)
        anchor.getLocationInWindow(pos)
        popup.showAtLocation(anchor, Gravity.NO_GRAVITY, left - bounds.left + pos[0], top - bounds.top + pos[1])
    }
    anchor.setTag(R.id.tag_action_popup, popup)
    anchor.addOnAttachStateChangeListener(guard)
    owner?.lifecycle?.addObserver(guard)
    list.requestFocus()
}
