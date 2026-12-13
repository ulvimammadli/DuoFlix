package com.blue.dualsub

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.ImageView
import android.widget.TextView

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** Design system: colors, type, and small view helpers shared by every screen. */
object Ui {
    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    val BG = 0xFF0B0B0F.toInt()
    val SURFACE = 0xFF15151B.toInt()
    val SURFACE2 = 0xFF1F1F27.toInt()
    val TEXT = 0xFFF2F2F5.toInt()
    val TEXT2 = 0xFFA3A3AE.toInt()
    val TEXT3 = 0xFF6E6E7A.toInt()
    /** Set from preferences at start-up (see App); changing it needs the screens to be rebuilt. */
    var ACCENT = 0xFFE5484D.toInt()
    val ACCENTS: List<Pair<String, Int>> = listOf(
        "Red" to 0xFFE5484D.toInt(),
        "Blue" to 0xFF3E8BFF.toInt(),
        "Green" to 0xFF2EBD85.toInt(),
        "Orange" to 0xFFF59E0B.toInt(),
        "Purple" to 0xFF9B6BFF.toInt(),
        "Pink" to 0xFFF0508C.toInt()
    )
    val FOCUS_BG = 0xFFF2F2F5.toInt()
    val ON_FOCUS = 0xFF101014.toInt()
    val GLASS = 0x33FFFFFF
    val AMBER = 0xFFE0A63B.toInt()
    val TEAL = 0xFF4FC3B5.toInt()

    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val light: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)

    fun rounded(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(color)
            cornerRadius = radius
            if (stroke > 0) setStroke(stroke, strokeColor)
        }

    fun clipRounded(v: View, radius: Float) {
        v.clipToOutline = true
        v.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }
    }

    fun label(ctx: Context, text: String, sp: Float, color: Int = TEXT, face: Typeface = regular): TextView =
        TextView(ctx).apply {
            this.text = text
            textSize = sp
            setTextColor(color)
            typeface = face
            includeFontPadding = false
        }

    fun icon(ctx: Context, res: Int, tint: Int): ImageView =
        ImageView(ctx).apply {
            setImageResource(res)
            setColorFilter(tint)
        }

    /** Smooth "emphasized decelerate" curve used by all transitions. */
    val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)
    val EASE_IN = PathInterpolator(0.4f, 0f, 1f, 1f)
    private val argb = ArgbEvaluator()
    private val pop = OvershootInterpolator(1.6f)

    fun blend(from: Int, to: Int, f: Float): Int = argb.evaluate(f.coerceIn(0f, 1f), from, to) as Int

    /** Drives a 0..1 "focus amount" with an eased animation; components blend colors/alpha from it. */
    class FocusFx(private val onFrac: (Float) -> Unit) {
        private var f = 0f
        private var anim: ValueAnimator? = null

        fun to(focused: Boolean) {
            val t = if (focused) 1f else 0f
            anim?.cancel()
            anim = ValueAnimator.ofFloat(f, t).apply {
                duration = if (focused) 180 else 220
                interpolator = EASE
                addUpdateListener {
                    f = it.animatedValue as Float
                    onFrac(f)
                }
                start()
            }
        }

        /** Jump to a state without animating. */
        fun snap(focused: Boolean) {
            anim?.cancel()
            f = if (focused) 1f else 0f
            onFrac(f)
        }
    }

    /**
     * Lets scaled-up views draw past their parents' edges: clears clipping on the ancestors
     * (up to the first scrolling container, which has to clip).
     */
    fun unclip(v: View) {
        var p = v.parent
        while (p is ViewGroup) {
            if (p is ScrollView || p is HorizontalScrollView || p.javaClass.name.contains("RecyclerView")) {
                p.clipChildren = false
                p.clipToPadding = false
                break
            }
            p.clipChildren = false
            p.clipToPadding = false
            p = p.parent
        }
    }

    /** Spring-like scale-up with z-lift on focus, a small press dip on OK, and no clipping at the edges. */
    fun scaleOnFocus(v: View, scale: Float = 1.06f, onChange: ((Boolean) -> Unit)? = null) {
        v.isFocusable = true
        v.setOnFocusChangeListener { view, has ->
            if (has) unclip(view)
            view.animate()
                .setStartDelay(0)
                .scaleX(if (has) scale else 1f)
                .scaleY(if (has) scale else 1f)
                .translationZ(if (has) 24f else 0f)
                .setDuration(if (has) 260 else 180)
                .setInterpolator(if (has && scale > 1.001f) pop else EASE)
                .start()
            onChange?.invoke(has)
        }
        if (scale > 1.001f) pressDip(v, scale)
    }

    /** A small "dip" when OK is pressed. It only shrinks the view, so it can never be clipped. */
    fun pressDip(v: View, restScale: Float = 1f) {
        v.setOnKeyListener { view, keyCode, event ->
            if (keyCode == android.view.KeyEvent.KEYCODE_DPAD_CENTER || keyCode == android.view.KeyEvent.KEYCODE_ENTER) {
                val base = if (view.isFocused) restScale else 1f
                if (event.action == android.view.KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    view.animate().setStartDelay(0).scaleX(base * 0.95f).scaleY(base * 0.95f).setDuration(90).setInterpolator(EASE).start()
                } else if (event.action == android.view.KeyEvent.ACTION_UP) {
                    view.animate().setStartDelay(0).scaleX(base).scaleY(base).setDuration(200).setInterpolator(pop).start()
                }
            }
            false
        }
    }

    /** Rounded button. Primary = accent fill; secondary = glass. Focus = fills to white, text turns dark. */
    fun pill(ctx: Context, text: String, primary: Boolean, sp: Float = 17f): TextView {
        val r = ctx.dp(40).toFloat()
        val grow = ctx.dp(6)
        val t = label(ctx, text, sp, TEXT, medium)
        t.gravity = Gravity.CENTER
        // the extra padding is room for the fill to grow into, so the focused button is never cut off
        t.setPadding(
            ctx.dp((sp * 1.6f).toInt()) + grow, ctx.dp((sp * 0.75f).toInt()) + grow,
            ctx.dp((sp * 1.6f).toInt()) + grow, ctx.dp((sp * 0.75f).toInt()) + grow
        )
        val idle = if (primary) ACCENT else GLASS
        val bg = GrowFill(r + grow, false, grow.toFloat())
        bg.color = idle
        t.background = bg
        t.isClickable = true
        val fx = FocusFx { f ->
            bg.grow = f
            bg.color = blend(idle, FOCUS_BG, f)
            t.setTextColor(blend(TEXT, ON_FOCUS, f))
        }
        scaleOnFocus(t, 1.0f) { f -> fx.to(f) }
        pressDip(t)
        return t
    }
}

