package com.beatwalk.app.data.nav.osm

import com.beatwalk.app.data.nav.Polyline
import com.beatwalk.app.data.nav.RouteNotFoundException
import com.beatwalk.app.data.nav.StationExit
import com.beatwalk.app.data.nav.StationExitRepository
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitLeg
import com.beatwalk.app.data.nav.TransitRideLeg
import com.beatwalk.app.data.nav.TransitRouteRepository
import com.beatwalk.app.data.nav.TransitStop
import com.beatwalk.app.data.nav.TransitStopTime
import com.beatwalk.app.data.nav.CurrentTrip
import com.beatwalk.app.data.nav.TrainMatcher
import com.beatwalk.app.data.nav.TripSegment
import com.beatwalk.app.data.nav.TransitWalkLeg
import com.beatwalk.app.domain.nav.GeoPoint
import kotlinx.coroutines.delay
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.Query
import java.time.Instant
import java.util.Locale
import javax.inject.Inject

// ---------------- Transitous（電車ルート） ----------------

/**
 * Transitous（https://transitous.org/）の MOTIS 2 API。
 * ボランティアが運営する無料の公共交通ルート検索で、オープンソース・非商用・少量の利用が条件。
 * アプリを識別できる User-Agent を付け、検索ボタンを押したときだけ呼ぶ。
 * 時刻表データの出典は https://transitous.org/sources/ （画面にも表示する）
 */
interface TransitousApi {
    @GET("api/v5/plan")
    suspend fun plan(
        /** 「緯度,経度」 */
        @Query("fromPlace") fromPlace: String,
        @Query("toPlace") toPlace: String,
        /** ISO 8601（例: 2026-12-08T09:00:00Z） */
        @Query("time") time: String,
        @Query("arriveBy") arriveBy: Boolean,
        /** 電車・地下鉄・路面電車だけ（バスは使わない） */
        @Query("transitModes") transitModes: String = "RAIL,SUBWAY,TRAM",
        /** 徒歩だけのルートは別に出しているので要らない */
        @Query("directModes") directModes: String = "",
        @Query("numItineraries") numItineraries: Int = 5,
        /** 家から駅・駅から目的地まで最大 30 分歩く */
        @Query("maxPreTransitTime") maxPreTransitTime: Int = 1800,
        @Query("maxPostTransitTime") maxPostTransitTime: Int = 1800,
        @Query("language") language: String = "ja",
    ): TransitousPlanDto

    /** 範囲内の駅・停留所 */
    @GET("api/v1/map/stops")
    suspend fun stops(
        @Query("min") min: String,
        @Query("max") max: String,
    ): List<TransitousStopDto>

    /** 範囲内を今走っている電車の区間（駅と駅のあいだ）。乗っている電車を探すのに使う */
    @GET("api/v5/map/trips")
    suspend fun trips(
        /** 「緯度,経度」（南西の角） */
        @Query("min") min: String,
        /** 「緯度,経度」（北東の角） */
        @Query("max") max: String,
        @Query("startTime") startTime: String,
        @Query("endTime") endTime: String,
        @Query("zoom") zoom: Int = 16,
    ): List<TransitousTripSegmentDto>

    companion object {
        const val RAIL_MODES = "RAIL,SUBWAY,TRAM"
        const val RAIL_BUS_MODES = "RAIL,SUBWAY,TRAM,BUS"
    }
}

@Serializable
data class TransitousStopDto(
    val name: String = "",
    val stopId: String? = null,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val stopCode: String? = null,
    /** 乗り物の種類（例: SUBWAY、REGIONAL_RAIL、BUS） */
    val modes: List<String> = emptyList(),
)

@Serializable
data class TransitousTripRefDto(val tripId: String = "", val displayName: String? = null)

@Serializable
data class TransitousTripSegmentDto(
    val trips: List<TransitousTripRefDto> = emptyList(),
    val routeColor: String? = null,
    val mode: String = "",
    val from: TransitousPlaceDto = TransitousPlaceDto(),
    val to: TransitousPlaceDto = TransitousPlaceDto(),
    val departure: String = "",
    val arrival: String = "",
    /** 精度 5 の Google 形式の折れ線 */
    val polyline: String = "",
)

@Serializable
data class TransitousPlanDto(val itineraries: List<TransitousItineraryDto> = emptyList())

@Serializable
data class TransitousItineraryDto(
    val startTime: String = "",
    val endTime: String = "",
    val legs: List<TransitousLegDto> = emptyList(),
)

