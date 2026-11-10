package com.beatwalk.app.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class PathAccumulatorTest {
    /** 東京付近を基準に、x（東）/ y（北）メートルの位置 */
    private fun sample(t: Long, xM: Double, yM: Double, speed: Float?, acc: Float? = 4f): GpsSample {
        val lat0 = 35.0
        val lat = lat0 + yM / 111_320.0
        val lon = 139.0 + xM / (111_320.0 * cos(Math.toRadians(lat0)))
        return GpsSample(t, lat, lon, speed, acc)
    }

    @Test
    fun `distance between two points matches meters`() {
        val d = PathAccumulator.distanceBetween(sample(0, 0.0, 0.0, null), sample(0, 30.0, 40.0, null))
        assertEquals(50.0, d, 0.1)
    }

    @Test
    fun `integrates speed over time on a curved path`() {
        // 半径 10 m の半円（道のり 31.4 m）を 1.3 m/s で歩く
        val acc = PathAccumulator(sample(0, 10.0, 0.0, 0f))
        val total = PI * 10
        val seconds = (total / 1.3).toInt()
        for (i in 1..seconds) {
            val angle = PI * i / seconds
            acc.add(sample(i * 1_000L, 10 * cos(angle), 10 * sin(angle), 1.3f))
        }
        // 開始直後の加速（0 → 1.3 m/s の台形）で少し短くなる程度
        assertEquals(seconds * 1.3, acc.distanceM, 1.0)
        // 直線距離（20 m）ではなく道のり（約 31 m）になっている
        assertTrue(acc.distanceM > 25)
    }

    @Test
    fun `standing still with position jitter does not add distance`() {
        val random = Random(3)
        val acc = PathAccumulator(sample(0, 0.0, 0.0, 0f))
        for (i in 1..30) {
            // 位置は ±3 m 揺れるが、ドップラー速度はほぼ 0
            acc.add(sample(i * 1_000L, random.nextDouble(-3.0, 3.0), random.nextDouble(-3.0, 3.0), 0.05f))
        }
        assertTrue(acc.distanceM < 2.0, "distance=${acc.distanceM}")
    }

    @Test
    fun `without speed falls back to gated position differences`() {
        val acc = PathAccumulator(sample(0, 0.0, 0.0, null))
        // 1 m ずつ 20 m まっすぐ進む（速度なし）。5 m 以上動くたびに加算するので、
        // 最後の 5 m 未満は数えないことがある（揺れによる水増しを防ぐための仕様）
        for (i in 1..20) acc.add(sample(i * 1_000L, i.toDouble(), 0.0, null))
        assertTrue(acc.distanceM > 15.0 && acc.distanceM <= 20.5, "distance=${acc.distanceM}")
    }

    @Test
    fun `gps gap uses position difference instead of speed`() {
        val acc = PathAccumulator(sample(0, 0.0, 0.0, 1.3f))
        acc.add(sample(1_000, 1.3, 0.0, 1.3f))
        // 10 秒途切れて 14.3 m 地点で復帰（速度で 10 秒分を推定しない）
        acc.add(sample(11_000, 14.3, 0.0, 1.3f))
        assertEquals(14.3, acc.distanceM, 0.5)
    }
}
