package com.blue.dualsub

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File
import java.util.Date
import java.util.Locale

class PlayerActivity : Activity() {

    private class Item(val label: () -> String, val action: (() -> Unit) -> Unit)

    private lateinit var player: ExoPlayer
    private lateinit var prefs: Prefs
    private lateinit var videoPath: String
    private lateinit var views: Array<TextView>
    private lateinit var topBox: LinearLayout
    private lateinit var bottomBox: LinearLayout

    // control overlay
    private lateinit var controls: FrameLayout
    private lateinit var titleTv: TextView
    private lateinit var endsTv: TextView
    private lateinit var elapsedTv: TextView
    private lateinit var remainingTv: TextView
    private lateinit var seek: SeekBarView
    private lateinit var playBtn: CtlButton
    private lateinit var prevBtn: CtlButton
    private lateinit var nextBtn: CtlButton
    private lateinit var speedBtn: CtlButton
    private lateinit var audioBtn: CtlButton
    private lateinit var subBtn: CtlButton
    private lateinit var panel: SidePanel
    private lateinit var spinner: ProgressBar

    private val handler = Handler(Looper.getMainLooper())
    private val tracks = arrayOfNulls<List<Cue>>(2)
    private val names = arrayOf("", "")
    private val offsets = longArrayOf(0L, 0L) // ms; positive = subtitles appear later
    private var menuOpen = false
    private var audioSel = -1
    private var controlsVisible = false
    private var pendingPos = -1L
    private var playlist: List<File> = emptyList()
    private var plIndex = -1
    private var opener: View? = null