@Serializable
data class TransitousLegDto(
    val mode: String = "",
    val from: TransitousPlaceDto = TransitousPlaceDto(),
    val to: TransitousPlaceDto = TransitousPlaceDto(),
    val startTime: String = "",
    val endTime: String = "",
    val distance: Double? = null,
    val legGeometry: TransitousGeometryDto? = null,
    val routeShortName: String? = null,
    val routeLongName: String? = null,
    val headsign: String? = null,
    /** 「80c747」のような 16 進の色 */
    val routeColor: String? = null,
    val intermediateStops: List<TransitousPlaceDto>? = null,
    /** 前の区間の電車からそのまま乗り続ける（直通運転） */
    val interlineWithPreviousLeg: Boolean? = null,
    val agencyName: String? = null,
    val tripId: String? = null,
)

@Serializable
data class TransitousPlaceDto(
    val name: String = "",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    /** 途中の駅に着く時刻（ISO 8601） */
    val arrival: String? = null,
    /** 駅ナンバリング（例: JC01） */
    val stopCode: String? = null,
    /** 時刻表データの駅 ID（例: jp-tokyo-rail_JR-East.ChuoRapid.Tokyo） */
    val stopId: String? = null,
)

@Serializable
data class TransitousGeometryDto(val points: String = "", val precision: Int = 6)

class TransitousRouteRepository @Inject constructor(
    private val api: TransitousApi,
) : TransitRouteRepository {

    override suspend fun stationsNear(at: GeoPoint): List<TransitStop> {
        val d = STATION_SEARCH_DEG
        return api.stops(
            min = String.format(Locale.US, "%.5f,%.5f", at.latitude - d, at.longitude - d),
            max = String.format(Locale.US, "%.5f,%.5f", at.latitude + d, at.longitude + d),
        )
            .filter { s -> s.stopId != null && s.modes.any { it != "BUS" && it != "COACH" } }
            .map { TransitStop(it.name, GeoPoint(it.lat, it.lon), it.stopCode?.trim()?.takeIf { c -> c.isNotEmpty() }, it.stopId) }
            .distinctBy { it.stopId }
    }

    override suspend fun currentTrip(at: GeoPoint, bearingDeg: Float?, nowMs: Long): CurrentTrip? {
        val d = TRIP_SEARCH_DEG
        val segments = api.trips(
            min = String.format(Locale.US, "%.5f,%.5f", at.latitude - d, at.longitude - d),
            max = String.format(Locale.US, "%.5f,%.5f", at.latitude + d, at.longitude + d),
            startTime = Instant.ofEpochMilli(nowMs - TrainMatcher.TIME_SLACK_MS).toString(),
            endTime = Instant.ofEpochMilli(nowMs + TrainMatcher.TIME_SLACK_MS).toString(),
        ).mapNotNull { s ->
            if (s.mode == "BUS") return@mapNotNull null
            val trip = s.trips.firstOrNull() ?: return@mapNotNull null
            val points = runCatching { Polyline.decode(s.polyline, 5) }.getOrNull()?.takeIf { it.size >= 2 } ?: return@mapNotNull null
            TripSegment(
                tripId = trip.tripId,
                name = trip.displayName?.takeIf { it.isNotBlank() } ?: "電車",
                color = s.routeColor?.takeIf { it.length == 6 }?.toIntOrNull(16),
                from = s.from.toStop(),
                to = s.to.toStop(),
                departureMs = parseTime(s.departure) ?: return@mapNotNull null,
                arrivalMs = parseTime(s.arrival) ?: return@mapNotNull null,
                points = points,
            )
        }
        return TrainMatcher.match(segments, at, bearingDeg, nowMs)
    }

    override suspend fun plan(
        from: GeoPoint,
        to: GeoPoint,
        timeMs: Long,
        arriveBy: Boolean,
        withBus: Boolean,
        fromStopId: String?,
    ): List<TransitItinerary> {
        val response = api.plan(
            fromPlace = fromStopId ?: latLon(from),
            toPlace = latLon(to),
            time = Instant.ofEpochMilli(timeMs).toString(),
            arriveBy = arriveBy,
            transitModes = if (withBus) TransitousApi.RAIL_BUS_MODES else TransitousApi.RAIL_MODES,
        )
        val list = response.itineraries.mapNotNull { it.toItinerary() }
            // 特急券が別に要る列車（成田エクスプレスなど）は使わない
            .filterNot { it.rides.any { r -> r.lineName.contains("有料") || r.headsign.orEmpty().contains("有料") } }
            .sortedWith(compareBy({ it.endMs }, { it.transfers }))
        if (list.isEmpty()) throw RouteNotFoundException("電車のルートが見つかりませんでした")
        return list
    }

    private companion object {
        /** 乗っている電車を探す範囲（緯度経度 ± この度数、約 1 km） */
        const val TRIP_SEARCH_DEG = 0.01
        /** まわりの駅を探す範囲（緯度経度 ± この度数、約 1.1 km） */
        const val STATION_SEARCH_DEG = 0.015
    }

    private fun latLon(p: GeoPoint) = String.format(Locale.US, "%.6f,%.6f", p.latitude, p.longitude)

    private fun TransitousItineraryDto.toItinerary(): TransitItinerary? {
        val legs = legs.mapNotNull { it.toLeg() }
        if (legs.none { it is TransitRideLeg }) return null
        return TransitItinerary(parseTime(startTime) ?: return null, parseTime(endTime) ?: return null, legs)
    }

    private fun TransitousLegDto.toLeg(): TransitLeg? {
        val start = parseTime(startTime) ?: return null
        val end = parseTime(endTime) ?: return null
        val a = from.toStop()
        val b = to.toStop()
        val geometry = legGeometry
        val points = geometry?.points?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { Polyline.decode(it, geometry.precision) }.getOrNull() }
            ?.takeIf { it.size >= 2 }
            ?: listOf(a.point, b.point)
        return if (mode == "WALK") {
            TransitWalkLeg(a, b, start, end, points, distance ?: a.point.distanceTo(b.point))
        } else {
            TransitRideLeg(
                from = a,
                to = b,
                startMs = start,
                endMs = end,
                points = points,
                lineName = routeLongName?.takeIf { it.isNotBlank() } ?: routeShortName?.takeIf { it.isNotBlank() } ?: "電車",
                headsign = headsign?.takeIf { it.isNotBlank() },
                color = routeColor?.takeIf { it.length == 6 }?.toIntOrNull(16),
                stops = intermediateStops.orEmpty().map { TransitStopTime(it.name, it.arrival?.let(::parseTime)) },
                interlined = interlineWithPreviousLeg == true,
                bus = mode == "BUS",
                agency = agencyName?.takeIf { it.isNotBlank() },
                tripId = tripId,
            )
        }
    }

    private fun TransitousPlaceDto.toStop() = TransitStop(
        name = when (name) {
            "START" -> "現在地"
            "END" -> "目的地"
            else -> name
        },
        point = GeoPoint(lat, lon),
        code = stopCode?.trim()?.takeIf { it.isNotEmpty() },
        stopId = stopId,
    )

    private fun parseTime(s: String): Long? = runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
}

