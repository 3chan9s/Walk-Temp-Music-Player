package com.beatwalk.app.data.nav.osm

import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.domain.nav.GeoPoint
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import retrofit2.http.GET
import retrofit2.http.Query
import java.text.Normalizer
import javax.inject.Inject

/**
 * Wikidata（ウィキペディアの元になっている自由なデータベース）の検索。
 * 地図データの検索（Nominatim）は名前を完全な単語でしか探せず、「法政大学」で「法政大学 市ヶ谷キャンパス」が出ない。
 * Wikidata は名前の前方一致で探せるので、大学・観光地など有名な場所を補う。送るのは検索語だけ（現在地は送らない）。
 */
interface WikidataApi {
    @GET("w/api.php")
    suspend fun search(
        @Query("search") query: String,
        @Query("action") action: String = "wbsearchentities",
        @Query("language") language: String = "ja",
        @Query("uselang") uselang: String = "ja",
        @Query("type") type: String = "item",
        @Query("limit") limit: Int = 10,
        @Query("format") format: String = "json",
    ): JsonObject

    @GET("w/api.php")
    suspend fun entities(
        /** 「Q1|Q2|…」 */
        @Query("ids") ids: String,
        @Query("action") action: String = "wbgetentities",
        @Query("props") props: String = "claims",
        @Query("format") format: String = "json",
    ): JsonObject
}

class WikidataPlaces @Inject constructor(private val api: WikidataApi) {

    /** 名前に検索語を含み、位置（座標）の登録がある項目だけを場所として返す */
    suspend fun search(query: String): List<Place> {
        val hits = api.search(query)["search"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
        val q = compact(query)
        val candidates = hits.mapNotNull { h ->
            val id = h.string("id") ?: return@mapNotNull null
            val label = h.string("label") ?: return@mapNotNull null
            if (!compact(label).contains(q)) return@mapNotNull null
            Triple(id, label, h.string("description"))
        }
        if (candidates.isEmpty()) return emptyList()
        val entities = api.entities(candidates.joinToString("|") { it.first })["entities"] as? JsonObject ?: return emptyList()
        return candidates.mapNotNull { (id, label, description) ->
            val point = coordinate(entities[id] as? JsonObject) ?: return@mapNotNull null
            Place(label, description, point)
        }
    }

    /** 座標（P625）の最初の値 */
    private fun coordinate(entity: JsonObject?): GeoPoint? = runCatching {
        val snak = entity!!["claims"]!!.jsonObject["P625"]!!.jsonArray[0].jsonObject["mainsnak"]!!.jsonObject
        val value = snak["datavalue"]!!.jsonObject["value"]!!.jsonObject
        val lat = (value["latitude"] as JsonPrimitive).doubleOrNull!!
        val lon = (value["longitude"] as JsonPrimitive).doubleOrNull!!
        GeoPoint(lat, lon)
    }.getOrNull()

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun compact(s: String) = Normalizer.normalize(s, Normalizer.Form.NFKC).replace(Regex("\\s+"), "").lowercase()
}
