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
}
