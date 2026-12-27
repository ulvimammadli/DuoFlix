package com.blue.dualsub

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Round icon button with an optional caption, used in the player control bar. */
class CtlButton(
    ctx: Context,
    iconRes: Int,
    label: String,
    big: Boolean = false,
    badge: String? = null
) : LinearLayout(ctx) {

    private val icon: ImageView
    private val labelTv: TextView
    private val circle = FrameLayout(ctx)
    private val growPx = ctx.dp(7)
    private val fill = GrowFill(0f, true, growPx.toFloat()).apply { color = 0x26FFFFFF }
    private val badgeTv: TextView?

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        isFocusable = true
        isClickable = true
        clipChildren = false

        val d = ctx.dp(if (big) 70 else 58)
        val iconSize = ctx.dp(if (big) 38 else 30)
        circle.background = fill
        icon = Ui.icon(ctx, iconRes, Color.WHITE)
        circle.addView(icon, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
        if (badge != null) {
            badgeTv = Ui.label(ctx, badge, 10.5f, Color.WHITE, Ui.medium)
            badgeTv.gravity = Gravity.CENTER
            circle.addView(badgeTv, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER).apply { topMargin = ctx.dp(3) })
        } else {
            badgeTv = null
        }
        addView(circle, LayoutParams(d + 2 * growPx, d + 2 * growPx))

        labelTv = Ui.label(ctx, label, 13f, Ui.TEXT2, Ui.medium)
        labelTv.gravity = Gravity.CENTER
        labelTv.maxLines = 1
        labelTv.setPadding(0, ctx.dp(8), 0, 0)
        addView(labelTv, LayoutParams(Ui.WRAP, Ui.WRAP))
        setLabel(label)

        val fx = Ui.FocusFx { f ->
            fill.grow = f
            fill.color = Ui.blend(0x26FFFFFF, Ui.FOCUS_BG, f)
            icon.scaleX = 1f + 0.1f * f
            icon.scaleY = 1f + 0.1f * f
            val c = Ui.blend(Color.WHITE, Ui.ON_FOCUS, f)
            icon.setColorFilter(c)
            badgeTv?.setTextColor(c)
            labelTv.setTextColor(Ui.blend(Ui.TEXT2, Ui.TEXT, f))
        }
        Ui.scaleOnFocus(this, 1.0f) { f -> fx.to(f) }
        Ui.pressDip(this)
    }

    fun setIcon(res: Int) = icon.setImageResource(res)

    fun setBadge(s: String) {
        badgeTv?.text = s
    }

    fun setLabel(s: String) {
        labelTv.text = s
        // an empty label still takes its height, so all circles in the bar line up
        labelTv.visibility = if (s.isEmpty()) View.INVISIBLE else View.VISIBLE
        labelTv.layoutParams = labelTv.layoutParams.apply { width = if (s.isEmpty()) Ui.WRAP else context.dp(80) }
    }
}

/** Focusable seek bar. Left/Right scrub (accelerating while held), OK toggles play/pause. */
class SeekBarView(ctx: Context) : View(ctx) {
    var onScrub: ((Long) -> Unit)? = null
    var onToggle: (() -> Unit)? = null
    var baseStep = 10_000L

    private var position = 0L
    private var duration = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    init {
        isFocusable = true
        isClickable = true
    }

    fun set(pos: Long, dur: Long) {
        if (pos != position || dur != duration) {
            position = pos
            duration = dur
            invalidate()
        }
    }

    override fun onFocusChanged(gainFocus: Boolean, direction: Int, previouslyFocusedRect: Rect?) {
        super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
        invalidate()
    }

