package com.blue.dualsub

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSyncTest {
    private val film = 100 * 60_000L

    /** Dialogue scenes with pauses; returns speech spans on the video's clock. */
    private fun dialogue(seed: Long): List<LongArray> {
        val r = Random(seed)
        val out = ArrayList<LongArray>()
        var t = 20_000L
        while (t < film - 10_000) {
            val len = 700L + r.nextInt(3000)
            out.add(longArrayOf(t, t + len))
            t += len + if (r.nextInt(5) == 0) 4_000L + r.nextInt(15_000) else 150L + r.nextInt(1_500)
        }
        return out
    }

    /** Cues as a subtitler would write them: slightly early or late, and lingering after the speech. */
    private fun cues(speech: List<LongArray>, scale: Double, offset: Long, seed: Long): List<Cue> {
        val r = Random(seed)
        return speech.filter { r.nextInt(10) > 0 }.map {
            val s = it[0] + r.nextInt(200) - 100
            val e = it[1] + 200 + r.nextInt(700)
            Cue(((s - offset) / scale).toLong(), ((e - offset) / scale).toLong(), "line")
        }
    }

    /** Real samples through the real meter: syllables in the voice band over music and noise. */
    private fun listen(speech: List<LongArray>): List<SpeechSync.Window> {
        val rate = 8000
        val r = Random(7)
        return SpeechSync.plan(film).map { span ->
            val m = SpeechSync.Meter(rate, SpeechSync.frames(span))
            val n = ((span[1] - span[0]) * rate / 1000).toInt()
            var k = 0
            for (i in 0 until n) {
                val ms = span[0] + i * 1000L / rate
                while (k < speech.size && speech[k][1] < ms) k++
                val t = i.toDouble() / rate
                var v = 0.03 * r.nextGaussian() + 0.08 * sin(2 * PI * 440 * t) * (1 + sin(2 * PI * 0.2 * t))
                if (k < speech.size && ms >= speech[k][0]) {
                    v += 0.25 * sin(2 * PI * 700 * t) * abs(sin(2 * PI * 2.2 * t))
                }
                m.add((i * 1000L / rate / SpeechSync.FRAME_MS).toInt(), v.toFloat())
            }
            SpeechSync.Window(span[0], SpeechSync.speechScore(m.levels()!!))
        }
    }

    private val speech = dialogue(1)
    private val windows = listen(speech)

    @Test fun findsShift() {
        for (offset in listOf(0L, 1000L, -2300L, 41_700L, -75_000L)) {
            val m = SpeechSync.match(cues(speech, 1.0, offset, 3), windows)!!
            assertTrue("confident for $offset", m.confident)
            assertEquals(1.0, m.fix.scale, 0.0)
            assertEquals(offset.toDouble(), m.fix.offsetMs.toDouble(), 200.0)
        }
    }

    @Test fun findsFrameRateDifference() {
        val scale = 23.976 / 25
        val m = SpeechSync.match(cues(speech, scale, 1500, 3), windows)!!
        assertTrue(m.confident)
        assertEquals(scale, m.fix.scale, 1e-9)
        assertEquals(1500.0, m.fix.offsetMs.toDouble(), 250.0)
    }

    @Test fun rejectsSubtitlesOfAnotherFilm() {
        for (seed in 100L..115L) {
            val m = SpeechSync.match(cues(dialogue(seed), 1.0, 0, seed), windows)
            assertNotNull(m)
            assertFalse("seed $seed score ${m!!.score}", m.confident)
        }
    }

    @Test fun tooFewLinesGiveNoMatch() {
        assertEquals(null, SpeechSync.match(cues(speech, 1.0, 0, 3).take(5), windows))
    }
}
