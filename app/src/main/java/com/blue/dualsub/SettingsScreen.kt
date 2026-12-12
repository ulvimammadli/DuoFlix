package com.blue.dualsub

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * Two-pane settings: sections on the left, rows on the right.
 * Left/Right change a row's value, OK activates it, Back returns to the section list.
 * Everything is stored in [Prefs] and applies to all future videos.
 */
class SettingsScreen(act: MainActivity) : Screen(act) {
    private val frame = LinearLayout(act)
    private val navCol = LinearLayout(act)
    private val scroll = ScrollView(act)
    private val rows = LinearLayout(act)
    private val navViews = ArrayList<TextView>()
    private val sections = listOf("Playback", "Subtitles", "Appearance", "File browser", "Storage", "About")
    private var sel = 0
    private var focusedNav = -1
    private val prefs get() = act.prefs

    override val root: View get() = frame

    init {
        frame.orientation = LinearLayout.HORIZONTAL
        frame.clipChildren = false

        navCol.orientation = LinearLayout.VERTICAL
        navCol.setPadding(act.dp(48), act.dp(32), act.dp(8), act.dp(24))
        navCol.addView(Ui.label(act, "Settings", 32f, Ui.TEXT, Ui.light).apply { setPadding(act.dp(6), 0, 0, act.dp(22)) })
        for ((i, name) in sections.withIndex()) {
            val t = Ui.label(act, name, 19f, Ui.TEXT2, Ui.medium)
            t.id = View.generateViewId()
            t.setPadding(act.dp(20), act.dp(14), act.dp(20), act.dp(14))
            t.isFocusable = true
            t.isClickable = true
            t.setOnFocusChangeListener { _, f ->
                focusedNav = if (f) i else if (focusedNav == i) -1 else focusedNav
                if (f && sel != i) select(i) else styleNav()
            }
            t.setOnClickListener { focusRows() }
            navViews.add(t)
            navCol.addView(t, LinearLayout.LayoutParams(act.dp(250), Ui.WRAP).apply { bottomMargin = act.dp(4) })
        }
        frame.addView(navCol, LinearLayout.LayoutParams(act.dp(310), Ui.MATCH))

        scroll.isVerticalScrollBarEnabled = false
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.setPadding(act.dp(8), act.dp(96), act.dp(48), act.dp(32))
        rows.orientation = LinearLayout.VERTICAL
        rows.clipChildren = false
        scroll.addView(rows, android.widget.FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        frame.addView(scroll, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))
        build()
    }

    override fun onShow() = build()

    override fun onBack(): Boolean {
        if (scroll.hasFocus()) {
            navViews[sel].requestFocus()
            return true
        }
        return false
    }

    private fun select(i: Int) {
        sel = i
        build()
    }

    private fun styleNav() {
        for ((i, t) in navViews.withIndex()) {
            val focused = focusedNav == i
            val selected = sel == i
            t.background = when {
                focused -> Ui.rounded(Ui.FOCUS_BG, act.dp(14).toFloat())
                selected -> Ui.rounded(0x1FFFFFFF, act.dp(14).toFloat())
                else -> null
            }
            t.setTextColor(if (focused) Ui.ON_FOCUS else if (selected) Ui.TEXT else Ui.TEXT2)
        }
    }

    private fun focusRows() {
        for (i in 0 until rows.childCount) {
            val c = rows.getChildAt(i)
            if (c.isFocusable) {
                c.requestFocus()
                return
            }
        }
    }

    private fun build() {
        rows.removeAllViews()
        when (sel) {
            0 -> playback()
            1 -> subtitles()
            2 -> appearance()
            3 -> browser()
            4 -> storage()
            else -> about()
        }
        styleNav()
        // Right from the section list jumps to the first row of the section
        var firstId = View.NO_ID
        for (i in 0 until rows.childCount) {
            val c = rows.getChildAt(i)
            if (c.isFocusable) {
                if (c.id == View.NO_ID) c.id = View.generateViewId()
                firstId = c.id
                break
            }
        }
        for (t in navViews) t.nextFocusRightId = firstId
    }

    // ---------- row helpers ----------

    private fun addRow(v: View) {
        rows.addView(v, LinearLayout.LayoutParams(Ui.MATCH, act.dp(60)).apply { bottomMargin = act.dp(4) })
    }

