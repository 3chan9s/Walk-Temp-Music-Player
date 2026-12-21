package com.beatwalk.app.data.nav

import com.beatwalk.app.domain.nav.GeoPoint

/**
 * 電車ルートの駅（または出発地・目的地）
 * @param code 駅ナンバリング（例: JC01）。案内板の記号と同じなので、のりばを探す目印になる
 */
data class TransitStop(val name: String, val point: GeoPoint, val code: String? = null, val stopId: String? = null)

/** 途中で止まる駅と、着く時刻（epoch ms。不明なら null） */
data class TransitStopTime(val name: String, val arrivalMs: Long?)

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
    /** 駅に入る出入口（例: 3a 出口）。分からなければ null */
    val entrance: String? = null,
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
    /** 途中で止まる駅（乗る駅・降りる駅は含まない） */
    val stops: List<TransitStopTime> = emptyList(),
    /** 前の電車からそのまま乗り続ける（直通運転で路線名が変わるだけ） */
    val interlined: Boolean = false,
    /** バス（電車でなく） */
    val bus: Boolean = false,
    /** 運行会社（例: JR東日本、都営バス） */
    val agency: String? = null,
    /** 時刻表データの列車 ID（今乗っている電車と同じかを調べる） */
    val tripId: String? = null,
    /** 途中の駅の数（駅名が分からず数だけ分かるとき。Google のルート） */
    val stopCount: Int? = null,
) : TransitLeg {
    val intermediateStops: Int get() = if (stops.isNotEmpty()) stops.size else stopCount ?: 0
}

/** 電車を使ったルートの候補 1 件 */
data class TransitItinerary(
    val startMs: Long,
    val endMs: Long,
    val legs: List<TransitLeg>,
    /** ルート検索サービスが返したルート全体の運賃（円。Google のルートのみ。分からなければ null） */
    val totalFareYen: Int? = null,
) {
    val rides: List<TransitRideLeg> get() = legs.filterIsInstance<TransitRideLeg>()
    /** 乗り換え（路線が変わる）の回数。同じ路線の電車への乗り継ぎ・直通は数えない */
    val transfers: Int get() = rides.indices.count { isLineChange(it) }

    /**
     * [index] 番目の電車に乗るとき、別の路線に乗り換えるか。
     * 最初の電車・直通（そのまま乗り続ける）・同じ路線の電車への乗り継ぎは false
     */
    fun isLineChange(index: Int): Boolean {
        if (index <= 0 || index >= rides.size) return false
        val ride = rides[index]
        return !ride.interlined && ride.lineName != rides[index - 1].lineName
    }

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
        entrance = walks.last().entrance,
    )
}

/**
 * 駅の出入口（例: A8 出口）
 * @param estimated 出入口のデータがなく、目的地の方向から決めた目安（「駅の南側の出口」）
 */
data class StationExit(val label: String, val point: GeoPoint, val estimated: Boolean = false) {
    companion object {
        /** 出入口のデータがないとき: 駅から見た目的地の方向で「駅の南側の出口」のように案内する */
        fun estimate(station: GeoPoint, destination: GeoPoint): StationExit {
            val dy = destination.latitude - station.latitude
            val dx = (destination.longitude - station.longitude) * Math.cos(Math.toRadians(station.latitude))
            // 北を 0 度として時計回り
            val deg = (Math.toDegrees(Math.atan2(dx, dy)) + 360) % 360
            val dirs = listOf("北", "北東", "東", "南東", "南", "南西", "西", "北西")
            val dir = dirs[((deg + 22.5) / 45).toInt() % 8]
            return StationExit("駅の${dir}側の出口", station, estimated = true)
        }
    }
}

/**
 * 電車（鉄道・地下鉄）を使ったルートの検索。
 * 現在は Transitous（無料・オープンソースの公共交通ルート検索）。提供元は NavModule で切り替える。
 */
interface TransitRouteRepository {
    /**
     * @param timeMs 出発時刻（[arriveBy] が true なら到着時刻）
     * @return 早く着く順の候補
     */
    /**
     * @param fromStopId 出発地を位置でなく駅にする（今乗っている電車の次の駅から探すとき）
     */
    suspend fun plan(
        from: GeoPoint,
        to: GeoPoint,
        timeMs: Long,
        arriveBy: Boolean,
        withBus: Boolean = false,
        fromStopId: String? = null,
    ): List<TransitItinerary>

    /** まわり（約 1 km）の電車・地下鉄の駅（路線ごと）。調べられなければ空 */
    suspend fun stationsNear(at: GeoPoint): List<TransitStop> = emptyList()

    /** 今の位置・進む向きから、乗っている電車を探す（見つからなければ null） */
    suspend fun currentTrip(at: GeoPoint, bearingDeg: Float?, nowMs: Long): CurrentTrip? = null
}

/**
 * 運賃の 1 区切り（同じ会社で続けて乗る区間）。
 * @param firstRide この区切りの最初の電車の番号（[TransitItinerary.rides] の位置）
 * @param icFare IC カードの運賃（円）。分からなければ null
 */
data class FarePart(
    val firstRide: Int,
    val lastRide: Int,
    val operator: String,
    val icFare: Int?,
    val ticketFare: Int?,
)

/** ルート全体の運賃 */
data class ItineraryFare(val parts: List<FarePart>) {
    /** IC カードの合計。1 区切りでも分からなければ null */
    val icTotal: Int? get() = if (parts.isEmpty() || parts.any { it.icFare == null }) null else parts.sumOf { it.icFare!! }
    val ticketTotal: Int? get() = if (parts.isEmpty() || parts.any { it.ticketFare == null }) null else parts.sumOf { it.ticketFare!! }
    /** 分かっている区切りの IC 運賃の合計（一部不明のときの表示用） */
    val knownIcTotal: Int get() = parts.sumOf { it.icFare ?: 0 }
    fun partStartingAt(rideIndex: Int): FarePart? = parts.firstOrNull { it.firstRide == rideIndex }
}

/** 鉄道の運賃（現在は公共交通オープンデータセンター ODPT の事業者公式データ） */
interface FareRepository {
    /** 運賃を調べられるか（ODPT のキーが設定されているか） */
    val available: Boolean
    suspend fun fare(itinerary: TransitItinerary): ItineraryFare
}

/**
 * 乗る路線の運行情報（遅れ・運転見合わせなど、ふだんと違うときだけ）
 * @param rideIndex [TransitItinerary.rides] の何番目の電車か
 */
data class LineAlert(val rideIndex: Int, val lineName: String, val text: String)

/** 運行情報（現在は ODPT。提供している会社だけ） */
interface TrainInfoRepository {
    val available: Boolean
    suspend fun alerts(itinerary: TransitItinerary): List<LineAlert>
}

/** 駅の出入口の検索（OpenStreetMap の出入口データ。番号の付いていない駅もある） */
interface StationExitRepository {
    /** @param subwayOnly 地下鉄の出入口だけ探す（問い合わせが 1 回で済む） */
    suspend fun exitsNear(station: GeoPoint, subwayOnly: Boolean = false): List<StationExit>
}