    private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private val speedLabels = listOf("0.5x", "0.75x", "Normal", "1.25x", "1.5x", "2x")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = Prefs(this)
        videoPath = intent.getStringExtra("video") ?: run { finish(); return }

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)

        val pv = PlayerView(this)
        pv.useController = false
        pv.isFocusable = false
        pv.subtitleView?.visibility = View.GONE
        root.addView(pv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        views = Array(2) { makeSubView() }
        topBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        bottomBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        root.addView(topBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            topMargin = dp(28); leftMargin = dp(64); rightMargin = dp(64)
        })
        root.addView(bottomBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            bottomMargin = dp(36); leftMargin = dp(64); rightMargin = dp(64)
        })

        buildControls(root)

        spinner = ProgressBar(this)
        spinner.isIndeterminate = true
        spinner.indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        spinner.visibility = View.GONE
        root.addView(spinner, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))

        panel = SidePanel(this)
        panel.onClosed = {
            controls.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            opener?.requestFocus()
            scheduleHide()
        }
        root.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        player = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true)).build()
        pv.player = player
        // embedded subtitles are not drawn; we draw our own two tracks
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                Toast.makeText(this@PlayerActivity, "Playback error: ${error.errorCodeName}", Toast.LENGTH_LONG).show()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                playBtn.setIcon(if (playWhenReady) R.drawable.ic_pause else R.drawable.ic_play)
                playBtn.setLabel("")
                if (!playWhenReady) showControls(null)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                spinner.visibility = if (playbackState == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (playbackState == Player.STATE_ENDED) onEnded()
            }

            override fun onTracksChanged(tracks: Tracks) = updateAudioButton()

            override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
                speedBtn.setLabel(speedName(playbackParameters.speed))
            }
        })

        applyStyle()
        buildPlaylist()
        startVideo(videoPath, intent.getStringExtra("sub1"), intent.getStringExtra("sub2"))
        showControls(null)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ---------- playback of a (new) video ----------

    private fun buildPlaylist() {
        val dir = File(videoPath).parentFile
        playlist = dir?.listFiles { f -> f.isFile && Media.isVideo(f) }?.sortedBy { it.name.lowercase() } ?: emptyList()
    }

    private fun startVideo(path: String, sub1: String?, sub2: String?) {
        videoPath = path
        plIndex = playlist.indexOfFirst { it.absolutePath == path }
        tracks[0] = null
        tracks[1] = null
        names[0] = ""
        names[1] = ""
        offsets[0] = 0L
        offsets[1] = 0L
        audioSel = -1
        pendingPos = -1L
        for (v in views) v.visibility = View.GONE
        titleTv.text = Fmt.pretty(File(path).name)
        prevBtn.visibility = if (plIndex > 0) View.VISIBLE else View.GONE
        nextBtn.visibility = if (plIndex >= 0 && plIndex < playlist.size - 1) View.VISIBLE else View.GONE
        audioBtn.visibility = View.GONE

        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))), prefs.resume(path))
        player.prepare()
        player.playWhenReady = true

        loadSub(0, sub1)
        loadSub(1, sub2)
    }

    private fun playIndex(i: Int) {
        if (i !in playlist.indices || i == plIndex) return
        saveResume()
        val f = playlist[i]
        val (s1, s2) = PlayLauncher.guess(f)
        startVideo(f.absolutePath, s1?.absolutePath, s2?.absolutePath)
        showControls(null)
    }

    private fun onEnded() {
        saveResume()
        if (plIndex >= 0 && plIndex < playlist.size - 1) playIndex(plIndex + 1) else showControls(null)
    }

    private fun togglePlay() {
        player.playWhenReady = !player.playWhenReady
    }

    // ---------- subtitles (unchanged logic) ----------

    private fun makeSubView() = TextView(this).apply {
        gravity = Gravity.CENTER
        setShadowLayer(8f, 0f, 0f, Color.BLACK)
        setPadding(dp(12), dp(3), dp(12), dp(3))
        visibility = View.GONE
    }

    private fun loadSub(i: Int, path: String?) {
        if (path == null) return
        names[i] = File(path).name
        Thread {
            val cues = try { SubtitleParser.load(File(path)) } catch (e: Exception) { null }
            runOnUiThread {
                if (cues.isNullOrEmpty()) {
                    Toast.makeText(this, "Could not read subtitles: ${File(path).name}", Toast.LENGTH_LONG).show()
                } else if (File(path).name == names[i]) {
                    tracks[i] = cues
                }
            }
        }.start()
    }

    private fun applyStyle() {
        val alpha = prefs.bgPercent() * 255 / 100
        for (i in 0..1) {
            views[i].textSize = prefs.size(i).toFloat()
            views[i].setTextColor(COLORS[prefs.color(i)].second)
            views[i].setBackgroundColor(Color.argb(alpha, 0, 0, 0))
        }
        relayout()
    }

    private fun relayout() {
        topBox.removeAllViews()
        bottomBox.removeAllViews()
        val order = if (prefs.sub1Above()) listOf(0, 1) else listOf(1, 0)
        for (i in order) {
            val box = if (prefs.position(i) == 0) topBox else bottomBox
            val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            lp.gravity = Gravity.CENTER_HORIZONTAL
            lp.topMargin = dp(2)
            box.addView(views[i], lp)
        }
    }

    // ---------- control overlay ----------

    private fun buildControls(root: FrameLayout) {
        val match = ViewGroup.LayoutParams.MATCH_PARENT
        val wrap = ViewGroup.LayoutParams.WRAP_CONTENT
        controls = FrameLayout(this)
        controls.visibility = View.GONE
        controls.clipChildren = false

        val topScrim = View(this)
        topScrim.background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xCC000000.toInt(), 0x00000000))
        controls.addView(topScrim, FrameLayout.LayoutParams(match, dp(170), Gravity.TOP))
        val bottomScrim = View(this)
        bottomScrim.background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xEE000000.toInt(), 0x00000000))
        controls.addView(bottomScrim, FrameLayout.LayoutParams(match, dp(340), Gravity.BOTTOM))

        // top bar: title + "ends at"
        val top = LinearLayout(this)
        top.orientation = LinearLayout.HORIZONTAL
        top.gravity = Gravity.CENTER_VERTICAL
        top.setPadding(dp(56), dp(30), dp(56), 0)
        titleTv = Ui.label(this, "", 26f, Ui.TEXT, Ui.medium)
        titleTv.maxLines = 1
        titleTv.ellipsize = android.text.TextUtils.TruncateAt.END
        top.addView(titleTv, LinearLayout.LayoutParams(0, wrap, 1f))
        endsTv = Ui.label(this, "", 16f, Ui.TEXT2)
        top.addView(endsTv)
        controls.addView(top, FrameLayout.LayoutParams(match, wrap, Gravity.TOP))

        // bottom: seek row + buttons
        val bottom = LinearLayout(this)
        bottom.orientation = LinearLayout.VERTICAL
        bottom.clipChildren = false
        bottom.setPadding(dp(56), 0, dp(56), dp(30))

        val seekRow = LinearLayout(this)
        seekRow.orientation = LinearLayout.HORIZONTAL
        seekRow.gravity = Gravity.CENTER_VERTICAL
        elapsedTv = Ui.label(this, "0:00", 16f, Ui.TEXT, Ui.medium)
        elapsedTv.minWidth = dp(76)
        elapsedTv.gravity = Gravity.END
        seek = SeekBarView(this)
        seek.onScrub = { scrub(it) }
        seek.onToggle = { togglePlay() }
        remainingTv = Ui.label(this, "", 16f, Ui.TEXT2, Ui.medium)
        remainingTv.minWidth = dp(88)
        seekRow.addView(elapsedTv)
        seekRow.addView(seek, LinearLayout.LayoutParams(0, dp(36), 1f).apply { leftMargin = dp(8); rightMargin = dp(8) })
        seekRow.addView(remainingTv)
        bottom.addView(seekRow, LinearLayout.LayoutParams(match, wrap))

        val btnRow = LinearLayout(this)
        btnRow.orientation = LinearLayout.HORIZONTAL
        btnRow.gravity = Gravity.CENTER_VERTICAL
        btnRow.clipChildren = false
        btnRow.setPadding(dp(6), dp(14), dp(6), 0)

        playBtn = CtlButton(this, R.drawable.ic_pause, "", big = true)
        val rewBtn = CtlButton(this, R.drawable.ic_replay, "", badge = "10")
        val fwdBtn = CtlButton(this, R.drawable.ic_forward, "", badge = "10")
        prevBtn = CtlButton(this, R.drawable.ic_prev, "Previous")
        nextBtn = CtlButton(this, R.drawable.ic_next, "Next")
        speedBtn = CtlButton(this, R.drawable.ic_speed, "Speed")
        audioBtn = CtlButton(this, R.drawable.ic_audio, "Audio")
        subBtn = CtlButton(this, R.drawable.ic_subtitles, "Subtitles")

        playBtn.setOnClickListener { togglePlay(); scheduleHide() }
        rewBtn.setOnClickListener { scrub(-10_000L) }
        fwdBtn.setOnClickListener { scrub(10_000L) }
        prevBtn.setOnClickListener { playIndex(plIndex - 1) }
        nextBtn.setOnClickListener { playIndex(plIndex + 1) }
        speedBtn.setOnClickListener { openSpeedPanel(speedBtn) }
        audioBtn.setOnClickListener { openAudioPanel(audioBtn) }
        subBtn.setOnClickListener { showMenu() }

        fun gap(b: View) = LinearLayout.LayoutParams(wrap, wrap).apply { rightMargin = dp(16) }
        for (b in listOf(playBtn, rewBtn, fwdBtn, prevBtn, nextBtn)) btnRow.addView(b, gap(b))
        btnRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        for (b in listOf(speedBtn, audioBtn, subBtn)) {
            btnRow.addView(b, LinearLayout.LayoutParams(wrap, wrap).apply { leftMargin = dp(16) })
        }
        bottom.addView(btnRow, LinearLayout.LayoutParams(match, wrap))
        controls.addView(bottom, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))

        root.addView(controls, FrameLayout.LayoutParams(match, match))
    }

    private val hideRunnable = Runnable {
        if (player.playWhenReady && !panel.isOpen && !menuOpen && pendingPos < 0) hideControls() else scheduleHide()
    }

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, 4500)
    }

    private fun showControls(focus: View?) {
        controlsVisible = true
        controls.animate().cancel()
        if (controls.visibility != View.VISIBLE) {
            controls.alpha = 0f
            controls.visibility = View.VISIBLE
        }
        controls.animate().alpha(1f).setDuration(200).start()
        // lift subtitles clear of the bars
        bottomBox.animate().translationY(-dp(190).toFloat()).setDuration(200).start()
        topBox.animate().translationY(dp(70).toFloat()).setDuration(200).start()
        if (focus != null) focus.requestFocus()
        updateControls()
        scheduleHide()
    }

    private fun hideControls() {
        if (!controlsVisible) return
        controlsVisible = false
        handler.removeCallbacks(hideRunnable)
        controls.animate().cancel()
        controls.animate().alpha(0f).setDuration(250).withEndAction {
            if (!controlsVisible) controls.visibility = View.GONE
        }.start()
        bottomBox.animate().translationY(0f).setDuration(250).start()
        topBox.animate().translationY(0f).setDuration(250).start()
    }

    private fun updateControls() {
        if (!controlsVisible) return
        val d = player.duration
        val dur = if (d != C.TIME_UNSET && d > 0) d else 0L
        val pos = if (pendingPos >= 0) pendingPos else player.currentPosition.coerceAtLeast(0L)
        seek.set(pos, dur)
        elapsedTv.text = fmt(pos)
        remainingTv.text = if (dur > 0) "-" + fmt((dur - pos).coerceAtLeast(0L)) else ""
        if (dur > 0) {
            val speed = player.playbackParameters.speed
            val end = System.currentTimeMillis() + ((dur - pos) / speed).toLong()
            endsTv.text = "Ends at " + DateFormat.getTimeFormat(this).format(Date(end))
        } else {
            endsTv.text = ""
        }
    }

    private val commitSeek = Runnable {
        if (pendingPos >= 0) {
            player.seekTo(pendingPos)
            pendingPos = -1L
        }
    }

    /** Scrub by [delta] ms; the actual seek is issued once the user pauses for a moment. */
    private fun scrub(delta: Long) {
        val d = player.duration
        if (d == C.TIME_UNSET || d <= 0) return
        val base = if (pendingPos >= 0) pendingPos else player.currentPosition
        pendingPos = (base + delta).coerceIn(0L, d)
        handler.removeCallbacks(commitSeek)
        handler.postDelayed(commitSeek, 350)
        updateControls()
        scheduleHide()
    }

    private fun speedName(s: Float): String =
        if (s == 1f) "Speed" else ("" + s).removeSuffix(".0") + "x"

    // ---------- side panels: speed / audio ----------

    private fun openPanel(title: String, labels: List<String>, selected: Int, from: View, onPick: (Int) -> Unit) {
        opener = from
        controls.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        val (content, focus) = choiceRows(this, labels, selected) { i ->
            onPick(i)
            panel.hide()
        }
        panel.show(title, content, focus)
    }

    private fun openSpeedPanel(from: View) {
        val cur = player.playbackParameters.speed
        val sel = speeds.indexOfFirst { Math.abs(it - cur) < 0.01f }
        openPanel("Playback speed", speedLabels, sel, from) { player.setPlaybackSpeed(speeds[it]) }
    }

    private fun audioGroups() = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }

    private fun updateAudioButton() {
        audioBtn.visibility = if (audioGroups().size > 1) View.VISIBLE else View.GONE
    }

    private fun applyAudio(gs: List<Tracks.Group>, i: Int) {
        audioSel = i
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
            .setOverrideForType(TrackSelectionOverride(gs[i].mediaTrackGroup, 0)).build()
    }

    private fun openAudioPanel(from: View) {
        val gs = audioGroups()
        if (gs.size < 2) return
        val sel = if (audioSel >= 0) audioSel else gs.indexOfFirst { it.isSelected }.coerceAtLeast(0)
        openPanel("Audio", gs.map { audioLabel(it) }, sel, from) { applyAudio(gs, it) }
    }

    private fun langName(code: String?): String? {
        if (code.isNullOrBlank() || code == "und") return null
        val n = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH)
        return if (n.isBlank() || n.equals(code, ignoreCase = true)) code else n
    }

    private fun audioLabel(g: Tracks.Group): String {
        val f = g.getTrackFormat(0)
        val ch = when (f.channelCount) {
            1 -> "Mono"
            2 -> "Stereo"
            6 -> "5.1"
            8 -> "7.1"
            else -> if (f.channelCount > 0) "${f.channelCount}ch" else null
        }
        return listOfNotNull(
            langName(f.language),
            f.label,
            ch,
            f.sampleMimeType?.substringAfter('/')?.uppercase(Locale.US)
        ).joinToString("  ·  ").ifEmpty { "Audio track" }
    }

    // ---------- ticker: syncs subtitles to playback and refreshes the overlay ----------

    private val ticker = object : Runnable {
        override fun run() {
            val pos = player.currentPosition
            for (i in 0..1) {
                val v = views[i]
                val cues = tracks[i]
                val cue = if (cues != null && prefs.enabled(i)) SubtitleParser.cueAt(cues, pos - offsets[i]) else null
                if (cue == null) {
                    if (v.visibility != View.GONE) v.visibility = View.GONE
                } else {
                    if (v.text.toString() != cue.text) v.text = cue.text
                    if (v.visibility != View.VISIBLE) v.visibility = View.VISIBLE
                }
            }
            updateControls()
            handler.postDelayed(this, 100)
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    // ---------- lifecycle ----------

    override fun onResume() {
        super.onResume()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
        if (::player.isInitialized) {
            saveResume()
            player.pause()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::player.isInitialized) player.release()
    }

    private fun saveResume() {
        val d = player.duration
        val p = if (pendingPos >= 0) pendingPos else player.currentPosition
        prefs.setResume(videoPath, if (d != C.TIME_UNSET && p > d - 30_000) 0L else p)
        prefs.setLastPlayed(videoPath, System.currentTimeMillis())
        if (d != C.TIME_UNSET && d > 0) Meta.setDuration(videoPath, d)
    }

    // ---------- remote control ----------

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val code = e.keyCode
        if (code == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e)
        val down = e.action == KeyEvent.ACTION_DOWN
        val rep = e.repeatCount

        // media keys work everywhere
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (down && rep == 0) { togglePlay(); showControls(null) }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) { player.playWhenReady = true; showControls(null) }; return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) { player.playWhenReady = false; showControls(null) }; return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) { showControls(null); scrub(10_000L) }; return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) { showControls(null); scrub(-10_000L) }; return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down && rep == 0) playIndex(plIndex + 1); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (down && rep == 0) playIndex(plIndex - 1); return true }
            KeyEvent.KEYCODE_MENU -> { if (down && rep == 0 && !menuOpen) showMenu(); return true }
        }

        if (panel.isOpen) return super.dispatchKeyEvent(e)

        val dpad = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
            code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN

        if (!controlsVisible && dpad) {
            if (!down) return true
            when (code) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (rep == 0) { togglePlay(); showControls(playBtn) }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> { showControls(seek); scrub(-10_000L) }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { showControls(seek); scrub(10_000L) }
                else -> showControls(playBtn)
            }
            return true
        }

        if (controlsVisible && dpad) scheduleHide()
        return super.dispatchKeyEvent(e)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            panel.isOpen -> panel.hide()
            controlsVisible -> hideControls()
            else -> super.onBackPressed()
        }
    }

    // ---------- subtitle settings menu (replaced by the dual-subtitle panel in Phase 3) ----------

    private fun simple(label: () -> String, act: () -> Unit) = Item(label) { act() }

    private fun fmtOffset(ms: Long) = String.format(Locale.US, "%+.1f s", ms / 1000.0)

    private fun showMenu() {
        if (menuOpen) return
        menuOpen = true
        val wasPlaying = player.playWhenReady
        player.pause()

        val items = ArrayList<Item>()
        for (i in 0..1) {
            if (tracks[i] == null) continue
            val n = i + 1
            items.add(simple({ "Sub $n (${names[i]}): " + if (prefs.enabled(i)) "ON" else "OFF" }) {
                prefs.setEnabled(i, !prefs.enabled(i))
            })
            items.add(simple({ "Sub $n position: " + if (prefs.position(i) == 0) "TOP" else "BOTTOM" }) {
                prefs.setPosition(i, 1 - prefs.position(i))
            })
            items.add(simple({ "Sub $n size: ${prefs.size(i)}" }) {
                val idx = SIZES.indexOf(prefs.size(i))
                prefs.setSize(i, SIZES[(idx + 1) % SIZES.size])
            })
            items.add(simple({ "Sub $n color: ${COLORS[prefs.color(i)].first}" }) {
                prefs.setColor(i, (prefs.color(i) + 1) % COLORS.size)
            })
            items.add(Item({ "Sub $n timing: ${fmtOffset(offsets[i])}   >" }) { refresh -> showOffset(i, refresh) })
        }
        items.add(simple({ "Same position, order: " + if (prefs.sub1Above()) "Sub 1 above Sub 2" else "Sub 2 above Sub 1" }) {
            prefs.setSub1Above(!prefs.sub1Above())
        })
        items.add(simple({ "Subtitle background: ${prefs.bgPercent()}%" }) {
            val idx = BG_PERCENTS.indexOf(prefs.bgPercent())
            prefs.setBgPercent(BG_PERCENTS[(idx + 1) % BG_PERCENTS.size])
        })

        listDialog(
            title = { "Subtitles  (Back = close)" },
            items = items,
            onChange = { applyStyle() },
            onClose = {
                menuOpen = false
                if (wasPlaying) player.play()
                scheduleHide()
            }
        )
    }

    private fun showOffset(i: Int, refreshParent: () -> Unit) {
        fun step(label: String, d: Long) = simple({ label }) { offsets[i] += d }
        listDialog(
            title = { "Sub ${i + 1} timing: ${fmtOffset(offsets[i])}  (+ = later)" },
            items = listOf(
                step("Later  +0.1 s", 100), step("Earlier  -0.1 s", -100),
                step("Later  +0.5 s", 500), step("Earlier  -0.5 s", -500),
                step("Later  +2 s", 2000), step("Earlier  -2 s", -2000),
                simple({ "Reset to 0" }) { offsets[i] = 0L }
            ),
            onClose = refreshParent
        )
    }

    /** Dialog whose list stays open and refreshes in place after each click. */
    private fun listDialog(
        title: () -> String,
        items: List<Item>,
        onChange: () -> Unit = {},
        onClose: () -> Unit = {}
    ) {
        val adapter = object : ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, ArrayList<String>()) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val v = super.getView(position, convertView, parent) as TextView
                v.textSize = 20f
                return v
            }
        }
        adapter.addAll(items.map { it.label() })
        val dialog = AlertDialog.Builder(this).setTitle(title()).setAdapter(adapter, null).create()
        val refresh = {
            adapter.clear()
            adapter.addAll(items.map { it.label() })
            adapter.notifyDataSetChanged()
            dialog.setTitle(title())
        }
        dialog.setOnDismissListener { onClose() }
        dialog.show()
        dialog.listView.setOnItemClickListener { _, _, pos, _ ->
            items[pos].action { refresh() }
            onChange()
            refresh()
        }
    }
}
