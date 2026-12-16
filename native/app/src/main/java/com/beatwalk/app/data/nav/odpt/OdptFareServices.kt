package com.beatwalk.app.data.nav.odpt

import com.beatwalk.app.BuildConfig
import com.beatwalk.app.data.nav.FarePart
import com.beatwalk.app.data.nav.FareRepository
import com.beatwalk.app.data.nav.ItineraryFare
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitRideLeg
import com.beatwalk.app.data.nav.TransitStop
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import retrofit2.http.GET
import retrofit2.http.QueryMap
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject

/**
 * 公共交通オープンデータセンター（ODPT、https://www.odpt.org/）の API v4。
 * 鉄道事業者が公式に公開している運賃（odpt:RailwayFare）と駅（odpt:Station）を使う。
 * 利用には開発者登録（無料）で取得するキー（acl:consumerKey）が要る。キーは local.properties の
 * odpt.consumerKey に書き、リポジトリには入れない。
 */
interface OdptApi {
    @GET("api/v4/odpt:RailwayFare")
    suspend fun railwayFare(@QueryMap query: Map<String, String>): List<JsonObject>

    @GET("api/v4/odpt:Station")
    suspend fun station(@QueryMap query: Map<String, String>): List<JsonObject>

    /** 運行情報（遅れ・運転見合わせなど） */
    @GET("api/v4/odpt:TrainInformation")
    suspend fun trainInformation(@QueryMap query: Map<String, String>): List<JsonObject>

    @GET("api/v4/odpt:Railway")
    suspend fun railway(@QueryMap query: Map<String, String>): List<JsonObject>
}

class OdptFareRepository @Inject constructor(
    private val api: OdptApi,
) : FareRepository {

    private val key: String = BuildConfig.ODPT_CONSUMER_KEY

    override val available: Boolean get() = key.isNotBlank()

    /** 時刻表データの駅 → ODPT の駅 ID（見つからなければ ""） */
    private val stationCache = ConcurrentHashMap<String, String>()
    /** 「A|B」→ IC 運賃・きっぷ運賃 */
    private val fareCache = ConcurrentHashMap<String, Pair<Int?, Int?>>()

    /**
     * 同じ会社で続けて乗る区間ごとに、乗った駅から降りた駅までの運賃を調べる。
     * 会社をまたぐ乗継割引（東京メトロと都営の乗り継ぎなど）は含めない。バスの運賃はデータがない。
     */
    override suspend fun fare(itinerary: TransitItinerary): ItineraryFare {
        if (!available) return ItineraryFare(emptyList())
        val rides = itinerary.rides
        val parts = mutableListOf<FarePart>()
        var i = 0
        while (i < rides.size) {
            val op = operatorOf(rides[i])
            var j = i
            while (j + 1 < rides.size && !rides[j + 1].bus && !rides[i].bus && op != null && operatorOf(rides[j + 1]) == op) j++
            val first = rides[i]
            val last = rides[j]
            val (ic, ticket) = if (first.bus || op == null) {
                null to null
            } else {
                runCatching { lookup(op, first.from, last.to) }
                    .getOrElse { if (it is CancellationException) throw it else null to null }
            }
            parts += FarePart(i, j, first.agency ?: op ?: "", ic, ticket)
            i = j + 1
        }
        return ItineraryFare(parts)
    }

    private suspend fun lookup(operator: String, from: TransitStop, to: TransitStop): Pair<Int?, Int?> {
        val a = stationId(operator, from) ?: return null to null
        val b = stationId(operator, to) ?: return null to null
        if (a == b) return null to null
        fareCache["$a|$b"]?.let { return it }
        var rows = api.railwayFare(mapOf("odpt:fromStation" to a, "odpt:toStation" to b, KEY_PARAM to key))
        // 片方向だけ登録されている場合がある
        if (rows.isEmpty()) rows = api.railwayFare(mapOf("odpt:fromStation" to b, "odpt:toStation" to a, KEY_PARAM to key))
        val row = rows.firstOrNull()
        val result = row?.int("odpt:icCardFare") to row?.int("odpt:ticketFare")
        fareCache["$a|$b"] = result
        return result
    }

    /** 時刻表データの駅を ODPT の駅 ID（例: odpt.Station:JR-East.ChuoRapid.Tokyo）にする */
    private suspend fun stationId(operator: String, stop: TransitStop): String? {
        val cacheKey = stop.stopId ?: "${operator}|${stop.code}|${stop.name}"
        stationCache[cacheKey]?.let { return it.ifEmpty { null } }
        // 首都圏の鉄道の時刻表データは ODPT の駅 ID をそのまま使っている
        val direct = stop.stopId?.substringAfter(TOKYO_RAIL_PREFIX, "")?.takeIf { it.isNotEmpty() }
        val id = if (direct != null) {
            "odpt.Station:$direct"
        } else {
            val byCode = stop.code?.let {
                api.station(mapOf("odpt:operator" to "odpt.Operator:$operator", "odpt:stationCode" to it, KEY_PARAM to key))
            }.orEmpty()
            val rows = byCode.ifEmpty {
                api.station(mapOf("odpt:operator" to "odpt.Operator:$operator", "dc:title" to stop.name, KEY_PARAM to key))
            }
            rows.firstOrNull()?.string("owl:sameAs")
        }
        stationCache[cacheKey] = id ?: ""
        return id
    }

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        private const val KEY_PARAM = "acl:consumerKey"
        private const val TOKYO_RAIL_PREFIX = "jp-tokyo-rail_"

        /** 運行会社 → ODPT の事業者 ID（odpt.Operator:○○ の ○○） */
        private val OPERATORS = listOf(
            "JR東日本" to "JR-East",
            "東京メトロ" to "TokyoMetro", "東京地下鉄" to "TokyoMetro",
            "都営" to "Toei", "東京都交通局" to "Toei",
            "小田急" to "Odakyu", "京王" to "Keio", "東急" to "Tokyu", "西武" to "Seibu", "東武" to "Tobu",
            "京急" to "Keikyu", "京浜急行" to "Keikyu", "京成" to "Keisei", "相鉄" to "Sotetsu", "相模鉄道" to "Sotetsu",
            "ゆりかもめ" to "Yurikamome", "りんかい" to "TWR", "東京臨海高速" to "TWR",
            "つくばエクスプレス" to "MIR", "首都圏新都市" to "MIR", "多摩モノレール" to "TamaMonorail", "多摩都市モノレール" to "TamaMonorail",
            "東京モノレール" to "TokyoMonorail", "横浜市交通局" to "YokohamaMunicipal",
        )

        /** 乗る電車の会社（ODPT の事業者 ID）。分からなければ null */
        fun operatorOf(ride: TransitRideLeg): String? {
            if (ride.bus) return null
            ride.from.stopId?.substringAfter(TOKYO_RAIL_PREFIX, "")?.substringBefore('.')?.takeIf { it.isNotEmpty() }?.let { return it }
            val agency = ride.agency ?: return null
            return OPERATORS.firstOrNull { agency.contains(it.first) }?.second
        }
    }
}
