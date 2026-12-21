package com.beatwalk.app.data.nav.ekispert

import com.beatwalk.app.BuildConfig
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.StationExit
import com.beatwalk.app.domain.nav.GeoPoint
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import retrofit2.http.GET
import retrofit2.http.Query
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 駅すぱあと API（ヴァル研究所）。フリープランで使える「駅」「駅の出口（方面・近くの施設）」だけを使う。
 * キーは local.properties の ekispert.key に書き、リポジトリには入れない。
 */
interface EkispertApi {
    @GET("v1/json/station")
    suspend fun station(
        @Query("key") key: String,
        @Query("name") name: String,
        @Query("type") type: String = "train",
        @Query("gcs") gcs: String = "wgs84",
    ): JsonObject

    /** 経路検索（フリープランは結果ページの URL だけが返る） */
    @GET("v1/json/search/course/light")
    suspend fun courseLight(
        @Query("key") key: String,
        @Query("from") from: String,
        @Query("to") to: String,
        /** yyyyMMdd */
        @Query("date") date: String,
        /** HHmm */
        @Query("time") time: String,
        @Query("searchType") searchType: String = "departure",
        @Query("via") via: String? = null,
    ): JsonObject

    @GET("v1/json/station/info")
    suspend fun stationInfo(
        @Query("key") key: String,
        @Query("code") code: String,
        @Query("type") type: String = "exit",
    ): JsonObject
}

/** 駅の出口 1 つ（名前と、案内板に書かれている方面・近くの施設） */
data class EkispertExit(val name: String, val landmarks: List<String>)

@Singleton
class EkispertExits @Inject constructor(private val api: EkispertApi) {
    private val key = BuildConfig.EKISPERT_KEY
    val available: Boolean get() = key.isNotBlank()

    /** 駅名 → 出口の一覧（同じ駅を何度も調べない） */
    private val cache = ConcurrentHashMap<String, List<EkispertExit>>()

    /** 降りる駅の出口のうち、案内に目的地の名前・町名が書かれているもの（なければ null） */
    suspend fun exitFor(stationName: String, stationPoint: GeoPoint, destination: Place): EkispertExit? {
        if (!available) return null
        val exits = exits(stationName, stationPoint)
        return ExitMatcher.best(exits, destination.name, destination.address)
    }

    /** 駅名（「市ケ谷 Ichigaya」など）と位置 → 駅すぱあとの駅コード（同じ名前の駅が各地にあるので近いもの） */
    private val codeCache = ConcurrentHashMap<String, Pair<String, String>>()
    private val noStation = ConcurrentHashMap.newKeySet<String>()

    private suspend fun stationCode(stationName: String, near: GeoPoint): String? = station(stationName, near)?.first

    /** 駅すぱあとの (駅コード, 駅名)。分からなければ null */
    private suspend fun station(stationName: String, near: GeoPoint): Pair<String, String>? {
        val name = ExitMatcher.stationQuery(stationName)
        codeCache[name]?.let { return it }
        if (name in noStation) return null
        val points = asList(api.station(key, name)["ResultSet"]?.obj()?.get("Point"))
        // 同じ名前の駅が各地にあるので、いちばん近いもの（2 km 以内）
        val code = points.mapNotNull { p ->
            val o = p.obj() ?: return@mapNotNull null
            val st = o["Station"]?.obj() ?: return@mapNotNull null
            val geo = o["GeoPoint"]?.obj()
            val lat = geo?.str("lati_d")?.toDoubleOrNull()
            val lon = geo?.str("longi_d")?.toDoubleOrNull()
            val d = if (lat != null && lon != null) GeoPoint(lat, lon).distanceTo(near) else Double.MAX_VALUE
            Triple(st.str("code"), st.str("Name"), d)
        }.filter { it.first != null && it.third < MAX_STATION_DISTANCE_M }.minByOrNull { it.third }
            ?.let { it.first!! to (it.second ?: name) }
        if (code != null) codeCache[name] = code else noStation += name
        return code
    }

    /**
     * 駅すぱあとのサイトで、このルートの乗る駅から降りる駅までを検索した結果ページの URL。
     * 最初の乗換駅を経由地にして、なるべく同じ経路になるようにする。分からなければ null
     */
    suspend fun fareSearchUrl(itinerary: com.beatwalk.app.data.nav.TransitItinerary): String? {
        if (!available) return null
        val rides = itinerary.rides.filter { !it.bus }.ifEmpty { return null }
        val from = station(rides.first().from.name, rides.first().from.point) ?: return null
        val to = station(rides.last().to.name, rides.last().to.point) ?: return null
        val all = itinerary.rides
        val via = all.indices.firstOrNull { all.isLineChange(it) && !all[it].bus }
            ?.let { i -> station(all[i].from.name, all[i].from.point) }
            ?.takeIf { it.first != from.first && it.first != to.first }
        // API（search/course/light）が返す URL は古い形で、今の「駅すぱあと for web」では「リダイレクト中」のまま進まない。
        // 今のサイトの検索結果ページと同じ形の URL を作る
        return ResultUrl.build(from, to, via, rides.first().startMs)
    }

    private fun List<com.beatwalk.app.data.nav.TransitRideLeg>.isLineChange(i: Int): Boolean =
        i > 0 && !this[i].interlined && this[i].lineName != this[i - 1].lineName

