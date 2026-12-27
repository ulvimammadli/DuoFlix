package com.blue.dualsub

import android.content.Context
import android.graphics.Color

val SIZES = listOf(16, 20, 24, 28, 32, 36, 42, 48)
val BG_PERCENTS = listOf(0, 25, 50, 75)
val COLORS: List<Pair<String, Int>> = listOf(
    "White" to Color.WHITE,
    "Yellow" to Color.YELLOW,
    "Cyan" to Color.CYAN,
    "Green" to Color.GREEN,
    "Orange" to 0xFFFFA500.toInt()
)

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("dualsub", Context.MODE_PRIVATE)

    fun enabled(i: Int) = sp.getBoolean("en$i", true)
    fun setEnabled(i: Int, v: Boolean) = sp.edit().putBoolean("en$i", v).apply()

    /** 0 = top, 1 = bottom */
    fun position(i: Int) = sp.getInt("pos$i", 1)
    fun setPosition(i: Int, v: Int) = sp.edit().putInt("pos$i", v).apply()

    fun size(i: Int) = sp.getInt("size$i", if (i == 0) 28 else 24)
    fun setSize(i: Int, v: Int) = sp.edit().putInt("size$i", v).apply()

    fun color(i: Int) = sp.getInt("color$i", if (i == 0) 1 else 0)
    fun setColor(i: Int, v: Int) = sp.edit().putInt("color$i", v).apply()

    /** When both subtitles share a position: true = subtitle 1 is above subtitle 2 */
    fun sub1Above() = sp.getBoolean("s1above", true)
    fun setSub1Above(v: Boolean) = sp.edit().putBoolean("s1above", v).apply()

    fun bgPercent() = sp.getInt("bg", 50)
    fun setBgPercent(v: Int) = sp.edit().putInt("bg", v).apply()

    fun resume(path: String) = sp.getLong("resume:$path", 0L)
    fun setResume(path: String, ms: Long) = sp.edit().putLong("resume:$path", ms).apply()

    // ----- library / browser (added for the new UI) -----

    /** 0 = name, 1 = date, 2 = size */
    fun sort() = sp.getInt("sort", 0)
    fun setSort(v: Int) = sp.edit().putInt("sort", v).apply()

    fun setLastPlayed(path: String, t: Long) = sp.edit().putLong("last:$path", t).apply()

    /** Most recently played video paths, newest first. */
    fun recent(limit: Int): List<String> =
        sp.all.entries
            .filter { it.key.startsWith("last:") }
            .sortedByDescending { (it.value as? Long) ?: 0L }
            .take(limit)
            .map { it.key.removePrefix("last:") }

    /** 0..1 watched fraction; 0 when unknown or not started. */
    fun progress(path: String, durMs: Long): Float {
        val p = resume(path)
        return if (p > 0 && durMs > 0) (p.toFloat() / durMs).coerceIn(0f, 1f) else 0f
    }

    // ----- dual subtitle panel (Phase 3) -----

    /** Vertical position, 0 = top of the screen, 100 = bottom. Falls back to the old top/bottom choice. */
    fun ypos(i: Int) = sp.getInt("y$i", if (sp.getInt("pos$i", 1) == 0) 0 else 100)
    fun setYpos(i: Int, v: Int) = sp.edit().putInt("y$i", v).apply()

    /** Background opacity per subtitle; falls back to the old shared value. */
    fun bg(i: Int) = sp.getInt("bg$i", bgPercent())
    fun setBg(i: Int, v: Int) = sp.edit().putInt("bg$i", v).apply()

    fun autoSync() = sp.getBoolean("autosync", true)
    fun setAutoSync(v: Boolean) = sp.edit().putBoolean("autosync", v).apply()

    fun resetSubtitleStyle() {
        val e = sp.edit()
        for (i in 0..1) for (k in listOf("en", "pos", "size", "color", "y", "bg")) e.remove(k + i)
        e.remove("s1above").remove("bg").apply()
    }

    // ----- global settings (Phase 4) -----

    fun resumeOn() = sp.getBoolean("resume_on", true)
    fun setResumeOn(v: Boolean) = sp.edit().putBoolean("resume_on", v).apply()

    fun autoNext() = sp.getBoolean("autonext", true)
    fun setAutoNext(v: Boolean) = sp.edit().putBoolean("autonext", v).apply()

    /** Seek step in seconds for the +/- buttons and the remote. */
    fun seekStep() = sp.getInt("seekstep", 10)
    fun setSeekStep(v: Int) = sp.edit().putInt("seekstep", v).apply()

    /** Seconds before the player controls fade out. */
    fun hideSecs() = sp.getInt("hidesecs", 5)
    fun setHideSecs(v: Int) = sp.edit().putInt("hidesecs", v).apply()

    /** Index into [Langs.ALL] for the preferred primary (0) / secondary (1) subtitle language. */
    fun lang(slot: Int) = sp.getInt("lang$slot", if (slot == 0) 0 else 1)
    fun setLang(slot: Int, v: Int) = sp.edit().putInt("lang$slot", v).apply()

    fun accent() = sp.getInt("accent", 0)
    fun setAccent(v: Int) = sp.edit().putInt("accent", v).apply()

    /** 0 = small, 1 = medium, 2 = large posters */
    fun cardSize() = sp.getInt("cardsize", 1)
    fun setCardSize(v: Int) = sp.edit().putInt("cardsize", v).apply()

    fun thumbs() = sp.getBoolean("thumbs", true)
    fun setThumbs(v: Boolean) = sp.edit().putBoolean("thumbs", v).apply()

    fun showSubs() = sp.getBoolean("showsubs", true)
    fun setShowSubs(v: Boolean) = sp.edit().putBoolean("showsubs", v).apply()

    /** The subtitle files last used for a video (primary, secondary); null entries mean none. */
    fun savedSubs(path: String): Pair<String?, String?>? {
        val v = sp.getString("subs:$path", null) ?: return null
        val parts = v.split("|")
        if (parts.size != 2) return null
        return Pair(parts[0].ifEmpty { null }, parts[1].ifEmpty { null })
    }
    fun setSavedSubs(path: String, a: String?, b: String?) =
        sp.edit().putString("subs:$path", (a ?: "") + "|" + (b ?: "")).apply()

    /** Subtitle timing corrections for a video, as written by [SubTiming.encode]; null = none. */
    fun timing(path: String): String? = sp.getString("timing:$path", null)
    fun setTiming(path: String, v: String?) = sp.edit().putString("timing:$path", v).apply()

    /** How far one press moves subtitles in the Timing tab. */
    fun timingStep() = sp.getInt("timingstep", 500)
    fun setTimingStep(ms: Int) = sp.edit().putInt("timingstep", ms).apply()

    fun askedRuntime() = sp.getBoolean("asked_runtime", false)
    fun setAskedRuntime(v: Boolean) = sp.edit().putBoolean("asked_runtime", v).apply()

    fun scanInternal() = sp.getBoolean("scaninternal", true)
    fun setScanInternal(v: Boolean) = sp.edit().putBoolean("scaninternal", v).apply()
}

/** Languages used to auto-pick subtitle files by name (e.g. movie.pl.srt). */
object Langs {
    val ALL: List<Pair<String, String>> = listOf(
        "Polish" to "pl|pol|polish|polski",
        "English" to "en|eng|english",
        "German" to "de|ger|deu|german|deutsch",
        "French" to "fr|fre|fra|french",
        "Spanish" to "es|spa|spanish",
        "Italian" to "it|ita|italian",
        "Russian" to "ru|rus|russian",
        "Czech" to "cs|cze|ces|czech",
        "Ukrainian" to "uk|ukr|ukrainian"
    )

    fun name(i: Int) = ALL[i.coerceIn(0, ALL.size - 1)].first

    /** ISO code for languages whose subtitle text can be recognised by content (see [SubLang]). */
    fun iso(i: Int): String? = when (name(i)) {
        "Polish" -> "pl"
        "English" -> "en"
        else -> null
    }
    fun pattern(i: Int) = ALL[i.coerceIn(0, ALL.size - 1)].second
}
