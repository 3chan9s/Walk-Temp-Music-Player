package com.beatwalk.app.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CadenceEstimatorTest {

    private fun CadenceEstimator.feed(intervalMs: Long, count: Int, startMs: Long = 0): Long {
        var t = startMs
        repeat(count) { onStep(t); t += intervalMs }
        return t - intervalMs
    }

    @Test
    fun `steady 500ms interval gives 120 bpm`() {
        val e = CadenceEstimator()
        val last = e.feed(500, 12)
        assertEquals(120.0, e.current(last)!!, 0.01)
        assertEquals(12, e.totalSteps)
    }

    @Test
    fun `needs at least three intervals before estimating`() {
        val e = CadenceEstimator()
        assertNull(e.onStep(0))
        assertNull(e.onStep(500))
        assertNull(e.onStep(1000))
        assertEquals(120.0, e.onStep(1500)!!, 0.01)
    }

    @Test
    fun `ewma smooths a sudden tempo change`() {
        val e = CadenceEstimator()
        val last = e.feed(600, 10) // 100 bpm
        val next = e.onStep(last + 400)!! // 瞬時値は上がるが EWMA で緩やかに
        assertTrue(next > 100.0 && next < 110.0, "smoothed=$next")
    }

    @Test
    fun `two seconds without peak is still`() {
        val e = CadenceEstimator()
        val last = e.feed(500, 10)
        assertEquals(false, e.isStill(last + 2_000))
        assertTrue(e.isStill(last + 2_001))
        assertNull(e.current(last + 2_001))
    }

    @Test
    fun `out of range bpm clamps to nearest boundary`() {
        assertEquals(60.0, CadenceEstimator.clampToRange(42.0))
        assertEquals(160.0, CadenceEstimator.clampToRange(181.0))
        assertEquals(118.0, CadenceEstimator.clampToRange(118.0))
    }
}
