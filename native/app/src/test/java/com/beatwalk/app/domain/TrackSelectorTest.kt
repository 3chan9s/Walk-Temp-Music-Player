package com.beatwalk.app.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

class TrackSelectorTest {
    private val selector = TrackSelector(Random(1))

    private fun c(id: String, bpm: Float, preferred: Boolean = false) =
        TrackCandidate(id, "spotify:track:$id", bpm, preferred)

    @Test
    fun `picks randomly among tracks within plus minus 5`() {
        val candidates = listOf(c("a", 110f), c("b", 121f), c("c", 117f), c("d", 140f))
        val picked = (1..50).map { selector.select(118.0, candidates, emptyList())!! }
        assertTrue(picked.all { it.inRange && it.track.id in setOf("b", "c") })
        // ランダムなのでレンジ内の両方が選ばれる
        assertEquals(setOf("b", "c"), picked.map { it.track.id }.toSet())
    }

    @Test
    fun `preferred playlist tracks win within range`() {
        val r = selector.select(118.0, listOf(c("a", 118f), c("b", 122f, preferred = true)), emptyList())!!
        assertEquals("b", r.track.id)
    }

    @Test
    fun `preferred track outside range does not win`() {
        val r = selector.select(118.0, listOf(c("a", 118f), c("b", 140f, preferred = true)), emptyList())!!
        assertEquals("a", r.track.id)
    }

    @Test
    fun `recently played tracks are skipped`() {
        val r = selector.select(118.0, listOf(c("a", 118f), c("b", 120f)), listOf("a"))!!
        assertEquals("b", r.track.id)
    }

    @Test
    fun `falls back to recent tracks when everything was played`() {
        val r = selector.select(118.0, listOf(c("a", 118f)), listOf("a"))!!
        assertEquals("a", r.track.id)
    }

    @Test
    fun `falls back to closest track when nothing is within plus minus 5`() {
        val r = selector.select(100.0, listOf(c("a", 130f), c("b", 108f)), emptyList())!!
        assertEquals("b", r.track.id)
        assertFalse(r.inRange)
    }

    @Test
    fun `out of range detected bpm uses boundary`() {
        val r = selector.select(45.0, listOf(c("a", 62f), c("b", 90f)), emptyList())!!
        assertEquals("a", r.track.id)
        assertEquals(60.0, r.targetBpm)
    }

    @Test
    fun `never picks out of range tracks when in range ones exist`() {
        val candidates = listOf(c("a", 116f), c("b", 120f), c("c", 150f))
        repeat(20) {
            val r = selector.select(118.0, candidates, emptyList())!!
            assertTrue(r.track.id in setOf("a", "b"))
        }
    }

    @Test
    fun `no candidates returns null`() {
        assertNull(selector.select(118.0, emptyList(), emptyList()))
    }

    @Test
    fun `requeue only when bpm changes by 7 or more`() {
        assertTrue(TrackSelector.shouldRequeue(null, 110.0))
        assertFalse(TrackSelector.shouldRequeue(110.0, 116.9))
        assertTrue(TrackSelector.shouldRequeue(110.0, 117.0))
        assertTrue(TrackSelector.shouldRequeue(110.0, 103.0))
    }
}
