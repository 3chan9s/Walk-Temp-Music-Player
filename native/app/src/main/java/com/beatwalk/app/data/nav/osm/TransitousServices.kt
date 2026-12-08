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
import com.beatwalk.app.data.nav.TransitWalkLeg
import com.beatwalk.app.domain.nav.GeoPoint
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
}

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
)

@Serializable
data class TransitousPlaceDto(val name: String = "", val lat: Double = 0.0, val lon: Double = 0.0)

@Serializable
data class TransitousGeometryDto(val points: String = "", val precision: Int = 6)

class TransitousRouteRepository @Inject constructor(
    private val api: TransitousApi,
) : TransitRouteRepository {

    override suspend fun plan(from: GeoPoint, to: GeoPoint, timeMs: Long, arriveBy: Boolean): List<TransitItinerary> {
        val response = api.plan(
            fromPlace = latLon(from),
            toPlace = latLon(to),
            time = Instant.ofEpochMilli(timeMs).toString(),
            arriveBy = arriveBy,
        )
        val list = response.itineraries.mapNotNull { it.toItinerary() }
            // 特急券が別に要る列車（成田エクスプレスなど）は使わない
            .filterNot { it.rides.any { r -> r.lineName.contains("有料") || r.headsign.orEmpty().contains("有料") } }
            .sortedWith(compareBy({ it.endMs }, { it.transfers }))
        if (list.isEmpty()) throw RouteNotFoundException("電車のルートが見つかりませんでした")
        return list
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
                intermediateStops = intermediateStops?.size ?: 0,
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

    override suspend fun exitsNear(station: GeoPoint): List<StationExit> {
        val d = EXIT_SEARCH_DEG
        val viewbox = String.format(
            Locale.US, "%.5f,%.5f,%.5f,%.5f",
            station.longitude - d, station.latitude + d, station.longitude + d, station.latitude - d,
        )
        return api.search("subway_entrance", limit = 50, viewbox = viewbox, bounded = 1, namedetails = 1)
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
