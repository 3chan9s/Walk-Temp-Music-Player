package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint
import com.beatwalk.app.ui.nav.direction
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StationExitEstimateTest {
    private val station = GeoPoint(35.7027, 139.5607)

    @Test
    fun southOfStation() {
        val e = StationExit.estimate(station, GeoPoint(35.6990, 139.5608))
        assertEquals("駅の南側の出口", e.label)
        assertTrue(e.estimated)
    }

    @Test
    fun northEastOfStation() {
        assertEquals("駅の北東側の出口", StationExit.estimate(station, GeoPoint(35.7057, 139.5644)).label)
    }

    @Test
    fun directionFromHeadsign() {
        fun ride(h: String?) = TransitRideLeg(
            TransitStop("a", station), TransitStop("b", station), 0, 1, emptyList(), "線", h, null,
        )
        assertEquals("高尾", direction(ride("【快速】高尾")))
        assertEquals("内回り", direction(ride("内回り")))
        assertEquals("渋谷", direction(ride("(急行 Express) 渋谷 Shibuya")))
        assertEquals(null, direction(ride(null)))
    }
}
