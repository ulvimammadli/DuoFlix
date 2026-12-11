package com.blue.dualsub

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File

abstract class Screen(val act: MainActivity) {
    abstract val root: View
    open fun onShow() {}
    open fun onResume() {}
    open fun onLibraryChanged() {}
    /** Return true if the back press was consumed (e.g. navigated up a folder). */
    open fun onBack(): Boolean = false
}

private val SORT_NAMES = listOf("Name", "Date", "Size")

// ---------------------------------------------------------------------------------------------
// Home
// ---------------------------------------------------------------------------------------------

class HomeScreen(act: MainActivity) : Screen(act) {
    private val scroll = ScrollView(act)
    private val column = LinearLayout(act)
    private val hero = FrameLayout(act)
    private val rowCardW = act.dp(230)
    private val continueAdapter = VideoCardAdapter(act, rowCardW, act.prefs) { PlayLauncher.play(act, File(it.path)) }
    private val addedAdapter = VideoCardAdapter(act, rowCardW, act.prefs) { PlayLauncher.play(act, File(it.path)) }
    private val continueSection: LinearLayout
    private val addedSection: LinearLayout
    private val storageSection: LinearLayout
    private val storageRow = LinearLayout(act)
    private var heroKey = ""
    private var storageKey = ""
    private var heroButton: View? = null
    private var focused = false

    override val root: View get() = scroll

