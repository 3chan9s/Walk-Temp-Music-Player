package com.beatwalk.app.domain.nav

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.beatwalk.app.data.calibration.BriskTempoRepository
import com.beatwalk.app.data.calibration.CalibrationRepository
import com.beatwalk.app.domain.CadenceEstimator
import com.beatwalk.app.data.calibration.GpsAccuracyMonitor
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.RouteRepository
import com.beatwalk.app.data.nav.StationExit
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitRideLeg
import com.beatwalk.app.data.nav.TransitWalkLeg
import com.beatwalk.app.data.nav.WalkingRoute
import com.beatwalk.app.data.sensor.SensorRepository
import com.beatwalk.app.di.ApplicationScope
import com.beatwalk.app.domain.WalkSessionEngine
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

data class NavState(
    val active: Boolean = false,
    /** その人の早歩きのテンポ。必要 BPM がこれを超えると「徒歩での到着は困難」 */
    val briskBpm: Int = CadenceEstimator.MAX_BPM,
    val destination: Place? = null,
    val route: WalkingRoute? = null,
    /** 到着希望時刻（epoch ms） */
    val arrivalAtMs: Long = 0,
    val strideM: Double = PacePlanner.DEFAULT_STRIDE_M,
    val myLocation: GeoPoint? = null,
    val progress: RouteProgress? = null,
    /** 直近（1 分ごと）に計算した必要ペース */
    val plan: PacePlan? = null,
    /** 今の歩く速さ（m/分） */
    val currentSpeedMpm: Double? = null,
    val paceLevel: PaceLevel? = null,
    /** 今のペースで歩き続けた場合の到着予想時刻（epoch ms） */
    val etaAtMs: Long? = null,
    /** ペース不足の警告を表示中か */
    val paceWarning: Boolean = false,
    /** GPS が 10 秒以上更新されていない（ナビを一時停止中） */
    val gpsLost: Boolean = false,
    val rerouting: Boolean = false,
    /** 目的地 300 m 以内の到着予告済み（音楽はフェードアウト） */
    val arrivalNoticed: Boolean = false,
    val arrived: Boolean = false,
    val message: String? = null,
    /** このナビで歩幅を学習して更新した結果（到着画面に表示） */
    val strideUpdate: StrideUpdate? = null,
    /** 電車を使うナビのルート（徒歩だけのナビなら null） */
    val trip: TransitTrip? = null,
    val phase: TripPhase = TripPhase.WALK,
)

/** ナビの段階 */
enum class TripPhase {
    /** 徒歩だけのナビ */
    WALK,
    /** 電車ナビ: 乗る駅まで歩く（発車時刻に間に合うテンポ） */
    WALK_TO_STATION,
    /** 電車ナビ: 乗車中（テンポ連動なし。音楽はそのまま流す） */
    RIDING,
    /** 電車ナビ: 降りた駅から目的地まで歩く（到着希望時刻に間に合うテンポ） */
    WALK_TO_DESTINATION,
}

/**
 * 電車を使うナビ
 * @param arrivalAtMs 目的地の到着希望時刻（epoch ms）
 * @param exit 目的地に近い出口（分からなければ null）
 */
data class TransitTrip(
    val itinerary: TransitItinerary,
    val destination: Place,
    val arrivalAtMs: Long,
    val exit: StationExit?,
    /** 運賃（分からなければ null） */
    val fare: com.beatwalk.app.data.nav.ItineraryFare? = null,
    /** 乗る路線の運行情報（遅れなど） */
    val alerts: List<com.beatwalk.app.data.nav.LineAlert> = emptyList(),
) {
    val firstRide: TransitRideLeg get() = itinerary.rides.first()
    val lastRide: TransitRideLeg get() = itinerary.rides.last()

    /** 最初の電車の発車時刻より少し前（改札・ホームまでの時間）を、駅まで歩く区間の到着目標にする */
    val boardByMs: Long get() = firstRide.startMs - BOARDING_MARGIN_MS

    companion object {
        const val BOARDING_MARGIN_MS = 2 * 60_000L
    }
}

/** 駅名に「駅」を付ける（すでに付いていればそのまま） */
fun stationName(name: String): String = if (name.endsWith("駅")) name else name + "駅"

/** 乗り降りする場所の名前: 電車なら「○○駅」、バスなら「○○（バス停）」 */
fun stopName(name: String, bus: Boolean): String = if (bus) "$name（バス停）" else stationName(name)

/** ナビで歩いて歩幅を更新した結果（m） */
data class StrideUpdate(val before: Double?, val after: Double, val measured: Double, val distanceM: Double)

