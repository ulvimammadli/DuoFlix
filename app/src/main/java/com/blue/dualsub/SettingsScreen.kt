package com.blue.dualsub

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** Remembers where the user was so that rebuilding the screen (e.g. after a theme change) keeps the place. */
object SettingsState {
    var section = 0
    var row = -1
}

/** Set just before the activity restarts itself for a theme change, so it reopens on the same screen. */
object AppState {
    var restoreSection = -1
}

/**
 * Two-pane settings: sections on the left, settings on the right.
 * OK on a setting opens a list to choose from; Left goes back to the section list (nothing changes by
 * pressing arrows); Back closes the list, then returns to the section list.
 * Everything is stored in [Prefs] and applies to all future videos.
 */
class SettingsScreen(act: MainActivity) : Screen(act) {
    private val frame = FrameLayout(act)
    private val body = LinearLayout(act)
    private val navCol = LinearLayout(act)
    private val scroll = ScrollView(act)
    private val rows = LinearLayout(act)
    private val navViews = ArrayList<TextView>()
    private val navChips = ArrayList<Chip>()
    private val refreshers = ArrayList<() -> Unit>()
    private val panel = SidePanel(act)
    private val sections = listOf("Playback", "Subtitles", "Appearance", "File browser", "Storage", "About")
    private var sel = SettingsState.section.coerceIn(0, 5)
    private var focusedNav = -1
    private var opener: View? = null
    private val prefs get() = act.prefs

    override val root: View get() = frame

