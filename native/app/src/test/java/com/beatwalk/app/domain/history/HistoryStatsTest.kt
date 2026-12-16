package com.beatwalk.app.domain.history

import com.beatwalk.app.data.local.WalkMode
import com.beatwalk.app.data.local.WalkSessionEntity
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId

class HistoryStatsTest {
    private val zone = ZoneId.of("Asia/Tokyo")
    private fun at(day: Int, hour: Int = 10) = LocalDateTime.of(2026, 12, day, hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun s(day: Int, walkMin: Long, bpm: Double?, target: Long? = null, arrived: Long? = null) = WalkSessionEntity(
        startedAt = at(day), endedAt = at(day) + walkMin * 60_000, walkingMs = walkMin * 60_000, steps = (walkMin * 100).toInt(),
        distanceM = walkMin * 70.0, avgBpm = bpm, mode = if (target != null) WalkMode.NAV else WalkMode.BPM,
        destination = null, targetArrivalAt = target, arrivedAt = arrived, tracksPlayed = 1,
    )

    @Test
    fun weekSummary() {
        val list = listOf(
            s(16, 30, 120.0),
            s(14, 10, 100.0, target = at(14, 11), arrived = at(14, 11) - 60_000), // 間に合った
            s(13, 20, 110.0, target = at(13, 11), arrived = at(13, 11) + 5 * 60_000), // 5 分遅れ
            s(1, 60, 90.0), // 7 日より前
        )
        val r = HistoryStats.summarize(list, StatsPeriod.WEEK, at(16, 20), zone)
        assertEquals(3, r.sessions)
        assertEquals(60 * 60_000L, r.walkingMs)
        // (30×120 + 10×100 + 20×110) / 60
        assertEquals(113.33, r.avgBpm!!, 0.01)
        assertEquals(2, r.navArrived)
        assertEquals(1, r.navOnTime)
        assertEquals(7, r.bars.size)
        assertEquals(30.0, r.bars.last().walkingMin, 0.001) // 今日
        assertEquals("水", r.bars.last().label) // 2026-12-16 は水曜
    }

    @Test
    fun allUsesWeeks() {
        val r = HistoryStats.summarize(listOf(s(1, 60, 90.0), s(16, 30, 120.0)), StatsPeriod.ALL, at(16, 20), zone)
        assertEquals(12, r.bars.size)
        assertEquals(2, r.sessions)
        assertEquals(30.0, r.bars.last().walkingMin, 0.001)
    }
}