    init {
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.isVerticalScrollBarEnabled = false
        scroll.setPadding(act.dp(8), act.dp(28), act.dp(8), act.dp(40))
        column.orientation = LinearLayout.VERTICAL
        column.clipChildren = false
        scroll.addView(column, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        column.addView(hero, LinearLayout.LayoutParams(Ui.MATCH, act.dp(290)).apply {
            setMargins(act.dp(40), 0, act.dp(40), act.dp(14))
        })

        continueSection = section("Continue watching", horizontalRow(act, continueAdapter))
        storageRow.orientation = LinearLayout.HORIZONTAL
        storageRow.clipChildren = false
        storageRow.setPadding(act.dp(32), act.dp(4), act.dp(32), act.dp(4))
        val hs = HorizontalScrollView(act)
        hs.clipChildren = false
        hs.clipToPadding = false
        hs.isHorizontalScrollBarEnabled = false
        hs.addView(storageRow)
        storageSection = section("Storage", hs)
        addedSection = section("Recently added", horizontalRow(act, addedAdapter))

        column.addView(continueSection)
        column.addView(storageSection)
        column.addView(addedSection)
    }

    private fun section(title: String, body: View): LinearLayout {
        val s = LinearLayout(act)
        s.orientation = LinearLayout.VERTICAL
        s.clipChildren = false
        val t = Ui.label(act, title, 22f, Ui.TEXT, Ui.medium)
        t.setPadding(act.dp(48), act.dp(20), 0, act.dp(2))
        s.addView(t)
        s.addView(body, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        return s
    }

    override fun onShow() {
        refresh()
        if (!focused) {
            focused = true
            scroll.post { if (act.currentFocus == null) heroButton?.requestFocus() }
        }
    }

    override fun onResume() = refresh()
    override fun onLibraryChanged() = refresh()

    private fun refresh() {
        val byPath = Library.items.associateBy { it.path }
        val recents = act.prefs.recent(30)
            .map { File(it) }
            .filter { it.exists() }
            .map { byPath[it.absolutePath] ?: VideoItem.of(it) }
        val cont = recents.filter {
            val d = Meta.duration(it.path)
            val p = act.prefs.progress(it.path, d)
            act.prefs.resume(it.path) > 0 && p < 0.95f
        }
        val added = Library.sorted(1).take(20)

        if (continueAdapter.items != cont) continueAdapter.items = cont else continueAdapter.notifyDataSetChanged()
        if (addedAdapter.items != added) addedAdapter.items = added
        continueSection.visibility = if (cont.isEmpty()) View.GONE else View.VISIBLE
        addedSection.visibility = if (added.isEmpty()) View.GONE else View.VISIBLE

        val featured = cont.firstOrNull() ?: added.firstOrNull()
        val key = (featured?.path ?: "none") + "|" + (featured?.let { act.prefs.resume(it.path) } ?: 0L)
        if (key != heroKey) {
            heroKey = key
            buildHero(featured, cont.isNotEmpty() && featured == cont.first())
        }
        buildStorage()
    }

    private fun buildStorage() {
        val list = Storage.list(act)
        val key = list.joinToString("|") { it.dir.path + it.free / (1L shl 26) }
        if (key == storageKey) return
        storageKey = key
        storageRow.removeAllViews()
        for (s in list) storageRow.addView(Cards.storage(act, s, act.dp(320)) { act.openFolder(s.dir) })
        storageSection.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun buildHero(item: VideoItem?, resuming: Boolean) {
        hero.removeAllViews()
        val r = act.dp(18).toFloat()
        hero.background = Ui.rounded(Ui.SURFACE, r)
        Ui.clipRounded(hero, r)

        val img = ImageView(act)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.alpha = 0f
        hero.addView(img, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        if (item != null) {
            Thumbs.load(item, 1280) { bmp ->
                if (bmp != null && img.isAttachedToWindow) {
                    img.setImageBitmap(bmp)
                    img.animate().alpha(1f).setDuration(400).start()
                }
            }
        }

        val scrimH = View(act)
        scrimH.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xF2101014.toInt(), 0xB3101014.toInt(), 0x00101014)
        )
        hero.addView(scrimH, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val scrimV = View(act)
        scrimV.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xCC101014.toInt(), 0x00101014)
        )
        hero.addView(scrimV, FrameLayout.LayoutParams(Ui.MATCH, act.dp(160), Gravity.BOTTOM))

        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.BOTTOM
        col.setPadding(act.dp(40), act.dp(30), act.dp(40), act.dp(34))
        hero.addView(col, FrameLayout.LayoutParams(act.dp(620), Ui.MATCH, Gravity.START))

        val kicker = Ui.label(
            act,
            when {
                item == null -> "WELCOME"
                resuming -> "CONTINUE WATCHING"
                else -> "RECENTLY ADDED"
            },
            13f, Ui.ACCENT, Ui.medium
        )
        kicker.letterSpacing = 0.14f
        col.addView(kicker)

        val title = Ui.label(act, if (item != null) Fmt.pretty(item.name) else "Watch in two languages", 32f, Ui.TEXT, Ui.medium)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.setPadding(0, act.dp(10), 0, 0)
        col.addView(title)

        val d = if (item != null) Meta.duration(item.path) else 0L
        val pos = if (item != null) act.prefs.resume(item.path) else 0L
        val meta = when {
            item == null -> "Plug in a USB drive with movies and subtitles, then pick a video."
            resuming && d > pos -> "${Fmt.time(d - pos)} left  ·  ${Fmt.size(item.size)}"
            d > 0 -> "${Fmt.time(d)}  ·  ${Fmt.size(item.size)}"
            else -> Fmt.size(item.size)
        }
        val metaTv = Ui.label(act, meta, 16f, Ui.TEXT2)
        metaTv.setPadding(0, act.dp(8), 0, 0)
        col.addView(metaTv)

        val buttons = LinearLayout(act)
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.setPadding(0, act.dp(20), 0, 0)
        val primary = if (item != null) {
            Ui.pill(act, if (resuming) "Resume" else "Play", true).apply {
                setOnClickListener { PlayLauncher.play(act, File(item.path)) }
            }
        } else {
            Ui.pill(act, "Open storage", true).apply { setOnClickListener { act.go(3) } }
        }
        heroButton = primary
        buttons.addView(primary)
        val more = Ui.pill(act, "Browse videos", false)
        more.setOnClickListener { act.go(1) }
        buttons.addView(more, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = act.dp(14) })
        col.addView(buttons)
    }
}

