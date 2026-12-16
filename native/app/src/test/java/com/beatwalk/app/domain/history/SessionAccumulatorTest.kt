package com.beatwalk.app.domain.history

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SessionAccumulatorTest {
    @Test
    fun averagesOnlyWhileWalking() {
        val a = SessionAccumulator()
        a.begin(0)
        var t = 0L
        a.sample(t, null)
        repeat(30) { t += 2_000; a.sample(t, 120.0) } // 60 秒 120 BPM
        repeat(10) { t += 2_000; a.sample(t, null) } // 20 秒 立ち止まる
        repeat(30) { t += 2_000; a.sample(t, 100.0) } // 60 秒 100 BPM
        a.trackPlayed(); a.trackPlayed()
        val s = a.end(200_000, steps = 220)!!
        assertEquals(120_000L, s.walkingMs)
        assertEquals(110.0, s.avgBpm!!, 0.01)
        assertEquals(2, s.tracksPlayed)
    }

    @Test
    fun ignoresLongGaps() {
        val a = SessionAccumulator()
        a.begin(0)
        a.sample(0, 110.0)
        a.sample(600_000, 110.0) // 10 分空いた（アプリが止まっていた）
        assertEquals(SessionAccumulator.MAX_GAP_MS, a.end(700_000, steps = 100)!!.walkingMs)
    }

    @Test
    fun dropsTinySessions() {
        val a = SessionAccumulator()
        a.begin(0)
        a.sample(0, 110.0); a.sample(2_000, 110.0)
        assertNull(a.end(10_000, steps = 5))
    }
}
