package com.blue.dualsub

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.Locale

/** What the subtitle panel needs from the player. */
interface SubHost {
    val prefs: Prefs
    fun trackName(i: Int): String
    fun offset(i: Int): Long
    fun setOffset(i: Int, ms: Long)
    fun subtitleFiles(): List<File>
    fun setTrackFile(i: Int, f: File?)
    fun alignStatus(): String
    fun setAutoSync(on: Boolean)
    fun swapTracks()
    fun resetStyle()
    /** Style, position or sync setting changed: redraw the live preview. */
    fun changed()
}

/** A settings row: label on the left, value with arrows on the right. Left/Right change it, OK activates. */
class StepRow(
    ctx: Context,
    label: String,
    private val arrows: Boolean = true,
    valueMaxDp: Int = 190,
    chevron: Boolean = false
) : LinearLayout(ctx) {
    var onStep: ((dir: Int, repeat: Int) -> Unit)? = null
    var onOk: (() -> Unit)? = null

    private val labelTv = Ui.label(ctx, label, 18f, Ui.TEXT, Ui.medium)
    private val valueTv = Ui.label(ctx, "", 18f, Ui.TEXT2, Ui.medium)
    private val dot = View(ctx)
    private val left = Ui.label(ctx, "‹", 26f, Ui.TEXT3, Ui.medium)
    private val right = Ui.label(ctx, "›", 26f, Ui.TEXT3, Ui.medium)
    private val chev = Ui.label(ctx, "›", 26f, Ui.TEXT3, Ui.medium)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dp(18), 0, ctx.dp(14), 0)
        isClickable = true
        labelTv.maxLines = 1
        addView(labelTv, LayoutParams(0, Ui.WRAP, 1f))
        dot.visibility = View.GONE
        addView(dot, LayoutParams(ctx.dp(14), ctx.dp(14)).apply { rightMargin = ctx.dp(8) })
        valueTv.maxLines = 1
        valueTv.ellipsize = TextUtils.TruncateAt.MIDDLE
        valueTv.maxWidth = ctx.dp(valueMaxDp)
        if (arrows) addView(left, LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = ctx.dp(10) })
        addView(valueTv, LayoutParams(Ui.WRAP, Ui.WRAP))
        if (arrows) addView(right, LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = ctx.dp(10) })
        if (chevron) addView(chev, LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = ctx.dp(12) })

        val bg = Ui.rounded(Ui.FOCUS_BG, ctx.dp(12).toFloat())
        Ui.scaleOnFocus(this, 1.0f) { f ->
            background = if (f) bg else null
            labelTv.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT)
            valueTv.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT2)
            left.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT3)
            right.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT3)
            chev.setTextColor(if (f) Ui.ON_FOCUS else Ui.TEXT3)
        }
    }

    fun setValue(s: String, dotColor: Int? = null) {
        valueTv.text = s
        if (dotColor != null) {
            dot.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(dotColor) }
            dot.visibility = View.VISIBLE
        } else {
            dot.visibility = View.GONE
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (arrows) { onStep?.invoke(-1, event.repeatCount); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (arrows) { onStep?.invoke(1, event.repeatCount); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (event.repeatCount == 0) onOk?.invoke()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }
}

/**
 * Netflix-style subtitle panel: Primary / Secondary / Sync tabs.
 * Every change is applied immediately, so the preview behind the panel updates live.
 */
class SubtitlePanelUi(private val ctx: Context, private val host: SubHost) {
    val root = LinearLayout(ctx)

    private val tabViews = ArrayList<TextView>()
    private val rows = LinearLayout(ctx)
    private var tab = 0
    private var chooserFor = -1
    private var focusedTab = -1
    private var statusTv: TextView? = null

    init {
        root.orientation = LinearLayout.VERTICAL
        root.clipChildren = false
        rows.orientation = LinearLayout.VERTICAL
        rows.clipChildren = false

        val tabRow = LinearLayout(ctx)
        tabRow.orientation = LinearLayout.HORIZONTAL
        tabRow.setPadding(0, 0, 0, ctx.dp(14))
        val names = listOf("Primary", "Secondary", "Sync")
        for ((i, n) in names.withIndex()) {
            val t = Ui.label(ctx, n, 17f, Ui.TEXT2, Ui.medium)
            t.id = View.generateViewId()
            t.gravity = Gravity.CENTER
            t.setPadding(ctx.dp(18), ctx.dp(10), ctx.dp(18), ctx.dp(10))
            t.isFocusable = true
            t.isClickable = true
            t.setOnFocusChangeListener { _, f ->
                focusedTab = if (f) i else if (focusedTab == i) -1 else focusedTab
                if (f && tab != i) select(i) else styleTabs()
            }
            tabViews.add(t)
            tabRow.addView(t, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = ctx.dp(8) })
        }
        root.addView(tabRow)
        root.addView(rows, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        rebuild()
    }

    /** The row to focus when the panel opens. */
    fun firstFocus(): View? = rows.getChildAt(0)

    fun refresh() = rebuild()

    /** Updates the alignment status text without rebuilding (keeps focus where it is). */
    fun updateStatus() {
        statusTv?.text = host.alignStatus()
    }

    /** Handles Back inside the panel; returns true when it only went up one level. */
    fun back(): Boolean {
        if (chooserFor >= 0) {
            val i = chooserFor
            chooserFor = -1
            rebuild()
            rows.getChildAt(1)?.requestFocus()
            return true
        }
        return false
    }

    private fun select(i: Int) {
        tab = i
        chooserFor = -1
        rebuild()
    }

    private fun styleTabs() {
        val trackColors = listOf(COLORS[host.prefs.color(0)].second, COLORS[host.prefs.color(1)].second, Ui.TEXT)
        for ((i, t) in tabViews.withIndex()) {
            val focused = focusedTab == i
            val selected = tab == i
            t.background = when {
                focused -> Ui.rounded(Ui.FOCUS_BG, ctx.dp(30).toFloat())
                selected -> Ui.rounded(0x33FFFFFF, ctx.dp(30).toFloat())
                else -> null
            }
            t.setTextColor(
                when {
                    focused -> Ui.ON_FOCUS
                    selected -> trackColors[i]
                    else -> Ui.TEXT2
                }
            )
        }
    }

    private fun rebuild() {
        rows.removeAllViews()
        statusTv = null
        when {
            chooserFor >= 0 -> buildChooser(chooserFor)
            tab < 2 -> buildTrack(tab)
            else -> buildSync()
        }
        styleTabs()
        val first = rows.getChildAt(0)
        if (first != null && first.isFocusable) {
            first.id = View.generateViewId()
            first.nextFocusUpId = tabViews[tab].id
            tabViews[tab].nextFocusDownId = first.id
        }
    }

    private fun add(v: View) {
        rows.addView(v, LinearLayout.LayoutParams(Ui.MATCH, ctx.dp(56)).apply { bottomMargin = ctx.dp(4) })
    }

    private fun row(
        label: String,
        value: () -> String,
        dotColor: (() -> Int)? = null,
        arrows: Boolean = true,
        onStep: ((Int, Int) -> Unit)? = null,
        onOk: (() -> Unit)? = null
    ): StepRow {
        val r = StepRow(ctx, label, arrows)
        fun refreshValue() = r.setValue(value(), dotColor?.invoke())
        refreshValue()
        r.onStep = onStep?.let { step -> { d: Int, rep: Int -> step(d, rep); refreshValue(); host.changed(); styleTabs() } }
        r.onOk = onOk?.let { ok -> { ok(); refreshValue(); host.changed(); styleTabs() } }
        add(r)
        return r
    }

    private fun buildTrack(i: Int) {
        val p = host.prefs
        fun toggleEnabled() = p.setEnabled(i, !p.enabled(i))
        row("Show subtitle", { if (p.enabled(i)) "On" else "Off" },
            onStep = { _, _ -> toggleEnabled() }, onOk = { toggleEnabled() })

        row("File", { host.trackName(i).ifEmpty { "None" } }, arrows = false,
            onOk = { chooserFor = i; rebuild(); rows.getChildAt(0)?.requestFocus() })

        row("Font size", { "${p.size(i)}" }, onStep = { d, _ ->
            val idx = SIZES.indexOf(p.size(i)).let { if (it < 0) 3 else it }
            p.setSize(i, SIZES[(idx + d).coerceIn(0, SIZES.size - 1)])
        })

        row("Font color", { COLORS[p.color(i)].first }, dotColor = { COLORS[p.color(i)].second }, onStep = { d, _ ->
            p.setColor(i, (p.color(i) + d + COLORS.size) % COLORS.size)
        })

        row("Background", { "${p.bg(i)}%" }, onStep = { d, _ ->
            p.setBg(i, (p.bg(i) + d * 10).coerceIn(0, 100))
        })

        row("Vertical position", {
            when (val y = p.ypos(i)) {
                0 -> "Top"
                100 -> "Bottom"
                else -> "$y%"
            }
        }, onStep = { d, rep ->
            val step = if (rep >= 4) 10 else 4
            p.setYpos(i, (p.ypos(i) + d * step).coerceIn(0, 100))
        })

        row("Timing", { String.format(Locale.US, "%+.1f s", host.offset(i) / 1000.0) }, onStep = { d, rep ->
            val step = when {
                rep >= 8 -> 1000L
                rep >= 3 -> 500L
                else -> 100L
            }
            host.setOffset(i, host.offset(i) + d * step)
        }, onOk = { host.setOffset(i, 0L) })
    }

    private fun buildChooser(i: Int) {
        val files = host.subtitleFiles()
        val labels = listOf("None") + files.map { it.name }
        val cur = host.trackName(i)
        val sel = files.indexOfFirst { it.name == cur }.let { if (it < 0) 0 else it + 1 }
        val (col, focus) = choiceRows(ctx, labels, sel) { idx ->
            chooserFor = -1
            host.setTrackFile(i, if (idx == 0) null else files[idx - 1])
            rebuild()
            rows.getChildAt(1)?.requestFocus()
        }
        rows.addView(col, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        col.post { focus?.requestFocus() }
    }

    private fun buildSync() {
        val p = host.prefs
        fun toggleSync() {
            p.setAutoSync(!p.autoSync())
            host.setAutoSync(p.autoSync())
        }
        row("Auto-sync lines", { if (p.autoSync()) "On" else "Off" },
            onStep = { _, _ -> toggleSync() }, onOk = { toggleSync() })

        val status = Ui.label(ctx, host.alignStatus(), 15f, Ui.TEXT2)
        status.setPadding(ctx.dp(18), ctx.dp(4), ctx.dp(14), ctx.dp(12))
        status.setLineSpacing(0f, 1.1f)
        statusTv = status
        rows.addView(status, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        row("If lines overlap", { if (p.sub1Above()) "Primary above" else "Secondary above" },
            onStep = { _, _ -> p.setSub1Above(!p.sub1Above()) }, onOk = { p.setSub1Above(!p.sub1Above()) })

        row("Swap primary and secondary", { "" }, arrows = false, onOk = {
            host.swapTracks()
            rebuild()
            rows.getChildAt(0)?.requestFocus()
        })

        row("Reset subtitle style", { "" }, arrows = false, onOk = {
            host.resetStyle()
            rebuild()
            rows.getChildAt(0)?.requestFocus()
        })
    }
}