/**
 * ナビゲーション連動モードの中核。仕様書 §4.2（F-03）
 *
 * - GPS で現在地を追い、ルート上の進み具合・残り距離・到着予想を更新
 * - 1 分ごとに必要 BPM（残りの道のり ÷ 残り時間 ÷ 歩幅）を再計算し、[WalkSessionEngine] の選曲テンポにする
 * - ペース不足が続いたらバイブレーション（200ms × 2 回）＋警告
 * - ルートから外れたら現在地から引き直す
 * - 目的地 300 m 以内で到着を予告し、音楽をフェードアウト
 * - GPS が 10 秒更新されなければ警告し、計算を一時停止
 * - 歩いた区間から歩幅を学習し、到着・終了時にキャリブレーションの歩幅を少しずつ修正（[StrideLearner]）
 */
@Singleton
class NavigationEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val gps: GpsAccuracyMonitor,
    private val routes: RouteRepository,
    private val walk: WalkSessionEngine,
    private val sensors: SensorRepository,
    private val calibration: CalibrationRepository,
    private val briskTempo: BriskTempoRepository,
    @ApplicationScope private val scope: CoroutineScope,
    private val recorder: com.beatwalk.app.domain.history.WalkRecorder,
) {
    private val _state = MutableStateFlow(NavState())
    val state: StateFlow<NavState> = _state.asStateFlow()

    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }

    private var locationJob: Job? = null
    private var tickJob: Job? = null
    private var stepJob: Job? = null
    private var learner: StrideLearner? = null
    private var tracker: RouteTracker? = null
    private var lastAlongM = 0.0
    private var lastFixAtMs = 0L
    private var lastPlanAtMs = 0L
    private var speedEwmaMpm: Double? = null
    private val shortage = PaceShortageDetector()
    private val offRoute = OffRouteDetector()
    private var warningUntilMs = 0L
    /** 降りる駅の近くで止まっている位置が続いた回数 */
    private var alightFixes = 0

    /**
     * ナビを開始する。呼び出し側はこの後、再生（[WalkSessionEngine.start]）を始める
     * @param calibratedStride キャリブレーション済みの歩幅（学習の外れ値判定に使う。未計測なら null）
     */
    fun start(destination: Place, route: WalkingRoute, arrivalAtMs: Long, strideM: Double, calibratedStride: Double? = null) {
        _state.value = NavState(
            active = true,
            destination = destination,
            route = route,
            arrivalAtMs = arrivalAtMs,
            strideM = strideM,
        )
        recorder.setNavigation(com.beatwalk.app.data.local.WalkMode.NAV, destination.name, arrivalAtMs)
        startSession(calibratedStride)
        beginWalk(route)
    }

    /**
     * 電車を使うナビを開始する。
     * 乗る駅までは発車時刻に間に合うテンポ、乗車中はテンポ連動なし、降りた駅からは到着希望時刻に間に合うテンポで選曲する。
     */
    fun startTransit(trip: TransitTrip, strideM: Double, calibratedStride: Double? = null) {
        recorder.setNavigation(com.beatwalk.app.data.local.WalkMode.TRANSIT, trip.destination.name, trip.arrivalAtMs)
        val walk = trip.itinerary.walkBefore
        val station = Place(stopName(trip.firstRide.from.name, trip.firstRide.bus), trip.firstRide.lineName, trip.firstRide.from.point)
        _state.value = NavState(
            active = true,
            destination = station,
            route = walk?.toWalkingRoute(),
            arrivalAtMs = trip.boardByMs,
            strideM = strideM,
            trip = trip,
            phase = TripPhase.WALK_TO_STATION,
        )
        startSession(calibratedStride)
        val route = _state.value.route
        if (route == null) enterRiding() else beginWalk(route)
    }

    /** 乗る駅に着いた（自動で判定できないときの「駅に着いた」ボタン） */
    fun boardedManually() {
        if (_state.value.phase == TripPhase.WALK_TO_STATION) enterRiding()
    }

    /** 降りる駅で電車を降りた（自動で判定できないときの「電車を降りた」ボタン） */
    fun alightedManually() {
        val s = _state.value
        if (s.phase == TripPhase.RIDING) enterFinalWalk(s.myLocation ?: s.trip?.lastRide?.to?.point ?: return)
    }

    /** 位置・時刻の監視と歩数の計測を始める（ナビ全体で 1 回） */
    private fun startSession(calibratedStride: Double?) {
        stopJobs()
        learner = StrideLearner(calibratedStride)
        alightFixes = 0
        // 早歩きのテンポを読み込んだら、必要 BPM の判定をやり直す
        scope.launch {
            val brisk = briskTempo.briskBpm().first
            _state.update { it.copy(briskBpm = brisk) }
            val s = _state.value
            if (s.active && s.phase != TripPhase.RIDING) s.route?.let { recomputePlan(s.progress?.remainingM ?: it.distanceM) }
        }
        locationJob = scope.launch {
            gps.approximateLocations().catch { }.collect { onLocation(it) }
        }
        tickJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                onTick()
            }
        }
        // 歩幅の学習用に、音楽の再生とは別に歩数を数える（到着前に音楽を止めても数え続ける）
        stepJob = scope.launch {
            sensors.steps().catch { }.collect { t -> learner?.onStep(t) }
        }
    }

    /** 徒歩区間を始める（ルートの追跡をやり直し、最初の必要 BPM で選曲する） */
    private fun beginWalk(route: WalkingRoute) {
        tracker = RouteTracker(route.points)
        lastAlongM = 0.0
        lastFixAtMs = SystemClock.elapsedRealtime()
        speedEwmaMpm = null
        offRoute.reset()
        recomputePlan(route.distanceM)
    }

    /** 乗車中にする。音楽は止めず、今のテンポのまま流す（電車の中ではテンポを合わせない） */
    private fun enterRiding() {
        val trip = _state.value.trip ?: return
        tracker = null
        learner?.breakSegment()
        alightFixes = 0
        // 選曲テンポは今のまま（なければふつうのテンポ）にしておく。テンポ指定を外すと、立ち止まったときに音楽が止まるため
        walk.setTargetBpm(walk.state.value.targetBpm ?: RIDING_DEFAULT_BPM)
        val first = trip.firstRide
        _state.update {
            it.copy(
                phase = TripPhase.RIDING,
                destination = Place(stopName(trip.lastRide.to.name, trip.lastRide.bus), trip.lastRide.lineName, trip.lastRide.to.point),
                route = WalkingRoute(trip.itinerary.rides.flatMap { r -> r.points }, 0.0, 0.0),
                progress = null,
                plan = null,
                paceLevel = null,
                paceWarning = false,
                etaAtMs = null,
                gpsLost = false,
                message = "${first.lineName}" + (first.headsign?.let { h -> "（$h）" } ?: "") + " に乗ってください",
            )
        }
    }

    /** 降りた駅から目的地まで歩く区間にする（[from] から徒歩ルートを引き直す） */
    private fun enterFinalWalk(from: GeoPoint) {
        val trip = _state.value.trip ?: return
        tracker = null
        learner?.breakSegment()
        val fallback = trip.itinerary.walkAfter?.toWalkingRoute()
        _state.update {
            it.copy(
                phase = TripPhase.WALK_TO_DESTINATION,
                destination = trip.destination,
                route = fallback,
                arrivalAtMs = trip.arrivalAtMs,
                rerouting = true,
                message = trip.exit?.let { e -> "${e.label}から出てください" } ?: "目的地まで歩きます",
            )
        }
        scope.launch {
            val route = try {
                routes.walkingRoute(from, trip.destination.point)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fallback
            }
            _state.update { it.copy(rerouting = false, route = route) }
            if (route == null) {
                _state.update { it.copy(message = "徒歩ルートを取得できませんでした（通信を確認してください）") }
            } else if (_state.value.active && _state.value.phase == TripPhase.WALK_TO_DESTINATION) {
                beginWalk(route)
            }
        }
    }

    /** 乗車中の位置: 降りる駅の近くで止まったら（電車を降りたとみなし）目的地までの徒歩にする */
    private fun onRidingLocation(fix: Location, point: GeoPoint) {
        val trip = _state.value.trip ?: return
        _state.update { it.copy(myLocation = point) }
        // バス停は間隔が短いので、手前の停留所で降りたと間違えないよう近くまで来てから判定する
        val radius = if (trip.lastRide.bus) BUS_ALIGHT_RADIUS_M else ALIGHT_RADIUS_M
        val near = point.distanceTo(trip.lastRide.to.point) <= radius
        val slow = fix.hasSpeed() && fix.speed < ALIGHT_MAX_SPEED_MPS
        alightFixes = if (near && slow) alightFixes + 1 else 0
        if (alightFixes >= ALIGHT_FIXES) enterFinalWalk(point)
    }

    private fun TransitWalkLeg.toWalkingRoute(): WalkingRoute? =
        if (points.size < 2) null else WalkingRoute(points, distanceM, (endMs - startMs) / 1000.0)

    /** ナビを終了する（音楽も止める） */
    fun stop() {
        if (!_state.value.active) return
        stopJobs()
        finishLearning()
        walk.setTargetBpm(null)
        walk.stop()
        recorder.clearNavigation()
        _state.update { it.copy(active = false) }
    }

    private fun stopJobs() {
        locationJob?.cancel()
        tickJob?.cancel()
        stepJob?.cancel()
        locationJob = null
        tickJob = null
        stepJob = null
    }

    /** 学習した歩幅でキャリブレーションの歩幅を修正する（十分な距離を歩いたときだけ） */
    private fun finishLearning() {
        val result = learner?.result()
        learner = null
        if (result == null) return
        scope.launch {
            val updated = runCatching { calibration.learnFromNavigation(result) }.getOrNull() ?: return@launch
            _state.update {
                it.copy(strideUpdate = StrideUpdate(updated.first, updated.second, result.stride, result.distanceM))
            }
        }
    }

    private fun onLocation(fix: Location) {
        val s = _state.value
        if (!s.active || s.arrived) return
        val now = SystemClock.elapsedRealtime()
        lastFixAtMs = now
        val point = GeoPoint(fix.latitude, fix.longitude)
        if (s.phase == TripPhase.RIDING) {
            onRidingLocation(fix, point)
            return
        }
        val currentTracker = tracker ?: run {
            // 降りた駅からの徒歩ルートを検索中
            _state.update { it.copy(myLocation = point) }
            return
        }
        val progress = currentTracker.progress(point, minAlongM = lastAlongM)
        lastAlongM = progress.alongM
        learner?.onFix(
            timeMs = fix.elapsedRealtimeNanos / 1_000_000,
            alongM = progress.alongM,
            offRouteM = progress.offRouteM,
            accuracyM = if (fix.hasAccuracy()) fix.accuracy else null,
            isGps = fix.provider == LocationManager.GPS_PROVIDER,
        )

        // 今の速さ: GPS の速度（ドップラー）を平滑化。取れないときは歩くテンポ × 歩幅
        if (fix.provider == LocationManager.GPS_PROVIDER && fix.hasSpeed()) {
            val v = fix.speed * 60.0
            speedEwmaMpm = speedEwmaMpm?.let { it + SPEED_ALPHA * (v - it) } ?: v
        } else {
            walk.state.value.cadence?.let { speedEwmaMpm = it * s.strideM }
        }
        val speed = speedEwmaMpm
        val plan = s.plan
        val level = if (speed != null && plan != null && plan.advice == PaceAdvice.OK) {
            PacePlanner.paceLevel(speed, plan.requiredSpeedMpm)
        } else null
        val eta = PacePlanner.etaSeconds(progress.remainingM, speed)?.let { System.currentTimeMillis() + (it * 1000).toLong() }

        if (level != null && shortage.update(now, level)) {
            vibrateWarning()
            warningUntilMs = now + WARNING_SHOW_MS
        }
        _state.update {
            it.copy(
                myLocation = point,
                progress = progress,
                currentSpeedMpm = speed,
                paceLevel = level,
                etaAtMs = eta,
                gpsLost = false,
                paceWarning = now < warningUntilMs,
            )
        }

        // 電車ナビで乗る駅に着いたら乗車中にする（音楽は止めない）
        if (s.phase == TripPhase.WALK_TO_STATION) {
            val station = s.destination?.point
            if (progress.remainingM <= STATION_ARRIVED_M || (station != null && point.distanceTo(station) <= STATION_ARRIVED_M)) {
                enterRiding()
                vibrateOnce()
                return
            }
        }
        // 目的地 300 m 以内: 到着予告＋フェードアウト（ルートが 300 m より長い場合）
        val total = currentTracker.totalM
        if (s.phase != TripPhase.WALK_TO_STATION && !s.arrivalNoticed && total > ARRIVAL_NOTICE_M && progress.remainingM <= ARRIVAL_NOTICE_M) {
            _state.update { it.copy(arrivalNoticed = true, message = "まもなく目的地です（残り ${progress.remainingM.roundToInt()} m）") }
            vibrateOnce()
            scope.launch { fadeOutAndStopMusic() }
        }
        // 到着
        val destinationPoint = s.destination?.point
        if (progress.remainingM <= ARRIVED_M || (destinationPoint != null && point.distanceTo(destinationPoint) <= ARRIVED_M)) {
            _state.update { it.copy(arrived = true, message = "目的地に到着しました") }
            recorder.markArrived(System.currentTimeMillis())
            walk.setTargetBpm(null)
            if (!s.arrivalNoticed) scope.launch { fadeOutAndStopMusic() }
            stopJobs()
            finishLearning()
            return
        }
        // ルートから外れたら引き直す
        if (!s.rerouting && offRoute.update(now, progress.offRouteM)) reroute(point)
    }

    private fun onTick() {
        val s = _state.value
        if (!s.active || s.arrived) return
        // 乗車中はテンポを合わせない（地下では GPS が途切れるのも普通なので警告しない）
        if (s.phase == TripPhase.RIDING) return
        val now = SystemClock.elapsedRealtime()
        val lost = now - lastFixAtMs > GPS_LOST_MS
        if (lost) learner?.breakSegment()
        if (lost != s.gpsLost) _state.update { it.copy(gpsLost = lost) }
        if (s.paceWarning && now >= warningUntilMs) _state.update { it.copy(paceWarning = false) }
        // GPS が途切れている間は計算を止める（仕様書 §9）
        if (!lost && now - lastPlanAtMs >= PLAN_INTERVAL_MS) {
            recomputePlan(s.progress?.remainingM ?: s.route?.distanceM ?: return)
        }
    }

    /** 必要 BPM を計算し、選曲テンポにする（仕様書 §4.2.3: 1 分ごとに再計算・再選曲） */
    private fun recomputePlan(remainingM: Double) {
        lastPlanAtMs = SystemClock.elapsedRealtime()
        val s = _state.value
        val remainingSec = (s.arrivalAtMs - System.currentTimeMillis()) / 1000.0
        val plan = PacePlanner.plan(remainingM, remainingSec, s.strideM, s.briskBpm.toDouble())
        _state.update { it.copy(plan = plan) }
        if (!s.arrivalNoticed) walk.setTargetBpm(plan.playbackBpm)
    }

    private fun reroute(from: GeoPoint) {
        val dest = _state.value.destination ?: return
        _state.update { it.copy(rerouting = true, message = "ルートを外れました。引き直しています…") }
        scope.launch {
            try {
                val route = routes.walkingRoute(from, dest.point)
                tracker = RouteTracker(route.points)
                lastAlongM = 0.0
                learner?.breakSegment() // 新しいルートは距離の数え方が変わる
                offRoute.reset()
                _state.update { it.copy(route = route, message = "ルートを引き直しました") }
                recomputePlan(route.distanceM)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                offRoute.reset()
                _state.update { it.copy(message = "ルートを引き直せませんでした（通信を確認してください）") }
            } finally {
                _state.update { it.copy(rerouting = false) }
            }
        }
    }

    /** 音量を少しずつ下げてから一時停止し、音量を元に戻す（仕様書 §4.2.3: 再生フェードアウト） */
    private suspend fun fadeOutAndStopMusic() {
        val audio = context.getSystemService(AudioManager::class.java) ?: run {
            walk.stop()
            return
        }
        val original = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        withContext(Dispatchers.Main) {
            for (v in original downTo 0) {
                runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0) }
                delay(FADE_MS / (original + 1).coerceAtLeast(1))
            }
            walk.setTargetBpm(null)
            walk.stop()
            delay(800)
            runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, original, 0) }
        }
    }

    /** ペース不足の警告: 200ms × 2 回 */
    private fun vibrateWarning() {
        vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 200, 150, 200), -1))
    }

    private fun vibrateOnce() {
        vibrator?.vibrate(VibrationEffect.createOneShot(400, VibrationEffect.DEFAULT_AMPLITUDE))
    }

    fun clearMessage() = _state.update { it.copy(message = null) }

    private companion object {
        const val TICK_MS = 1_000L
        const val PLAN_INTERVAL_MS = 60_000L
        const val GPS_LOST_MS = 10_000L
        const val WARNING_SHOW_MS = 8_000L
        const val ARRIVAL_NOTICE_M = 300.0
        const val ARRIVED_M = 30.0
        /** 乗る駅に着いたとみなす距離（駅の位置はホームの中心なので少し広め） */
        const val STATION_ARRIVED_M = 60.0
        /** 降りる駅の近くとみなす距離 */
        const val ALIGHT_RADIUS_M = 250.0
        const val BUS_ALIGHT_RADIUS_M = 80.0
        /** これより遅ければ電車は止まっている（約 14 km/h） */
        const val ALIGHT_MAX_SPEED_MPS = 4f
        /** 降りる駅の近くで止まった位置がこの回数続いたら降りたとみなす */
        const val ALIGHT_FIXES = 3
        /** 乗車中の選曲テンポ（駅まで歩かずに乗車から始めたとき） */
        const val RIDING_DEFAULT_BPM = 110.0
        const val FADE_MS = 8_000L
        const val SPEED_ALPHA = 0.3
    }
}
