package com.beatwalk.app.data.nav

import com.beatwalk.app.data.nav.odpt.OdptTrainInfoRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrainInfoTest {
    @Test
    fun normalTextsAreHidden() {
        assertTrue(OdptTrainInfoRepository.isNormal("平常通り運転しています。"))
        assertTrue(OdptTrainInfoRepository.isNormal("現在、１５分以上の遅延はありません。"))
        assertTrue(OdptTrainInfoRepository.isNormal("ただいまの時間は運行を終了しております。"))
        assertFalse(OdptTrainInfoRepository.isNormal("人身事故の影響で、運転を見合わせています。"))
        assertFalse(OdptTrainInfoRepository.isNormal("車両点検のため、遅れが出ています。"))
    }

    private val toei = mapOf(
        "odpt.Railway:Toei.Shinjuku" to "新宿線",
        "odpt.Railway:Toei.Arakawa" to "東京さくらトラム（都電荒川線）",
        "odpt.Railway:Toei.Oedo" to "大江戸線",
    )

    @Test
    fun matchesLineNames() {
        assertEquals("odpt.Railway:Toei.Shinjuku", OdptTrainInfoRepository.matchRailway("都営新宿線", toei))
        assertEquals("odpt.Railway:Toei.Arakawa", OdptTrainInfoRepository.matchRailway("都電荒川線", toei))
        assertNull(OdptTrainInfoRepository.matchRailway("浅草線", toei))
    }

    @Test
    fun prefersLongerTitle() {
        val metro = mapOf("m" to "丸ノ内線", "b" to "丸ノ内線支線")
        assertEquals("b", OdptTrainInfoRepository.matchRailway("丸ノ内線支線", metro))
        assertEquals("m", OdptTrainInfoRepository.matchRailway("東京メトロ丸ノ内線", metro))
    }
}
