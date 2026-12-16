package com.beatwalk.app.data.nav

import com.beatwalk.app.data.nav.ekispert.EkispertExit
import com.beatwalk.app.data.nav.ekispert.ExitMatcher
import com.beatwalk.app.domain.nav.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ExitMatcherTest {
    // 市ケ谷駅の出口案内（駅すぱあとの形を短くしたもの）
    private val exits = listOf(
        EkispertExit("１出口", listOf("靖国通り", "法政大学", "九段北３・４丁目")),
        EkispertExit("４出口", listOf("ＪＲ市ヶ谷駅", "外堀通り", "市谷八幡町")),
        EkispertExit("５出口", listOf("法政大学市ヶ谷田町校舎", "法政大学", "市谷田町２・３丁目")),
        EkispertExit("６出口", listOf("中央大学市ヶ谷田町キャンパス", "市谷田町１丁目")),
    )

    @Test
    fun fullNameWins() {
        assertEquals("５出口", ExitMatcher.best(exits, "法政大学 市ヶ谷田町校舎", null)?.name)
        assertEquals("６出口", ExitMatcher.best(exits, "中央大学市ケ谷田町キャンパス", null)?.name)
    }

    @Test
    fun townNameFromAddress() {
        val e = ExitMatcher.best(exits, "セブン-イレブン", "〒162-0843 東京都新宿区市谷八幡町12")
        assertEquals("４出口", e?.name)
        assertTrue(ExitMatcher.townNames("〒162-0843 東京都新宿区市谷田町二丁目33").contains("市谷田町"))
    }

    @Test
    fun noMatch() {
        assertNull(ExitMatcher.best(exits, "スターバックス", "東京都渋谷区神南1丁目"))
    }

    @Test
    fun numbersAndLabels() {
        assertEquals("5", ExitMatcher.number("５出口"))
        assertEquals("A1", ExitMatcher.number("Ａ１出口"))
        assertNull(ExitMatcher.number("出口（ＪＲ）"))
        assertEquals("5 出口（法政大学市ヶ谷田町校舎）", ExitMatcher.label(exits[2], "法政大学市ヶ谷田町校舎"))
        assertEquals("市ケ谷", ExitMatcher.stationQuery("市ケ谷 Ichigaya"))
        val osm = listOf(StationExit("6 出口", GeoPoint(0.0, 0.0)), StationExit("5 出口", GeoPoint(1.0, 1.0)))
        assertEquals(1.0, ExitMatcher.sameAs(exits[2], osm)!!.point.latitude)
    }
}
