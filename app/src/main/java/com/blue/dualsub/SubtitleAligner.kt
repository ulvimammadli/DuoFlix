package com.blue.dualsub

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/**
 * Aligns two subtitle files of the same film (e.g. Polish + English) so that lines that belong
 * together appear and disappear together.
 *
 * Text can't be compared across languages, so this works on timing:
 *  1. find the frame-rate ratio and global offset between the files (whole-film vote),
 *  2. refine the offset window by window (handles cut scenes / different releases),
 *  3. pair lines that overlap in time, merging split/joined lines into groups.
 * The result is two cue lists in which every paired group has identical start and end times.
 */
object SubtitleAligner {

    class Result(
        val aligned: Boolean,
        val a: List<Cue>,
        val b: List<Cue>,
        val summary: String,
        val matchPct: Int,
        val offsetMs: Long
    )

    private class Peak(val delta: Long, val score: Int, val frac: Double, val ok: Boolean)
    private class Anchor(val tB: Long, val delta: Long)

    private val RATIOS: List<Double> = listOf(
        1.0, 1.001, 0.999,
        25.0 / 23.976, 23.976 / 25.0,
        25.0 / 24.0, 24.0 / 25.0,
        30.0 / 25.0, 25.0 / 30.0,
        30.0 / 24.0, 24.0 / 30.0,
        29.97 / 25.0, 25.0 / 29.97
    )

    fun align(aIn: List<Cue>, bIn: List<Cue>): Result {
        val a = aIn.filter { it.endMs > it.startMs }.sortedBy { it.startMs }
        val b = bIn.filter { it.endMs > it.startMs }.sortedBy { it.startMs }
        if (a.size < 12 || b.size < 12) return fail(aIn, bIn, "Too few subtitle lines to align")

        // ---- 1. frame-rate ratio + global offset ----
        val aStarts = LongArray(a.size) { a[it].startMs }
        var bestR = 1.0
        var best: Peak? = null
        for (r in RATIOS) {
            val bs = LongArray(b.size) { (b[it].startMs * r).roundToLong() }
            val p = peak(aStarts, bs, 0L, 300_000L)
            val cur = best
            if (cur == null || p.frac > cur.frac * 1.15) {
                best = p
                bestR = r
            }
        }
        val g = best ?: return fail(aIn, bIn, "No common timing found between the files")
        if (!g.ok) return fail(aIn, bIn, "No common timing found between the files")

        val bScaled = LongArray(b.size) { (b[it].startMs * bestR).roundToLong() }

        // ---- 2. window-by-window offset anchors ----
        val anchors = ArrayList<Anchor>()
        val win = 8 * 60_000L
        var winStart = a.first().startMs
        val lastStart = a.last().startMs
        var expected = g.delta
        while (winStart <= lastStart) {
            val winEnd = winStart + win
            val ws = aStarts.filter { it >= winStart && it < winEnd }.toLongArray()
            if (ws.size >= 12) {
                val p = peak(ws, bScaled, expected, 60_000L)
                if (p.ok) {
                    val meanA = ws.average().roundToLong()
                    anchors.add(Anchor(meanA - p.delta, p.delta))
                    expected = p.delta
                }
            }
            winStart = winEnd
        }
        if (anchors.isEmpty()) anchors.add(Anchor(aStarts[aStarts.size / 2] - g.delta, g.delta))
        anchors.sortBy { it.tB }

        // ---- 3. map B onto A's timeline ----
        val bm = ArrayList<Cue>(b.size)
        for (c in b) {
            val s = (c.startMs * bestR).roundToLong()
            val e = (c.endMs * bestR).roundToLong()
            val d = deltaAt(anchors, s).roundToLong()
            bm.add(Cue(s + d, max(e + d, s + d + 1), c.text))
        }
        bm.sortBy { it.startMs }

        // ---- 4. pair overlapping lines ----
        val n = a.size
        val m = bm.size
        val parent = IntArray(n + m) { it }
        fun find(x: Int): Int {
            var r = x
            while (parent[r] != r) r = parent[r]
            var c = x
            while (parent[c] != r) { val nx = parent[c]; parent[c] = r; c = nx }
            return r
        }
        fun union(x: Int, y: Int) {
            val rx = find(x)
            val ry = find(y)
            if (rx != ry) parent[rx] = ry
        }
        val bStartsM = LongArray(m) { bm[it].startMs }
        val maxDurB = bm.maxOf { it.endMs - it.startMs }
        for (i in 0 until n) {
            val c = a[i]
            var j = lowerBound(bStartsM, c.startMs - maxDurB - 600)
            while (j < m && bm[j].startMs <= c.endMs + 600) {
                if (isMatch(c, bm[j])) union(i, n + j)
                j++
            }
        }

        val groupsA = HashMap<Int, MutableList<Int>>()
        val groupsB = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) groupsA.getOrPut(find(i)) { ArrayList() }.add(i)
        for (j in 0 until m) groupsB.getOrPut(find(n + j)) { ArrayList() }.add(j)

