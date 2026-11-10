package com.beatwalk.app.ui.calibration

import android.location.Location
import android.os.SystemClock
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.calibration.CalibrationRepository
import com.beatwalk.app.data.calibration.GpsAccuracyMonitor
import com.beatwalk.app.data.calibration.Metronome
import com.beatwalk.app.data.local.CalibrationWithRuns
import com.beatwalk.app.data.sensor.SensorRepository
import com.beatwalk.app.domain.CalibrationResult
import com.beatwalk.app.domain.CalibrationRun
import com.beatwalk.app.domain.GpsSample
import com.beatwalk.app.domain.PathAccumulator
import com.beatwalk.app.domain.Pace
import com.beatwalk.app.domain.StrideCalibration
import com.beatwalk.app.domain.WalkSessionEngine
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlin.math.roundToInt

enum class CalibrationStep { INTRO, DISTANCE, RUN, RESULT }

enum class RunPhase {
    /** スタート待ち */
    READY,
    /** メトロノームのカウントイン中（4 拍） */
    COUNT_IN,
    /** 歩数と GPS 距離を測っている */
    MEASURING,
    /** 1 回分の結果を表示中 */
    DONE,
}

data class CalibrationUiState(
    val step: CalibrationStep = CalibrationStep.INTRO,
    val tempos: Map<Pace, Int> = Pace.entries.associateWith { it.defaultBpm },
    /** 選んだ距離（m）。GPS でこの距離だけ離れたら自動でストップする */
    val distanceM: Double? = null,
    /** 計測中（または計測しようとしている）ペース */
    val pace: Pace = Pace.SLOW,
    /** true ならペースの選択画面、false なら [pace] の計測画面 */
    val choosingPace: Boolean = true,
    val phase: RunPhase = RunPhase.READY,
    /** メトロノームの拍（パルス表示用） */
    val beat: Int = 0,
    /** カウントインの残り拍数 */
    val countInLeft: Int = 0,
    val liveSteps: Int = 0,
    val liveCadence: Int? = null,
    /** スタートからの道のり（m） */
    val liveDistance: Double = 0.0,
    val runs: Map<Pace, CalibrationRun> = emptyMap(),
    /** 回ごとの GPS 精度（スタートと終了の悪い方、m） */
    val runAccuracy: Map<Pace, Float> = emptyMap(),
    val runError: String? = null,
    val result: CalibrationResult? = null,
    val saved: Boolean = false,
    val gpsAccuracy: Float? = null,
)

/**
 * キャリブレーション画面（S-06）。ペース（ゆっくり・普通・速め）を好きな順に 1 つずつ選んで計測し、
 * テンポ → 歩幅の関係を求める（1 つだけでも可）。仕様書 §4.3
 *
 * 各回は「GO」の時点から GPS で道のり（速度 × 時間、[PathAccumulator]）を積み上げ、
 * 選んだ距離に達したら自動でストップする。曲がった道でも測れる。
 * 歩幅 = 止まった時点の道のり ÷ そこまでの歩数。
 */