// ---------------------------------------------------------------------------------------------
// Video grids (Videos, Recently Played)
// ---------------------------------------------------------------------------------------------

object Grid {
    /** Returns (spanCount, cardWidthPx) for the content area beside the rail. */
    fun metrics(ctx: Context, minSpans: Int): Pair<Int, Int> {
        val dm = ctx.resources.displayMetrics
        val widthDp = dm.widthPixels / dm.density
        val availDp = widthDp - 88f - 64f
        val spans = maxOf(minSpans, (availDp / 196f).toInt())
        val cardDp = availDp / spans - 16f
        return Pair(spans, (cardDp * dm.density).toInt())
    }
}

abstract class GridScreen(
    act: MainActivity,
    title: String,
    private val withSort: Boolean,
    private val emptyTitle: String,
    private val emptySub: String
) : Screen(act) {
    private val frame = FrameLayout(act)
    private val countTv = Ui.label(act, "", 16f, Ui.TEXT2)
    private val sortPill: TextView = Ui.pill(act, "Sort: Name", false, 15f)
    private val grid = RecyclerView(act)
    private val adapter: VideoCardAdapter
    private val empty = EmptyState(act, R.drawable.ic_video)

    override val root: View get() = frame

    protected abstract fun load(): List<VideoItem>

    init {
        val (spans, cardW) = Grid.metrics(act, 2)
        adapter = VideoCardAdapter(act, cardW, act.prefs) { PlayLauncher.play(act, File(it.path)) }

        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL

        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(act.dp(48), act.dp(32), act.dp(48), act.dp(8))
        header.addView(Ui.label(act, title, 32f, Ui.TEXT, Ui.light))
        countTv.setPadding(act.dp(16), act.dp(8), 0, 0)
        header.addView(countTv)
        header.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
        if (withSort) {
            sortPill.setOnClickListener {
                act.prefs.setSort((act.prefs.sort() + 1) % 3)
                refresh()
            }
            header.addView(sortPill)
        }
        col.addView(header, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        grid.layoutManager = GridLayoutManager(act, spans)
        grid.adapter = adapter
        grid.clipChildren = false
        grid.clipToPadding = false
        grid.itemAnimator = null
        grid.overScrollMode = View.OVER_SCROLL_NEVER
        grid.setPadding(act.dp(32), act.dp(8), act.dp(32), act.dp(40))
        col.addView(grid, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        frame.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        empty.visibility = View.GONE
        frame.addView(empty, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
    }

    override fun onShow() = refresh()
    override fun onLibraryChanged() = refresh()
    override fun onResume() {
        refresh()
        adapter.notifyDataSetChanged() // update progress bars after playback
    }

    private fun refresh() {
        val list = load()
        if (list != adapter.items) adapter.items = list
        sortPill.text = "Sort: " + SORT_NAMES[act.prefs.sort()]
        countTv.text = if (list.isEmpty()) "" else "${list.size} videos"
        if (list.isEmpty()) {
            if (Library.scanning || !Library.loaded) empty.set("Scanning storage…", "") else empty.set(emptyTitle, emptySub)
            empty.visibility = View.VISIBLE
            grid.visibility = View.INVISIBLE
        } else {
            empty.visibility = View.GONE
            grid.visibility = View.VISIBLE
        }
    }
}

class VideosScreen(act: MainActivity) : GridScreen(
    act, "Videos", true,
    "No videos found",
    "Plug in a USB drive or add videos to internal storage. mkv, mp4, avi and more are supported."
) {
    override fun load(): List<VideoItem> = Library.sorted(act.prefs.sort())
}

class RecentScreen(act: MainActivity) : GridScreen(
    act, "Recently played", false,
    "Nothing played yet",
    "Videos you watch will show up here so you can jump back in."
) {
    override fun load(): List<VideoItem> {
        val byPath = Library.items.associateBy { it.path }
        return act.prefs.recent(60).map { File(it) }.filter { it.exists() }.map { byPath[it.absolutePath] ?: VideoItem.of(it) }
    }
}

// ---------------------------------------------------------------------------------------------
// Folder browser
// ---------------------------------------------------------------------------------------------

class FoldersScreen(act: MainActivity) : Screen(act) {
    private val frame = FrameLayout(act)
    private val crumb = Ui.label(act, "Folders", 26f, Ui.TEXT, Ui.light)
    private val sortPill: TextView = Ui.pill(act, "Sort: Name", false, 15f)
    private val list = RecyclerView(act)
    private val adapter = RowAdapter(act) { onRow(it) }
    private val empty = EmptyState(act, R.drawable.ic_folder)
    private var dir: File? = null
    private var started = false
    private var generation = 0
    private var wantFocus = false
    private var focusAfter: File? = null
    private var raw: List<Row> = emptyList()

    override val root: View get() = frame

    init {
        val col = LinearLayout(act)
        col.orientation = LinearLayout.VERTICAL
        val header = LinearLayout(act)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(act.dp(48), act.dp(32), act.dp(48), act.dp(12))
        crumb.maxLines = 1
        crumb.ellipsize = TextUtils.TruncateAt.START
        header.addView(crumb, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        sortPill.setOnClickListener {
            act.prefs.setSort((act.prefs.sort() + 1) % 3)
            applyRows()
        }
        header.addView(sortPill)
        col.addView(header, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        list.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(act)
        list.adapter = adapter
        list.clipChildren = false
        list.clipToPadding = false
        list.itemAnimator = null
        list.overScrollMode = View.OVER_SCROLL_NEVER
        list.setPadding(act.dp(40), act.dp(4), act.dp(48), act.dp(40))
        col.addView(list, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        frame.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        empty.visibility = View.GONE
        frame.addView(empty, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
    }

    override fun onShow() {
        if (!started) {
            started = true
            openDir(null, false)
        }
    }

    override fun onResume() {
        if (started && dir != null) openDir(dir, false)
    }

    override fun onLibraryChanged() {
        if (started && dir == null) openDir(null, false)
    }

    override fun onBack(): Boolean {
        val d = dir ?: return false
        focusAfter = d
        openDir(parentOf(d), true)
        return true
    }

    private fun parentOf(d: File): File? {
        val roots = Storage.list(act).map { it.dir }
        return if (roots.any { it == d }) null else d.parentFile
    }

    fun openDir(d: File?, focus: Boolean) {
        dir = d
        wantFocus = focus
        val gen = ++generation
        crumb.text = if (d == null) "Folders" else crumbFor(d)
        if (d == null) {
            raw = Storage.list(act).map {
                Row(
                    3, it.dir, it.name,
                    if (it.total > 0) "${Fmt.size(it.free)} free of ${Fmt.size(it.total)}" else "",
                    if (it.removable) "USB drive" else "Device storage", it.total, 0L
                )
            }
            applyRows()
            return
        }
        Thread {
            val rows = try { buildRows(d) } catch (e: Exception) { emptyList() }
            act.runOnUiThread {
                if (gen == generation) {
                    raw = rows
                    applyRows()
                }
            }
        }.start()
    }

    private fun crumbFor(d: File): String {
        val vol = Storage.list(act).firstOrNull { d.path == it.dir.path || d.path.startsWith(it.dir.path + "/") }
        if (vol == null) return d.absolutePath
        val rel = d.path.removePrefix(vol.dir.path).trim('/')
        return if (rel.isEmpty()) vol.name else vol.name + "  ›  " + rel.replace("/", "  ›  ")
    }

    private fun buildRows(d: File): List<Row> {
        val kids = d.listFiles()?.filter { !it.name.startsWith(".") } ?: emptyList()
        val subs = kids.filter { it.isFile && Media.isSub(it) }
        val used = HashSet<File>()
        val rows = ArrayList<Row>()
        for (f in kids) {
            if (f.isDirectory) {
                rows.add(Row(0, f, f.name, Fmt.date(f.lastModified()), "", 0L, f.lastModified()))
            } else if (Media.isVideo(f)) {
                val base = f.nameWithoutExtension
                val mine = subs.filter { it.name.lowercase().startsWith(base.lowercase()) }
                used.addAll(mine)
                val second = if (mine.isEmpty()) "" else "Subtitles: " + mine.joinToString("  ·  ") {
                    it.name.substring(base.length).trimStart('.', '_', '-', ' ').ifEmpty { it.name }
                }
                val p = act.prefs.progress(f.absolutePath, Meta.duration(f.absolutePath))
                val meta = Fmt.size(f.length()) + "  ·  " + Fmt.date(f.lastModified()) +
                    if (p > 0.01f) "  ·  ${(p * 100).toInt()}% watched" else ""
                rows.add(Row(1, f, f.name, meta, second, f.length(), f.lastModified()))
            }
        }
        for (s in subs) if (s !in used) {
            rows.add(Row(2, s, s.name, "Subtitle  ·  " + Fmt.size(s.length()), "", s.length(), s.lastModified()))
        }
        return rows
    }

    private fun sortRows(rows: List<Row>): List<Row> {
        val mode = act.prefs.sort()
        val volumes = rows.filter { it.kind == 3 }
        val dirs = rows.filter { it.kind == 0 }.let {
            if (mode == 1) it.sortedByDescending { r -> r.modified } else it.sortedBy { r -> r.label.lowercase() }
        }
        val vids = rows.filter { it.kind == 1 }.let {
            when (mode) {
                1 -> it.sortedByDescending { r -> r.modified }
                2 -> it.sortedByDescending { r -> r.size }
                else -> it.sortedBy { r -> r.label.lowercase() }
            }
        }
        val subs = rows.filter { it.kind == 2 }.sortedBy { it.label.lowercase() }
        return volumes + dirs + vids + subs
    }

    private fun applyRows() {
        val sorted = sortRows(raw)
        sortPill.text = "Sort: " + SORT_NAMES[act.prefs.sort()]
        sortPill.visibility = if (dir == null) View.GONE else View.VISIBLE
        adapter.rows = sorted
        if (sorted.isEmpty()) {
            if (dir == null) empty.set("No storage found", "Plug in a USB drive, or allow storage access in Settings.")
            else empty.set("Nothing to play here", "This folder has no videos or subfolders.")
            empty.visibility = View.VISIBLE
            list.visibility = View.INVISIBLE
        } else {
            empty.visibility = View.GONE
            list.visibility = View.VISIBLE
        }
        if (wantFocus) {
            wantFocus = false
            val target = focusAfter
            focusAfter = null
            var idx = if (target != null) sorted.indexOfFirst { it.file == target } else -1
            if (idx < 0) idx = sorted.indexOfFirst { it.kind != 2 }
            if (idx >= 0) {
                list.scrollToPosition(idx)
                list.postDelayed({
                    val v = list.findViewHolderForAdapterPosition(idx)?.itemView
                    if (v != null) v.requestFocus() else act.focusContent()
                }, 80)
            } else {
                sortPill.requestFocus()
            }
        }
    }

    private fun onRow(r: Row) {
        when (r.kind) {
            0, 3 -> {
                focusAfter = null
                openDir(r.file, true)
            }
            1 -> PlayLauncher.play(act, r.file)
        }
    }
}

// ---------------------------------------------------------------------------------------------
// USB drives
// ---------------------------------------------------------------------------------------------

class UsbScreen(act: MainActivity) : Screen(act) {
    private val frame = FrameLayout(act)
    private val col = LinearLayout(act)
    private val empty = EmptyState(act, R.drawable.ic_usb)
    private var key = "?"

    override val root: View get() = frame

    init {
        val scroll = ScrollView(act)
        scroll.clipChildren = false
        scroll.clipToPadding = false
        scroll.isVerticalScrollBarEnabled = false
        col.orientation = LinearLayout.VERTICAL
        col.clipChildren = false
        col.setPadding(act.dp(40), act.dp(32), act.dp(40), act.dp(40))
        scroll.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        frame.addView(scroll, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        empty.set("No USB drive detected", "Plug in a USB drive with your movies. It will appear here automatically.")
        empty.visibility = View.GONE
        frame.addView(empty, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
    }

    override fun onShow() = refresh()
    override fun onResume() = refresh()
    override fun onLibraryChanged() = refresh()

    private fun refresh() {
        val usb = Storage.list(act).filter { it.removable }
        val k = usb.joinToString("|") { it.dir.path + it.free / (1L shl 26) }
        if (k == key) return
        key = k
        col.removeAllViews()
        col.addView(Ui.label(act, "USB drives", 32f, Ui.TEXT, Ui.light).apply { setPadding(act.dp(8), 0, 0, act.dp(12)) })
        for (s in usb) col.addView(Cards.storage(act, s, act.dp(560)) { act.openFolder(s.dir) })
        empty.visibility = if (usb.isEmpty()) View.VISIBLE else View.GONE
    }
}

// ---------------------------------------------------------------------------------------------
// Settings (minimal in Phase 1; full settings arrive in Phase 4)
// ---------------------------------------------------------------------------------------------

class SettingsScreen(act: MainActivity) : Screen(act) {
    private val scroll = ScrollView(act)
    private val col = LinearLayout(act)
    private val permStatus = Ui.label(act, "", 16f, Ui.TEXT2)

    override val root: View get() = scroll

    init {
        scroll.clipChildren = false
        scroll.isVerticalScrollBarEnabled = false
        col.orientation = LinearLayout.VERTICAL
        col.clipChildren = false
        col.setPadding(act.dp(56), act.dp(32), act.dp(56), act.dp(40))
        scroll.addView(col, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        col.addView(Ui.label(act, "Settings", 32f, Ui.TEXT, Ui.light))

        block("Storage permission", permStatus, Ui.pill(act, "Grant access", false).apply {
            setOnClickListener { act.requestStorage() }
        })
        block("Library", Ui.label(act, "Scan all storage again for videos.", 16f, Ui.TEXT2), Ui.pill(act, "Rescan storage", false).apply {
            setOnClickListener {
                act.rescan(true)
                Toast.makeText(act, "Scanning…", Toast.LENGTH_SHORT).show()
            }
        })
        block("Thumbnails", Ui.label(act, "Preview images are generated from your videos and cached.", 16f, Ui.TEXT2), Ui.pill(act, "Clear thumbnail cache", false).apply {
            setOnClickListener {
                Thumbs.clear()
                Toast.makeText(act, "Thumbnail cache cleared", Toast.LENGTH_SHORT).show()
            }
        })
        val about = Ui.label(act, "DualSub Player 1.1", 15f, Ui.TEXT3)
        about.setPadding(0, act.dp(36), 0, 0)
        col.addView(about)
    }

    private fun block(title: String, info: TextView, button: View) {
        val t = Ui.label(act, title, 20f, Ui.TEXT, Ui.medium)
        t.setPadding(0, act.dp(30), 0, act.dp(6))
        col.addView(t)
        col.addView(info)
        col.addView(button, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { topMargin = act.dp(14) })
    }

    override fun onShow() {
        permStatus.text = if (act.hasStoragePermission()) "Granted. USB drives and internal storage can be read."
        else "Not granted. Videos cannot be found until you allow access."
    }
}