        val outA = ArrayList<Cue>()
        val outB = ArrayList<Cue>()
        var paired = 0
        for (root in (groupsA.keys + groupsB.keys).toSet()) {
            val la = groupsA[root] ?: emptyList<Int>()
            val lb = groupsB[root] ?: emptyList<Int>()
            when {
                lb.isEmpty() -> la.forEach { outA.add(a[it]) }
                la.isEmpty() -> lb.forEach { outB.add(bm[it]) }
                la.size <= 4 && lb.size <= 4 -> {
                    pair(la.map { a[it] }, lb.map { bm[it] }, outA, outB)
                    paired += la.size
                }
                else -> {
                    // oversized chain: fall back to best one-to-one matches
                    val usedB = HashSet<Int>()
                    for (i in la) {
                        var bj = -1
                        var bo = 0L
                        for (j in lb) {
                            if (j in usedB) continue
                            val o = overlap(a[i], bm[j])
                            if (o > bo) { bo = o; bj = j }
                        }
                        if (bj >= 0) {
                            usedB.add(bj)
                            pair(listOf(a[i]), listOf(bm[bj]), outA, outB)
                            paired++
                        } else {
                            outA.add(a[i])
                        }
                    }
                    for (j in lb) if (j !in usedB) outB.add(bm[j])
                }
            }
        }
        outA.sortBy { it.startMs }
        outB.sortBy { it.startMs }

        val pct = paired * 100 / n
        val off = anchors.first().delta
        if (pct < 40) {
            return Result(false, aIn, bIn, "Only $pct% of lines matched, so the files are shown separately", pct, off)
        }
        val sb = StringBuilder("Aligned $pct% of lines")
        if (abs(off) >= 100) {
            sb.append(String.format(java.util.Locale.US, "  ·  second file was %.1f s %s", abs(off) / 1000.0, if (off < 0) "later" else "earlier"))
        }
        if (abs(bestR - 1.0) > 0.0004) sb.append("  ·  frame-rate difference corrected")
        return Result(true, outA, outB, sb.toString(), pct, off)
    }

    private fun fail(a: List<Cue>, b: List<Cue>, msg: String) = Result(false, a, b, msg, 0, 0L)

    private fun pair(la: List<Cue>, lb: List<Cue>, outA: ArrayList<Cue>, outB: ArrayList<Cue>) {
        val s = min(la.minOf { it.startMs }, lb.minOf { it.startMs })
        val e = max(la.maxOf { it.endMs }, lb.maxOf { it.endMs })
        outA.add(Cue(s, e, la.joinToString("\n") { it.text }))
        outB.add(Cue(s, e, lb.joinToString("\n") { it.text }))
    }

    private fun overlap(x: Cue, y: Cue): Long = min(x.endMs, y.endMs) - max(x.startMs, y.startMs)

    private fun isMatch(x: Cue, y: Cue): Boolean {
        val ov = overlap(x, y)
        val startDiff = abs(x.startMs - y.startMs)
        if (ov <= 0) return startDiff <= 300
        val shorter = min(x.endMs - x.startMs, y.endMs - y.startMs).coerceAtLeast(1L)
        return ov.toDouble() / shorter >= 0.3 || startDiff <= 600
    }

    private fun deltaAt(anchors: List<Anchor>, tB: Long): Double {
        if (tB <= anchors.first().tB) return anchors.first().delta.toDouble()
        if (tB >= anchors.last().tB) return anchors.last().delta.toDouble()
        var k = 0
        while (k < anchors.size - 2 && anchors[k + 1].tB <= tB) k++
        val p = anchors[k]
        val q = anchors[k + 1]
        val span = (q.tB - p.tB).coerceAtLeast(1L)
        return p.delta + (q.delta - p.delta) * ((tB - p.tB).toDouble() / span)
    }

    private fun lowerBound(arr: LongArray, key: Long): Int {
        var lo = 0
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < key) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * Vote on delta = startA - startB over [center - range, center + range].
     * Each A line votes once per B line within range; the true offset collects far more votes
     * than any random one.
     */
    private fun peak(aStarts: LongArray, bStarts: LongArray, center: Long, range: Long): Peak {
        val bin = 200L
        val n = (2 * range / bin + 1).toInt()
        val h = IntArray(n)
        val minD = center - range
        for (t in aStarts) {
            var j = lowerBound(bStarts, t - center - range)
            val hi = t - center + range
            while (j < bStarts.size && bStarts[j] <= hi) {
                val i = ((t - bStarts[j] - minD) / bin).toInt()
                if (i in 0 until n) h[i]++
                j++
            }
        }
        val s = IntArray(n)
        var best = -1
        var bi = 0
        for (i in 0 until n) {
            s[i] = h[i] + (if (i > 0) h[i - 1] else 0) + (if (i < n - 1) h[i + 1] else 0)
            if (s[i] > best) { best = s[i]; bi = i }
        }
        var second = 0
        for (i in 0 until n) if (abs(i - bi) > 8 && s[i] > second) second = s[i]

        // refine: median of the deltas close to the coarse peak
        val coarse = minD + bi * bin + bin / 2
        val near = ArrayList<Long>()
        for (t in aStarts) {
            var j = lowerBound(bStarts, t - coarse - 400)
            while (j < bStarts.size && bStarts[j] <= t - coarse + 400) {
                near.add(t - bStarts[j])
                j++
            }
        }
        val delta = if (near.isEmpty()) coarse else near.sorted()[near.size / 2]
        val frac = best.toDouble() / max(1, aStarts.size)
        val ok = best >= max(8.0, 0.30 * aStarts.size) && best >= 1.8 * second
        return Peak(delta, best, frac, ok)
    }
}
