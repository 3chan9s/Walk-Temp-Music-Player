package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StationAccessRankerTest {
    private val here = GeoPoint(35.6950, 139.7380)

    @Test
    fun entranceMakesFarStationCloser() {
        // 駅の位置は約 360 m 先だが、出入口は約 100 m 先にある（出入口から駅まで地下を約 260 m）
        val deep = TransitStop("深い駅", GeoPoint(35.6950, 139.7420), stopId = "deep")
        val near = TransitStop("別の駅", GeoPoint(35.6990, 139.7380), stopId = "near") // 北に約 440 m、出入口なし
        val entrance = StationExit("A1 出口", GeoPoint(35.6950, 139.7391))
        val ranked = StationAccessRanker.accessTo(here, listOf(deep, near), listOf(entrance))
        // 出入口を通ると、駅の位置へ直接向かうより短く見積もられる
        val d = ranked.first { it.station.stopId == "deep" }
        assertNotNull(d.entrance)
        assertTrue(d.estimateM < here.distanceTo(deep.point) * StationAccessRanker.DETOUR)
    }

    @Test
    fun entranceFarFromStationIsIgnored() {
        val st = TransitStop("駅", GeoPoint(35.7000, 139.7380), stopId = "s")
        val other = StationExit("B2 出口", GeoPoint(35.6951, 139.7381)) // 駅から 550 m 離れた別の駅の出入口
        assertNull(StationAccessRanker.accessTo(here, listOf(st), listOf(other)).single().entrance)
    }

    private fun itin(endMin: Long, transfers: Int, walkM: Double): TransitItinerary {
        val p = here
        val rides = (0..transfers).map { i ->
            TransitRideLeg(TransitStop("a", p), TransitStop("b", p), 0, endMin * 60_000, listOf(p, p), "線$i", null, null)
        }
        val walk = TransitWalkLeg(TransitStop("現在地", p), TransitStop("a", p), 0, 0, listOf(p, p), walkM)
        return TransitItinerary(0, endMin * 60_000, listOf(walk) + rides)
    }

    @Test
    fun fewerTransfersWinsWhenArrivalIsClose() {
        val twoMinFasterWithTransfer = itin(30, transfers = 1, walkM = 300.0)
        val direct = itin(32, transfers = 0, walkM = 300.0)
        val sorted = listOf(twoMinFasterWithTransfer, direct).sortedBy(StationAccessRanker::departScore)
        assertEquals(direct, sorted.first())
    }

    @Test
    fun muchFasterStillWins() {
        val fast = itin(20, transfers = 1, walkM = 300.0)
        val slowDirect = itin(35, transfers = 0, walkM = 300.0)
        assertEquals(fast, listOf(slowDirect, fast).minBy(StationAccessRanker::departScore))
    }
}
