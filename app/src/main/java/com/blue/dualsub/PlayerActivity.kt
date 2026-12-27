package com.blue.dualsub

import android.app.Activity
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.AudioAttributes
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
    private lateinit var subLayer: FrameLayout

    // control overlay
    private lateinit var controls: FrameLayout
    private lateinit var topBar: View
    private lateinit var bottomBar: View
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
    private lateinit var timingBtn: CtlButton
    private lateinit var panel: SidePanel
    private lateinit var spinner: ProgressBar

    private val handler = Handler(Looper.getMainLooper())
    private val tracks = arrayOfNulls<List<Cue>>(2)
    private val names = arrayOf("", "")
    private val files = arrayOfNulls<File>(2)
    private val timing = SubTiming()
    private var subFiles: List<File> = emptyList() // choices for the current video
    private var probe: AudioProbe? = null
    private var probePct = 0
    private var audioInfo = AUDIO_HINT
    private val display = arrayOfNulls<List<Cue>>(2) // aligned versions of tracks (null = use raw)
    private val paired get() = display[0] != null && display[1] != null
    private var alignInfo = ""
    private var alignJob = 0
    private var previewActive = false
    private var subInset = 0
    private var subPanelOpen = false
    private var resumeAfterPanel = false
    private var subUi: SubtitlePanelUi? = null
    private var audioSel = -1
    private var controlsVisible = false
    private var inFront = false
    private var pendingPos = -1L
    private var playlist: List<File> = emptyList()
    private var plIndex = -1
    private var opener: View? = null
    private var lastSaved = 0L

    private val speeds = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private val speedLabels = listOf("0.5x", "0.75x", "Normal", "1.25x", "1.5x", "2x")
    private val preview = arrayOf("Cześć! Jak się masz?", "Hi! How are you?")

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
        subLayer = FrameLayout(this)
        root.addView(subLayer, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        for (v in views) {
            subLayer.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        }

        buildControls(root)

        spinner = ProgressBar(this)
        spinner.isIndeterminate = true
        spinner.indeterminateTintList = ColorStateList.valueOf(Color.WHITE)
        spinner.visibility = View.GONE
        root.addView(spinner, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))

        panel = SidePanel(this)
        panel.onClosed = {
            controls.descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            if (subPanelOpen) {
                subPanelOpen = false
                previewActive = false
                subInset = 0
                subUi = null
                panel.backHandler = null
                if (player.playbackState == Player.STATE_ENDED) {
                    onEnded()
                    opener?.requestFocus()
                } else {
                    player.playWhenReady = resumeAfterPanel
                    layoutSubs(true)
                    showControls(opener)
                }
            } else {
                opener?.requestFocus()
                scheduleHide()
            }
        }
        root.addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        player = ExoPlayer.Builder(this, DefaultRenderersFactory(this).setEnableDecoderFallback(true)).build()
        pv.player = player
        // pause when another app takes over the sound
        player.setAudioAttributes(
            AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true
        )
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
                if (!playWhenReady && !subPanelOpen) showControls(null)
                subUi?.updateValues()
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

    /** Runs [work] in the background and hands its result to [done], unless the player was closed meanwhile. */
    private fun <T> background(work: () -> T, done: (T) -> Unit) {
        Thread {
            val r = work()
            runOnUiThread { if (!isDestroyed) done(r) }
        }.start()
    }

    /** Lists the folder in the background: a sleeping USB drive can take seconds to answer. */
    private fun buildPlaylist() {
        val dir = File(videoPath).parentFile
        background({
            val kids = try { dir?.listFiles { f -> Media.isVideo(f) && f.isFile } } catch (e: Exception) { null }
            kids?.sortedBy { it.name.lowercase() } ?: emptyList()
        }) {
            playlist = it
            updatePlaylistButtons()
        }
    }

    private fun updatePlaylistButtons() {
        plIndex = playlist.indexOfFirst { it.absolutePath == videoPath }
        prevBtn.visibility = if (plIndex > 0) View.VISIBLE else View.GONE
        nextBtn.visibility = if (plIndex >= 0 && plIndex < playlist.size - 1) View.VISIBLE else View.GONE
    }

    private fun startVideo(path: String, sub1: String?, sub2: String?) {
        videoPath = path
        stopAudioSync()
        audioInfo = AUDIO_HINT
        lastSaved = System.currentTimeMillis()
        tracks[0] = null
        tracks[1] = null
        names[0] = ""
        names[1] = ""
        files[0] = sub1?.let { File(it) }
        files[1] = sub2?.let { File(it) }
        timing.restore(prefs.timing(path), files.map { it?.path })
        display[0] = null
        display[1] = null
        alignInfo = "Load two subtitles to enable auto-sync."
        audioSel = -1
        pendingPos = -1L
        for (v in views) v.visibility = View.GONE
        titleTv.text = Fmt.pretty(File(path).name)
        updatePlaylistButtons()
        audioBtn.visibility = View.GONE
        subFiles = emptyList()
        background({ PlayLauncher.candidates(File(path)) }) { if (path == videoPath) subFiles = it }

        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(path))), if (prefs.resumeOn()) prefs.resume(path) else 0L)
        player.prepare()
        player.playWhenReady = true

        loadSub(0, sub1)
        loadSub(1, sub2)
    }

    private fun playIndex(i: Int) {
        if (i !in playlist.indices || i == plIndex) return
        saveResume()
        val f = playlist[i]
        player.pause()
        plIndex = i // a second press while the subtitles are looked up moves on from here
        spinner.visibility = View.VISIBLE
        background({
            val saved = prefs.savedSubs(f.absolutePath)
            val savedA = saved?.first?.let { File(it) }?.takeIf { it.exists() }
            val savedB = saved?.second?.let { File(it) }?.takeIf { it.exists() }
            if (savedA != null || savedB != null) Pair(savedA, savedB) else PlayLauncher.guess(this, f)
        }) { (s1, s2) ->
            if (plIndex == i) {
                startVideo(f.absolutePath, s1?.absolutePath, s2?.absolutePath)
                if (!inFront) player.pause()
                showControls(null)
            }
        }
    }

    private fun onEnded() {
        if (subPanelOpen) return // continues when the panel is closed
        saveResume()
        if (prefs.autoNext() && plIndex >= 0 && plIndex < playlist.size - 1) playIndex(plIndex + 1) else showControls(null)
    }

    private fun togglePlay() {
        player.playWhenReady = !player.playWhenReady
    }

    // ---------- subtitles ----------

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
                if (isDestroyed) return@runOnUiThread
                if (cues.isNullOrEmpty()) {
                    Toast.makeText(this, "Could not read subtitles: ${File(path).name}", Toast.LENGTH_LONG).show()
                } else if (File(path) == files[i]) {
                    tracks[i] = cues
                    tryAlign()
                }
            }
        }.start()
    }

    private fun applyStyle() {
        for (i in 0..1) {
            views[i].textSize = prefs.size(i).toFloat()
            views[i].setTextColor(COLORS[prefs.color(i)].second)
            views[i].setBackgroundColor(Color.argb(prefs.bg(i) * 255 / 100, 0, 0, 0))
        }
        layoutSubs(false)
    }

    /**
     * Places the visible subtitles by their vertical position (0 = top, 100 = bottom) inside the free
     * band of the screen, and pushes them apart so they never overlap when there is room.
     */
    private fun layoutSubs(animate: Boolean) {
        val w = subLayer.width
        val h = subLayer.height
        if (w == 0 || h == 0) {
            subLayer.post { layoutSubs(false) }
            return
        }
        val side = dp(64)
        val availW = (w - 2 * side - subInset).coerceAtLeast(dp(200))
        val top = if (controlsVisible) dp(100) else dp(20)
        val bottom = h - (if (controlsVisible) dp(215) else dp(30))

        // Each subtitle owns a fixed two-line slot that does not depend on what is currently shown,
        // so one subtitle appearing or disappearing never moves the other.
        val slotH = IntArray(2)
        val slotY = IntArray(2)
        for (i in 0..1) {
            val v = views[i]
            slotH[i] = 2 * v.lineHeight + v.paddingTop + v.paddingBottom
            val edge = top + (prefs.ypos(i) / 100f * (bottom - top)).toInt()
            slotY[i] = (edge - slotH[i]).coerceIn(top, maxOf(top, bottom - slotH[i]))
        }
        val order = listOf(0, 1).sortedWith(compareBy<Int>({ prefs.ypos(it) }, { if (prefs.sub1Above()) it else -it }))
        val up = order[0]
        val lo = order[1]
        val slotOverlap = slotY[up] + slotH[up] + dp(6) - slotY[lo]
        if (slotOverlap > 0) {
            val room = bottom - (slotY[lo] + slotH[lo])
            val down = minOf(slotOverlap, maxOf(0, room))
            slotY[lo] += down
            val rem = slotOverlap - down
            if (rem > 0) slotY[up] = maxOf(top, slotY[up] - rem)
        }

        // Place the visible text inside its slot: bottom-anchored in the lower half of the screen,
        // top-anchored in the upper half.
        val y = IntArray(2)
        val hgt = IntArray(2)
        for (i in 0..1) {
            val v = views[i]
            if (v.visibility != View.VISIBLE) continue
            val lp = v.layoutParams as FrameLayout.LayoutParams
            // centered views move by the full difference between their margins: half the inset centers them beside the panel
            if (lp.leftMargin != side || lp.rightMargin != side + subInset / 2) {
                lp.leftMargin = side
                lp.rightMargin = side + subInset / 2
                v.layoutParams = lp
            }
            v.maxWidth = availW
            v.measure(
                View.MeasureSpec.makeMeasureSpec(availW, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            hgt[i] = v.measuredHeight
            y[i] = if (prefs.ypos(i) > 50) slotY[i] + slotH[i] - hgt[i] else slotY[i]
        }

        // A text taller than its slot (three or more lines) may reach the other one: move them apart.
        if (views[0].visibility == View.VISIBLE && views[1].visibility == View.VISIBLE) {
            val clash = y[up] + hgt[up] + dp(4) - y[lo]
            if (clash > 0) {
                val shiftUp = minOf(clash, maxOf(0, y[up] - top))
                y[up] -= shiftUp
                y[lo] += clash - shiftUp
            }
        }
        for (i in 0..1) {
            val v = views[i]
            if (v.visibility != View.VISIBLE) continue
            v.animate().cancel()
            if (animate) v.animate().translationY(y[i].toFloat()).setDuration(180).start()
            else v.translationY = y[i].toFloat()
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
        topBar = top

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
        timingBtn = CtlButton(this, R.drawable.ic_timing, "Timing")

        seek.baseStep = seekMs()
        rewBtn.setBadge(prefs.seekStep().toString())
        fwdBtn.setBadge(prefs.seekStep().toString())
        playBtn.setOnClickListener { togglePlay(); scheduleHide() }
        rewBtn.setOnClickListener { scrub(-seekMs()) }
        fwdBtn.setOnClickListener { scrub(seekMs()) }
        prevBtn.setOnClickListener { playIndex(plIndex - 1) }
        nextBtn.setOnClickListener { playIndex(plIndex + 1) }
        speedBtn.setOnClickListener { openSpeedPanel(speedBtn) }
        audioBtn.setOnClickListener { openAudioPanel(audioBtn) }
        subBtn.setOnClickListener { openSubtitlePanel(subBtn) }
        timingBtn.setOnClickListener { openSubtitlePanel(timingBtn, SubtitlePanelUi.TIMING) }

        fun gap(b: View) = LinearLayout.LayoutParams(wrap, wrap).apply { rightMargin = dp(12) }
        for (b in listOf(playBtn, rewBtn, fwdBtn, prevBtn, nextBtn)) btnRow.addView(b, gap(b))
        btnRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        for (b in listOf(speedBtn, audioBtn, timingBtn, subBtn)) {
            btnRow.addView(b, LinearLayout.LayoutParams(wrap, wrap).apply { leftMargin = dp(12) })
        }
        bottom.addView(btnRow, LinearLayout.LayoutParams(match, wrap))
        controls.addView(bottom, FrameLayout.LayoutParams(match, wrap, Gravity.BOTTOM))
        bottomBar = bottom

        root.addView(controls, FrameLayout.LayoutParams(match, match))
    }

    private val hideRunnable = Runnable {
        if (player.playWhenReady && !panel.isOpen && pendingPos < 0) hideControls() else scheduleHide()
    }

    private fun seekMs() = prefs.seekStep() * 1000L

    private fun scheduleHide() {
        handler.removeCallbacks(hideRunnable)
        handler.postDelayed(hideRunnable, prefs.hideSecs() * 1000L)
    }

    private fun showControls(focus: View?) {
        controlsVisible = true
        controls.animate().cancel()
        topBar.animate().cancel()
        bottomBar.animate().cancel()
        if (controls.visibility != View.VISIBLE) {
            controls.alpha = 0f
            topBar.translationY = -dp(28).toFloat()
            bottomBar.translationY = dp(44).toFloat()
            controls.visibility = View.VISIBLE
        }
        controls.animate().alpha(1f).setStartDelay(0).setDuration(280).setInterpolator(Ui.EASE).start()
        topBar.animate().translationY(0f).setStartDelay(0).setDuration(360).setInterpolator(Ui.EASE).start()
        bottomBar.animate().translationY(0f).setStartDelay(0).setDuration(360).setInterpolator(Ui.EASE).start()
        layoutSubs(true) // lift subtitles clear of the bars
        if (focus != null) focus.requestFocus()
        updateControls()
        scheduleHide()
    }

    private fun hideControls() {
        if (!controlsVisible) return
        controlsVisible = false
        handler.removeCallbacks(hideRunnable)
        controls.animate().cancel()
        topBar.animate().cancel()
        bottomBar.animate().cancel()
        controls.animate().alpha(0f).setStartDelay(0).setDuration(260).setInterpolator(Ui.EASE_IN).withEndAction {
            if (!controlsVisible) controls.visibility = View.GONE
        }.start()
        topBar.animate().translationY(-dp(18).toFloat()).setStartDelay(0).setDuration(260).setInterpolator(Ui.EASE_IN).start()
        bottomBar.animate().translationY(dp(30).toFloat()).setStartDelay(0).setDuration(260).setInterpolator(Ui.EASE_IN).start()
        layoutSubs(true)
    }

    private fun updateControls() {
        if (!controlsVisible) return
        val d = player.duration
        val dur = if (d != C.TIME_UNSET && d > 0) d else 0L
        val pos = if (pendingPos >= 0) pendingPos else player.currentPosition.coerceAtLeast(0L)
        seek.set(pos, dur)
        setText(elapsedTv, fmt(pos))
        setText(remainingTv, if (dur > 0) "-" + fmt((dur - pos).coerceAtLeast(0L)) else "")
        if (dur > 0) {
            val speed = player.playbackParameters.speed
            val end = System.currentTimeMillis() + ((dur - pos) / speed).toLong()
            setText(endsTv, "Ends at " + DateFormat.getTimeFormat(this).format(Date(end)))
        } else {
            setText(endsTv, "")
        }
    }

    /** Setting a text lays the whole overlay out again, so only do it when it changed. */
    private fun setText(tv: TextView, s: String) {
        if (tv.text.toString() != s) tv.text = s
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
            var changed = false
            for (i in 0..1) {
                val v = views[i]
                val cues = display[i] ?: tracks[i]
                val on = prefs.enabled(i)
                val cue = if (cues != null && on) SubtitleParser.cueAt(cues, timing.cueTime(i, pos, paired)) else null
                val text: String? = cue?.text ?: if (previewActive && on) preview[i] else null
                if (text == null) {
                    if (v.visibility != View.GONE) { v.visibility = View.GONE; changed = true }
                } else {
                    if (v.text.toString() != text) { v.text = text; changed = true }
                    if (v.visibility != View.VISIBLE) { v.visibility = View.VISIBLE; changed = true }
                }
            }
            if (changed) layoutSubs(false)
            updateControls()
            // keep the place even if the TV is switched off at the wall
            if (player.isPlaying && System.currentTimeMillis() - lastSaved > 30_000) saveResume()
            handler.postDelayed(this, 50)
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    // ---------- lifecycle ----------

    override fun onResume() {
        super.onResume()
        inFront = true
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        inFront = false
        handler.removeCallbacks(ticker)
        if (::player.isInitialized) {
            saveResume()
            player.pause()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        probe?.cancelled = true
        handler.removeCallbacksAndMessages(null)
        if (::player.isInitialized) player.release()
    }

    private fun saveResume() {
        lastSaved = System.currentTimeMillis()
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

        if (panel.isOpen) {
            if (subPanelOpen && code in PLAY_KEYS) {
                val same = code == if (player.playWhenReady) KeyEvent.KEYCODE_MEDIA_PLAY else KeyEvent.KEYCODE_MEDIA_PAUSE
                if (down && rep == 0 && !same) subHost.togglePlaying()
                return true
            }
            return super.dispatchKeyEvent(e)
        }

        // media keys work everywhere
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (down && rep == 0) { togglePlay(); showControls(null) }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (down) { player.playWhenReady = true; showControls(null) }; return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (down) { player.playWhenReady = false; showControls(null) }; return true }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) { showControls(null); scrub(seekMs()) }; return true }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) { showControls(null); scrub(-seekMs()) }; return true }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (down && rep == 0) playIndex(plIndex + 1); return true }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (down && rep == 0) playIndex(plIndex - 1); return true }
            KeyEvent.KEYCODE_MENU -> { if (down && rep == 0) openSubtitlePanel(subBtn); return true }
        }

        val dpad = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
            code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_RIGHT ||
            code == KeyEvent.KEYCODE_DPAD_UP || code == KeyEvent.KEYCODE_DPAD_DOWN

        if (!controlsVisible && dpad) {
            if (!down) return true
            when (code) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (rep == 0) { togglePlay(); showControls(playBtn) }
                }
                KeyEvent.KEYCODE_DPAD_LEFT -> { showControls(seek); scrub(-seekMs()) }
                KeyEvent.KEYCODE_DPAD_RIGHT -> { showControls(seek); scrub(seekMs()) }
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
            panel.isOpen -> panel.back()
            controlsVisible -> hideControls()
            else -> super.onBackPressed()
        }
    }

    // ---------- dual subtitle panel ----------

    private val subHost = object : SubHost {
        override val prefs: Prefs get() = this@PlayerActivity.prefs
        override fun trackName(i: Int) = names[i]
        override fun trackFile(i: Int) = files[i]
        override fun fileLabel(f: File) = PlayLauncher.label(File(videoPath), f)
        override val timing: SubTiming get() = this@PlayerActivity.timing

        override fun timingChanged() {
            saveTiming()
            subUi?.updateValues()
        }

        override fun resetTiming() {
            stopAudioSync()
            audioInfo = AUDIO_HINT
            timing.reset()
            saveTiming()
            tryAlign()
        }

        override fun onTimingTab(open: Boolean) {
            // no sample text here: it would look like a line that is on screen at the wrong time
            previewActive = !open
            player.playWhenReady = open && resumeAfterPanel
        }

        override fun playing() = player.playWhenReady

        override fun togglePlaying() {
            resumeAfterPanel = !player.playWhenReady
            player.playWhenReady = resumeAfterPanel
        }

        override fun syncToAudio() {
            if (probe != null) {
                stopAudioSync()
                audioInfo = "Cancelled."
            } else {
                startAudioSync()
            }
            subUi?.updateValues()
        }

        override fun audioSyncValue() = if (probe != null) "$probePct%  ·  Cancel" else "Start"
        override fun audioStatus() = audioInfo

        override fun subtitleFiles() = subFiles

        override fun setTrackFile(i: Int, f: File?) {
            if (f == files[i]) return
            stopAudioSync()
            audioInfo = AUDIO_HINT
            tracks[i] = null
            display[0] = null
            display[1] = null
            files[i] = f
            names[i] = f?.name ?: ""
            timing.fileChanged(i, tracks[1 - i] != null)
            saveSubs()
            if (f != null) loadSub(i, f.absolutePath) else tryAlign()
        }

        override fun alignStatus() = alignInfo

        override fun setAutoSync(on: Boolean) = tryAlign()

        override fun swapTracks() {
            val t = tracks[0]; tracks[0] = tracks[1]; tracks[1] = t
            val n = names[0]; names[0] = names[1]; names[1] = n
            files.reverse()
            display.reverse()
            timing.swap()
            stopAudioSync()
            saveSubs()
            // an alignment still being computed was for the old order
            if (!paired) tryAlign()
        }

        override fun resetStyle() {
            prefs.resetSubtitleStyle()
            applyStyle()
        }

        override fun changed() = applyStyle()
    }

    private fun saveTiming() =
        prefs.setTiming(videoPath, if (timing.isDefault) null else timing.encode(files.map { it?.path }))

    /** Remembers the subtitle files picked in the player, and the timing that goes with them. */
    private fun saveSubs() {
        prefs.setSavedSubs(videoPath, files[0]?.path, files[1]?.path)
        saveTiming()
    }

    private fun openSubtitlePanel(from: View, tab: Int = 0) {
        if (subPanelOpen || panel.isOpen) return
        subPanelOpen = true
        resumeAfterPanel = player.playWhenReady
        player.pause()
        hideControls()
        subInset = dp(480)
        opener = from
        val ui = SubtitlePanelUi(this, subHost, tab)
        subUi = ui
        panel.show("", ui.root, ui.firstFocus(), 470, 0x22000000)
        panel.backHandler = { ui.back() }
        layoutSubs(true)
    }

    // ---------- matching the subtitles to the sound ----------

    private fun stopAudioSync() {
        probe?.cancelled = true
        probe = null
    }

    /**
     * Listens to parts of the film in the background and shifts the subtitles to where people speak.
     * Playback goes on meanwhile.
     */
    private fun startAudioSync() {
        val dur = player.duration
        // While their lines are paired both subtitles share one clock, so one result fits both.
        val both = paired
        val cues = List(2) { display[it] ?: tracks[it] }
        val ref = timing.ref
        if (dur == C.TIME_UNSET || dur <= 0 || cues.all { it == null }) {
            audioInfo = if (cues.all { it == null }) "Choose a subtitle file first." else "The video is still loading."
            return
        }
        val job = AudioProbe(videoPath)
        probe = job
        probePct = 0
        audioInfo = "Listening to the film. This can take a minute or two."
        Thread {
            var error = "The audio could not be analyzed."
            val found = try {
                val windows = job.run(dur) { pct ->
                    runOnUiThread {
                        if (probe === job && pct != probePct) {
                            probePct = pct
                            subUi?.updateValues()
                        }
                    }
                }
                if (job.cancelled) null else cues.map { c -> c?.let { SpeechSync.match(it, windows) } }
            } catch (e: AudioProbe.ProbeException) {
                error = e.message ?: error
                null
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (probe !== job || isDestroyed) return@runOnUiThread
                probe = null
                audioInfo = if (found == null) error else applyAudioSync(found, both, ref)
                subUi?.updateValues()
                if (!subPanelOpen) Toast.makeText(this, audioInfo, Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    /** Applies the matches and returns the text that tells the user what happened. */
    private fun applyAudioSync(found: List<SpeechSync.Match?>, both: Boolean, ref: Int): String {
        if (both != paired || ref != timing.ref) return "The subtitles changed meanwhile. Start again."
        val good = found.map { m -> m?.takeIf { it.confident } }
        val unsure = "No clear match with the sound, so nothing was changed. Use the rows above to adjust by hand."
        fun describe(f: TimeFix) = SubtitlePanelUi.seconds(f.offsetMs) +
            if (f.scale != 1.0) " and frame rate corrected" else ""
        val text: String
        if (both) {
            val best = good.filterNotNull().maxByOrNull { it.score } ?: return unsure
            timing.fix[ref] = best.fix
            timing.resetManual()
            text = "Matched to the sound: both ${describe(best.fix)}"
        } else {
            if (good.all { it == null }) return unsure
            // the shared shift has to go; keep its effect for a subtitle that could not be matched
            for (i in 0..1) timing.own[i] = if (good[i] != null) 0L else timing.manual(i)
            timing.shared = 0L
            val parts = ArrayList<String>()
            for (i in 0..1) {
                val name = if (i == 0) "primary" else "secondary"
                val m = good[i]
                if (m != null) {
                    timing.fix[i] = m.fix
                    parts.add("$name ${describe(m.fix)}")
                } else if (tracks[i] != null) {
                    parts.add("$name unchanged (no clear match)")
                }
            }
            text = "Matched to the sound: " + parts.joinToString(", ")
        }
        saveTiming()
        return "$text. Fine-tune with the rows above."
    }

    /** (Re)computes the line-by-line alignment of the two subtitle files in the background. */
    private fun tryAlign() {
        display[0] = null
        display[1] = null
        // the file whose clock is trusted stays as it is, the other one is moved onto it
        val ref = timing.ref
        val a = tracks[ref]
        val b = tracks[1 - ref]
        alignJob++
        val job = alignJob
        when {
            a == null || b == null -> alignInfo = "Load two subtitle files to enable auto-sync."
            !prefs.autoSync() -> alignInfo = "Auto-sync is off. The two files are shown independently."
            else -> {
                alignInfo = "Analyzing the two subtitle files…"
                Thread {
                    val r = try { SubtitleAligner.align(a, b) } catch (e: Exception) { null }
                    runOnUiThread {
                        if (job == alignJob) {
                            if (r != null && r.aligned) {
                                display[ref] = r.a
                                display[1 - ref] = r.b
                            }
                            alignInfo = r?.summary ?: "Alignment failed. The files are shown independently."
                            subUi?.updateValues()
                        }
                    }
                }.start()
            }
        }
        subUi?.updateValues()
    }

    private companion object {
        const val AUDIO_HINT = "Finds the right timing by listening for speech in the film. Any audio language works."
        val PLAY_KEYS = setOf(
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE
        )
    }
}