// ---------------- 駅の出入口（Nominatim） ----------------

/**
 * 駅の出入口を OpenStreetMap（Nominatim）から探す。
 * 地下鉄の出入口（railway=subway_entrance）には「A8」のような番号（ref）が付いていることが多い。
 * JR などの地上駅の改札口は登録が少なく、見つからないことがある。
 */
class NominatimStationExits @Inject constructor(
    private val api: NominatimApi,
) : StationExitRepository {

    override suspend fun exitsNear(station: GeoPoint, subwayOnly: Boolean): List<StationExit> {
        val d = EXIT_SEARCH_DEG
        val viewbox = String.format(
            Locale.US, "%.5f,%.5f,%.5f,%.5f",
            station.longitude - d, station.latitude + d, station.longitude + d, station.latitude - d,
        )
        // 地下鉄の出入口と、JR・私鉄の駅の出入口（北口・南口など）の両方を探す
        val found = api.search("subway_entrance", limit = 50, viewbox = viewbox, bounded = 1, namedetails = 1) +
            if (subwayOnly) emptyList() else runCatching {
                delay(NOMINATIM_INTERVAL_MS) // Nominatim の利用規約: 1 秒に 1 回まで
                api.search("[railway=train_station_entrance]", limit = 50, viewbox = viewbox, bounded = 1, namedetails = 1)
            }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyList() }
        return found
            .mapNotNull { dto ->
                val lat = dto.lat?.toDoubleOrNull() ?: return@mapNotNull null
                val lon = dto.lon?.toDoubleOrNull() ?: return@mapNotNull null
                val names = dto.namedetails.orEmpty()
                val label = exitLabel(names["ref"], names["name:ja"] ?: names["name"] ?: dto.name) ?: return@mapNotNull null
                StationExit(label, GeoPoint(lat, lon))
            }
            .distinctBy { it.label }
    }

    companion object {
        /** 駅の周り約 500 m を探す */
        const val EXIT_SEARCH_DEG = 0.005
        const val NOMINATIM_INTERVAL_MS = 1_100L

        /**
         * 出入口の表示名。番号があれば「A8 出口」、番号がなく「宮益坂口」のような名前があればその名前。
         * どちらもなければ（「渋谷駅」とだけ書かれた出入口など）案内に使えないので null
         */
        fun exitLabel(ref: String?, name: String?): String? {
            val r = ref?.trim()?.takeIf { it.isNotEmpty() }
            val n = name?.trim()?.takeIf { it.isNotEmpty() && !it.endsWith("駅") && !Regex(".*駅\\s*[A-Za-z]?\\d+[a-z]?$").matches(it) }
            return when {
                r != null && n != null -> "$r 出口（$n）"
                r != null -> "$r 出口"
                n != null -> n
                else -> null
            }
        }
    }
}
