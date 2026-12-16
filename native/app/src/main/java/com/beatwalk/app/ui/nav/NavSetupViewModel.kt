package com.beatwalk.app.ui.nav

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.calibration.CalibrationRepository
import com.beatwalk.app.data.calibration.GpsAccuracyMonitor
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.PlaceSearchRepository
import com.beatwalk.app.data.nav.RouteNotFoundException
import com.beatwalk.app.data.nav.RouteRepository
import com.beatwalk.app.data.nav.StationExit
import com.beatwalk.app.data.nav.StationExitRepository
import com.beatwalk.app.data.nav.TransitItinerary
import com.beatwalk.app.data.nav.TransitRouteRepository
import com.beatwalk.app.domain.nav.TransitTrip
import com.beatwalk.app.data.nav.WalkingRoute
import com.beatwalk.app.domain.nav.GeoPoint
import com.beatwalk.app.domain.nav.NavigationEngine
import com.beatwalk.app.domain.nav.PaceAdvice
import com.beatwalk.app.service.StepDetectionService
import dagger.hilt.android.qualifiers.ApplicationContext
import com.beatwalk.app.domain.nav.PacePlan
import com.beatwalk.app.domain.nav.PacePlanner
import com.beatwalk.app.ui.common.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject

/** 歩幅の出どころ（画面の説明用） */
enum class StrideSource { CALIBRATION, HEIGHT, DEFAULT }

data class NavSetupUiState(
    val myLocation: GeoPoint? = null,
    val gpsAccuracy: Float? = null,
    /** GPS の速さ（m/s）・進む向き（度）。電車に乗っているかの判定に使う */
    val mySpeedMps: Float? = null,
    val myBearing: Float? = null,
    /** 今乗っている電車（乗っていなければ null）。そのときは次の駅からのルートを出す */
    val onTrain: com.beatwalk.app.data.nav.CurrentTrip? = null,
    val query: String = "",
    val searching: Boolean = false,
    val results: List<Place> = emptyList(),
    /** 入力した言葉では見つからず、言い換えた言葉で見つけた（その言葉） */
    val relaxedQuery: String? = null,
    /** どうしても見つからなかった言葉（「見つかりませんでした」を出す） */
    val notFoundQuery: String? = null,
    val destination: Place? = null,
    val route: WalkingRoute? = null,
    val routing: Boolean = false,
    /** 到着希望時刻（epoch ms） */
    val arrivalAtMs: Long? = null,
    val strideM: Double = PacePlanner.DEFAULT_STRIDE_M,
    val strideSource: StrideSource = StrideSource.DEFAULT,
    val plan: PacePlan? = null,
    /** 到着までの残り時間（秒） */
    val remainingSec: Double? = null,
    val error: String? = null,
    /** 目的地を決定し、行き方（徒歩・電車）を選ぶ段階か */
    val confirmed: Boolean = false,
    /** true: 電車を使う / false: 徒歩だけ */
    val transit: Boolean = false,
    /** 電車に加えてバスも使う */
    val withBus: Boolean = false,
    /** 候補ごとの運賃（候補の番号 → 運賃） */
    val fares: Map<Int, com.beatwalk.app.data.nav.ItineraryFare> = emptyMap(),
    /** 運賃を調べられるか（ODPT のキーが設定されているか） */
    val faresAvailable: Boolean = false,
    /** 候補ごとの運行情報（遅れ・運転見合わせなど） */
    val alerts: Map<Int, List<com.beatwalk.app.data.nav.LineAlert>> = emptyMap(),
    val itineraries: List<TransitItinerary> = emptyList(),
    val selectedItinerary: Int? = null,
    val transitLoading: Boolean = false,
    /** 到着希望時刻に間に合う便がなく、今から出る最速の便を出している */
    val missedArrival: Boolean = false,
    /** 降りる駅の出口のうち、目的地にいちばん近いもの */
    val exit: StationExit? = null,
    /** 乗る駅まで歩く区間の必要ペース（発車時刻に間に合う速さ） */
    val stationPlan: PacePlan? = null,
    /** その人の早歩きのテンポ（電車に間に合うかの判定の上限） */
    val briskBpm: Int = 132,
    /** 早歩きのテンポが歩いた記録から覚えた値か（false なら普段のテンポからの仮の値） */
    val briskLearned: Boolean = false,
) {
    val itinerary: TransitItinerary? get() = selectedItinerary?.let { itineraries.getOrNull(it) }
}

