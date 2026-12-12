package com.blue.dualsub

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File

/**
 * Shown when a video is picked: backdrop, title, resume info, Play / Start over, and the two
 * subtitle choices (preselected by file name and language, or remembered from last time).
 */
class PlaySetupActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var video: File
    private lateinit var candidates: List<File>
    private val chosen = arrayOfNulls<File>(2)
    private val rows = arrayOfNulls<StepRow>(2)
    private lateinit var panel: SidePanel
    private var opener: View? = null
    private var detecting = false
    private var pendingPlay = -1 // 0 = play, 1 = start over, requested while detecting
    private lateinit var note: android.widget.TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        val path = intent.getStringExtra("video") ?: run { finish(); return }
        video = File(path)
        candidates = emptyList()

        // Remembered choice for this video, if any of its files still exists; otherwise detect automatically.
        val saved = prefs.savedSubs(path)
        val savedA = saved?.first?.let { File(it) }?.takeIf { it.exists() }
        val savedB = saved?.second?.let { File(it) }?.takeIf { it.exists() }
        val useSaved = savedA != null || savedB != null
        if (useSaved) {
            chosen[0] = savedA
            chosen[1] = savedB
        } else {
            detecting = true
        }

        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)

        // backdrop: a frame from the video, faded into the background
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.alpha = 0f
        root.addView(img, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        if (prefs.thumbs()) {
            Thumbs.load(VideoItem.of(video), 1280) { bmp ->
                if (bmp != null && !isFinishing) {
                    img.setImageBitmap(bmp)
                    img.scaleX = 1.1f
                    img.scaleY = 1.1f
                    img.animate().alpha(0.9f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(1600).setInterpolator(Ui.EASE).start()
                }
            }
        }
        val scrimH = View(this)
        scrimH.background = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(0xFF0B0B0F.toInt(), 0xE60B0B0F.toInt(), 0x330B0B0F, 0x000B0B0F)
        )
        root.addView(scrimH, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val scrimV = View(this)
        scrimV.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xCC0B0B0F.toInt(), 0x000B0B0F)
        )
        root.addView(scrimV, FrameLayout.LayoutParams(Ui.MATCH, dp(220), Gravity.BOTTOM))

        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.gravity = Gravity.CENTER_VERTICAL
        col.setPadding(dp(72), dp(24), dp(24), dp(24))
        root.addView(col, FrameLayout.LayoutParams(dp(680), Ui.MATCH, Gravity.START))

        val dur = Meta.duration(path)
        val pos = prefs.resume(path)
        val resuming = pos > 5_000 && prefs.resumeOn()

        val kicker = Ui.label(this, if (resuming) "RESUME WATCHING" else "READY TO PLAY", 13f, Ui.ACCENT, Ui.medium)
        kicker.letterSpacing = 0.14f
        col.addView(kicker)

        val title = Ui.label(this, Fmt.pretty(video.name), 34f, Ui.TEXT, Ui.medium)
        title.maxLines = 3
        title.ellipsize = TextUtils.TruncateAt.END
        title.setPadding(0, dp(10), 0, 0)
        col.addView(title, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val meta = ArrayList<String>()
        if (dur > 0) meta.add(Fmt.time(dur))
        meta.add(Fmt.size(video.length()))
        meta.add(Fmt.date(video.lastModified()))
        val metaTv = Ui.label(this, meta.joinToString("  ·  "), 16f, Ui.TEXT2)
        metaTv.setPadding(0, dp(10), 0, 0)
        col.addView(metaTv)

        if (resuming) {
            val frac = if (dur > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f
            val track = FrameLayout(this)
            track.background = Ui.rounded(0x33FFFFFF, dp(2).toFloat())
            if (frac > 0f) {
                val fill = View(this)
                fill.background = Ui.rounded(Ui.ACCENT, dp(2).toFloat())
                track.addView(fill, FrameLayout.LayoutParams((dp(320) * frac).toInt().coerceAtLeast(dp(4)), Ui.MATCH))
            }
            col.addView(track, LinearLayout.LayoutParams(dp(320), dp(4)).apply { topMargin = dp(16) })
            val watched = Ui.label(this, "Watched " + Fmt.time(pos) + if (dur > pos) "  ·  " + Fmt.time(dur - pos) + " left" else "", 14f, Ui.TEXT2)
            watched.setPadding(0, dp(8), 0, 0)
            col.addView(watched)
        }

        // buttons
        val buttons = LinearLayout(this)
        buttons.orientation = LinearLayout.HORIZONTAL
        buttons.setPadding(0, dp(26), 0, 0)
        val play = Ui.pill(this, if (resuming) "Resume" else "Play", true, 19f)
        play.setOnClickListener { go(false) }
        buttons.addView(play)
        if (resuming) {
            val over = Ui.pill(this, "Start over", false, 19f)
            over.setOnClickListener { go(true) }
            buttons.addView(over, LinearLayout.LayoutParams(Ui.WRAP, Ui.WRAP).apply { leftMargin = dp(14) })
        }
        buttons.clipChildren = false
        buttons.clipToPadding = false
        col.clipChildren = false
        col.clipToPadding = false
        col.addView(buttons)

        // subtitles
        val head = Ui.label(this, "SUBTITLES", 13f, Ui.TEXT3, Ui.medium)
        head.letterSpacing = 0.14f
        head.setPadding(0, dp(34), 0, dp(10))
        col.addView(head)
        val names = listOf("Primary subtitle", "Secondary subtitle")
        for (i in 0..1) {
            val r = StepRow(this, names[i], arrows = false, valueMaxDp = 300)
            r.setValue(if (detecting) "Detecting…" else label(chosen[i]), COLORS[prefs.color(i)].second)
            r.onOk = { openChooser(i, r) }
            rows[i] = r
            col.addView(r, LinearLayout.LayoutParams(dp(560), dp(58)).apply { bottomMargin = dp(4) })
        }
        note = Ui.label(this, if (detecting) "Looking for subtitle files…" else "", 14f, Ui.TEXT3)
        note.setPadding(dp(4), dp(8), 0, 0)
        col.addView(note, LinearLayout.LayoutParams(dp(560), Ui.WRAP))

        panel = SidePanel(this)
        panel.onClosed = { opener?.requestFocus() }
        root.addView(panel, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        setContentView(root)

        play.post { play.requestFocus() }

        // content rises in one piece at a time; the backdrop settles in slowly
        for (k in 0 until col.childCount) {
            val c = col.getChildAt(k)
            c.alpha = 0f
            c.translationY = dp(26).toFloat()
            c.animate().alpha(1f).translationY(0f).setStartDelay(80L + k * 70L).setDuration(420).setInterpolator(Ui.EASE).start()
        }

        // Find the subtitle files in the background (reads a little of each file to recognise the language).
        Thread {
            val cands = PlayLauncher.candidates(video)
            val guess = if (useSaved) null else PlayLauncher.guess(this, video)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                candidates = cands
                if (guess != null) {
                    chosen[0] = guess.first
                    chosen[1] = guess.second
                }
                detecting = false
                for (i in 0..1) rows[i]?.setValue(label(chosen[i]), COLORS[prefs.color(i)].second)
                note.text = when {
                    cands.isEmpty() -> "No subtitle files (.srt, .vtt) found next to this video."
                    !useSaved && (chosen[0] != null || chosen[1] != null) ->
                        "${cands.size} subtitle file(s) found and picked automatically. Select a row to change."
                    useSaved -> "${cands.size} subtitle file(s) found. Using your last choice for this video."
                    else -> "${cands.size} subtitle file(s) found. Select a row to choose them."
                }
                if (pendingPlay >= 0) go(pendingPlay == 1)
            }
        }.start()
    }

    private fun label(f: File?) = if (f == null) "None" else PlayLauncher.label(video, f)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun go(fromStart: Boolean) {
        if (detecting) {
            pendingPlay = if (fromStart) 1 else 0
            note.text = "Finding subtitles, playback starts in a moment…"
            return
        }
        PlayLauncher.start(this, video, chosen[0], chosen[1], fromStart)
        finish()
    }

    private fun openChooser(i: Int, from: StepRow) {
        if (detecting) return
        if (candidates.isEmpty()) {
            Toast.makeText(this, "No subtitle files found next to this video", Toast.LENGTH_SHORT).show()
            return
        }
        opener = from
        val labels = listOf("None") + candidates.map { PlayLauncher.label(video, it) }
        val sel = candidates.indexOf(chosen[i]).let { if (it < 0) 0 else it + 1 }
        val (content, focus) = choiceRows(this, labels, sel) { idx ->
            chosen[i] = if (idx == 0) null else candidates[idx - 1]
            from.setValue(label(chosen[i]), COLORS[prefs.color(i)].second)
            panel.hide()
        }
        panel.show(if (i == 0) "Primary subtitle" else "Secondary subtitle", content, focus, 520)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (panel.isOpen) panel.back() else super.onBackPressed()
    }
}
