package com.blue.dualsub

import android.app.Activity
import android.content.Context
import android.content.Intent
import java.io.File

/** Recognises the language of a subtitle file from its text (Polish and English only). */
object SubLang {
    private val polish = Regex("[ąćęłńśźżĄĆĘŁŃŚŹŻ]")
    private val english = Regex("\\b(the|and|you|that|this|with|have|what|are|for|not|your)\\b", RegexOption.IGNORE_CASE)
    private val cache = HashMap<String, String>()

    /** "pl", "en", or null when unknown. Reads only the first part of the file. */
    @Synchronized
    fun detect(f: File): String? {
        val key = f.path + "|" + f.length()
        cache[key]?.let { return it.ifEmpty { null } }
        val r = compute(f)
        cache[key] = r ?: ""
        return r
    }

    private fun compute(f: File): String? {
        val buf = ByteArray(65536)
        var n = 0
        try {
            f.inputStream().use { input ->
                while (n < buf.size) {
                    val r = input.read(buf, n, buf.size - n)
                    if (r <= 0) break
                    n += r
                }
            }
        } catch (e: Exception) {
            return null
        }
        if (n <= 0) return null
        var end = n
        while (end > 0 && buf[end - 1] != '\n'.code.toByte()) end-- // never cut a multi-byte character
        if (end == 0) end = n
        val text = SubtitleParser.decode(buf.copyOf(end))
        if (polish.findAll(text).count() >= 20) return "pl"
        if (english.findAll(text).count() >= 30) return "en"
        return null
    }
}

/** Opens the play screen for a video and holds the subtitle auto-detection helpers. */
object PlayLauncher {

    private val subDirs = setOf("subs", "sub", "subtitles", "subtitle", "napisy")

    fun matches(name: String, words: String) =
        Regex("(^|[^a-z])($words)([^a-z]|$)").containsMatchIn(name.lowercase())

    /** Called when the user picks a video: shows the Play / subtitles screen. */
    fun play(act: Activity, video: File) {
        act.startActivity(Intent(act, PlaySetupActivity::class.java).putExtra("video", video.absolutePath))
    }

    /** Subtitle files next to the video (and in Subs / Subtitles / Napisy folders), the video's own first. */
    fun candidates(video: File): List<File> {
        val dir = video.parentFile ?: return emptyList()
        val kids = try { dir.listFiles() } catch (e: Exception) { null } ?: return emptyList()
        val found = ArrayList<File>()
        for (f in kids) {
            if (f.isFile && Media.isSub(f)) found.add(f)
            else if (f.isDirectory && f.name.lowercase() in subDirs) collect(f, 0, found)
        }
        val sorted = found.sortedBy { it.name.lowercase() }
        val own = ownOf(video, sorted, kids.count { it.isFile && Media.isVideo(it) })
        return own + sorted.filter { it !in own }
    }

    private fun collect(d: File, depth: Int, out: ArrayList<File>) {
        if (depth > 2) return
        d.listFiles()?.forEach {
            if (it.isFile && Media.isSub(it)) out.add(it) else if (it.isDirectory) collect(it, depth + 1, out)
        }
    }

    /** Files that belong to this video: same name start, per-video folder, or the only video in the folder. */
    private fun ownOf(video: File, subs: List<File>, videosInFolder: Int): List<File> {
        val vb = video.nameWithoutExtension.lowercase()
        return subs.filter { s ->
            val sb = s.nameWithoutExtension.lowercase()
            sb.startsWith(vb) ||
                s.parentFile?.name?.lowercase() == vb ||
                videosInFolder <= 1 ||
                similarity(vb, sb) >= 0.6
        }
    }

    private fun tokens(s: String): Set<String> =
        s.split(Regex("[^a-z0-9]+")).filter { it.length > 1 && !Regex("^(pl|pol|polish|polski|en|eng|english|srt|vtt)$").matches(it) }.toSet()

    private fun similarity(a: String, b: String): Double {
        val x = tokens(a)
        val y = tokens(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.intersect(y).size.toDouble() / x.union(y).size
    }

    /** Short name for lists: files in a Subs folder show the folder too. */
    fun label(video: File, f: File): String =
        if (f.parentFile == video.parentFile) f.name else (f.parentFile?.name ?: "") + "/" + f.name

    /**
     * Picks the primary and secondary subtitle automatically, using the preferred languages:
     * first by file name, then (Polish/English) by the text inside, then by file order.
     */
    fun guess(ctx: Context, video: File): Pair<File?, File?> {
        val prefs = Prefs(ctx)
        return guessFor(video, prefs.lang(0), prefs.lang(1))
    }

    /** [l0] / [l1] are indexes into [Langs.ALL] for the primary and secondary language. */
    fun guessFor(video: File, l0: Int, l1: Int): Pair<File?, File?> {
        val all = candidates(video)
        if (all.isEmpty()) return Pair(null, null)
        val kids = try { video.parentFile?.listFiles() } catch (e: Exception) { null }
        val own = ownOf(video, all, kids?.count { it.isFile && Media.isVideo(it) } ?: 1)
        val pool = own.ifEmpty { all }

        var a = pool.firstOrNull { matches(it.nameWithoutExtension, Langs.pattern(l0)) }
        var b = pool.firstOrNull { it != a && matches(it.nameWithoutExtension, Langs.pattern(l1)) }
        if (a == null) {
            val iso = Langs.iso(l0)
            if (iso != null) a = pool.firstOrNull { it != b && SubLang.detect(it) == iso }
        }
        if (b == null) {
            val iso = Langs.iso(l1)
            if (iso != null) b = pool.firstOrNull { it != a && SubLang.detect(it) == iso }
        }
        if (a == null && b == null && own.isNotEmpty()) {
            a = own.getOrNull(0)
            b = own.getOrNull(1)
        } else if ((a == null) != (b == null) && own.size == 2) {
            val other = own.first { it != (a ?: b) }
            if (a == null) a = other else b = other
        }
        return Pair(a, b)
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
