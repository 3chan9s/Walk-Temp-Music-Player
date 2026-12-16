package com.beatwalk.app.data.nav.odpt

import com.beatwalk.app.BuildConfig
import com.beatwalk.app.data.nav.LineAlert
import com.beatwalk.app.data.nav.TrainInfoRepository
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitRideLeg
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 運行情報（ODPT の odpt:TrainInformation）。遅れ・運転見合わせなど、ふだんと違うときだけ知らせる。
 * 2026 年 12 月時点で提供しているのは東京メトロ・都営・横浜市営地下鉄・つくばエクスプレス・りんかい線・多摩モノレール。
 */
@Singleton
class OdptTrainInfoRepository @Inject constructor(private val api: OdptApi) : TrainInfoRepository {
    private val key: String = BuildConfig.ODPT_CONSUMER_KEY
    override val available: Boolean get() = key.isNotBlank()

    private val mutex = Mutex()
    /** 路線 ID → 運行情報の文。[CACHE_MS] ごとに取り直す */
    private var info: Map<String, String> = emptyMap()
    private var infoAtMs = 0L
    /** 事業者 → （路線 ID → 路線名） */
    private val railwayTitles = HashMap<String, Map<String, String>>()

    override suspend fun alerts(itinerary: TransitItinerary): List<LineAlert> {
        if (!available) return emptyList()
        val all = currentInfo()
        if (all.isEmpty()) return emptyList()
        val out = ArrayList<LineAlert>()
        val seen = HashSet<String>()
        for ((i, ride) in itinerary.rides.withIndex()) {
            val railway = railwayOf(ride) ?: continue
            if (!seen.add(railway)) continue
            val text = all[railway] ?: continue
            if (isNormal(text)) continue
            out += LineAlert(i, ride.lineName, text)
        }
        return out
    }

    private suspend fun currentInfo(): Map<String, String> = mutex.withLock {
        val now = System.currentTimeMillis()
        if (now - infoAtMs < CACHE_MS) return info
        info = api.trainInformation(mapOf(KEY_PARAM to key)).mapNotNull { row ->
            val railway = row.string("odpt:railway") ?: return@mapNotNull null
            val text = (row["odpt:trainInformationText"] as? JsonObject)?.string("ja") ?: return@mapNotNull null
            railway to text.trim()
        }.toMap()
        infoAtMs = now
        info
    }

    /** 乗る電車の路線の ODPT の路線 ID（例: odpt.Railway:TokyoMetro.Hanzomon）。分からなければ null */
    private suspend fun railwayOf(ride: TransitRideLeg): String? {
        if (ride.bus) return null
        // 首都圏の鉄道の時刻表データは ODPT の駅 ID（会社.路線.駅）をそのまま使っている
        ride.from.stopId?.substringAfter(TOKYO_RAIL_PREFIX, "")?.takeIf { it.count { c -> c == '.' } >= 2 }?.let {
            return "odpt.Railway:" + it.substringBeforeLast('.')
        }
        val op = OdptFareRepository.operatorOf(ride) ?: return null
        val titles = railwayTitles[op] ?: runCatching {
            api.railway(mapOf("odpt:operator" to "odpt.Operator:$op", KEY_PARAM to key)).mapNotNull { r ->
                val id = r.string("owl:sameAs") ?: return@mapNotNull null
                val title = r.string("dc:title") ?: return@mapNotNull null
                id to title
            }.toMap()
        }.getOrElse { if (it is kotlinx.coroutines.CancellationException) throw it else emptyMap() }
            .also { railwayTitles[op] = it }
        return matchRailway(ride.lineName, titles)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        private const val KEY_PARAM = "acl:consumerKey"
        private const val TOKYO_RAIL_PREFIX = "jp-tokyo-rail_"
        /** 運行情報を取り直す間隔（ODPT は 5 分ごとに更新） */
        const val CACHE_MS = 2 * 60_000L

        private val NORMAL = Regex("平常|遅延はありません|遅れはありません|運行を終了|運転を終了|情報提供時間")

        /** 「平常運転」「15 分以上の遅延はありません」「運行終了」など、知らせなくてよい情報か */
        fun isNormal(text: String): Boolean = NORMAL.containsMatchIn(text)

        /**
         * 路線名（例: 東京メトロ半蔵門線、都営新宿線、都電荒川線）を、その会社の路線一覧から探す。
         * 「丸ノ内線」と「丸ノ内線支線」のように両方含まれるときは長い（詳しい）ほう。括弧の中の別名でも探す。
         */
        fun matchRailway(lineName: String, titles: Map<String, String>): String? {
            val name = java.text.Normalizer.normalize(lineName, java.text.Normalizer.Form.NFKC)
            return titles.entries
                .flatMap { (id, title) ->
                    java.text.Normalizer.normalize(title, java.text.Normalizer.Form.NFKC)
                        .split('(', ')').map { it.trim() }.filter { it.length >= 2 }.map { id to it }
                }
                .filter { (_, t) -> name.contains(t) }
                .maxByOrNull { (_, t) -> t.length }?.first
        }
    }
}
