package com.beatwalk.app.data.nav

import com.beatwalk.app.data.nav.ekispert.ResultUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** 駅すぱあと（roote.ekispert.net）の検索結果ページのアドレスを正しく作れるか */
class EkispertResultUrlTest {
    private fun params(url: String): Map<String, String> =
        url.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }

    @Test
    fun `市ケ谷から渋谷 経由なし`() {
        // 2025-12-01 09:00 JST = 1764547200 秒
        val url = ResultUrl.build("22520" to "市ケ谷", "22715" to "渋谷", null, 1_764_547_200_000L)
        assertTrue(url.startsWith("https://roote.ekispert.net/result?"))
        val p = params(url)
        assertEquals("22520", p["depCode"])
        assertEquals("%E5%B8%82%E3%82%B1%E8%B0%B7", p["depName"]) // 市ケ谷
        assertEquals("22715", p["arrCode"])
        assertEquals("%E6%B8%8B%E8%B0%B7", p["arrName"]) // 渋谷
        assertEquals("", p["viaCode"])
        assertEquals("", p["viaName"])
        assertEquals("1764547200", p["dateTime"]) // ミリ秒ではなく秒
        assertEquals("departure", p["searchType"])
        assertEquals("time", p["sort"])
        assertEquals("IC", p["ticketType"])
    }

    @Test
    fun `経由駅が入る`() {
        val url = ResultUrl.build("1" to "A", "3" to "C", "2" to "B", 0L)
        val p = params(url)
        assertEquals("2", p["viaCode"])
        assertEquals("B", p["viaName"])
    }

    @Test
    fun `空白は + ではなく %20 にする`() {
        val url = ResultUrl.build("1" to "Shibuya Sta", "2" to "x&y=z", null, 0L)
        assertFalse(url.contains('+'))
        assertTrue(url.contains("depName=Shibuya%20Sta"))
        // 名前の中の & や = でパラメータが壊れない
        assertEquals("x%26y%3Dz", params(url)["arrName"])
    }
}