/**
 * ナビゲーション設定画面（S-04）。仕様書 §4.2.1
 * 出発地は現在地（GPS）、目的地は地図タップか検索、到着希望時刻は 24 時間以内で選ぶ。
 * 徒歩ルートを取得し、必要 BPM をプレビューする。
 */
@HiltViewModel
class NavSetupViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val places: PlaceSearchRepository,
    private val routes: RouteRepository,
    private val gps: GpsAccuracyMonitor,
    private val calibration: CalibrationRepository,
    private val briskTempo: com.beatwalk.app.data.calibration.BriskTempoRepository,
    private val navigation: NavigationEngine,
    private val transitRoutes: TransitRouteRepository,
    private val exitAwarePlanner: com.beatwalk.app.data.nav.ExitAwareTransitPlanner,
    googleKeys: com.beatwalk.app.data.nav.google.GoogleMapsKeyStore,
    private val stationExits: StationExitRepository,
    private val fares: com.beatwalk.app.data.nav.FareRepository,
    private val trainInfo: com.beatwalk.app.data.nav.TrainInfoRepository,
    private val ekispertExits: com.beatwalk.app.data.nav.ekispert.EkispertExits,
) : ViewModel() {
    /** Google Maps の API キー（設定されていれば Google を使う） */
    val googleKey = googleKeys.key


    /** すでにナビ中なら設定画面ではなくナビ画面を開く */
    val navigationActive: Boolean get() = navigation.state.value.active

    private val _state = MutableStateFlow(NavSetupUiState())
    val state: StateFlow<NavSetupUiState> = _state.asStateFlow()

    val hasLocationPermission: Boolean get() = gps.hasPermission
    val isGpsEnabled: Boolean get() = gps.isGpsEnabled

    private var gpsJob: Job? = null
    private var routeJob: Job? = null
    private var transitJob: Job? = null
    private var exitJob: Job? = null
    private var fareJob: Job? = null
    private var alertJob: Job? = null

    init {
        startGps()
        loadStride()
        // 時間がたつと残り時間・必要 BPM が変わるので定期的に計算し直す
        viewModelScope.launch {
            while (isActive) {
                recomputePlan()
                delay(REFRESH_MS)
            }
        }
    }

    fun startGps() {
        gpsJob?.cancel()
        gpsJob = viewModelScope.launch {
            // 出発地はおおよその位置で足りるので、GPS がつかまるまではネットワーク位置も使う
            gps.approximateLocations().catch { }.collect { fix ->
                _state.update {
                    it.copy(
                        myLocation = GeoPoint(fix.latitude, fix.longitude),
                        gpsAccuracy = if (fix.hasAccuracy()) fix.accuracy else null,
                        mySpeedMps = if (fix.hasSpeed()) fix.speed else null,
                        myBearing = if (fix.hasBearing()) fix.bearing else null,
                    )
                }
            }
        }
    }

    private fun loadStride() {
        viewModelScope.launch {
            val calibrated = calibration.latestStride()
            val height = calibration.heightCm.value
            val source = when {
                calibrated != null -> StrideSource.CALIBRATION
                height != null -> StrideSource.HEIGHT
                else -> StrideSource.DEFAULT
            }
            val (brisk, learned) = briskTempo.briskBpm()
            _state.update {
                it.copy(
                    strideM = PacePlanner.resolveStride(calibrated, height), strideSource = source,
                    briskBpm = brisk, briskLearned = learned,
                )
            }
            recomputePlan()
        }
    }

    fun setQuery(text: String) = _state.update { it.copy(query = text, notFoundQuery = null) }

    /** 検索結果の一覧を閉じる */
    fun clearResults() = _state.update { it.copy(results = emptyList(), relaxedQuery = null, notFoundQuery = null) }

    /** 住所・施設名で検索（ボタン押下時だけ呼ぶ：Nominatim の利用規約） */
    fun search() {
        val q = _state.value.query.trim()
        if (q.isEmpty() || _state.value.searching) return
        viewModelScope.launch {
            _state.update { it.copy(searching = true, error = null, notFoundQuery = null) }
            try {
                val result = places.search(q, _state.value.myLocation)
                _state.update {
                    it.copy(
                        results = result.places,
                        relaxedQuery = result.relaxedQuery,
                        notFoundQuery = if (result.places.isEmpty()) q else null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e.toUserMessage()) }
            } finally {
                _state.update { it.copy(searching = false) }
            }
        }
    }

    /** 検索結果から選ぶ。ほかの候補と見比べられるよう、一覧は残す */
    fun selectPlace(place: Place) {
        _state.update { it.copy(destination = place, itineraries = emptyList(), selectedItinerary = null, exit = null, missedArrival = false) }
        fetchRoute()
    }

    /** 目的地を決定して、行き方（徒歩・電車）を選ぶ段階に進む */
    fun confirmDestination() {
        if (_state.value.destination == null) return
        _state.update { it.copy(confirmed = true, error = null) }
        if (_state.value.transit && _state.value.itineraries.isEmpty()) fetchItineraries()
    }

    /** 目的地を選び直す（検索結果は残っている） */
    fun changeDestination() = _state.update { it.copy(confirmed = false, error = null) }

    /** 地図をタップした地点を目的地にする。名前はあとから住所検索で埋める */
    fun selectPoint(point: GeoPoint) {
        _state.update { it.copy(destination = Place("地図で選んだ地点", null, point), itineraries = emptyList(), selectedItinerary = null, exit = null, missedArrival = false) }
        fetchRoute()
        viewModelScope.launch {
            val named = places.reverse(point) ?: return@launch
            _state.update { s ->
                if (s.destination?.point == point) s.copy(destination = named.copy(point = point)) else s
            }
        }
    }

    /**
     * 到着希望時刻を時・分で設定する。今より前の時刻なら翌日として扱う（現在時刻から最大 24 時間以内）。
     */
    fun setArrival(hour: Int, minute: Int) {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        var at = LocalDate.now(zone).atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()
        if (at <= now) at += ONE_DAY_MS
        _state.update { it.copy(arrivalAtMs = at) }
        recomputePlan()
        // 電車は到着希望時刻に間に合う便を探し直す
        if (_state.value.transit && _state.value.confirmed) fetchItineraries()
    }

    /** 徒歩だけ／電車を使う を切り替える */
    /** 行き方: 徒歩（on = false）／電車（bus = false）／電車＋バス（bus = true） */
    fun setTransit(on: Boolean, bus: Boolean = false) {
        val s = _state.value
        if (s.transit == on && (!on || s.withBus == bus)) return
        val busChanged = on && s.transit && s.withBus != bus
        _state.update { it.copy(transit = on, withBus = if (on) bus else it.withBus, error = null) }
        if (on && _state.value.confirmed && (busChanged || s.withBus != bus || _state.value.itineraries.isEmpty())) fetchItineraries()
    }

    /** 電車ルートの候補を選ぶ */
    fun selectItinerary(index: Int) {
        _state.update { it.copy(selectedItinerary = index, exit = null) }
        recomputePlan()
        fetchExit()
    }

    fun retryTransit() = fetchItineraries()

    /**
     * 電車ルートを検索する。到着希望時刻が決まっていればそれまでに着く便、なければ今から出発する便。
     * 検索は目的地・到着希望時刻を決めたとき・切り替えたときだけ（Transitous の利用条件: 少量の利用）
     */
    private fun fetchItineraries() {
        val dest = _state.value.destination ?: return
        val from = _state.value.myLocation ?: run {
            _state.update { it.copy(error = "現在地を取得中です。GPS の測位を待ってから目的地を選び直してください") }
            return
        }
        transitJob?.cancel()
        exitJob?.cancel()
        transitJob = viewModelScope.launch {
            _state.update { it.copy(transitLoading = true, itineraries = emptyList(), selectedItinerary = null, exit = null, missedArrival = false, error = null) }
            try {
                val arrival = _state.value.arrivalAtMs
                // 電車に乗っている（速く動いている）なら、乗っている電車を探して次の駅から探す
                val s0 = _state.value
                val onTrain = if ((s0.mySpeedMps ?: 0f) >= RIDING_SPEED_MPS) {
                    runCatching { transitRoutes.currentTrip(from, s0.myBearing, System.currentTimeMillis()) }
                        .getOrElse { if (it is CancellationException) throw it else null }
                } else null
                val fromStop = onTrain?.nextStop?.stopId
                _state.update { it.copy(onTrain = onTrain) }
                // 歩いて駅に向かうときは、駅の出入口まで考えて探す（近い出入口がある駅も候補にする）
                suspend fun planRoutes(time: Long, arriveBy: Boolean): List<TransitItinerary> =
                    if (fromStop == null) exitAwarePlanner.plan(from, dest.point, time, arriveBy, _state.value.withBus)
                    else transitRoutes.plan(from, dest.point, time, arriveBy = arriveBy, withBus = _state.value.withBus, fromStopId = fromStop)
                // その人の早歩きのテンポでも発車に間に合わない便は出さない
                fun notPast(list: List<TransitItinerary>) = list.filter { catchable(it) }
                var missed = false
                var found = if (arrival != null) {
                    // 到着希望時刻に間に合う便は、なるべく遅く出発する（待ち時間が短い）ものから
                    // 乗換・歩きの手間が同じくらいなら、遅く出発できるものから
                    notPast(runCatching { planRoutes(arrival, arriveBy = true) }
                        .getOrElse { if (it is RouteNotFoundException) emptyList() else throw it })
                        .sortedByDescending(com.beatwalk.app.data.nav.StationAccessRanker::arriveScore)
                } else emptyList()
                if (found.isEmpty()) {
                    // 間に合う便がない（または到着希望なし）: 今から出て最も早く着く便から
                    missed = arrival != null
                    // 少し前の時刻から探し、早歩きなら乗れる電車も候補に入れる
                    // 乗っている電車なら、その電車が次の駅に着く時刻から探す
                    val departFrom = onTrain?.let { it.nextArrivalMs - 60_000L } ?: (System.currentTimeMillis() - HURRY_LOOKBACK_MS)
                    // 着く時刻が数分しか違わなければ、乗換が少ない・歩きが短いものを上に
                    found = notPast(planRoutes(departFrom, arriveBy = false))
                        .sortedBy(com.beatwalk.app.data.nav.StationAccessRanker::departScore)
                    if (found.isEmpty()) throw RouteNotFoundException("今から乗れる電車のルートが見つかりませんでした")
                }
                // 今乗っている電車のまま行けるルートを先頭に
                if (onTrain != null) found = found.sortedBy { it.rides.firstOrNull()?.tripId != onTrain.tripId }
                found = found.take(MAX_ITINERARIES)
                _state.update { it.copy(itineraries = found, selectedItinerary = 0, missedArrival = missed, fares = emptyMap(), alerts = emptyMap()) }
                fetchFares(found)
                fetchAlerts(found)
                recomputePlan()
                fetchExit()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e.toUserMessage()) }
            } finally {
                _state.update { it.copy(transitLoading = false) }
            }
        }
    }

    /** 候補ごとの運賃を調べる（ODPT のキーがなければ何もしない） */
    private fun fetchFares(list: List<TransitItinerary>) {
        fareJob?.cancel()
        _state.update { it.copy(faresAvailable = fares.available) }
        if (!fares.available) return
        fareJob = viewModelScope.launch {
            list.forEachIndexed { i, itin ->
                val fare = runCatching { fares.fare(itin) }.getOrElse { if (it is CancellationException) throw it else null }
                    ?: return@forEachIndexed
                _state.update { if (it.itineraries.getOrNull(i) == itin) it.copy(fares = it.fares + (i to fare)) else it }
            }
        }
    }

    /** 候補ごとに、乗る路線の運行情報（遅れなど）を調べる */
    private fun fetchAlerts(list: List<TransitItinerary>) {
        alertJob?.cancel()
        if (!trainInfo.available) return
        alertJob = viewModelScope.launch {
            list.forEachIndexed { i, itin ->
                val a = runCatching { trainInfo.alerts(itin) }.getOrElse { if (it is CancellationException) throw it else emptyList() }
                if (a.isEmpty()) return@forEachIndexed
                _state.update { if (it.itineraries.getOrNull(i) == itin) it.copy(alerts = it.alerts + (i to a)) else it }
            }
        }
    }

    /** 降りる駅の出口のうち、目的地にいちばん近いものを探す（バス停には出口がない） */
    private fun fetchExit() {
        val s = _state.value
        if (s.itinerary?.rides?.lastOrNull()?.bus == true) return
        val stop = s.itinerary?.rides?.lastOrNull()?.to ?: return
        val station = stop.point
        val destPlace = s.destination ?: return
        val dest = destPlace.point
        exitJob?.cancel()
        exitJob = viewModelScope.launch {
            val osm = runCatching { stationExits.exitsNear(station) }.getOrElse { if (it is CancellationException) throw it else null }
            // 駅すぱあとの出口案内に、目的地の名前・町名が書かれている出口があればそれ（例: 5 出口に「法政大学市ヶ谷田町校舎」）
            val guided = runCatching { ekispertExits.exitFor(stop.name, station, destPlace) }
                .getOrElse { if (it is CancellationException) throw it else null }
                ?.let { e ->
                    val label = com.beatwalk.app.data.nav.ekispert.ExitMatcher.label(e, destPlace.name)
                    val same = osm?.let { com.beatwalk.app.data.nav.ekispert.ExitMatcher.sameAs(e, it) }
                    StationExit(label, same?.point ?: station)
                }
            // なければ地図データで目的地にいちばん近い出口、それもなければ目的地の方向から「駅の南側の出口」のように目安
            val exit = guided
                ?: osm?.minByOrNull { it.point.distanceTo(dest) }
                ?: StationExit.estimate(station, dest)
            _state.update { if (it.itinerary?.rides?.lastOrNull()?.to?.point == station) it.copy(exit = exit) else it }
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    /** ナビを開始できるか（目的地・ルート・到着希望時刻がそろい、時刻を過ぎていない） */
    fun canStart(s: NavSetupUiState): Boolean = if (s.transit) {
        val itinerary = s.itinerary
        s.destination != null && itinerary != null && !s.transitLoading &&
            // 最初の電車がまだ出ていない
            itinerary.rides.first().startMs > System.currentTimeMillis() - START_GRACE_MS
    } else {
        s.destination != null && s.route != null && s.arrivalAtMs != null && s.plan != null &&
            s.plan.advice != PaceAdvice.OVERDUE && !s.routing
    }

    /**
     * ナビを開始する。必要 BPM を選曲テンポにしてから再生を始め、
     * 画面オフでも続けられるようフォアグラウンドサービスを起動する。
     */
    fun startNavigation(): Boolean {
        val s = _state.value
        if (!canStart(s)) return false
        val calibrated = s.strideM.takeIf { s.strideSource == StrideSource.CALIBRATION }
        if (s.transit) {
            val itinerary = s.itinerary!!
            navigation.startTransit(
                TransitTrip(itinerary, s.destination!!, s.arrivalAtMs ?: itinerary.endMs, s.exit, s.selectedItinerary?.let { s.fares[it] },
                    alerts = s.selectedItinerary?.let { s.alerts[it] }.orEmpty()),
                s.strideM,
                calibratedStride = calibrated,
            )
            StepDetectionService.start(context)
            return true
        }
        navigation.start(
            s.destination!!, s.route!!, s.arrivalAtMs!!, s.strideM,
            calibratedStride = s.strideM.takeIf { s.strideSource == StrideSource.CALIBRATION },
        )
        StepDetectionService.start(context)
        return true
    }

    fun retryRoute() = fetchRoute()

    private fun fetchRoute() {
        val dest = _state.value.destination ?: return
        val from = _state.value.myLocation
        if (from == null) {
            _state.update { it.copy(error = "現在地を取得中です。GPS の測位を待ってから目的地を選び直してください") }
            return
        }
        routeJob?.cancel()
        routeJob = viewModelScope.launch {
            _state.update { it.copy(routing = true, route = null, error = null) }
            try {
                val route = routes.walkingRoute(from, dest.point)
                _state.update { it.copy(route = route) }
                recomputePlan()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = e.toUserMessage()) }
            } finally {
                _state.update { it.copy(routing = false) }
            }
        }
    }

    private fun recomputePlan() {
        recomputeStationPlan()
        val s = _state.value
        val arrival = s.arrivalAtMs
        val route = s.route
        if (arrival == null) {
            _state.update { it.copy(plan = null, remainingSec = null) }
            return
        }
        val remainingSec = (arrival - System.currentTimeMillis()) / 1000.0
        val plan = route?.let { PacePlanner.plan(it.distanceM, remainingSec, s.strideM, s.briskBpm.toDouble()) }
        _state.update { it.copy(plan = plan, remainingSec = remainingSec) }
    }

    /**
     * 乗る駅まで、発車時刻（の少し前）に間に合うための必要ペース。
     * 駅まで歩かない（現在地が駅）ときは null
     */
    fun stationPlanFor(itinerary: TransitItinerary, now: Long = System.currentTimeMillis()): PacePlan? {
        val walk = itinerary.walkBefore ?: return null
        val boardBy = itinerary.rides.first().startMs - TransitTrip.BOARDING_MARGIN_MS
        val s = _state.value
        return PacePlanner.plan(walk.distanceM, (boardBy - now) / 1000.0, s.strideM, s.briskBpm.toDouble())
    }

    /** 普通に歩くと間に合わず、急ぐ必要がある（歩き出す時刻を過ぎている） */
    fun needsHurry(itinerary: TransitItinerary, now: Long = System.currentTimeMillis()): Boolean =
        itinerary.walkBefore != null && itinerary.startMs < now

    /** その人の早歩きのテンポまでで、発車に間に合うか */
    private fun catchable(itinerary: TransitItinerary): Boolean {
        val now = System.currentTimeMillis()
        val plan = stationPlanFor(itinerary, now)
            ?: return itinerary.rides.first().startMs >= now - DEPART_GRACE_MS
        return plan.advice != PaceAdvice.TOO_FAST && plan.advice != PaceAdvice.OVERDUE
    }

    /** 乗る駅まで、発車時刻（の少し前）に間に合うための必要ペース */
    private fun recomputeStationPlan() {
        val s = _state.value
        val itinerary = s.itinerary
        val walk = itinerary?.walkBefore
        val plan = if (itinerary == null || walk == null) null else {
            val boardBy = itinerary.rides.first().startMs - TransitTrip.BOARDING_MARGIN_MS
            PacePlanner.plan(walk.distanceM, (boardBy - System.currentTimeMillis()) / 1000.0, s.strideM, s.briskBpm.toDouble())
        }
        _state.update { it.copy(stationPlan = plan) }
    }

    private companion object {
        const val MAX_ITINERARIES = 4
        /** 発車時刻を少し過ぎても（電車の遅れを見込んで）開始できる */
        const val START_GRACE_MS = 60_000L
        /** 検索結果の歩き出す時刻が、今より少し前までなら出す */
        const val DEPART_GRACE_MS = 30_000L
        /** これより速く動いていれば電車に乗っているとみなす（m/s、約 25 km/h） */
        const val RIDING_SPEED_MPS = 7f
        /** 今から出る便を探すとき、この分だけ前の時刻から探す（早歩きなら乗れる便のため） */
        const val HURRY_LOOKBACK_MS = 15 * 60_000L
        const val REFRESH_MS = 15_000L
        const val ONE_DAY_MS = 24 * 60 * 60 * 1000L
    }
}
