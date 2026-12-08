package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint

/** 電車ルートの駅（または出発地・目的地） */
data class TransitStop(val name: String, val point: GeoPoint)

/** 電車ルートの 1 区間（徒歩 or 乗車） */
sealed interface TransitLeg {
    val from: TransitStop
    val to: TransitStop
    /** 出発・到着時刻（epoch ms） */
    val startMs: Long
    val endMs: Long
    /** 地図に描く折れ線 */
    val points: List<GeoPoint>
}

data class TransitWalkLeg(
    override val from: TransitStop,
    override val to: TransitStop,
    override val startMs: Long,
    override val endMs: Long,
    override val points: List<GeoPoint>,
    /** 道のり（m） */
    val distanceM: Double,
) : TransitLeg

data class TransitRideLeg(
    override val from: TransitStop,
    override val to: TransitStop,
    override val startMs: Long,
    override val endMs: Long,
    override val points: List<GeoPoint>,
    /** 路線名（例: JR山手線） */
    val lineName: String,
    /** 行き先・種別（例: 【内回り】大崎、(急行 Express) 渋谷 Shibuya） */
    val headsign: String?,
    /** 路線の色（0xRRGGBB）。不明なら null */
    val color: Int?,
    /** 途中で止まる駅の数 */
    val intermediateStops: Int,
) : TransitLeg

/** 電車を使ったルートの候補 1 件 */
data class TransitItinerary(
    val startMs: Long,
    val endMs: Long,
    val legs: List<TransitLeg>,
) {
    val rides: List<TransitRideLeg> get() = legs.filterIsInstance<TransitRideLeg>()
    val transfers: Int get() = (rides.size - 1).coerceAtLeast(0)

    /** 最初の電車に乗る前の徒歩（駅から出発するなら null） */
    val walkBefore: TransitWalkLeg?
        get() = legs.takeWhile { it !is TransitRideLeg }.filterIsInstance<TransitWalkLeg>().takeIf { it.isNotEmpty() }?.let(::mergeWalks)

    /** 最後の電車を降りた後の徒歩（駅が目的地なら null） */
    val walkAfter: TransitWalkLeg?
        get() = legs.takeLastWhile { it !is TransitRideLeg }.filterIsInstance<TransitWalkLeg>().takeIf { it.isNotEmpty() }?.let(::mergeWalks)

    /** 歩く道のりの合計（m、乗り換えの徒歩を含む） */
    val totalWalkM: Double get() = legs.filterIsInstance<TransitWalkLeg>().sumOf { it.distanceM }

    /** ルート全体の折れ線 */
    val allPoints: List<GeoPoint> get() = legs.flatMap { it.points }

    private fun mergeWalks(walks: List<TransitWalkLeg>): TransitWalkLeg = if (walks.size == 1) walks[0] else TransitWalkLeg(
        from = walks.first().from,
        to = walks.last().to,
        startMs = walks.first().startMs,
        endMs = walks.last().endMs,
        points = walks.flatMap { it.points },
        distanceM = walks.sumOf { it.distanceM },
    )
}

/** 駅の出入口（例: A8 出口） */
data class StationExit(val label: String, val point: GeoPoint)

/**
 * 電車（鉄道・地下鉄）を使ったルートの検索。
 * 現在は Transitous（無料・オープンソースの公共交通ルート検索）。提供元は NavModule で切り替える。
 */
interface TransitRouteRepository {
    /**
     * @param timeMs 出発時刻（[arriveBy] が true なら到着時刻）
     * @return 早く着く順の候補
     */
    suspend fun plan(from: GeoPoint, to: GeoPoint, timeMs: Long, arriveBy: Boolean): List<TransitItinerary>
}

/** 駅の出入口の検索（OpenStreetMap の出入口データ。番号の付いていない駅もある） */
interface StationExitRepository {
    suspend fun exitsNear(station: GeoPoint): List<StationExit>
}
