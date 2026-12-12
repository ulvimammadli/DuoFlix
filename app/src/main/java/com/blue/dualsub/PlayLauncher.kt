package com.blue.dualsub

import android.app.Activity
import android.content.Context
import android.content.Intent
import java.io.File

/** Opens the play screen for a video and holds the subtitle auto-matching helpers. */
object PlayLauncher {

    private fun matches(name: String, words: String) =
        Regex("(^|[^a-z])($words)([^a-z]|$)").containsMatchIn(name.lowercase())

    /** Called when the user picks a video: shows the Play / subtitles screen. */
    fun play(act: Activity, video: File) {
        act.startActivity(Intent(act, PlaySetupActivity::class.java).putExtra("video", video.absolutePath))
    }

    /** Every subtitle file next to the video, the video's own files first. */
    fun candidates(video: File): List<File> {
        val dir = video.parentFile
        val all = dir?.listFiles { f -> f.isFile && f.extension.lowercase() in Media.SUB_EXT }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        val base = video.nameWithoutExtension.lowercase()
        val own = all.filter { it.name.lowercase().startsWith(base) }
        return own + all.filter { it !in own }
    }

    /** Non-interactive subtitle guess (only the video's own subtitle files), using the preferred languages. */
    fun guess(ctx: Context, video: File): Pair<File?, File?> {
        val base = video.nameWithoutExtension.lowercase()
        val related = candidates(video).filter { it.name.lowercase().startsWith(base) }
        if (related.isEmpty()) return Pair(null, null)
        val prefs = Prefs(ctx)
        val pl = related.firstOrNull { matches(it.nameWithoutExtension, Langs.pattern(prefs.lang(0))) }
        val en = related.firstOrNull { matches(it.nameWithoutExtension, Langs.pattern(prefs.lang(1))) }
        if (pl == null && en == null) return Pair(related.getOrNull(0), related.getOrNull(1))
        return Pair(pl, en)
    }

    /** Starts playback. [fromStart] forgets the saved position first. */
    fun start(act: Activity, video: File, s1: File?, s2: File?, fromStart: Boolean) {
        val prefs = Prefs(act)
        if (fromStart) prefs.setResume(video.absolutePath, 0L)
        prefs.setSavedSubs(video.absolutePath, s1?.absolutePath, s2?.absolutePath)
        act.startActivity(Intent(act, PlayerActivity::class.java).apply {
            putExtra("video", video.absolutePath)
            putExtra("sub1", s1?.absolutePath)
            putExtra("sub2", s2?.absolutePath)
        })
    }
}
