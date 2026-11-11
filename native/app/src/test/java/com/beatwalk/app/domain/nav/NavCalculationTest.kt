package com.beatwalk.app.domain.nav

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.cos

class NavCalculationTest {
    private val lat0 = 35.0
    private val lon0 = 139.0

    /** 基準点から東 x m・北 y m の位置 */
    private fun at(xM: Double, yM: Double) = GeoPoint(
        lat0 + yM / 111_195.0,
        lon0 + xM / (111_195.0 * cos(Math.toRadians(lat0))),
    )

    // ---------- 必要ペース ----------

    @Test
    fun `required bpm is required speed divided by stride without times two`() {
        // 1.8 km を 20 分 → 90 m/分 ÷ 0.65 m ≒ 138.5 BPM
        val plan = PacePlanner.plan(remainingM = 1800.0, remainingSec = 20 * 60.0, strideM = 0.65)
        assertEquals(90.0, plan.requiredSpeedMpm, 1e-9)
        assertEquals(138.46, plan.requiredBpm, 0.01)
        assertEquals(PaceAdvice.OK, plan.advice)
        assertEquals(plan.requiredBpm, plan.playbackBpm, 1e-9)
    }

    @Test
    fun `under 60 bpm means arriving early and plays at 60`() {
        val plan = PacePlanner.plan(remainingM = 500.0, remainingSec = 30 * 60.0, strideM = 0.65)
        assertEquals(PaceAdvice.EARLY, plan.advice)
        assertEquals(60.0, plan.playbackBpm)
    }

    @Test
    fun `over 160 bpm warns that walking is too slow`() {
        val plan = PacePlanner.plan(remainingM = 3000.0, remainingSec = 10 * 60.0, strideM = 0.65)
        assertEquals(PaceAdvice.TOO_FAST, plan.advice)
        assertEquals(160.0, plan.playbackBpm)
    }

    @Test
    fun `past the arrival time is overdue`() {
        assertEquals(PaceAdvice.OVERDUE, PacePlanner.plan(100.0, 0.0, 0.65).advice)
    }

    @Test
    fun `stride falls back from calibration to height to default`() {
        assertEquals(0.6, PacePlanner.resolveStride(0.6, 170), 1e-9)
        assertEquals(0.765, PacePlanner.resolveStride(null, 170), 1e-9)
        assertEquals(PacePlanner.DEFAULT_STRIDE_M, PacePlanner.resolveStride(null, null))
    }

    @Test
    fun `eta and pace level`() {
        assertEquals(600.0, PacePlanner.etaSeconds(800.0, 80.0)!!, 1e-9)
        assertNull(PacePlanner.etaSeconds(800.0, 10.0))
        assertEquals(PaceLevel.GOOD, PacePlanner.paceLevel(91.0, 90.0))
        assertEquals(PaceLevel.SLIGHTLY_SLOW, PacePlanner.paceLevel(85.0, 90.0))
        assertEquals(PaceLevel.SLOW, PacePlanner.paceLevel(70.0, 90.0))
    }

    // ---------- 警告・ルート外れの判定 ----------

    @Test
    fun `shortage alerts only after 30 seconds and then cools down`() {
        val d = PaceShortageDetector()
        assertFalse(d.update(0, PaceLevel.SLOW))
        assertFalse(d.update(29_000, PaceLevel.SLOW))
        assertTrue(d.update(30_000, PaceLevel.SLOW))
        assertFalse(d.update(40_000, PaceLevel.SLOW)) // クールダウン中
        assertTrue(d.update(90_000, PaceLevel.SLOW))
        assertFalse(d.update(91_000, PaceLevel.GOOD))
    }

    @Test
    fun `off route needs to persist before rerouting`() {
        val d = OffRouteDetector()
        assertFalse(d.update(0, 80.0))
        assertFalse(d.update(10_000, 80.0))
        assertFalse(d.update(12_000, 20.0)) // 戻ったのでリセット
        assertFalse(d.update(13_000, 80.0))
        assertTrue(d.update(28_000, 80.0))
    }

    // ---------- ルート上の位置 ----------

    @Test
    fun `progress along an L shaped route`() {
        // 東へ 300 m、北へ 200 m の L 字（合計 500 m）
        val tracker = RouteTracker(listOf(at(0.0, 0.0), at(300.0, 0.0), at(300.0, 200.0)))
        assertEquals(500.0, tracker.totalM, 1.0)

        // 1 本目の途中（東 150 m、ルートから北に 10 m ずれ）
        val p1 = tracker.progress(at(150.0, 10.0))
        assertEquals(150.0, p1.alongM, 1.0)
        assertEquals(350.0, p1.remainingM, 1.0)
        assertEquals(10.0, p1.offRouteM, 0.5)
        assertEquals(0.3, p1.fraction, 0.01)

        // 2 本目の途中（北 100 m）
        val p2 = tracker.progress(at(300.0, 100.0), minAlongM = p1.alongM)
        assertEquals(400.0, p2.alongM, 1.0)
        assertEquals(100.0, p2.remainingM, 1.0)
    }

    @Test
    fun `out and back route does not jump to the return leg`() {
        // 北へ 200 m 行って同じ道を戻る往復ルート（合計 400 m）
        val tracker = RouteTracker(listOf(at(0.0, 0.0), at(0.0, 200.0), at(0.0, 0.0)))
        // 往路の 50 m 地点
        val going = tracker.progress(at(0.0, 50.0), minAlongM = 40.0)
        assertEquals(50.0, going.alongM, 1.0)
        // 復路の 50 m 地点（同じ場所）。直前に 300 m 進んでいれば復路と判定
        val back = tracker.progress(at(0.0, 50.0), minAlongM = 300.0)
        assertEquals(350.0, back.alongM, 1.0)
    }
}
