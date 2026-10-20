package com.beatwalk.app.domain

import android.content.Context
import android.os.SystemClock
import com.beatwalk.app.data.repository.MusicRepository
import com.beatwalk.app.data.sensor.SensorRepository
import com.beatwalk.app.data.sensor.SensorUnavailableException
import com.beatwalk.app.data.spotify.NowPlaying
import com.beatwalk.app.data.spotify.SpotifyPlayerController
import com.beatwalk.app.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

data class WalkSessionState(
    val running: Boolean = false,
    /** 直近 2 秒以内に歩行ピークがあるか */
    val walking: Boolean = false,
    /** 現在の歩行テンポ（歩/分）。リアルタイム表示用 */
    val cadence: Int? = null,
    val steps: Int = 0,
    /** 歩行ピークごとに増える値（パルスアニメーション同期用） */
    val stepPulse: Long = 0,
    /** センサー利用不可時などの BPM 手動入力モード（仕様書 §9） */
    val manualMode: Boolean = false,
    val manualBpm: Int = 110,
    /** 直近の選曲に使った BPM（±7 判定の基準） */
    val selectionBpm: Double? = null,
    val lastSelectionInRange: Boolean = true,
    /** 静止判定で自動一時停止中 */
    val autoPaused: Boolean = false,
    /** 歩行テンポ計測前の仮テンポ（前回の歩行テンポ）で選んだ曲を再生中 */
    val provisional: Boolean = false,
    val sensorError: String? = null,
    val startedAtMs: Long? = null,
)

/**
 * BPM 連動再生モードの中核。仕様書 §4.1（F-01 / F-02）
 *
 * - 歩行ピーク毎に BPM 表示を更新（レイテンシ最小化）
 * - 2 秒ごとに選曲判定・静止判定を実施
 * - 初回は即時再生、以降は BPM 変化 ±7 以上か曲終盤でのみ次曲をキューイング
 * - 2 秒間ピーク未検出で一時停止、歩行再開で再開
 *
 * アプリスコープで動作し、[com.beatwalk.app.service.StepDetectionService] が
 * フォアグラウンドサービスとしてプロセスを維持する。
 */
