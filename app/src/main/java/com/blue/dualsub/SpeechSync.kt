package com.blue.dualsub

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Finds the timing of a subtitle file from the film's sound: the right shift is the one where lines are
 * on screen while somebody speaks. Only the timing is used, so the audio language does not matter.
 * Pure computation; [AudioProbe] supplies the audio.
 */
object SpeechSync {
    const val FRAME_MS = 50
    const val RANGE_MS = 90_000L
    private const val STEP_MS = 100L
    private const val MIN_CUES = 15

    /** A stretch of the film: one speech score per [FRAME_MS], starting at [startMs]. */
    class Window(val startMs: Long, val speech: FloatArray)

    class Match(val fix: TimeFix, val score: Double, val confident: Boolean)

    /** Subtitle clock multipliers for files made for another frame rate. */
    private val SCALES = listOf(
        1.0, 1.001, 1 / 1.001,
        25 / 23.976, 23.976 / 25,
        25 / 24.0, 24 / 25.0
    )

    /** Accumulates the loudness of the voice band per frame from mono samples. */
    class Meter(sampleRate: Int, frames: Int) {
        private val energy = DoubleArray(frames)
        private val count = IntArray(frames)
        private val highPass = Biquad(sampleRate, 250.0, true)
        private val lowPass = Biquad(sampleRate, 3500.0, false)

        fun add(frame: Int, sample: Float) {
            val y = lowPass.next(highPass.next(sample.toDouble()))
            if (frame in energy.indices) {
                energy[frame] += y * y
                count[frame]++
            }
        }

        /** Log loudness per frame, or null when most of the window has no audio. */
        fun levels(): FloatArray? {
            if (count.count { it > 0 } < count.size * 0.8) return null
            return FloatArray(energy.size) {
                if (count[it] == 0) -8f else log10(energy[it] / count[it] + 1e-8).toFloat()
            }
        }
    }

