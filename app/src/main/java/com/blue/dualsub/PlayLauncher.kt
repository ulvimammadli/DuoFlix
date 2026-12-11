package com.blue.dualsub

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import java.io.File

/** Subtitle auto-matching + launch of the player (same behaviour as before, moved out of MainActivity). */
object PlayLauncher {

    private fun matches(name: String, words: String) =
        Regex("(^|[^a-z])($words)([^a-z]|$)").containsMatchIn(name.lowercase())

    fun play(act: Activity, video: File) {
        val dir = video.parentFile
        val all = dir?.listFiles { f -> f.isFile && f.extension.lowercase() in Media.SUB_EXT }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        if (all.isEmpty()) {
            launch(act, video, null, null)
            return
        }
        val base = video.nameWithoutExtension.lowercase()
        val related = all.filter { it.name.lowercase().startsWith(base) }.ifEmpty { all }
        val ordered = related + all.filter { it !in related }
        val pl = related.firstOrNull { matches(it.nameWithoutExtension, "pl|pol|polish|polski") }
        val en = related.firstOrNull { matches(it.nameWithoutExtension, "en|eng|english") }

        if (pl != null && en != null) {
            AlertDialog.Builder(act)
                .setTitle(Fmt.pretty(video.name))
                .setMessage("Subtitle 1: ${pl.name}\nSubtitle 2: ${en.name}")
                .setPositiveButton("Play") { _, _ -> launch(act, video, pl, en) }
                .setNegativeButton("Choose subtitles") { _, _ -> manual(act, video, ordered) }
                .show()
        } else {
            manual(act, video, ordered)
        }
    }

    /** Non-interactive subtitle guess for auto-advancing to another video (only its own subtitle files). */
    fun guess(video: File): Pair<File?, File?> {
        val dir = video.parentFile
        val all = dir?.listFiles { f -> f.isFile && f.extension.lowercase() in Media.SUB_EXT }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        val base = video.nameWithoutExtension.lowercase()
        val related = all.filter { it.name.lowercase().startsWith(base) }
        if (related.isEmpty()) return Pair(null, null)
        val pl = related.firstOrNull { matches(it.nameWithoutExtension, "pl|pol|polish|polski") }
        val en = related.firstOrNull { matches(it.nameWithoutExtension, "en|eng|english") }
        if (pl == null && en == null) return Pair(related.getOrNull(0), related.getOrNull(1))
        return Pair(pl, en)
    }

    private fun manual(act: Activity, video: File, subs: List<File>) {
        pick(act, "Subtitle 1 (e.g. Polish)", subs) { s1 ->
            pick(act, "Subtitle 2 (e.g. English)", subs) { s2 -> launch(act, video, s1, s2) }
        }
    }

    private fun pick(act: Activity, title: String, subs: List<File>, cb: (File?) -> Unit) {
        val names = arrayOf("(none)") + subs.map { it.name }
        AlertDialog.Builder(act)
            .setTitle(title)
            .setItems(names) { _, which -> cb(if (which == 0) null else subs[which - 1]) }
            .show()
    }

    private fun launch(act: Activity, video: File, s1: File?, s2: File?) {
        act.startActivity(Intent(act, PlayerActivity::class.java).apply {
            putExtra("video", video.absolutePath)
            putExtra("sub1", s1?.absolutePath)
            putExtra("sub2", s2?.absolutePath)
        })
    }
}
