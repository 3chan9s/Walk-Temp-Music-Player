package com.beatwalk.app.data.nav

import com.beatwalk.app.data.nav.osm.NominatimStationExits
import com.beatwalk.app.ui.nav.cleanName
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class PolylineTest {

    @Test
    fun decodesGoogleExample() {
        // Google のドキュメントの例（精度 5 桁）
        val points = Polyline.decode("_p~iF~ps|U_ulLnnqC_mqNvxq`@", 5)
        assertEquals(3, points.size)
        assertEquals(38.5, points[0].latitude, 1e-6)
        assertEquals(-120.2, points[0].longitude, 1e-6)
        assertEquals(40.7, points[1].latitude, 1e-6)
        assertEquals(-120.95, points[1].longitude, 1e-6)
        assertEquals(43.252, points[2].latitude, 1e-6)
        assertEquals(-126.453, points[2].longitude, 1e-6)
    }

    @Test
    fun exitLabels() {
        assertEquals("A8 出口", NominatimStationExits.exitLabel("A8", "渋谷駅8"))
        assertEquals("A0 出口", NominatimStationExits.exitLabel("A0", "渋谷駅 A0"))
        assertEquals("宮益坂口", NominatimStationExits.exitLabel(null, "宮益坂口"))
        assertEquals("3 出口（東口）", NominatimStationExits.exitLabel("3", "東口"))
        assertNull(NominatimStationExits.exitLabel(null, "渋谷駅"))
    }

    @Test
    fun removesEnglishFromNames() {
        assertEquals("(急行) 渋谷", cleanName("(急行 Express) 渋谷 Shibuya"))
        assertEquals("新宿", cleanName("新宿 Shinjuku"))
        assertEquals("【内回り】大崎", cleanName("【内回り】大崎"))
        assertEquals("Shibuya", cleanName("Shibuya"))
    }
}
