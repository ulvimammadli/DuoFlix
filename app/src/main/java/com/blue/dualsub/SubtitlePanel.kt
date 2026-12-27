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
    fun trackFile(i: Int): File?
    fun fileLabel(f: File): String
    val timing: SubTiming
    /** [timing] was changed by the user: save it and update the screen. */
    fun timingChanged()
    fun resetTiming()
    fun subtitleFiles(): List<File>
    /** The Timing tab was opened or left; the video can keep playing while it is open. */
    fun onTimingTab(open: Boolean)
    fun playing(): Boolean
    fun togglePlaying()
    /** Matches the subtitles to the film's sound, or cancels that when it is already running. */
    fun syncToAudio()
    fun audioSyncValue(): String
    fun audioStatus(): String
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
        bg.alpha = 0
        background = bg
        val fx = Ui.FocusFx { f ->
            bg.alpha = (255 * f).toInt()
            labelTv.setTextColor(Ui.blend(Ui.TEXT, Ui.ON_FOCUS, f))
            valueTv.setTextColor(Ui.blend(Ui.TEXT2, Ui.ON_FOCUS, f))
            val dim = Ui.blend(Ui.TEXT3, Ui.ON_FOCUS, f)
            left.setTextColor(dim)
            right.setTextColor(dim)
            chev.setTextColor(dim)
        }
        Ui.scaleOnFocus(this, 1.0f) { f -> fx.to(f) }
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
 * Netflix-style subtitle panel: Primary / Secondary / Timing / More tabs.
 * Every change is applied immediately, so the preview behind the panel updates live.
 */
class SubtitlePanelUi(private val ctx: Context, private val host: SubHost, startTab: Int = 0) {
    companion object {
        const val TIMING = 2
        private val STEPS = listOf(100, 250, 500, 1000)

        fun seconds(ms: Long): String =
            if (ms == 0L) "0 s"
            else String.format(Locale.US, if (ms % 100 == 0L) "%+.1f s" else "%+.2f s", ms / 1000.0)
    }

    val root = LinearLayout(ctx)

    private val tabViews = ArrayList<TextView>()
    private val chips = ArrayList<Chip>()
    private val rows = LinearLayout(ctx)
    private var tab = startTab
    private var chooserFor = -1
    private var focusedTab = -1
    private var building = false
    private val refreshers = ArrayList<() -> Unit>()

