package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class TrainMatcherTest {
    // 西から東へ約 1.8 km の直線区間（A → B）
    private val a = GeoPoint(35.70, 139.70)
    private val b = GeoPoint(35.70, 139.72)
    private fun seg(id: String, dep: Long, arr: Long, from: GeoPoint = a, to: GeoPoint = b) = TripSegment(
        id, id, null, TransitStop("A", from), TransitStop("B", to), dep, arr, listOf(from, to),
    )

    @Test
    fun picksTrainWhoseScheduledPositionIsClosest() {
        val here = GeoPoint(35.7001, 139.71) // 区間のまん中
        val now = 1_000_000L
        val onTime = seg("now", now - 60_000, now + 60_000) // 今まん中にいるはず
        val earlier = seg("earlier", now - 240_000, now - 100_000) // もう着いている
        val m = TrainMatcher.match(listOf(earlier, onTime), here, 90f, now)
        assertEquals("now", m?.tripId)
        assertEquals("B", m?.nextStop?.name)
    }

    @Test
    fun ignoresOppositeDirection() {
        val here = GeoPoint(35.7001, 139.71)
        val now = 1_000_000L
        val westbound = seg("west", now - 60_000, now + 60_000, from = b, to = a)
        assertNull(TrainMatcher.match(listOf(westbound), here, 90f, now))
    }

    @Test
    fun ignoresWhenOffTrack() {
        val now = 1_000_000L
        assertNull(TrainMatcher.match(listOf(seg("x", now - 60_000, now + 60_000)), GeoPoint(35.71, 139.71), 90f, now))
    }
}
