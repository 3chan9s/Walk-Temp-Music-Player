package com.beatwalk.app.data.nav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaceQueryRelaxerTest {
    private fun queries(q: String) = PlaceQueryRelaxer.candidates(q).map { it.query }

    @Test
    fun splitsKanjiAndKatakanaAndDropsTrailingMae() {
        assertEquals(listOf("渋谷 ハチ公", "ハチ公", "渋谷"), queries("渋谷ハチ公前"))
    }

    @Test
    fun splitsAtNoBeforeKatakana() {
        assertEquals(listOf("新宿駅東口 スタバ", "スタバ", "新宿駅東口"), queries("新宿駅東口のスタバ"))
    }

    @Test
    fun keepsNoInsideKanjiNames() {
        assertEquals(emptyList<String>(), queries("丸の内"))
    }

    @Test
    fun usesFullWidthSpacesAndKeepsDroppedWords() {
        val c = PlaceQueryRelaxer.candidates("スターバックス　ロースタリー")
        assertEquals(listOf("ロースタリー", "スターバックス"), c.map { it.query })
        assertEquals(listOf("ロースタリー"), c[1].rest)
    }

    @Test
    fun matchesDroppedWordsInBranchName() {
        assertTrue(PlaceQueryRelaxer.containsAll("スターバックス リザーブ ロースタリー店", listOf("ロースタリー")))
        assertTrue(PlaceQueryRelaxer.containsAll("Starbucks Reserve", listOf("ｓｔａｒｂｕｃｋｓ")))
        assertFalse(PlaceQueryRelaxer.containsAll("スターバックス 目黒店", listOf("ロースタリー")))
    }

    @Test
    fun limitsCandidates() {
        assertTrue(PlaceQueryRelaxer.candidates("あい うえ おか きく けこ さし").size <= PlaceQueryRelaxer.MAX_CANDIDATES)
    }
}