    private suspend fun exits(stationName: String, near: GeoPoint): List<EkispertExit> {
        val name = ExitMatcher.stationQuery(stationName)
        cache[name]?.let { return it }
        val code = stationCode(stationName, near) ?: return emptyList<EkispertExit>().also { cache[name] = it }
        val info = api.stationInfo(key, code)["ResultSet"]?.obj()?.get("Information")?.obj()
        val exits = asList(info?.get("Exit")).mapNotNull { e ->
            val o = e.obj() ?: return@mapNotNull null
            val n = o.str("Name") ?: return@mapNotNull null
            EkispertExit(n, o.str("Comment").orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() })
        }
        cache[name] = exits
        return exits
    }

    private fun asList(e: JsonElement?): List<JsonElement> = when (e) {
        null -> emptyList()
        is JsonArray -> e
        else -> listOf(e) // 1 件だけのときは配列でなく 1 つで返ってくる
    }

    private fun JsonElement.obj(): JsonObject? = this as? JsonObject
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.content

    private companion object {
        const val MAX_STATION_DISTANCE_M = 2_000.0
    }
}

/** 「駅すぱあと for web」の検索結果ページの URL（2026 年 12 月時点のサイトの形） */
object ResultUrl {
    fun build(from: Pair<String, String>, to: Pair<String, String>, via: Pair<String, String>?, departMs: Long): String {
        fun enc(v: String) = java.net.URLEncoder.encode(v, "UTF-8").replace("+", "%20")
        val params = listOf(
            "depCode" to from.first, "depName" to from.second,
            "viaCode" to (via?.first ?: ""), "viaName" to (via?.second ?: ""),
            "arrCode" to to.first, "arrName" to to.second,
            "dateTime" to (departMs / 1000).toString(),
            "searchType" to "departure", "sort" to "time", "ticketType" to "IC",
        )
        return "https://roote.ekispert.net/result?" + params.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
    }
}

/** 出口の案内（方面・施設）と目的地の名前・住所を照らし合わせる */
object ExitMatcher {
    /** 比べるための形: 全角→半角、空白なし、「ヶ」→「ケ」、小文字 */
    fun norm(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFKC)
        .replace(Regex("\\s+"), "")
        .replace('ヶ', 'ケ').replace('ヵ', 'カ').replace('ケ', 'ケ')
        .lowercase()

    /** 「市ケ谷 Ichigaya」「渋谷駅」→「市ケ谷」「渋谷」 */
    fun stationQuery(name: String): String =
        name.replace(Regex("\\s+[A-Za-z].*$"), "").removeSuffix("駅").trim()

    /**
     * 住所から町名を取り出す（例:「〒162-0843 東京都新宿区市谷田町二丁目…」→「市谷田町」）。
     * 都道府県・市区町村・番地は除く。
     */
    fun townNames(address: String?): List<String> {
        address ?: return emptyList()
        return address.split(Regex("[\\s,、，]+"))
            .map { Normalizer.normalize(it, Normalizer.Form.NFKC) }
            .map { t ->
                // 都道府県・市区町村を前から外す（「新宿区市谷田町」→「市谷田町」、「横浜市中区山下町」→「山下町」）
                var x = t.replaceFirst(Regex("^.*?[都道府県]"), "")
                x = x.replaceFirst(Regex("^.+?[市区郡]"), "")
                if (Regex("^.+?区").containsMatchIn(x) && t.contains("市")) x = x.replaceFirst(Regex("^.+?区"), "")
                x
            }
            .map { it.replace(Regex("[0-9一二三四五六七八九十]+丁目.*$"), "").replace(Regex("[0-9\\-〒]+.*$"), "") }
            .filter { it.length >= 2 && !Regex(".*[都道府県市区郡村]$").matches(it) && it != "日本" }
            .distinct()
    }

    /** 名前 → 10 点 + 一致した長さ、町名 → 3 点。何も一致しなければ null */
    fun best(exits: List<EkispertExit>, destName: String, address: String?): EkispertExit? {
        val name = norm(destName)
        val towns = townNames(address).map(::norm)
        return exits.map { e ->
            var score = 0
            for (l in e.landmarks.map(::norm)) {
                if (l.length >= 2 && name.length >= 2 && (name.contains(l) || l.contains(name))) {
                    score = maxOf(score, 10 + minOf(l.length, name.length))
                }
                if (towns.any { t -> l.contains(t) }) score = maxOf(score, 3)
            }
            e to score
        }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
    }

    /** 出口の番号（「５出口」→「5」、「Ａ１出口」→「A1」）。番号がなければ null */
    fun number(exitName: String): String? =
        Regex("^([A-Za-z]?\\d+[a-z]?)").find(Normalizer.normalize(exitName, Normalizer.Form.NFKC))?.groupValues?.get(1)?.uppercase()

    /** 表示する出口の名前: 「5 出口（法政大学市ヶ谷田町校舎）」 */
    fun label(e: EkispertExit, destName: String): String {
        val n = number(e.name)
        val base = if (n != null) "$n 出口" else Normalizer.normalize(e.name, Normalizer.Form.NFKC)
        val hit = e.landmarks.firstOrNull { l -> norm(destName).let { it.contains(norm(l)) || norm(l).contains(it) } }
            ?: e.landmarks.firstOrNull()
        return if (hit != null) "$base（${Normalizer.normalize(hit, Normalizer.Form.NFKC)}）" else base
    }

    /** 地図データ（OpenStreetMap）の出口のうち、同じ番号・名前のもの（位置を使うため） */
    fun sameAs(e: EkispertExit, osm: List<StationExit>): StationExit? {
        val n = number(e.name)
        return osm.firstOrNull { o ->
            if (n != null) number(o.label) == n else norm(o.label).startsWith(norm(e.name))
        }
    }
}
