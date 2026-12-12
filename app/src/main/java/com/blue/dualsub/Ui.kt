package com.blue.dualsub

import android.content.Context
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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

    /** Scale-up + z-lift focus effect. */
    fun scaleOnFocus(v: View, scale: Float = 1.06f, onChange: ((Boolean) -> Unit)? = null) {
        v.isFocusable = true
        v.setOnFocusChangeListener { view, has ->
            view.animate()
                .scaleX(if (has) scale else 1f)
                .scaleY(if (has) scale else 1f)
                .translationZ(if (has) 20f else 0f)
                .setDuration(130)
                .start()
            onChange?.invoke(has)
        }
    }

    /** Rounded button. Primary = accent fill; secondary = glass. Focus = white fill, dark text. */
    fun pill(ctx: Context, text: String, primary: Boolean, sp: Float = 17f): TextView {
        val r = ctx.dp(40).toFloat()
        val t = label(ctx, text, sp, TEXT, medium)
        t.gravity = Gravity.CENTER
        t.setPadding(ctx.dp((sp * 1.6f).toInt()), ctx.dp((sp * 0.75f).toInt()), ctx.dp((sp * 1.6f).toInt()), ctx.dp((sp * 0.75f).toInt()))
        val idle = rounded(if (primary) ACCENT else GLASS, r)
        val focused = rounded(FOCUS_BG, r)
        t.background = idle
        t.isClickable = true
        scaleOnFocus(t, 1.05f) { f ->
            t.background = if (f) focused else idle
            t.setTextColor(if (f) ON_FOCUS else TEXT)
        }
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
