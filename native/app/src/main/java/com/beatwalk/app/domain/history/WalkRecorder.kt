package com.beatwalk.app.domain.history

import com.beatwalk.app.data.calibration.CalibrationRepository
import com.beatwalk.app.data.local.WalkHistoryDao
import com.beatwalk.app.data.local.WalkMode
import com.beatwalk.app.data.local.WalkSessionEntity
import com.beatwalk.app.di.ApplicationScope
import com.beatwalk.app.domain.nav.PacePlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 歩いた記録をつける。BPM 連動・ナビの再生開始（[begin]）から終了（[end]）までを 1 回として保存する。
 * ナビ中は目的地・到着希望時刻・着いた時刻も残す（[setNavigation] / [markArrived]）。
 */
@Singleton
class WalkRecorder @Inject constructor(
    private val dao: WalkHistoryDao,
    private val calibration: CalibrationRepository,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val acc = SessionAccumulator()

    /** ナビの情報（ナビを始めたときに設定し、記録を保存したら消す） */
    private var mode = WalkMode.BPM
    private var destination: String? = null
    private var targetArrivalAt: Long? = null
    private var arrivedAt: Long? = null

    @Synchronized
    fun begin(nowMs: Long) = acc.begin(nowMs)

    /** 2 秒ごとの判定のたびに呼ぶ。歩いていなければ [bpm] は null */
    @Synchronized
    fun sample(elapsedMs: Long, bpm: Double?) = acc.sample(elapsedMs, bpm)

    @Synchronized
    fun trackPlayed() = acc.trackPlayed()

    @Synchronized
    fun setNavigation(mode: WalkMode, destination: String?, targetArrivalAt: Long?) {
        this.mode = mode
        this.destination = destination
        this.targetArrivalAt = targetArrivalAt
        arrivedAt = null
    }

    @Synchronized
    fun markArrived(nowMs: Long) {
        if (arrivedAt == null) arrivedAt = nowMs
    }

    /** ナビの情報を消す（ナビを終えたとき。記録の保存より後に呼ぶ） */
    @Synchronized
    fun clearNavigation() {
        mode = WalkMode.BPM
        destination = null
        targetArrivalAt = null
        arrivedAt = null
    }

    /** 記録を締めて保存する。ほとんど歩いていなければ保存しない */
    @Synchronized
    fun end(nowMs: Long, steps: Int) {
        val summary = acc.end(nowMs, steps)
        val m = mode
        val dest = destination
        val target = targetArrivalAt
        val arrived = arrivedAt
        mode = WalkMode.BPM
        destination = null
        targetArrivalAt = null
        arrivedAt = null
        summary ?: return
        scope.launch {
            val stride = runCatching { calibration.latestStride() }.getOrNull() ?: PacePlanner.DEFAULT_STRIDE_M
            dao.insert(
                WalkSessionEntity(
                    startedAt = summary.startedAt,
                    endedAt = nowMs,
                    walkingMs = summary.walkingMs,
                    steps = steps,
                    distanceM = steps * stride,
                    avgBpm = summary.avgBpm,
                    mode = m,
                    destination = dest,
                    targetArrivalAt = target,
                    arrivedAt = arrived,
                    tracksPlayed = summary.tracksPlayed,
                ),
            )
        }
    }
}

/** 1 回分の集計（端末の時計・センサーに依存しない部分。テストしやすいように分けている） */
class SessionAccumulator {
    data class Summary(val startedAt: Long, val walkingMs: Long, val avgBpm: Double?, val tracksPlayed: Int)

    private var startedAt: Long? = null
    private var lastSampleMs: Long? = null
    private var walkingMs = 0L
    private var bpmWeighted = 0.0
    private var tracks = 0

    fun begin(nowMs: Long) {
        startedAt = nowMs
        lastSampleMs = null
        walkingMs = 0
        bpmWeighted = 0.0
        tracks = 0
    }

    fun sample(elapsedMs: Long, bpm: Double?) {
        if (startedAt == null) return
        val last = lastSampleMs
        lastSampleMs = elapsedMs
        if (last == null || bpm == null) return
        // 判定の間隔は 2 秒。アプリが止まっていたなどで空いた分は数えない
        val dt = (elapsedMs - last).coerceIn(0, MAX_GAP_MS)
        walkingMs += dt
        bpmWeighted += bpm * dt
    }

    fun trackPlayed() {
        if (startedAt != null) tracks++
    }

    /** ほとんど歩いていなければ null */
    fun end(nowMs: Long, steps: Int): Summary? {
        val start = startedAt ?: return null
        startedAt = null
        if (steps < MIN_STEPS && walkingMs < MIN_WALKING_MS) return null
        if (nowMs <= start) return null
        val avg = if (walkingMs > 0) bpmWeighted / walkingMs else null
        return Summary(start, walkingMs, avg, tracks)
    }

    companion object {
        const val MAX_GAP_MS = 5_000L
        /** これより少ない歩数・短い時間の記録は残さない（再生を試しただけ） */
        const val MIN_STEPS = 30
        const val MIN_WALKING_MS = 60_000L
    }
}