    private class Biquad(rate: Int, hz: Double, high: Boolean) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w = 2 * PI * min(hz, rate * 0.45) / rate
            val c = cos(w)
            val alpha = sin(w) / sqrt(2.0)
            val a0 = 1 + alpha
            val k = if (high) 1 + c else 1 - c
            b0 = k / 2 / a0
            b1 = (if (high) -k else k) / a0
            b2 = b0
            a1 = -2 * c / a0
            a2 = (1 - alpha) / a0
        }

        fun next(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }
    }

    /**
     * Turns loudness into a speech score (mean 0, variance 1). Speech stands out from its surroundings
     * and flickers with the syllables, while music and effects are steadier.
     */
    fun speechScore(levels: FloatArray): FloatArray {
        val n = levels.size
        val x = DoubleArray(n) { levels[it].toDouble() }
        val background = movingMean(x, 10_000 / FRAME_MS)
        val contrast = normalize(DoubleArray(n) { x[it] - background[it] })
        val near = movingMean(x, 300 / FRAME_MS)
        val square = movingMean(DoubleArray(n) { x[it] * x[it] }, 300 / FRAME_MS)
        val flicker = normalize(DoubleArray(n) { sqrt(max(0.0, square[it] - near[it] * near[it])) })
        val s = normalize(DoubleArray(n) { contrast[it] + 0.4 * flicker[it] })
        return FloatArray(n) { s[it].toFloat() }
    }

    private fun movingMean(x: DoubleArray, radius: Int): DoubleArray {
        val sum = DoubleArray(x.size + 1)
        for (i in x.indices) sum[i + 1] = sum[i] + x[i]
        return DoubleArray(x.size) {
            val lo = max(0, it - radius)
            val hi = min(x.size, it + radius + 1)
            (sum[hi] - sum[lo]) / (hi - lo)
        }
    }

    private fun normalize(x: DoubleArray): DoubleArray {
        if (x.isEmpty()) return x
        val mean = x.average()
        val sd = sqrt(x.sumOf { (it - mean) * (it - mean) } / x.size)
        if (sd < 1e-6) return DoubleArray(x.size)
        // clip so that a single gunshot does not outweigh minutes of dialogue
        return DoubleArray(x.size) { ((x[it] - mean) / sd).coerceIn(-2.5, 2.5) }
    }

    /** Running total of a window's scores, so the score of any time span is a subtraction. */
    private class Track(w: Window) {
        val start = w.startMs
        val end = w.startMs + w.speech.size.toLong() * FRAME_MS
        private val sum = DoubleArray(w.speech.size + 1)

        init {
            for (i in w.speech.indices) sum[i + 1] = sum[i] + w.speech[i]
        }

        private fun at(ms: Double): Double {
            val f = ((ms - start) / FRAME_MS).coerceIn(0.0, (sum.size - 1).toDouble())
            val i = min(f.toInt(), sum.size - 2)
            return sum[i] + (sum[i + 1] - sum[i]) * (f - i)
        }

        fun between(a: Double, b: Double) = at(b) - at(a)
    }

    /** Null when there is too little to compare. An unsure match has [Match.confident] = false. */
    fun match(cues: List<Cue>, windows: List<Window>): Match? {
        val spans = merge(cues)
        val tracks = windows.filter { it.speech.size > 1 }.map { Track(it) }
        if (spans.size < MIN_CUES || tracks.isEmpty()) return null

        val n = (2 * RANGE_MS / STEP_MS + 1).toInt()
        var scale = 1.0
        var best = -1.0
        var curve = DoubleArray(0)
        for (r in SCALES) {
            val c = DoubleArray(n) { correlation(spans, tracks, r, it * STEP_MS - RANGE_MS) }
            val top = c.max()
            // an unchanged clock is by far the most common, so another one has to be clearly better
            if (top > if (curve.isEmpty()) best else best * 1.06) {
                best = top
                scale = r
                curve = c
            }
        }
        if (curve.isEmpty()) return null
        val peak = curve.indices.maxByOrNull { curve[it] } ?: return null
        val away = curve.indices.filter { abs(it - peak) * STEP_MS > 3_000 }
        val second = away.maxOf { curve[it] }
        val mean = away.sumOf { curve[it] } / away.size
        val sd = sqrt(away.sumOf { (curve[it] - mean) * (curve[it] - mean) } / away.size)
        val confident = best >= 0.12 && best >= 1.35 * second && best - mean >= 5 * sd

        val coarse = peak * STEP_MS - RANGE_MS
        return Match(TimeFix(scale, refine(spans, tracks, scale, coarse)), best, confident)
    }

    /** Joins overlapping cues and those with a tiny gap; drops empty and sound-effect-only ones. */
    private fun merge(cues: List<Cue>): List<LongArray> {
        val out = ArrayList<LongArray>()
        for (c in cues.sortedBy { it.startMs }) {
            if (c.endMs <= c.startMs || isSoundNote(c.text)) continue
            val end = min(c.endMs, c.startMs + 8_000) // very long cues are mostly silence
            val last = out.lastOrNull()
            if (last != null && c.startMs <= last[1] + 80) last[1] = max(last[1], end)
            else out.add(longArrayOf(c.startMs, end))
        }
        return out
    }

    private fun isSoundNote(text: String): Boolean {
        val t = text.trim()
        return (t.startsWith("[") && t.endsWith("]")) || (t.startsWith("(") && t.endsWith(")")) || t.startsWith("♪")
    }

    /** First span that ends after [t] on the subtitle clock. */
    private fun firstAfter(spans: List<LongArray>, t: Double): Int {
        var lo = 0
        var hi = spans.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (spans[mid][1] <= t) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun correlation(spans: List<LongArray>, tracks: List<Track>, scale: Double, offset: Long): Double {
        var inside = 0.0
        var covered = 0.0
        var total = 0.0
        for (t in tracks) {
            total += t.end - t.start
            var i = firstAfter(spans, (t.start - offset) / scale)
            while (i < spans.size) {
                val a = max(spans[i][0] * scale + offset, t.start.toDouble())
                val b = min(spans[i][1] * scale + offset, t.end.toDouble())
                if (a >= t.end) break
                if (b > a) {
                    inside += t.between(a, b)
                    covered += b - a
                }
                i++
            }
        }
        val p = covered / total
        // with hardly any lines (or lines nearly all the time) a high value means nothing
        if (p < 0.05 || p > 0.95) return 0.0
        return inside * FRAME_MS / total / sqrt(p * (1 - p))
    }

    /**
     * Lines stay on screen after the speech ends, which blurs the correlation peak. Line starts are sharp,
     * so settle the last few hundred milliseconds on them: quiet just before, speech just after.
     */
    private fun refine(spans: List<LongArray>, tracks: List<Track>, scale: Double, coarse: Long): Long {
        val edges = ArrayList<Pair<Track, Double>>()
        for (t in tracks) for (i in spans.indices) {
            val s = spans[i][0] * scale + coarse
            if (s < t.start + 1_500 || s > t.end - 1_500) continue
            if (i > 0 && spans[i][0] - spans[i - 1][1] < 400) continue
            edges.add(Pair(t, s))
        }
        if (edges.size < 8) return coarse
        val step = 25
        val steps = 1_000 / step
        val gain = DoubleArray(2 * steps + 1) { k ->
            val d = (k - steps) * step
            edges.sumOf { (t, s) -> t.between(s + d, s + d + 400) - t.between(s + d - 400, s + d) }
        }
        val k = gain.indices.maxByOrNull { gain[it] } ?: return coarse
        return coarse + (k - steps) * step
    }

    /** Which parts of a film of [durationMs] to listen to: up to [parts] stretches spread over it. */
    fun plan(durationMs: Long, parts: Int = 6, partMs: Long = 120_000L): List<LongArray> {
        if (durationMs <= parts * partMs) return listOf(longArrayOf(0L, durationMs))
        // skip the opening logos and the end credits
        val from = durationMs * 0.05
        val to = durationMs * 0.92 - partMs
        return List(parts) {
            val s = (from + (to - from) * it / (parts - 1)).roundToLong()
            longArrayOf(s, s + partMs)
        }
    }

    fun frames(span: LongArray): Int = ((span[1] - span[0]).toDouble() / FRAME_MS).roundToInt()
}
