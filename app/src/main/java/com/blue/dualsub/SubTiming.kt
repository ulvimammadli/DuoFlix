package com.blue.dualsub

import kotlin.math.roundToLong

/** Maps a subtitle file's own clock to the video's clock: video = subtitle * scale + offsetMs. */
data class TimeFix(val scale: Double, val offsetMs: Long) {
    companion object {
        val NONE = TimeFix(1.0, 0L)
    }
}

/**
 * All timing corrections for the two subtitles of one video. They add up:
 *  - [shared]: manual shift of both subtitles together,
 *  - [own]: manual shift of one subtitle,
 *  - [fix]: the correction found by matching a subtitle to the film's audio.
 * Positive shifts make subtitles appear later.
 */
class SubTiming {
    var shared = 0L
    val own = longArrayOf(0L, 0L)
    val fix = arrayOf(TimeFix.NONE, TimeFix.NONE)

    /** The subtitle whose clock both follow while their lines are paired with each other. */
    var ref = 0

    /** Total manual shift of subtitle [i]. */
    fun manual(i: Int) = shared + own[i]

    /** Where to look in subtitle [i]'s cue list for video position [posMs]. */
    fun cueTime(i: Int, posMs: Long, paired: Boolean): Long {
        val f = fix[if (paired) ref else i]
        return ((posMs - manual(i) - f.offsetMs) / f.scale).roundToLong()
    }

    fun resetManual() {
        shared = 0L
        own.fill(0L)
    }

    fun reset() {
        resetManual()
        fix.fill(TimeFix.NONE)
        ref = 0
    }

    val isDefault: Boolean
        get() = shared == 0L && own.all { it == 0L } && fix.all { it == TimeFix.NONE } && ref == 0

    /** Subtitle [i] now uses another file: corrections made for the old file no longer apply. */
    fun fileChanged(i: Int, otherLoaded: Boolean) {
        own[i] = 0L
        fix[i] = TimeFix.NONE
        if (!otherLoaded) shared = 0L
        ref = if (otherLoaded) 1 - i else i // keep following the file whose timing is already right
    }

    fun swap() {
        own.reverse()
        fix.reverse()
        ref = 1 - ref
    }

    /** [files] identify the subtitles the timing belongs to; see [restore]. */
    fun encode(files: List<String?>): String = listOf(
        shared, own[0], own[1], fix[0].scale, fix[0].offsetMs, fix[1].scale, fix[1].offsetMs, ref,
        files[0] ?: "", files[1] ?: ""
    ).joinToString("\n")

    /** Loads what [encode] saved, leaving out the parts made for a file that is no longer in use. */
    fun restore(saved: String?, files: List<String?>) {
        reset()
        val p = saved?.split("\n") ?: return
        if (p.size != 10) return
        val same = BooleanArray(2) { files[it] != null && files[it] == p[8 + it] }
        if (!same[0] && !same[1]) return
        try {
            shared = p[0].toLong()
            for (i in 0..1) if (same[i]) {
                own[i] = p[1 + i].toLong()
                val scale = p[3 + 2 * i].toDouble()
                if (scale > 0.5 && scale < 2.0) fix[i] = TimeFix(scale, p[4 + 2 * i].toLong())
            }
            ref = p[7].toInt().coerceIn(0, 1)
            if (!same[ref]) ref = 1 - ref
        } catch (e: NumberFormatException) {
            reset()
        }
    }
}