    private fun heading(text: String) {
        val t = Ui.label(act, text.uppercase(), 13f, Ui.ACCENT, Ui.medium)
        t.letterSpacing = 0.14f
        t.setPadding(act.dp(18), act.dp(18), 0, act.dp(8))
        rows.addView(t)
    }

    private fun note(text: String) {
        val t = Ui.label(act, text, 15f, Ui.TEXT2)
        t.setLineSpacing(0f, 1.15f)
        t.setPadding(act.dp(18), act.dp(6), act.dp(18), act.dp(10))
        rows.addView(t, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    private fun row(
        label: String,
        value: () -> String,
        dot: (() -> Int)? = null,
        arrows: Boolean = true,
        onStep: ((Int, Int) -> Unit)? = null,
        onOk: (() -> Unit)? = null
    ): StepRow {
        val r = StepRow(act, label, arrows)
        fun refresh() = r.setValue(value(), dot?.invoke())
        refresh()
        r.onStep = onStep?.let { step -> { d: Int, rep: Int -> step(d, rep); refresh() } }
        r.onOk = onOk?.let { ok -> { ok(); refresh() } }
        addRow(r)
        return r
    }

    private fun toggle(label: String, get: () -> Boolean, set: (Boolean) -> Unit, after: () -> Unit = {}) {
        fun flip() { set(!get()); after() }
        row(label, { if (get()) "On" else "Off" }, onStep = { _, _ -> flip() }, onOk = { flip() })
    }

    /** Cycles through [labels]; the stored value is the list index. */
    private fun choice(
        label: String,
        labels: List<String>,
        get: () -> Int,
        set: (Int) -> Unit,
        dot: ((Int) -> Int)? = null,
        after: () -> Unit = {}
    ) {
        fun move(d: Int) {
            set((get() + d + labels.size) % labels.size)
            after()
        }
        row(label, { labels[get().coerceIn(0, labels.size - 1)] },
            dot = dot?.let { f -> { f(get().coerceIn(0, labels.size - 1)) } },
            onStep = { d, _ -> move(d) }, onOk = { move(1) })
    }

    private fun stepper(label: String, get: () -> Int, set: (Int) -> Unit, min: Int, max: Int, step: Int, fmt: (Int) -> String) {
        row(label, { fmt(get()) }, onStep = { d, rep ->
            val s = if (rep >= 4) step * 3 else step
            set((get() + d * s).coerceIn(min, max))
        })
    }

    private fun action(label: String, value: String = "", onOk: () -> Unit) {
        row(label, { value }, arrows = false, onOk = onOk)
    }

    // ---------- sections ----------

    private fun playback() {
        heading("Playback")
        toggle("Resume where you left off", { prefs.resumeOn() }, { prefs.setResumeOn(it) })
        toggle("Play next video automatically", { prefs.autoNext() }, { prefs.setAutoNext(it) })
        val steps = listOf(5, 10, 15, 30)
        choice("Seek step", steps.map { "$it s" }, { steps.indexOf(prefs.seekStep()).coerceAtLeast(0) }, { prefs.setSeekStep(steps[it]) })
        val hides = listOf(3, 5, 8, 12)
        choice("Hide controls after", hides.map { "$it s" }, { hides.indexOf(prefs.hideSecs()).let { i -> if (i < 0) 1 else i } }, { prefs.setHideSecs(hides[it]) })
        note("Next video means the next file in the same folder, sorted by name.")
    }

    private fun subtitles() {
        heading("Language")
        val langs = Langs.ALL.map { it.first }
        choice("Primary language", langs, { prefs.lang(0) }, { prefs.setLang(0, it) })
        choice("Secondary language", langs, { prefs.lang(1) }, { prefs.setLang(1, it) })
        note("Used to pick subtitle files by name, for example Movie.pl.srt and Movie.en.srt.")

        heading("Sync")
        toggle("Auto-sync lines", { prefs.autoSync() }, { prefs.setAutoSync(it) })
        choice("If lines overlap", listOf("Primary above", "Secondary above"),
            { if (prefs.sub1Above()) 0 else 1 }, { prefs.setSub1Above(it == 0) })

        for (i in 0..1) {
            heading(if (i == 0) "Primary subtitle" else "Secondary subtitle")
            toggle("Show subtitle", { prefs.enabled(i) }, { prefs.setEnabled(i, it) })
            choice("Font size", SIZES.map { "$it" }, { SIZES.indexOf(prefs.size(i)).coerceAtLeast(0) }, { prefs.setSize(i, SIZES[it]) })
            choice("Font color", COLORS.map { it.first }, { prefs.color(i) }, { prefs.setColor(i, it) }, dot = { COLORS[it].second })
            stepper("Background", { prefs.bg(i) }, { prefs.setBg(i, it) }, 0, 100, 10) { "$it%" }
            stepper("Vertical position", { prefs.ypos(i) }, { prefs.setYpos(i, it) }, 0, 100, 4) {
                when (it) { 0 -> "Top"; 100 -> "Bottom"; else -> "$it%" }
            }
        }
        heading("Defaults")
        action("Reset subtitle style") {
            prefs.resetSubtitleStyle()
            Toast.makeText(act, "Subtitle style reset", Toast.LENGTH_SHORT).show()
            build()
        }
        note("These settings apply to every video. You can also change them while watching from the Subtitles button.")
    }

    private fun appearance() {
        heading("Theme")
        choice("Accent color", Ui.ACCENTS.map { it.first }, { prefs.accent() }, {
            prefs.setAccent(it)
            Ui.ACCENT = Ui.ACCENTS[it].second
        }, dot = { Ui.ACCENTS[it].second }, after = { act.recreate() })

        heading("Library")
        choice("Poster size", listOf("Small", "Medium", "Large"), { prefs.cardSize() }, { prefs.setCardSize(it) }, after = { act.recreate() })
        toggle("Show thumbnails", { prefs.thumbs() }, { prefs.setThumbs(it) }, after = { act.recreate() })
        note("Thumbnails are frames taken from the videos. Turn them off if browsing feels slow.")
    }

    private fun browser() {
        heading("Browsing")
        val sorts = listOf("Name", "Date", "Size")
        choice("Sort by", sorts, { prefs.sort() }, { prefs.setSort(it) })
        toggle("Show subtitle files in folders", { prefs.showSubs() }, { prefs.setShowSubs(it) })
        toggle("Include internal storage in library", { prefs.scanInternal() }, { prefs.setScanInternal(it) }, after = { act.rescan(true) })

        heading("Maintenance")
        action("Rescan storage") {
            act.rescan(true)
            Toast.makeText(act, "Scanning…", Toast.LENGTH_SHORT).show()
        }
        action("Clear thumbnail cache") {
            Thumbs.clear()
            Toast.makeText(act, "Thumbnail cache cleared", Toast.LENGTH_SHORT).show()
        }
    }

    private fun storage() {
        heading("Permission")
        val granted = act.hasStoragePermission()
        note(
            if (granted) "Storage access is granted. USB drives and internal storage can be read."
            else "Storage access is not granted, so videos cannot be found."
        )
        action("Grant storage access", if (granted) "Granted" else "") { act.requestStorage() }
        action("Open app settings") {
            try {
                act.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName))
                )
            } catch (e: Exception) {
                Toast.makeText(act, "Open Settings > Apps > DualSub Player > Permissions", Toast.LENGTH_LONG).show()
            }
        }
        note("If no permission dialog appears: Settings > Apps > DualSub Player > Permissions > Storage > Allow.")

        heading("Detected storage")
        val list = Storage.list(act)
        if (list.isEmpty()) {
            note("No storage found. Plug in a USB drive.")
        } else {
            for (s in list) {
                val free = if (s.total > 0) "${Fmt.size(s.free)} free of ${Fmt.size(s.total)}" else "size unknown"
                note((if (s.removable) "USB  ·  " else "Device  ·  ") + s.name + "  ·  " + free)
            }
        }
    }

    private fun about() {
        heading("DualSub Player")
        note("Version 1.4")
        note("Watch movies with two subtitle languages at once, for example Polish and English, with lines that appear and disappear together.")
        heading("Remote tips")
        note("Player: OK pauses and shows controls. Left/Right scrub. Up/Down move between the seek bar and buttons. Menu opens subtitle settings. Back closes panels, then controls, then the player.")
    }
}
