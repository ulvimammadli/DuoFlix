package com.blue.dualsub

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import java.io.File
import java.util.Locale

class PlayerActivity : Activity() {

    private class Item(val label: () -> String, val action: (() -> Unit) -> Unit)

    private lateinit var player: ExoPlayer
    private lateinit var prefs: Prefs
    private lateinit var videoPath: String
    private lateinit var views: Array<TextView>
    private lateinit var topBox: LinearLayout
    private lateinit var bottomBox: LinearLayout
    private lateinit var info: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val tracks = arrayOfNulls<List<Cue>>(2)
    private val names = arrayOf("", "")
    private val offsets = longArrayOf(0L, 0L) // ms; positive = subtitles appear later
    private var infoUntil = 0L
    private var menuOpen = false
    private var audioSel = -1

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

        info = TextView(this).apply {
            textSize = 16f
            setTextColor(Color.WHITE)
            setBackgroundColor(0x99000000.toInt())
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }
        root.addView(info, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            topMargin = dp(12); rightMargin = dp(24)
        })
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
        })
        player.setMediaItem(MediaItem.fromUri(Uri.fromFile(File(videoPath))), prefs.resume(videoPath))
        player.prepare()
        player.playWhenReady = true

        applyStyle()
        loadSub(0, intent.getStringExtra("sub1"))
        loadSub(1, intent.getStringExtra("sub2"))
        showInfo()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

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
                } else {
                    tracks[i] = cues
                }
            }
        }.start()
    }

    // ---------- layout & style ----------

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

    // ---------- ticker: syncs subtitles to playback ----------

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
            if (System.currentTimeMillis() < infoUntil || !player.playWhenReady) {
                val dur = player.duration.coerceAtLeast(0L)
                info.text = (if (player.playWhenReady) "PLAYING  " else "PAUSED  ") + fmt(pos) + " / " + fmt(dur)
                info.visibility = View.VISIBLE
            } else {
                info.visibility = View.GONE
            }
            handler.postDelayed(this, 100)
        }
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun showInfo() { infoUntil = System.currentTimeMillis() + 3000 }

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
        val p = player.currentPosition
        prefs.setResume(videoPath, if (d != C.TIME_UNSET && p > d - 30_000) 0L else p)
        prefs.setLastPlayed(videoPath, System.currentTimeMillis())
        if (d != C.TIME_UNSET && d > 0) Meta.setDuration(videoPath, d)
    }

    // ---------- remote control ----------

    private fun seekBy(delta: Long) {
        var t = player.currentPosition + delta
        val dur = player.duration
        if (dur != C.TIME_UNSET) t = t.coerceAtMost(dur)
        player.seekTo(t.coerceAtLeast(0L))
        showInfo()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val rep = event?.repeatCount ?: 0
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (rep == 0) { player.playWhenReady = !player.playWhenReady; showInfo() }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { player.playWhenReady = true; showInfo(); return true }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.playWhenReady = false; showInfo(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seekBy(if (rep >= 4) -60_000L else -10_000L); return true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seekBy(if (rep >= 4) 60_000L else 10_000L); return true
            }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_MENU -> {
                if (rep == 0) showMenu()
                return true
            }
            KeyEvent.KEYCODE_DPAD_DOWN -> { showInfo(); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- settings menu ----------

    private fun simple(label: () -> String, act: () -> Unit) = Item(label) { act() }

    private fun fmtOffset(ms: Long) = String.format(Locale.US, "%+.1f s", ms / 1000.0)

    private fun audioGroups() = player.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO && it.isSupported }

    private fun audioLabel(g: Tracks.Group): String {
        val f = g.getTrackFormat(0)
        return listOfNotNull(
            f.language,
            f.label,
            f.channelCount.takeIf { it > 0 }?.let { "${it}ch" },
            f.sampleMimeType?.substringAfter('/')
        ).joinToString(" ").ifEmpty { "track" }
    }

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
        if (audioGroups().size > 1) {
            items.add(simple({
                val gs = audioGroups()
                val idx = if (audioSel >= 0) audioSel else gs.indexOfFirst { it.isSelected }.coerceAtLeast(0)
                "Audio track: " + gs.getOrNull(idx)?.let { audioLabel(it) }
            }) {
                val gs = audioGroups()
                val cur = if (audioSel >= 0) audioSel else gs.indexOfFirst { it.isSelected }.coerceAtLeast(0)
                val next = (cur + 1) % gs.size
                audioSel = next
                player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
                    .setOverrideForType(TrackSelectionOverride(gs[next].mediaTrackGroup, 0)).build()
            })
        }

        listDialog(
            title = { "Settings  (Back = close)" },
            items = items,
            onChange = { applyStyle() },
            onClose = {
                menuOpen = false
                if (wasPlaying) player.play()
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
