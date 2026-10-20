package com.beatwalk.app.domain

import kotlin.math.abs
import kotlin.random.Random

/** 選曲候補。BPM が登録済みで再生可能な曲のみ */
data class TrackCandidate(
    val id: String,
    val uri: String,
    val bpm: Float,
    /** ユーザーが優先指定したプレイリストに含まれるか */
    val preferred: Boolean,
)

data class TrackSelection(
    val track: TrackCandidate,
    val targetBpm: Double,
    /** ±[TrackSelector.SEARCH_RANGE] BPM 以内の曲が見つかったか */
    val inRange: Boolean,
)

/**
 * 検出 BPM に最も近い曲を選ぶ。仕様書 §4.1.2
 *
 * - 検索レンジは検出 BPM ±5
 * - 優先プレイリストの曲を先に検索
 * - 直近 10 曲は除外（候補が尽きた場合のみ許可）
 * - レンジ内に曲がなければ最も近い曲で代替
 */
class TrackSelector(private val random: Random = Random.Default) {

    fun select(
        detectedBpm: Double,
        candidates: List<TrackCandidate>,
        recentTrackIds: List<String>,
        shuffle: Boolean = false,
    ): TrackSelection? {
        if (candidates.isEmpty()) return null
        val target = CadenceEstimator.clampToRange(detectedBpm)
        val recent = recentTrackIds.take(HISTORY_SIZE).toSet()
        val pool = candidates.filterNot { it.id in recent }.ifEmpty { candidates }

        val inRange = pool.filter { abs(it.bpm - target) <= SEARCH_RANGE }
        val preferredInRange = inRange.filter { it.preferred }
        val chosenPool = preferredInRange.ifEmpty { inRange }

        if (chosenPool.isEmpty()) {
            val closest = pool.minBy { abs(it.bpm - target) }
            return TrackSelection(closest, target, inRange = false)
        }
        val pick = if (shuffle) chosenPool.random(random) else chosenPool.minBy { abs(it.bpm - target) }
        return TrackSelection(pick, target, inRange = true)
    }

    companion object {
        const val SEARCH_RANGE = 5.0
        const val REQUEUE_THRESHOLD = 7.0
        const val HISTORY_SIZE = 10

        /** BPM 変化が ±7 以上のときだけ次曲をキューイングする */
        fun shouldRequeue(selectionBpm: Double?, currentBpm: Double): Boolean =
            selectionBpm == null || abs(currentBpm - selectionBpm) >= REQUEUE_THRESHOLD
    }
}