    private fun step(rep: Int): Long = when {
        rep < 3 -> baseStep
        rep < 8 -> baseStep * 3
        else -> baseStep * 6
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { onScrub?.invoke(-step(event.repeatCount)); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { onScrub?.invoke(step(event.repeatCount)); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) onToggle?.invoke()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onDraw(canvas: Canvas) {
        val focused = isFocused
        val th = context.dp(if (focused) 8 else 5).toFloat()
        val pad = context.dp(10).toFloat()
        val cy = height / 2f
        val l = pad
        val r = width - pad
        rect.set(l, cy - th / 2, r, cy + th / 2)
        paint.color = 0x59FFFFFF
        canvas.drawRoundRect(rect, th / 2, th / 2, paint)
        val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
        rect.set(l, cy - th / 2, l + (r - l) * frac, cy + th / 2)
        paint.color = Ui.ACCENT
        canvas.drawRoundRect(rect, th / 2, th / 2, paint)
        if (focused) {
            paint.color = Color.WHITE
            canvas.drawCircle(l + (r - l) * frac, cy, context.dp(10).toFloat(), paint)
        }
    }
}

/** Right-hand slide-in panel (speed, audio, and later the dual-subtitle settings). */
class SidePanel(ctx: Context) : FrameLayout(ctx) {
    private var panelW = ctx.dp(440)
    private val card = LinearLayout(ctx)
    private val titleTv = Ui.label(ctx, "", 26f, Ui.TEXT, Ui.medium)
    private val body = ScrollView(ctx)
    private var closing = false
    var onClosed: (() -> Unit)? = null
    var backHandler: (() -> Boolean)? = null

    val isOpen: Boolean get() = visibility == View.VISIBLE && !closing

    init {
        visibility = View.GONE
        setBackgroundColor(0x80000000.toInt())
        isClickable = true // swallow touches
        card.orientation = LinearLayout.VERTICAL
        val r = ctx.dp(20).toFloat()
        card.background = GradientDrawable().apply {
            setColor(0xF2121218.toInt())
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
        }
        card.setPadding(ctx.dp(32), ctx.dp(28), ctx.dp(24), ctx.dp(16))
        card.addView(titleTv, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP).apply { bottomMargin = ctx.dp(18) })
        body.isVerticalScrollBarEnabled = false
        body.clipChildren = false
        card.addView(body, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        addView(card, LayoutParams(panelW, Ui.MATCH, Gravity.END))
    }

    /** Back inside the panel first goes to the previous level (if any), then closes it. */
    fun back() {
        if (backHandler?.invoke() == true) return
        hide()
    }

    fun show(title: String, content: View, focus: View?, widthDp: Int = 440, scrim: Int = 0x80000000.toInt()) {
        panelW = context.dp(widthDp)
        card.layoutParams = LayoutParams(panelW, Ui.MATCH, Gravity.END)
        setBackgroundColor(scrim)
        backHandler = null
        titleTv.text = title
        titleTv.visibility = if (title.isEmpty()) View.GONE else View.VISIBLE
        body.removeAllViews()
        body.addView(content, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        closing = false
        animate().cancel()
        card.animate().cancel()
        alpha = 0f
        card.translationX = panelW.toFloat()
        visibility = View.VISIBLE
        animate().alpha(1f).setStartDelay(0).setDuration(260).setInterpolator(Ui.EASE).start()
        card.animate().translationX(0f).setStartDelay(0).setDuration(340).setInterpolator(Ui.EASE).start()
        post { focus?.requestFocus() }
    }

    fun hide() {
        if (!isOpen) return
        closing = true
        card.animate().translationX(panelW.toFloat()).setStartDelay(0).setDuration(240).setInterpolator(Ui.EASE_IN).start()
        animate().alpha(0f).setStartDelay(0).setDuration(240).setInterpolator(Ui.EASE_IN).withEndAction {
            if (closing) {
                visibility = View.GONE
                closing = false
                onClosed?.invoke()
            }
        }.start()
    }
}

/** Single-choice list rows for a [SidePanel]. Returns the content view and the row to focus first. */
fun choiceRows(ctx: Context, labels: List<String>, selected: Int, onPick: (Int) -> Unit): Pair<View, View?> {
    val col = LinearLayout(ctx)
    col.orientation = LinearLayout.VERTICAL
    col.clipChildren = false
    var focusRow: View? = null
    val r = ctx.dp(12).toFloat()
    for ((i, text) in labels.withIndex()) {
        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(ctx.dp(20), 0, ctx.dp(20), 0)
        row.isClickable = true
        val t = Ui.label(ctx, text, 20f, Ui.TEXT, Ui.medium)
        t.maxLines = 1
        t.ellipsize = android.text.TextUtils.TruncateAt.END
        row.addView(t, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val check = Ui.icon(ctx, R.drawable.ic_check, Ui.TEXT)
        check.visibility = if (i == selected) View.VISIBLE else View.INVISIBLE
        row.addView(check, LinearLayout.LayoutParams(ctx.dp(26), ctx.dp(26)))
        val bg = Ui.rounded(Ui.FOCUS_BG, r)
        bg.alpha = 0
        row.background = bg
        val idleText = if (i == selected) Ui.TEXT else Ui.TEXT2
        val fx = Ui.FocusFx { f ->
            bg.alpha = (255 * f).toInt()
            t.setTextColor(Ui.blend(idleText, Ui.ON_FOCUS, f))
            check.setColorFilter(Ui.blend(Ui.TEXT, Ui.ON_FOCUS, f))
        }
        Ui.scaleOnFocus(row, 1.0f) { f -> fx.to(f) }
        t.setTextColor(if (i == selected) Ui.TEXT else Ui.TEXT2)
        row.setOnClickListener { onPick(i) }
        col.addView(row, LinearLayout.LayoutParams(Ui.MATCH, ctx.dp(60)).apply { bottomMargin = ctx.dp(4) })
        if (i == selected || (focusRow == null && selected < 0)) focusRow = row
    }
    if (focusRow == null && col.childCount > 0) focusRow = col.getChildAt(0)
    return Pair(col, focusRow)
}
