package com.beatwalk.app.ui.nav

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.calibration.CalibrationRepository
import com.beatwalk.app.data.calibration.GpsAccuracyMonitor
import com.beatwalk.app.data.nav.Place
import com.beatwalk.app.data.nav.PlaceSearchRepository
import com.beatwalk.app.data.nav.RouteRepository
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
    val query: String = "",
    val searching: Boolean = false,
    val results: List<Place> = emptyList(),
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
)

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
    private val navigation: NavigationEngine,
) : ViewModel() {

    /** すでにナビ中なら設定画面ではなくナビ画面を開く */
    val navigationActive: Boolean get() = navigation.state.value.active

    private val _state = MutableStateFlow(NavSetupUiState())
    val state: StateFlow<NavSetupUiState> = _state.asStateFlow()

    val hasLocationPermission: Boolean get() = gps.hasPermission
    val isGpsEnabled: Boolean get() = gps.isGpsEnabled

    private var gpsJob: Job? = null
    private var routeJob: Job? = null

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
            _state.update { it.copy(strideM = PacePlanner.resolveStride(calibrated, height), strideSource = source) }
            recomputePlan()
        }
    }

    fun setQuery(text: String) = _state.update { it.copy(query = text) }

    /** 検索結果の一覧を閉じる */
    fun clearResults() = _state.update { it.copy(results = emptyList()) }

    /** 住所・施設名で検索（ボタン押下時だけ呼ぶ：Nominatim の利用規約） */
    fun search() {
        val q = _state.value.query.trim()
        if (q.isEmpty() || _state.value.searching) return
        viewModelScope.launch {
            _state.update { it.copy(searching = true, error = null) }
            try {
                val found = places.search(q, _state.value.myLocation)
                _state.update { it.copy(results = found, error = if (found.isEmpty()) "見つかりませんでした" else null) }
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
        _state.update { it.copy(destination = place) }
        fetchRoute()
    }

    /** 地図をタップした地点を目的地にする。名前はあとから住所検索で埋める */
    fun selectPoint(point: GeoPoint) {
        _state.update { it.copy(destination = Place("地図で選んだ地点", null, point)) }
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
    }

    fun clearError() = _state.update { it.copy(error = null) }

    /** ナビを開始できるか（目的地・ルート・到着希望時刻がそろい、時刻を過ぎていない） */
    fun canStart(s: NavSetupUiState): Boolean =
        s.destination != null && s.route != null && s.arrivalAtMs != null && s.plan != null &&
            s.plan.advice != PaceAdvice.OVERDUE && !s.routing

    /**
     * ナビを開始する。必要 BPM を選曲テンポにしてから再生を始め、
     * 画面オフでも続けられるようフォアグラウンドサービスを起動する。
     */
    fun startNavigation(): Boolean {
        val s = _state.value
        if (!canStart(s)) return false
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
        val s = _state.value
        val arrival = s.arrivalAtMs
        val route = s.route
        if (arrival == null) {
            _state.update { it.copy(plan = null, remainingSec = null) }
            return
        }
        val remainingSec = (arrival - System.currentTimeMillis()) / 1000.0
        val plan = route?.let { PacePlanner.plan(it.distanceM, remainingSec, s.strideM) }
        _state.update { it.copy(plan = plan, remainingSec = remainingSec) }
    }

    private companion object {
        const val REFRESH_MS = 15_000L
        const val ONE_DAY_MS = 24 * 60 * 60 * 1000L
    }
}