object Fmt {
    fun time(ms: Long): String {
        val s = ms / 1000
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(java.util.Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(java.util.Locale.US, "%d:%02d", m, sec)
    }

    fun size(b: Long): String = when {
        b >= (1L shl 30) -> String.format(java.util.Locale.US, "%.1f GB", b / 1073741824.0)
        b >= (1L shl 20) -> String.format(java.util.Locale.US, "%.0f MB", b / 1048576.0)
        else -> String.format(java.util.Locale.US, "%d KB", b / 1024)
    }

    fun date(ms: Long): String =
        java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.getDefault()).format(java.util.Date(ms))

    fun pretty(name: String): String =
        name.substringBeforeLast('.').replace('.', ' ').replace('_', ' ').trim()
}

/** A text tab: shows a soft "selected" fill, and animates to a solid white fill while focused. */
class Chip(private val tv: TextView, radius: Float) {
    private val selD = Ui.rounded(0x33FFFFFF, radius)
    private val focD = Ui.rounded(Ui.FOCUS_BG, radius)
    var selected = false
    var selectedText = Ui.TEXT
    var idleText = Ui.TEXT2
    private var frac = 0f
    private val fx = Ui.FocusFx { frac = it; apply() }

    init {
        tv.background = android.graphics.drawable.LayerDrawable(arrayOf(selD, focD))
        apply()
    }

    fun focus(f: Boolean) = fx.to(f)

    fun update() = apply()

    private fun apply() {
        selD.alpha = if (selected) 255 else 0
        focD.alpha = (255 * frac).toInt()
        tv.setTextColor(Ui.blend(if (selected) selectedText else idleText, Ui.ON_FOCUS, frac))
    }
}

/**
 * A rounded or oval fill that "grows" from slightly inset to the full size of the view.
 * Because the growth stays inside the view's own bounds, nothing around it can clip it.
 */
class GrowFill(private val radius: Float, private val oval: Boolean, private val maxInset: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    var color: Int = 0
        set(v) { field = v; invalidateSelf() }

    /** 0 = resting size, 1 = fully grown. */
    var grow: Float = 0f
        set(v) { field = v; invalidateSelf() }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val inset = maxInset * (1f - grow.coerceIn(0f, 1f))
        rect.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
        paint.color = color
        if (oval) canvas.drawOval(rect, paint) else canvas.drawRoundRect(rect, radius, radius, paint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