    init {
        root.orientation = LinearLayout.VERTICAL
        root.clipChildren = false
        rows.orientation = LinearLayout.VERTICAL
        rows.clipChildren = false

        val tabRow = LinearLayout(ctx)
        tabRow.orientation = LinearLayout.HORIZONTAL
        tabRow.setPadding(0, 0, 0, ctx.dp(14))
        val names = listOf("Primary", "Secondary", "Timing", "More")
        for ((i, n) in names.withIndex()) {
            val t = Ui.label(ctx, n, 17f, Ui.TEXT2, Ui.medium)
            t.id = View.generateViewId()
            t.gravity = Gravity.CENTER
            t.setPadding(ctx.dp(14), ctx.dp(10), ctx.dp(14), ctx.dp(10))
            t.isFocusable = true
            t.isClickable = true
            val chip = Chip(t, ctx.dp(30).toFloat())
            chips.add(chip)
            t.setOnFocusChangeListener { _, f ->
                focusedTab = if (f) i else if (focusedTab == i) -1 else focusedTab
                chip.focus(f)
                if (f && tab != i && !building) select(i) else styleTabs()
            }
            tabViews.add(t)
            tabRow.addView(t, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { rightMargin = ctx.dp(4) })
        }
        root.addView(tabRow)
        root.addView(rows, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        rebuild()
        host.onTimingTab(tab == TIMING)
    }

    /** The row to focus when the panel opens. */
    fun firstFocus(): View? = rows.getChildAt(0)

    /** Updates all shown values and status texts without rebuilding (keeps focus where it is). */
    fun updateValues() {
        for (r in refreshers) r()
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
        val wasTiming = tab == TIMING
        tab = i
        chooserFor = -1
        rebuild()
        if (wasTiming != (tab == TIMING)) host.onTimingTab(tab == TIMING)
    }

    private fun styleTabs() {
        val trackColors = listOf(COLORS[host.prefs.color(0)].second, COLORS[host.prefs.color(1)].second, Ui.TEXT, Ui.TEXT)
        for ((i, c) in chips.withIndex()) {
            c.selected = tab == i
            c.selectedText = trackColors[i]
            c.update()
        }
    }

    private fun rebuild() {
        // Removing the focused row makes Android focus the first tab, which would switch to it:
        // hand the focus to the current tab first and ignore focus changes meanwhile.
        building = true
        if (rows.hasFocus()) tabViews[tab].requestFocus()
        rows.removeAllViews()
        building = false
        rows.alpha = 0f
        rows.translationY = ctx.dp(10).toFloat()
        rows.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(220).setInterpolator(Ui.EASE).start()
        refreshers.clear()
        when {
            chooserFor >= 0 -> buildChooser(chooserFor)
            tab < 2 -> buildTrack(tab)
            tab == TIMING -> buildTiming()
            else -> buildMore()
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
        rows.addView(v, LinearLayout.LayoutParams(Ui.MATCH, ctx.dp(52)).apply { bottomMargin = ctx.dp(4) })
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
        refreshers.add { refreshValue() }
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

        shiftRow("Timing", { host.timing.own[i] }, { host.timing.own[i] = it })
    }

    private fun buildChooser(i: Int) {
        val files = host.subtitleFiles()
        val labels = listOf("None") + files.map { host.fileLabel(it) }
        val sel = files.indexOf(host.trackFile(i)) + 1
        val (col, focus) = choiceRows(ctx, labels, sel) { idx ->
            chooserFor = -1
            host.setTrackFile(i, if (idx == 0) null else files[idx - 1])
            rebuild()
            rows.getChildAt(1)?.requestFocus()
        }
        rows.addView(col, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        col.post { focus?.requestFocus() }
    }

    /** Left/Right shift by the chosen step (at least a second per press while held); OK sets it back to 0. */
    private fun shiftRow(label: String, get: () -> Long, set: (Long) -> Unit) =
        row(label, { seconds(get()) }, onStep = { d, rep ->
            val step = host.prefs.timingStep().toLong()
            set((get() + d * if (rep >= 8) maxOf(step, 1000L) else step).coerceIn(-600_000L, 600_000L))
            host.timingChanged()
        }, onOk = {
            set(0L)
            host.timingChanged()
        })

    private fun text(value: () -> String) {
        val t = Ui.label(ctx, "", 14f, Ui.TEXT2)
        t.setPadding(ctx.dp(18), ctx.dp(2), ctx.dp(14), ctx.dp(10))
        t.setLineSpacing(0f, 1.1f)
        fun refresh() {
            val s = value()
            if (t.text.toString() != s) t.text = s
            t.visibility = if (s.isEmpty()) View.GONE else View.VISIBLE
        }
        refresh()
        refreshers.add { refresh() }
        rows.addView(t, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    private fun buildTiming() {
        val p = host.prefs
        val t = host.timing
        shiftRow("Both subtitles", { t.shared }, { t.shared = it })
        shiftRow("Primary only", { t.own[0] }, { t.own[0] = it })
        shiftRow("Secondary only", { t.own[1] }, { t.own[1] = it })
        text {
            if (t.shared != 0L && (t.own[0] != 0L || t.own[1] != 0L))
                "In total: primary ${seconds(t.manual(0))}, secondary ${seconds(t.manual(1))}"
            else "Right (+) shows subtitles later, Left (-) earlier, OK sets 0."
        }

        row("Step", { String.format(Locale.US, "%s s", p.timingStep() / 1000.0) }, onStep = { d, _ ->
            val k = STEPS.indexOf(p.timingStep()).let { if (it < 0) 2 else it }
            p.setTimingStep(STEPS[(k + d).coerceIn(0, STEPS.size - 1)])
        })

        row("Video", { if (host.playing()) "Playing" else "Paused" },
            onStep = { _, _ -> host.togglePlaying() }, onOk = { host.togglePlaying() })

        row("Auto-sync to audio", { host.audioSyncValue() }, arrows = false, onOk = { host.syncToAudio() })
        text { host.audioStatus() }

        fun toggleLines() {
            p.setAutoSync(!p.autoSync())
            host.setAutoSync(p.autoSync())
        }
        row("Match lines to each other", { if (p.autoSync()) "On" else "Off" },
            onStep = { _, _ -> toggleLines() }, onOk = { toggleLines() })
        text { host.alignStatus() }

        row("Reset timing", { "" }, arrows = false, onOk = {
            host.resetTiming()
            updateValues()
        })
    }

    private fun buildMore() {
        val p = host.prefs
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
