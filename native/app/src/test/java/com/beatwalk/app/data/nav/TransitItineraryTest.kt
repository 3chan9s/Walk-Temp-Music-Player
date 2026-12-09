package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint
import com.beatwalk.app.ui.nav.stationChain
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TransitItineraryTest {
    private val p = GeoPoint(35.0, 139.0)
    private fun stop(name: String) = TransitStop(name, p)
    private fun ride(from: String, to: String, line: String, t: Long, interlined: Boolean = false) =
        TransitRideLeg(stop(from), stop(to), t, t + 600_000, listOf(p, p), line, null, null, interlined = interlined)

    @Test
    fun sameLineIsNotATransfer() {
        val it = TransitItinerary(0, 3_000_000, listOf(ride("東京", "新宿", "中央線", 0), ride("新宿", "三鷹", "中央線", 1_200_000)))
        assertEquals(0, it.transfers)
        assertFalse(it.isLineChange(1))
        assertEquals("東京 → 新宿 → 三鷹", stationChain(it))
    }

    @Test
    fun interlinedIsNotATransfer() {
        val it = TransitItinerary(0, 3_000_000, listOf(ride("渋谷", "中目黒", "東横線", 0), ride("中目黒", "恵比寿", "日比谷線", 600_000, interlined = true)))
        assertEquals(0, it.transfers)
        assertEquals("渋谷 → 中目黒 → 恵比寿", stationChain(it))
    }

    @Test
    fun lineChangeIsMarked() {
        val it = TransitItinerary(
            0, 3_000_000,
            listOf(ride("東京", "秋葉原", "山手線", 0), ride("岩本町", "新宿", "新宿線", 1_200_000), ride("新宿", "下北沢", "小田原線", 2_000_000)),
        )
        assertEquals(2, it.transfers)
        assertTrue(it.isLineChange(1))
        assertEquals("東京 → 秋葉原（岩本町へ乗換）→ 新宿（乗換）→ 下北沢".replace("）→", "） →"), stationChain(it))
    }
}
