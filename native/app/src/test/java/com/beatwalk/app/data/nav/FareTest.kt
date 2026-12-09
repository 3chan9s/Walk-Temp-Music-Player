package com.beatwalk.app.data.nav

import com.beatwalk.app.data.nav.odpt.OdptFareRepository
import com.beatwalk.app.domain.nav.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class FareTest {
    private val p = GeoPoint(35.0, 139.0)
    private fun ride(stopId: String?, agency: String?, bus: Boolean = false) = TransitRideLeg(
        TransitStop("a", p, stopId = stopId), TransitStop("b", p), 0, 1, emptyList(), "線", null, null, bus = bus, agency = agency,
    )

    @Test
    fun operatorFromTokyoRailStopId() {
        assertEquals("JR-East", OdptFareRepository.operatorOf(ride("jp-tokyo-rail_JR-East.ChuoRapid.Tokyo", "JR東日本")))
        assertEquals("Odakyu", OdptFareRepository.operatorOf(ride("jp-tokyo-rail_Odakyu.Odawara.Shinjuku", null)))
    }

    @Test
    fun operatorFromAgencyName() {
        assertEquals("Toei", OdptFareRepository.operatorOf(ride("jp-Toei-Train_308", "東京都交通局")))
        assertNull(OdptFareRepository.operatorOf(ride(null, "都営バス", bus = true)))
    }

    @Test
    fun totalsNeedEveryPart() {
        val full = ItineraryFare(listOf(FarePart(0, 0, "JR東日本", 208, 210), FarePart(1, 1, "小田急", 168, 170)))
        assertEquals(376, full.icTotal)
        val partial = ItineraryFare(listOf(FarePart(0, 0, "JR東日本", 208, 210), FarePart(1, 1, "都営バス", null, null)))
        assertNull(partial.icTotal)
        assertEquals(208, partial.knownIcTotal)
    }
}