    init {
        body.orientation = LinearLayout.HORIZONTAL
        body.clipChildren = false

        navCol.orientation = LinearLayout.VERTICAL
        navCol.setPadding(act.dp(48), act.dp(32), act.dp(8), act.dp(24))
        navCol.addView(Ui.label(act, "Settings", 32f, Ui.TEXT, Ui.light).apply { setPadding(act.dp(6), 0, 0, act.dp(22)) })
        for ((i, name) in sections.withIndex()) {
            val t = Ui.label(act, name, 19f, Ui.TEXT2, Ui.medium)
            t.id = View.generateViewId()
            t.setPadding(act.dp(20), act.dp(14), act.dp(20), act.dp(14))
            t.isFocusable = true
            t.isClickable = true
            val chip = Chip(t, act.dp(14).toFloat())
            navChips.add(chip)
            t.setOnFocusChangeListener { _, f ->
                focusedNav = if (f) i else if (focusedNav == i) -1 else focusedNav
                chip.focus(f)
                styleNav()
            }
            t.setOnClickListener { focusRows() }
            navViews.add(t)
            navCol.addView(t, LinearLayout.LayoutParams(act.dp(250), Ui.WRAP).apply { bottomMargin = act.dp(4) })
        }
        body.addView(navCol, LinearLayout.LayoutParams(act.dp(310), Ui.MATCH))

        scroll.isVerticalScrollBarEnabled = false
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.setPadding(act.dp(8), act.dp(96), act.dp(48), act.dp(32))
        rows.orientation = LinearLayout.VERTICAL
        rows.clipChildren = false
        scroll.addView(rows, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        body.addView(scroll, LinearLayout.LayoutParams(0, Ui.MATCH, 1f))

        frame.addView(body, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        panel.onClosed = {
            body.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            opener?.requestFocus()
        }
        frame.addView(panel, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        build()
    }

    override fun onShow() = build()

    override fun isModal() = panel.isOpen

    /**
     * A section opens when the user moves from one entry of the section list to another. Focus that lands on
     * the list by itself (when the screen opens, or after a rebuild) must never switch sections.
     */
    override fun onFocusMoved(old: View?, new: View?) {
        if (old == null || new == null) return
        val from = navViews.indexOf(old)
        val to = navViews.indexOf(new)
        if (from >= 0 && to >= 0 && to != sel) select(to)
    }

    override fun onBack(): Boolean {
        if (panel.isOpen) {
            panel.back()
            return true
        }
        if (scroll.hasFocus()) {
            navViews[sel].requestFocus()
            return true
        }
        return false
    }

    override fun preferredFocus(): View? {
        val r = SettingsState.row
        if (r >= 0 && r < rows.childCount && rows.getChildAt(r).isFocusable) {
            SettingsState.row = -1
            return rows.getChildAt(r)
        }
        return navViews[sel]
    }

    private fun select(i: Int) {
        sel = i
        SettingsState.section = i
        build()
    }

    private fun styleNav() {
        for ((i, c) in navChips.withIndex()) {
            c.selected = sel == i
            c.update()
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
        rows.alpha = 0f
        rows.translationY = act.dp(12).toFloat()
        rows.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(240).setInterpolator(Ui.EASE).start()
        refreshers.clear()
        when (sel) {
            0 -> playback()
            1 -> subtitles()
            2 -> appearance()
            3 -> browser()
            4 -> storage()
            else -> about()
        }
        styleNav()
        // Right from the section list jumps to the first setting; Left from a setting returns to the
        // selected section (without switching to another one).
        var firstId = View.NO_ID
        for (i in 0 until rows.childCount) {
            val c = rows.getChildAt(i)
            if (c.isFocusable) {
                if (c.id == View.NO_ID) c.id = View.generateViewId()
                if (firstId == View.NO_ID) firstId = c.id
                c.nextFocusLeftId = navViews[sel].id
            }
        }
        for (t in navViews) t.nextFocusRightId = firstId
    }

    // ---------- list popup ----------

    private fun dropdown(title: String, labels: List<String>, selected: Int, from: View, onPick: (Int) -> Unit) {
        opener = from
        body.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val (content, focus) = choiceRows(act, labels, selected) { i ->
            onPick(i)
            panel.hide()
        }
        panel.show(title, content, focus, 420, 0x66000000)
    }

    /** Rebuilds the whole UI (needed for theme changes) but returns to the same section and setting. */
    private fun recreateKeepingPlace() {
        SettingsState.section = sel
        SettingsState.row = opener?.let { rows.indexOfChild(it) } ?: -1
        AppState.restoreSection = 5
        act.recreate()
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

    /** A setting whose value is chosen from a list that opens when OK is pressed. */
    private fun pick(
        label: String,
        labels: List<String>,
        get: () -> Int,
        set: (Int) -> Unit,
        dot: ((Int) -> Int)? = null,
        after: () -> Unit = {}
    ) {
        val r = StepRow(act, label, arrows = false, valueMaxDp = 230, chevron = true)
        fun refresh() {
            val i = get().coerceIn(0, labels.size - 1)
            r.setValue(labels[i], dot?.invoke(i))
        }
        refresh()
        refreshers.add { refresh() }
        r.onOk = {
            dropdown(label, labels, get().coerceIn(0, labels.size - 1), r) { i ->
                set(i)
                refresh()
                after()
            }
        }
        addRow(r)
    }

    private fun toggle(label: String, get: () -> Boolean, set: (Boolean) -> Unit, after: () -> Unit = {}) {
        pick(label, listOf("On", "Off"), { if (get()) 0 else 1 }, { set(it == 0) }, after = after)
    }

    private fun action(label: String, value: String = "", onOk: () -> Unit) {
        val r = StepRow(act, label, arrows = false, valueMaxDp = 230)
        r.setValue(value)
        r.onOk = onOk
        addRow(r)
    }

    // ---------- sections ----------

    private fun playback() {
        heading("Playback")
        toggle("Resume where you left off", { prefs.resumeOn() }, { prefs.setResumeOn(it) })
        toggle("Play next video automatically", { prefs.autoNext() }, { prefs.setAutoNext(it) })
        val steps = listOf(5, 10, 15, 30)
        pick("Seek step", steps.map { "$it s" }, { steps.indexOf(prefs.seekStep()).coerceAtLeast(0) }, { prefs.setSeekStep(steps[it]) })
        val hides = listOf(3, 5, 8, 12)
        pick("Hide controls after", hides.map { "$it s" }, { hides.indexOf(prefs.hideSecs()).let { i -> if (i < 0) 1 else i } }, { prefs.setHideSecs(hides[it]) })
        note("Next video means the next file in the same folder, sorted by name.")
    }

    private fun subtitles() {
        heading("Language")
        val langs = Langs.ALL.map { it.first }
        pick("Primary language", langs, { prefs.lang(0) }, { prefs.setLang(0, it) })
        pick("Secondary language", langs, { prefs.lang(1) }, { prefs.setLang(1, it) })
        note("Used to detect subtitle files automatically, from the file name or (for Polish and English) from the text inside.")

        heading("Sync")
        toggle("Match lines to each other", { prefs.autoSync() }, { prefs.setAutoSync(it) })
        pick("If lines overlap", listOf("Primary above", "Secondary above"),
            { if (prefs.sub1Above()) 0 else 1 }, { prefs.setSub1Above(it == 0) })

        val bgs = (0..10).map { it * 10 }
        val ys = (0..20).map { it * 5 }
        for (i in 0..1) {
            heading(if (i == 0) "Primary subtitle" else "Secondary subtitle")
            toggle("Show subtitle", { prefs.enabled(i) }, { prefs.setEnabled(i, it) })
            pick("Font size", SIZES.map { "$it" }, { SIZES.indexOf(prefs.size(i)).coerceAtLeast(0) }, { prefs.setSize(i, SIZES[it]) })
            pick("Font color", COLORS.map { it.first }, { prefs.color(i) }, { prefs.setColor(i, it) }, dot = { COLORS[it].second })
            pick("Background", bgs.map { "$it%" }, { (prefs.bg(i) + 5) / 10 }, { prefs.setBg(i, bgs[it]) })
            pick("Vertical position", ys.map { if (it == 0) "Top" else if (it == 100) "Bottom" else "$it%" },
                { (prefs.ypos(i) + 2) / 5 }, { prefs.setYpos(i, ys[it]) })
        }
        heading("Defaults")
        action("Reset subtitle style") {
            prefs.resetSubtitleStyle()
            for (r in refreshers) r()
            Toast.makeText(act, "Subtitle style reset", Toast.LENGTH_SHORT).show()
        }
        note("These settings apply to every video. You can also change them while watching from the Subtitles button.")
    }

    private fun appearance() {
        heading("Theme")
        pick("Accent color", Ui.ACCENTS.map { it.first }, { prefs.accent() }, {
            prefs.setAccent(it)
            Ui.ACCENT = Ui.ACCENTS[it].second
        }, dot = { Ui.ACCENTS[it].second }, after = { recreateKeepingPlace() })

        heading("Library")
        pick("Poster size", listOf("Small", "Medium", "Large"), { prefs.cardSize() }, { prefs.setCardSize(it) }, after = { recreateKeepingPlace() })
        toggle("Show thumbnails", { prefs.thumbs() }, { prefs.setThumbs(it) }, after = { recreateKeepingPlace() })
        note("Thumbnails are frames taken from the videos. Turn them off if browsing feels slow.")
    }

    private fun browser() {
        heading("Browsing")
        pick("Sort by", listOf("Name", "Date", "Size"), { prefs.sort() }, { prefs.setSort(it) })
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
        val level = when {
            act.hasFullAccess() -> "Full access"
            granted -> "Media access"
            else -> "Not granted"
        }
        note(
            when {
                act.hasFullAccess() -> "Full file access is granted. Every video and subtitle file can be read."
                granted -> "Media access is granted: videos and subtitle files are read through the media library. If some are missing, turn on full access below."
                else -> "File access is not granted, so videos and subtitles cannot be found."
            }
        )
        action("Allow file access", level) { act.requestStorage() }
        if (BuildConfig.ALL_FILES) {
            action("Turn on full file access", if (act.hasFullAccess()) "On" else "") { act.openAllFilesSettings() }
        }
        action("Open app settings") {
            try {
                act.startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + act.packageName))
                )
            } catch (e: Exception) {
                Toast.makeText(act, "Open Settings > Apps > Duoflix > Permissions", Toast.LENGTH_LONG).show()
            }
        }
        note("On this TV: Settings > Apps > See all apps > Duoflix > Permissions > Files and media > Allow management of all files. If that option is missing, install the compatible build (Duoflix-compat.apk), or from a computer run: adb shell appops set ${act.packageName} MANAGE_EXTERNAL_STORAGE allow")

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
        heading("Duoflix")
        note("Version " + BuildConfig.VERSION_NAME)
        note("Watch movies with two subtitle languages at once, for example Polish and English, with lines that appear and disappear together.")
        heading("Remote tips")
        note("Player: OK pauses and shows controls. Left/Right scrub. Up/Down move between the seek bar and buttons. Menu opens subtitle settings; the Timing button shifts one or both subtitles. Back closes panels, then controls, then the player.")
    }
}
