package com.blue.dualsub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubTimingTest {
    @Test fun sharedShiftMovesBothAndOwnShiftMovesOne() {
        val t = SubTiming()
        t.shared = 1000
        assertEquals(9000, t.cueTime(0, 10_000, false))
        assertEquals(9000, t.cueTime(1, 10_000, false))
        t.own[1] = -300
        assertEquals(9000, t.cueTime(0, 10_000, false))
        assertEquals(9300, t.cueTime(1, 10_000, false))
    }

    @Test fun pairedSubtitlesShareTheReferenceClock() {
        val t = SubTiming()
        t.fix[0] = TimeFix(1.0, 2000)
        assertEquals(8000, t.cueTime(1, 10_000, true))
        assertEquals(10_000, t.cueTime(1, 10_000, false))
        t.swap()
        assertEquals(1, t.ref)
        assertEquals(8000, t.cueTime(0, 10_000, true))
    }

    @Test fun savedTimingComesBackForTheSameFilesOnly() {
        val t = SubTiming()
        t.shared = 500
        t.own[0] = 100
        t.own[1] = 200
        t.fix[0] = TimeFix(25 / 23.976, -1500)
        val saved = t.encode(listOf("/a.srt", "/b.srt"))

        val same = SubTiming().apply { restore(saved, listOf("/a.srt", "/b.srt")) }
        assertEquals(saved, same.encode(listOf("/a.srt", "/b.srt")))

        val other = SubTiming().apply { restore(saved, listOf("/x.srt", "/b.srt")) }
        assertEquals(500, other.shared)
        assertEquals(0, other.own[0])
        assertEquals(200, other.own[1])
        assertEquals(TimeFix.NONE, other.fix[0])
        assertEquals(1, other.ref)

        assertTrue(SubTiming().apply { restore(saved, listOf("/x.srt", null)) }.isDefault)
        assertTrue(SubTiming().apply { restore("junk", listOf("/a.srt", "/b.srt")) }.isDefault)
    }
}