@HiltViewModel
class CalibrationViewModel @Inject constructor(
    private val repository: CalibrationRepository,
    private val sensors: SensorRepository,
    private val metronome: Metronome,
    private val gps: GpsAccuracyMonitor,
    private val engine: WalkSessionEngine,
) : ViewModel() {

    private val _state = MutableStateFlow(
        CalibrationUiState(tempos = Pace.entries.associateWith { repository.paceBpm(it) }),
    )
    val state: StateFlow<CalibrationUiState> = _state.asStateFlow()

    val heightCm: StateFlow<Int?> = repository.heightCm
    val latest: StateFlow<CalibrationWithRuns?> =
        repository.observeLatest().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val sensorAvailable: Boolean get() = sensors.isAvailable
    val hasLocationPermission: Boolean get() = gps.hasPermission
    val isGpsEnabled: Boolean get() = gps.isGpsEnabled

    private var gpsJob: Job? = null
    private var stepJob: Job? = null
    private val stepTimes = mutableListOf<Long>()

    /** 最新の測位（メイン スレッドで更新） */
    private var latestFix: Location? = null
    /** 計測中のスタート地点（「GO」の時点の測位） */
    private var startFix: Location? = null
    /** 計測中の道のり */
    private var path: PathAccumulator? = null
    private var measureStartMs = Long.MAX_VALUE

    init {
        startGps()
    }

    /** 位置情報の許可後などに GPS を（再）開始する */
    fun startGps() {
        gpsJob?.cancel()
        gpsJob = viewModelScope.launch {
            gps.locations().catch { }.collect { onLocation(it) }
        }
    }

    private fun onLocation(fix: Location) {
        latestFix = fix
        _state.update { it.copy(gpsAccuracy = if (fix.hasAccuracy()) fix.accuracy else null) }
        val s = _state.value
        val accumulator = path ?: return
        if (s.phase != RunPhase.MEASURING) return
        val distance = accumulator.add(fix.toSample())
        _state.update { it.copy(liveDistance = distance) }
        // 選んだ距離に達したら自動でストップ
        if (distance >= (s.distanceM ?: Double.MAX_VALUE)) finishRun(fix)
    }

    fun setHeight(text: String) {
        repository.setHeightCm(text.toIntOrNull()?.takeIf { it in 100..230 })
    }

    fun setTempo(pace: Pace, bpm: Int) {
        val value = bpm.coerceIn(60, 160)
        repository.setPaceBpm(pace, value)
        _state.update { it.copy(tempos = it.tempos + (pace to value)) }
    }

    fun toDistance() = _state.update { it.copy(step = CalibrationStep.DISTANCE) }

    fun setDistance(meters: Double?) =
        _state.update { it.copy(distanceM = meters?.takeIf { m -> m in MIN_DISTANCE_M..MAX_DISTANCE_M }) }

    fun startRuns() {
        if (_state.value.distanceM == null) return
        // BPM 連動の再生中ならメトロノームと重ならないよう止める
        engine.stop()
        _state.update {
it.copy(
                step = CalibrationStep.RUN,
                choosingPace = true,
                phase = RunPhase.READY,
                runs = emptyMap(),
                runAccuracy = emptyMap(),
            )
        }
    }

    /** 選択画面でペースを選ぶ → そのペースの計測画面へ */
    fun selectPace(pace: Pace) {
        _state.update {
            it.copy(
                pace = pace,
                choosingPace = false,
                phase = RunPhase.READY,
                liveSteps = 0,
                liveCadence = null,
                liveDistance = 0.0,
                runError = null,
            )
        }
    }

    /** 計測画面からペースの選択画面へ戻る（計測中なら中止。測り終えた結果は残す） */
    fun backToPaces() {
        metronome.stop()
        stepJob?.cancel()
        startFix = null
        path = null
        _state.update { it.copy(choosingPace = true, phase = RunPhase.READY, runError = null) }
    }

    /** スタート: 4 拍のカウントインの後、歩数と GPS 距離の計測を始める */
    fun startRun() {
        if (!hasFreshFix()) {
            _state.update { it.copy(runError = "GPS の測位を待っています。屋外の開けた場所で少し待ってからスタートしてください") }
            return
        }
        val s = _state.value
        val bpm = s.tempos.getValue(s.pace)
        stepTimes.clear()
        startFix = null
        measureStartMs = Long.MAX_VALUE
        _state.update {
            it.copy(phase = RunPhase.COUNT_IN, countInLeft = COUNT_IN_BEATS, liveSteps = 0, liveCadence = null, liveDistance = 0.0, runError = null)
        }

        // 歩行検出はカウントイン中から動かしておき（検出器のなじみ）、計測開始後の歩だけ数える
        stepJob?.cancel()
        stepJob = viewModelScope.launch {
            sensors.steps()
                .catch { e -> _state.update { it.copy(runError = e.message ?: "センサーエラー") } }
                .collect { t ->
                    if (t < measureStartMs || _state.value.phase != RunPhase.MEASURING) return@collect
                    stepTimes += t
                    val n = stepTimes.size
                    val cadence = if (n >= 4) {
                        (60_000.0 * (n - 1) / (stepTimes.last() - stepTimes.first())).roundToInt()
                    } else null
                    _state.update { it.copy(liveSteps = n, liveCadence = cadence) }
                }
        }
        metronome.start(viewModelScope, bpm, accentBeats = COUNT_IN_BEATS) { beat ->
            if (beat == COUNT_IN_BEATS) {
                // 「GO」: スタート地点と計測開始時刻を確定（メイン スレッドで）
                viewModelScope.launch(Dispatchers.Main) { beginMeasuring() }
            }
            _state.update {
                it.copy(beat = beat, countInLeft = (COUNT_IN_BEATS - beat).coerceAtLeast(0))
            }
        }
    }

    private fun beginMeasuring() {
        if (_state.value.phase != RunPhase.COUNT_IN) return
        val fix = latestFix
        if (fix == null || !hasFreshFix()) {
            metronome.stop()
            stepJob?.cancel()
            _state.update { it.copy(phase = RunPhase.READY, runError = "GPS の測位が途切れました。もう一度スタートしてください") }
            return
        }
        startFix = fix
        path = PathAccumulator(fix.toSample())
        measureStartMs = SystemClock.elapsedRealtime()
        _state.update { it.copy(phase = RunPhase.MEASURING) }
    }

    /** 手動ストップ（予備）。その時点までの道のりで計算する */
    fun stopRun() {
        if (_state.value.phase == RunPhase.COUNT_IN) {
            retryRun()
            return
        }
        finishRun(latestFix)
    }

    /**
     * 1 回分を確定する。歩数は測位時刻（[endFix]）までの歩だけを数え、
     * 距離は [endFix] までに積み上げた道のりを使う。
     */
    private fun finishRun(endFix: Location?) {
        if (_state.value.phase != RunPhase.MEASURING) return
        metronome.stop()
        stepJob?.cancel()
        val s = _state.value
        val start = startFix
        val accumulator = path
        if (start == null || endFix == null || accumulator == null) {
            _state.update { it.copy(phase = RunPhase.READY, runError = "GPS の位置が取得できませんでした。もう一度計測してください") }
            return
        }
        val endMs = endFix.elapsedRealtimeNanos / 1_000_000
        val steps = stepTimes.filter { it <= endMs }
        val distance = accumulator.distanceM
        val run = CalibrationRun.fromSteps(s.pace, s.tempos.getValue(s.pace), distance, steps)
        startFix = null
        path = null
        if (run == null) {
            _state.update {
                it.copy(
                    phase = RunPhase.READY,
                    runError = "歩数が少なすぎます（${StrideCalibration.MIN_STEPS} 歩以上必要）。「GO」の合図で歩き出してください",
                )
            }
            return
        }
        val accuracy = maxOf(start.accuracy, endFix.accuracy)
        _state.update {
            it.copy(
                phase = RunPhase.DONE,
                runs = it.runs + (s.pace to run),
                runAccuracy = it.runAccuracy + (s.pace to accuracy),
                liveDistance = distance,
                runError = null,
            )
        }
    }

    fun retryRun() {
        metronome.stop()
        stepJob?.cancel()
        startFix = null
        path = null
        _state.update { it.copy(phase = RunPhase.READY, runs = it.runs - it.pace, runAccuracy = it.runAccuracy - it.pace, runError = null) }
    }

    /** 測り終えた回（1〜3 回）から結果を計算する */
    fun showResult() {
        val s = _state.value
        val runs = Pace.entries.mapNotNull { s.runs[it] }
        if (runs.isEmpty()) return
        val result = StrideCalibration.analyze(runs, normalTargetBpm = s.tempos.getValue(Pace.NORMAL))
        _state.update { it.copy(step = CalibrationStep.RESULT, result = result) }
    }

    /** 結果画面から選択画面に戻り、ほかのペースを追加で測る */
    fun measureMore() {
        _state.update { it.copy(step = CalibrationStep.RUN, choosingPace = true, phase = RunPhase.READY, result = null) }
    }

    fun save() {
        val s = _state.value
        val result = s.result ?: return
        viewModelScope.launch {
            repository.save(result, s.distanceM ?: return@launch)
            _state.update { it.copy(saved = true) }
        }
    }

    /** 最初からやり直す */
    fun restart() {
        metronome.stop()
        stepJob?.cancel()
        startFix = null
        path = null
        _state.update {
            CalibrationUiState(tempos = it.tempos, distanceM = it.distanceM, gpsAccuracy = it.gpsAccuracy)
        }
    }

    /** 前回の計測から何日たったか */
    fun daysSince(measuredAt: Long): Long =
        TimeUnit.MILLISECONDS.toDays(System.currentTimeMillis() - measuredAt)

    private fun Location.toSample() = GpsSample(
        timeMs = elapsedRealtimeNanos / 1_000_000,
        latitude = latitude,
        longitude = longitude,
        speedMps = if (hasSpeed()) speed else null,
        accuracyM = if (hasAccuracy()) accuracy else null,
    )

    private fun hasFreshFix(): Boolean {
        val fix = latestFix ?: return false
        val ageMs = SystemClock.elapsedRealtime() - fix.elapsedRealtimeNanos / 1_000_000
        return ageMs <= GpsAccuracyMonitor.MAX_FIX_AGE_MS
    }

    override fun onCleared() {
        metronome.stop()
        super.onCleared()
    }

    companion object {
        private const val COUNT_IN_BEATS = 4
        /** GPS の誤差（数 m）の影響を抑えるため、短すぎる距離は選べない */
        const val MIN_DISTANCE_M = 30.0
        const val MAX_DISTANCE_M = 300.0
    }
}