@Singleton
class WalkSessionEngine @Inject constructor(
    @ApplicationContext context: Context,
    private val sensors: SensorRepository,
    private val music: MusicRepository,
    private val player: SpotifyPlayerController,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(WalkSessionState())
    val state: StateFlow<WalkSessionState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    private val estimator = CadenceEstimator()
    private val selector = TrackSelector()
    private val decisionMutex = Mutex()
    private val prefs = context.getSharedPreferences("walk_session", Context.MODE_PRIVATE)

    private var sensorJob: Job? = null
    private var tickJob: Job? = null
    private var playerJob: Job? = null

    /** BeatWalk が再生/キューした曲の URI */
    private var currentTrackUri: String? = null
    private val queuedUris = ArrayDeque<String>()
    private var queuedForCurrentTrack = false
    /** このセッションで歩行を検出したか。検出前（立ち止まって再生した直後）は静止による一時停止をしない */
    private var hasWalked = false
    /** 仮テンポで選曲した直後か。実テンポが測れたら必要に応じて即座に曲を切り替える */
    private var provisionalSelection = false
    /** セッションをまたいで歩数を積算するための基準値 */
    private var baseSteps = 0

    /** 前回のセッションで測った歩行テンポ（初回は [DEFAULT_START_BPM]） */
    private var lastCadence: Double
        get() = prefs.getFloat(KEY_LAST_CADENCE, DEFAULT_START_BPM).toDouble()
        set(value) = prefs.edit().putFloat(KEY_LAST_CADENCE, value.toFloat()).apply()

    /**
     * 再生ボタンで呼ばれる。音楽の再生と歩行テンポの計測を同時に始める。
     * 最初の曲は前回の歩行テンポで選び、実際のテンポが測れたら合う曲へ切り替える。
     */
    fun start() {
        if (_state.value.running) return
        estimator.reset()
        currentTrackUri = null
        queuedUris.clear()
        queuedForCurrentTrack = false
        hasWalked = false
        provisionalSelection = false
        baseSteps = _state.value.steps
        _state.update {
            WalkSessionState(
                running = true,
                steps = it.steps,
                manualMode = it.manualMode || !sensors.isAvailable,
                manualBpm = it.manualBpm,
                sensorError = if (sensors.isAvailable) null else "加速度センサーが利用できません",
                startedAtMs = System.currentTimeMillis(),
            )
        }
        if (!_state.value.manualMode) startSensor()
        tickJob = scope.launch {
            while (isActive) {
                delay(EVALUATE_INTERVAL_MS)
                runCatching { evaluate() }.onFailure { if (it is CancellationException) throw it }
            }
        }
        playerJob = scope.launch {
            player.nowPlaying.filterNotNull().distinctUntilChangedBy { it.uri }.collect { onTrackChanged(it) }
        }
        // 歩行テンポの計測を待たずにすぐ再生する
        scope.launch {
            decisionMutex.withLock {
                val manual = _state.value.manualMode
                if (resumePausedTrack(manual)) return@withLock
                val bpm = if (manual) _state.value.manualBpm.toDouble() else lastCadence
                val ok = selectAndPlay(bpm, immediate = true)
                provisionalSelection = ok && !manual
                _state.update { it.copy(provisional = provisionalSelection) }
            }
        }
    }

    /**
     * Spotify に一時停止中の曲（音楽トラック）があれば、選曲し直さずに続きから再生する。
     * その曲は最後まで流し、歩行テンポに合わない場合は通常どおり次の曲をテンポに合わせる。
     */
    private suspend fun resumePausedTrack(manual: Boolean): Boolean {
        val paused = runCatching { player.fetchNowPlaying() }.getOrNull()
            ?.takeIf { it.isPaused && it.uri.startsWith("spotify:track:") }
            ?: return false
        if (!safely { player.resume() }) return false
        currentTrackUri = paused.uri
        queuedUris.clear()
        queuedForCurrentTrack = false
        // 登録済みならその曲の BPM、未登録なら仮テンポを ±7 判定の基準にする
        val trackBpm = music.observeTrackByUri(paused.uri).first()?.bpm?.toDouble()
        val base = trackBpm ?: if (manual) _state.value.manualBpm.toDouble() else lastCadence
        _state.update { it.copy(selectionBpm = base, provisional = false, lastSelectionInRange = true) }
        return true
    }

    fun stop() {
        if (!_state.value.running) return
        sensorJob?.cancel()
        tickJob?.cancel()
        playerJob?.cancel()
        sensorJob = null
        tickJob = null
        playerJob = null
        provisionalSelection = false
        _state.update { it.copy(running = false, walking = false, autoPaused = false, provisional = false) }
        if (currentTrackUri != null) scope.launch { runCatching { player.pause() } }
    }

    private fun startSensor() {
        sensorJob?.cancel()
        sensorJob = scope.launch {
            sensors.steps()
                .catch { e ->
                    val msg = (e as? SensorUnavailableException)?.message ?: "センサーエラー: ${e.message}"
                    _state.update { it.copy(sensorError = msg, manualMode = true) }
                    _messages.tryEmit("$msg。BPM 手動入力モードに切り替えました")
                }
                .collect { stepMs ->
                    val bpm = estimator.onStep(stepMs)
                    _state.update {
                        it.copy(
                            steps = baseSteps + estimator.totalSteps,
                            stepPulse = it.stepPulse + 1,
                            cadence = bpm?.roundToInt() ?: it.cadence,
                            walking = true,
                        )
                    }
                    // 仮テンポで再生中なら、実テンポが出た時点ですぐ判定する（2 秒の定期判定を待たない）
                    if (provisionalSelection && bpm != null) scope.launch { evaluate() }
                }
        }
    }

    /** 2 秒ごとの選曲・静止判定 */
    private suspend fun evaluate() = decisionMutex.withLock {
        val s = _state.value
        if (!s.running) return@withLock
        val now = SystemClock.elapsedRealtime()

        val bpm: Double = if (s.manualMode) {
            s.manualBpm.toDouble()
        } else {
            val current = estimator.current(now)
            if (current == null) {
                // 静止判定: 2 秒間ピーク未検出 → 一時停止
                _state.update { it.copy(walking = false, cadence = null) }
                if (hasWalked && currentTrackUri != null && !s.autoPaused &&
                    player.nowPlaying.value?.isPaused == false
                ) {
                    safely { player.pause() }
                    _state.update { it.copy(autoPaused = true) }
                }
                return@withLock
            }
            hasWalked = true
            // 端末を手で動かしただけの誤検出を次回の仮テンポにしないよう、安定して歩いたときだけ記録する
            if (estimator.totalSteps >= MIN_STEPS_TO_REMEMBER &&
                current in CadenceEstimator.MIN_BPM.toDouble()..CadenceEstimator.MAX_BPM.toDouble()
            ) {
                lastCadence = current
            }
            current
        }

        // 仮テンポの曲が実際の歩行テンポから ±5 BPM 以上ずれていれば、キューを待たず即座に切り替える
        if (provisionalSelection) {
            provisionalSelection = false
            _state.update { it.copy(provisional = false) }
            val selected = s.selectionBpm
            if (selected == null || kotlin.math.abs(bpm - selected) > TrackSelector.SEARCH_RANGE) {
                selectAndPlay(bpm, immediate = true)
                return@withLock
            }
        }

        if (s.autoPaused) {
            safely { player.resume() }
            _state.update { it.copy(autoPaused = false) }
        }

        val nowPlaying = player.nowPlaying.value
        when {
            currentTrackUri == null -> selectAndPlay(bpm, immediate = true)
            TrackSelector.shouldRequeue(s.selectionBpm, bpm) -> selectAndPlay(bpm, immediate = false)
            !queuedForCurrentTrack && nowPlaying != null && nowPlaying.uri == currentTrackUri &&
                !nowPlaying.isPaused && nowPlaying.remainingMs() < QUEUE_BEFORE_END_MS ->
                selectAndPlay(bpm, immediate = false)
        }
    }

    /** 選曲して即時再生（immediate）またはキュー追加 */
    private suspend fun selectAndPlay(bpm: Double, immediate: Boolean): Boolean {
        val candidates = music.candidates()
        val selection = selector.select(bpm, candidates, music.recentTrackIds())
        if (selection == null) {
            _messages.tryEmit("BPM 登録済みの曲がありません。プレイリスト管理で曲と BPM を登録してください")
            // 次回 tick で同じメッセージを連発しないよう基準 BPM だけ更新
            _state.update { it.copy(selectionBpm = bpm) }
            return false
        }
        val uri = selection.track.uri
        val ok = safely { if (immediate) player.play(uri) else player.queue(uri) }
        if (!ok) return false
        music.recordPlay(selection.track.id, bpm)
        if (immediate) {
            currentTrackUri = uri
            queuedUris.clear()
            queuedForCurrentTrack = false
        } else {
            queuedUris.addLast(uri)
            queuedForCurrentTrack = true
        }
        _state.update { it.copy(selectionBpm = bpm, lastSelectionInRange = selection.inRange) }
        return true
    }

    private suspend fun onTrackChanged(np: NowPlaying) = decisionMutex.withLock {
        if (queuedUris.firstOrNull() == np.uri) queuedUris.removeFirst()
        if (currentTrackUri != null && np.uri != currentTrackUri) {
            currentTrackUri = np.uri
            queuedForCurrentTrack = queuedUris.isNotEmpty()
        }
    }

    // ---- ユーザー操作（仕様書 §4.1.3 再生コントロール） ----

    fun next() = scope.launch {
        decisionMutex.withLock {
            if (queuedUris.isNotEmpty()) {
                safely { player.skipNext() }
            } else {
                selectAndPlay(currentBpm() ?: lastCadence, immediate = true)
            }
        }
    }

    fun previous() = scope.launch { safely { player.skipPrevious() } }

    /** 再生バーでの巻き戻し・早送り */
    fun seekTo(positionMs: Long) = scope.launch { safely { player.seekTo(positionMs.coerceAtLeast(0)) } }

    /** 静止による自動一時停止中に再生ボタンが押されたら再開する（再び歩き出すまで自動停止しない） */
    fun resumeFromAutoPause() = scope.launch {
        decisionMutex.withLock {
            hasWalked = false
            safely { player.resume() }
            _state.update { it.copy(autoPaused = false) }
        }
    }

    fun setManualMode(enabled: Boolean) {
        if (!enabled && !sensors.isAvailable) {
            _messages.tryEmit("加速度センサーが利用できないため手動モードを解除できません")
            return
        }
        _state.update { it.copy(manualMode = enabled, sensorError = if (enabled) it.sensorError else null) }
        if (_state.value.running) {
            if (enabled) {
                sensorJob?.cancel()
                scope.launch { evaluate() }
            } else {
                estimator.reset()
                startSensor()
            }
        }
    }

    fun setManualBpm(bpm: Int) {
        _state.update { it.copy(manualBpm = bpm.coerceIn(CadenceEstimator.MIN_BPM, CadenceEstimator.MAX_BPM)) }
    }

    private fun currentBpm(): Double? {
        val s = _state.value
        return if (s.manualMode) s.manualBpm.toDouble() else estimator.current(SystemClock.elapsedRealtime())
    }

    private suspend fun safely(block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        _messages.tryEmit(e.message ?: "再生操作に失敗しました")
        false
    }

    private companion object {
        /** 検出更新間隔（仕様書 §4.1.1） */
        const val EVALUATE_INTERVAL_MS = 2_000L
        /** 曲終盤のこの時間内に入ったら次曲をキューイング */
        const val QUEUE_BEFORE_END_MS = 15_000L
        /** 初回（前回テンポが未記録）の仮テンポ。一般的な歩行ピッチ */
        const val DEFAULT_START_BPM = 110f
        const val KEY_LAST_CADENCE = "last_cadence_v2"
        /** この歩数以上続けて歩いたときだけ歩行テンポを記録する */
        const val MIN_STEPS_TO_REMEMBER = 10
    }
}
