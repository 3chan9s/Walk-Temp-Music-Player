package com.beatwalk.app.domain.history

import com.beatwalk.app.data.local.WalkSessionEntity
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** 統計を出す期間 */
enum class StatsPeriod(val label: String) { WEEK("7日間"), MONTH("30日間"), ALL("すべて") }

/** グラフの棒 1 本（1 日 or 1 週） */
data class StatsBar(val label: String, val walkingMin: Double, val start: LocalDate)

data class HistorySummary(
    val sessions: Int,
    val walkingMs: Long,
    val steps: Int,
    val distanceM: Double,
    /** 歩いていた時間で重みを付けた平均テンポ */
    val avgBpm: Double?,
    /** ナビで到着希望時刻を決めて、目的地に着いた回数とそのうち間に合った回数 */
    val navArrived: Int,
    val navOnTime: Int,
    val bars: List<StatsBar>,
    /** 棒の単位（「日ごと」「週ごと」） */
    val barUnit: String,
)

object HistoryStats {
    /** 到着希望時刻をこれだけ過ぎても「間に合った」とする */
    const val ON_TIME_GRACE_MS = 60_000L

    fun onTime(s: WalkSessionEntity): Boolean? {
        val target = s.targetArrivalAt ?: return null
        val arrived = s.arrivedAt ?: return null
        return arrived <= target + ON_TIME_GRACE_MS
    }

    fun summarize(all: List<WalkSessionEntity>, period: StatsPeriod, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): HistorySummary {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val from: LocalDate? = when (period) {
            StatsPeriod.WEEK -> today.minusDays(6)
            StatsPeriod.MONTH -> today.minusDays(29)
            StatsPeriod.ALL -> null
        }
        val list = if (from == null) all else all.filter { !date(it.startedAt).isBefore(from) }
        val walking = list.sumOf { it.walkingMs }
        val weighted = list.filter { it.avgBpm != null && it.walkingMs > 0 }
        val weightMs = weighted.sumOf { it.walkingMs }
        val avg = if (weightMs > 0) weighted.sumOf { it.avgBpm!! * it.walkingMs } / weightMs else null
        val nav = list.mapNotNull { onTime(it) }

        val bars: List<StatsBar>
        val unit: String
        if (period == StatsPeriod.ALL) {
            // 週ごと（月曜はじまり）に最近 12 週
            val thisWeek = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val weeks = (11 downTo 0).map { thisWeek.minusWeeks(it.toLong()) }
            val byWeek = list.groupBy { date(it.startedAt).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
            bars = weeks.map { w -> StatsBar("${w.monthValue}/${w.dayOfMonth}", minutes(byWeek[w]), w) }
            unit = "週ごと（最近 12 週）"
        } else {
            val days = if (period == StatsPeriod.WEEK) 7 else 30
            val byDay = list.groupBy { date(it.startedAt) }
            bars = (days - 1 downTo 0).map { today.minusDays(it.toLong()) }.map { d ->
                StatsBar(if (days == 7) WEEKDAYS[d.dayOfWeek.value - 1] else "${d.monthValue}/${d.dayOfMonth}", minutes(byDay[d]), d)
            }
            unit = "日ごと"
        }
        return HistorySummary(
            sessions = list.size,
            walkingMs = walking,
            steps = list.sumOf { it.steps },
            distanceM = list.sumOf { it.distanceM },
            avgBpm = avg,
            navArrived = nav.size,
            navOnTime = nav.count { it },
            bars = bars,
            barUnit = unit,
        )
    }

    private fun minutes(list: List<WalkSessionEntity>?): Double = (list?.sumOf { it.walkingMs } ?: 0L) / 60_000.0

    private val WEEKDAYS = listOf("月", "火", "水", "木", "金", "土", "日")
}
