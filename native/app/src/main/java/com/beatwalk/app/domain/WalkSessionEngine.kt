package com.beatwalk.app.domain

import android.content.Context
import android.os.SystemClock
import com.beatwalk.app.data.calibration.BriskTempoRepository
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
import kotlin.math.abs
import kotlin.math.roundToInt

data class WalkSessionState(
    val running: Boolean = false,
    /** 直近 2 秒以内に歩行ピークがあるか */
    val walking: Boolean = false,
    /** 現在の歩行テンポ（歩/分）。再生前（BPM 連動画面の表示中）も計測する */
    val cadence: Int? = null,
    /** 再生中に数えた累計歩数 */
    val steps: Int = 0,
    /** 歩行ピークごとに増える値（パルスアニメーション同期用） */
    val stepPulse: Long = 0,
    /** センサー利用不可時などの BPM 手動入力モード（仕様書 §9） */
    val manualMode: Boolean = false,
    val manualBpm: Int = 110,
    /** 直近の選曲に使った BPM */
    val selectionBpm: Double? = null,
    val lastSelectionInRange: Boolean = true,
    /** 静止判定で自動一時停止中 */
    val autoPaused: Boolean = false,
    /** 立ち止まったまま再生したため、仮テンポ（前回の歩行テンポ）で選んだ曲を再生中 */
    val provisional: Boolean = false,
    val sensorError: String? = null,
    val startedAtMs: Long? = null,
    /** ナビゲーション中の選曲テンポ（必要 BPM）。null なら歩くテンポで選曲 */
    val targetBpm: Double? = null,
)

/**
 * BPM 連動再生モードの中核。仕様書 §4.1（F-01 / F-02）
 *
 * - BPM 連動画面の表示中は再生前から歩行テンポを計測し、再生ボタンを押した瞬間のテンポで最初の曲を選ぶ
 * - 次の曲は「曲が変わる直前（残り 15 秒）」の歩行テンポで選んでキューに入れる（曲の途中では決めない）
 * - 歩行ピーク毎に BPM 表示を更新し、2 秒ごとに選曲判定・静止判定を行う
 * - 歩いた後に 2 秒間ピークが途切れたら一時停止し、歩行再開で再開
 *
 * アプリスコープで動作し、再生中は [com.beatwalk.app.service.StepDetectionService] が
 * フォアグラウンドサービスとしてプロセスを維持する（画面オフでも計測を継続）。
 */
@Singleton
class WalkSessionEngine @Inject constructor(
    @ApplicationContext context: Context,
    private val sensors: SensorRepository,
    private val music: MusicRepository,
    private val player: SpotifyPlayerController,
    @ApplicationScope private val scope: CoroutineScope,
    private val briskTempo: BriskTempoRepository,
    private val recorder: com.beatwalk.app.domain.history.WalkRecorder,
) {
    /** 1 分以上安定して歩けたテンポから、その人の早歩きのテンポを覚える */
    private val briskLearner = BriskTempoLearner()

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

    /** BPM 連動画面が表示されているか（再生前の計測に使う） */
    private var screenVisible = false

    /** ナビゲーションが指定する選曲テンポ（必要 BPM）。設定中は歩くテンポではなくこの値で選曲する */
    @Volatile
    private var targetBpmOverride: Double? = null

    /**
     * ナビゲーションモードの選曲テンポを設定する（null で解除し、歩くテンポでの選曲に戻る）。
     * 次の曲（曲の残り 15 秒）からこのテンポで選ぶ。仕様書 §4.2.3
     */
    fun setTargetBpm(bpm: Double?) {
        targetBpmOverride = bpm
        _state.update { it.copy(targetBpm = bpm) }
    }

    /** BeatWalk が再生/キューした曲の URI */
    private var currentTrackUri: String? = null
    private val queuedUris = ArrayDeque<String>()
    /** 今流れている曲の BPM（分からなければ null）と、キューに入れた曲の BPM */
    private var currentTrackBpm: Double? = null
    private val queuedBpm = HashMap<String, Double>()
    /** ナビ中に、テンポが合わないため曲を切り替えた時刻（切り替えすぎないように） */
    private var lastMismatchSwitchMs = 0L
    private var queuedForCurrentTrack = false
    /** このセッションで歩行を検出したか。検出前（立ち止まって再生した直後）は静止による一時停止をしない */
    private var hasWalked = false
    /** 仮テンポで選曲した直後か。実テンポが測れたら必要に応じて即座に曲を切り替える */
    private var provisionalSelection = false

    /** 前回測った歩行テンポ（初回は [DEFAULT_START_BPM]） */
    private var lastCadence: Double
        get() = prefs.getFloat(KEY_LAST_CADENCE, DEFAULT_START_BPM).toDouble()
        set(value) = prefs.edit().putFloat(KEY_LAST_CADENCE, value.toFloat()).apply()

    /** BPM 連動画面の表示状態。表示中は再生していなくても歩行テンポを計測する */
    fun setScreenVisible(visible: Boolean) {
        screenVisible = visible
        updateMeasurement()
    }

    /**
     * 再生ボタンで呼ばれる。音楽の再生を始め、再生中も歩行テンポの計測を続ける。
     * 一時停止中の曲があれば続きから、なければ押した瞬間の歩行テンポに合う曲を流す。
     */
    fun start() {
        if (_state.value.running) return
        currentTrackUri = null
        currentTrackBpm = null
        queuedBpm.clear()
        lastMismatchSwitchMs = 0L
        queuedUris.clear()
        queuedForCurrentTrack = false
        hasWalked = false
        provisionalSelection = false
        _state.update {
            it.copy(
                running = true,
                manualMode = it.manualMode || !sensors.isAvailable,
                selectionBpm = null,
                lastSelectionInRange = true,
                autoPaused = false,
                provisional = false,
                sensorError = if (sensors.isAvailable) it.sensorError else "加速度センサーが利用できません",
                startedAtMs = System.currentTimeMillis(),
            )
        }
        recorder.begin(System.currentTimeMillis())
        updateMeasurement()
        playerJob = scope.launch {
            player.nowPlaying.filterNotNull().distinctUntilChangedBy { it.uri }.collect { onTrackChanged(it) }
        }
        scope.launch {
            decisionMutex.withLock {
                val manual = _state.value.manualMode
                if (resumePausedTrack(manual, targetBpmOverride)) return@withLock
                // 再生前から計測していれば押した瞬間のテンポ、立ち止まっていれば前回のテンポで選ぶ
                val walkingBpm = if (manual) null else estimator.current(SystemClock.elapsedRealtime())
                val target = targetBpmOverride
                val bpm = when {
                    target != null -> target
                    manual -> _state.value.manualBpm.toDouble()
                    walkingBpm != null -> walkingBpm
                    else -> lastCadence
                }
                if (walkingBpm != null) hasWalked = true
                val ok = selectAndPlay(bpm, immediate = true)
                provisionalSelection = ok && !manual && walkingBpm == null && target == null
                _state.update { it.copy(provisional = provisionalSelection) }
            }
        }
    }

    /**
     * Spotify に一時停止中の曲（音楽トラック）があれば、選曲し直さずに続きから再生する。
     * その曲は最後まで流し、次の曲を歩行テンポに合わせる。
     */
    private suspend fun resumePausedTrack(manual: Boolean, target: Double?): Boolean {
        val paused = runCatching { player.fetchNowPlaying() }.getOrNull()
            ?.takeIf { it.isPaused && it.uri.startsWith("spotify:track:") }
            ?: return false
        val trackBpm = music.observeTrackByUri(paused.uri).first()?.bpm?.toDouble()
        // ナビで必要なテンポが決まっているのに、その曲のテンポが合わない（分からない）なら再開しない
        if (target != null && (trackBpm == null || abs(trackBpm - target) > NAV_MISMATCH_BPM)) return false
        if (!safely { player.resume() }) return false
        currentTrackUri = paused.uri
        currentTrackBpm = trackBpm
        queuedUris.clear()
        queuedBpm.clear()
        queuedForCurrentTrack = false
        val base = trackBpm ?: if (manual) _state.value.manualBpm.toDouble() else lastCadence
        _state.update { it.copy(selectionBpm = base, provisional = false, lastSelectionInRange = true) }
        return true
    }

    fun stop() {
        if (!_state.value.running) return
        playerJob?.cancel()
        playerJob = null
        provisionalSelection = false
        recorder.end(System.currentTimeMillis(), _state.value.steps)
        _state.update { it.copy(running = false, autoPaused = false, provisional = false) }
        // 画面が表示されていれば、停止後も再生前の計測は続ける
        updateMeasurement()
        if (currentTrackUri != null) scope.launch { runCatching { player.pause() } }
    }

    /** センサーと定期判定を、必要なとき（再生中 or BPM 連動画面の表示中）だけ動かす */
    @Synchronized
    private fun updateMeasurement() {
        val s = _state.value
        val needSensor = !s.manualMode && (s.running || screenVisible)
        if (needSensor && sensorJob?.isActive != true) startSensor()
        if (!needSensor && sensorJob != null) {
            sensorJob?.cancel()
            sensorJob = null
            estimator.reset()
            _state.update { it.copy(walking = false, cadence = null) }
        }
        val needTicker = s.running || screenVisible
        if (needTicker && tickJob?.isActive != true) {
            tickJob = scope.launch {
                while (isActive) {
                    delay(EVALUATE_INTERVAL_MS)
                    runCatching { evaluate() }.onFailure { if (it is CancellationException) throw it }
                }
            }
        }
        if (!needTicker) {
            tickJob?.cancel()
            tickJob = null
        }
    }

    private fun startSensor() {
        sensorJob?.cancel()
        estimator.reset()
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
                            // 歩数は再生中のみ数える（仕様書 §4.1.3「セッション開始からの累計歩数」）
                            steps = if (it.running) it.steps + 1 else it.steps,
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
        val now = SystemClock.elapsedRealtime()
        val walkingBpm = if (s.manualMode) null else estimator.current(now)
        briskLearner.onSample(now, walkingBpm)?.let { briskTempo.record(it) }
        if (!s.manualMode && walkingBpm == null) _state.update { it.copy(walking = false, cadence = null) }
        if (!s.running) return@withLock
        recorder.sample(now, walkingBpm)

        // ナビゲーション中: 必要 BPM で選曲する。信号待ちなどで止まっても音楽は止めない
        targetBpmOverride?.let { target ->
            if (walkingBpm != null) hasWalked = true
            if (s.autoPaused) {
                safely { player.resume() }
                _state.update { it.copy(autoPaused = false) }
            }
            if (currentTrackUri == null) {
                selectAndPlay(target, immediate = true)
            } else if (shouldSwitchForTarget(target, now)) {
                // 流れている曲が必要なテンポから大きくずれている（例: 130 BPM 必要なのに 80 BPM の曲）→ すぐ切り替える
                lastMismatchSwitchMs = now
                selectAndPlay(target, immediate = true)
            } else {
                queueIfNearEnd(target)
            }
            return@withLock
        }

        val bpm: Double = when {
            s.manualMode -> s.manualBpm.toDouble()
            walkingBpm != null -> {
                hasWalked = true
                // 端末を手で動かしただけの誤検出を次回の仮テンポにしないよう、安定して歩いたときだけ記録する
                if (estimator.totalSteps >= MIN_STEPS_TO_REMEMBER &&
                    walkingBpm in CadenceEstimator.MIN_BPM.toDouble()..CadenceEstimator.MAX_BPM.toDouble()
                ) {
                    lastCadence = walkingBpm
                }
                walkingBpm
            }
            else -> {
                // 静止判定: 歩いた後に 2 秒間ピーク未検出 → 一時停止
                if (hasWalked && currentTrackUri != null && !s.autoPaused &&
                    player.nowPlaying.value?.isPaused == false
                ) {
                    safely { player.pause() }
                    _state.update { it.copy(autoPaused = true) }
                }
                // まだ歩いていない（立ち止まって再生中）なら、曲の終わりには前回のテンポで次の曲を用意する
                if (!hasWalked) queueIfNearEnd(s.selectionBpm ?: lastCadence)
                return@withLock
            }
        }

        // 仮テンポの曲が実際の歩行テンポから ±5 BPM 以上ずれていれば、キューを待たず即座に切り替える
        if (provisionalSelection) {
            provisionalSelection = false
            _state.update { it.copy(provisional = false) }
            val selected = s.selectionBpm
            if (selected == null || abs(bpm - selected) > TrackSelector.SEARCH_RANGE) {
                selectAndPlay(bpm, immediate = true)
                return@withLock
            }
        }

        if (s.autoPaused) {
            safely { player.resume() }
            _state.update { it.copy(autoPaused = false) }
        }

        if (currentTrackUri == null) selectAndPlay(bpm, immediate = true) else queueIfNearEnd(bpm)
    }

    /**
     * ナビ中、今の曲のテンポが必要なテンポから [NAV_MISMATCH_BPM] 以上ずれていて、もっと近い曲があれば true。
     * 必要なテンポは少しずつ変わるので、切り替えは [NAV_SWITCH_INTERVAL_MS] に 1 回まで。
     */
    private suspend fun shouldSwitchForTarget(target: Double, now: Long): Boolean {
        val np = player.nowPlaying.value ?: return false
        if (np.isPaused || np.uri != currentTrackUri) return false
        val current = currentTrackBpm ?: return false
        val gap = abs(current - target)
        if (gap <= NAV_MISMATCH_BPM) return false
        if (lastMismatchSwitchMs != 0L && now - lastMismatchSwitchMs < NAV_SWITCH_INTERVAL_MS) return false
        // 今の曲よりはっきり近い曲がなければ、切り替えても良くならない
        return music.candidates().any { abs(it.bpm - target) < gap - TrackSelector.SEARCH_RANGE }
    }

    /** 曲の残りが 15 秒を切ったら、その時点のテンポで次の曲を選んでキューに入れる（1 曲につき 1 回） */
    private suspend fun queueIfNearEnd(bpm: Double) {
        val np = player.nowPlaying.value ?: return
        if (!queuedForCurrentTrack && np.uri == currentTrackUri && !np.isPaused &&
            np.remainingMs() < QUEUE_BEFORE_END_MS
        ) {
            selectAndPlay(bpm, immediate = false)
        }
    }

    /** 選曲して即時再生（immediate）またはキュー追加 */
    private suspend fun selectAndPlay(bpm: Double, immediate: Boolean): Boolean {
        val candidates = music.candidates()
        val selection = selector.select(bpm, candidates, music.recentTrackIds())
        if (selection == null) {
            _messages.tryEmit("BPM 登録済みの曲がありません。プレイリスト管理で曲と BPM を登録してください")
            return false
        }
        val uri = selection.track.uri
        val ok = safely { if (immediate) player.play(uri) else player.queue(uri) }
        if (!ok) return false
        music.recordPlay(selection.track.id, bpm)
        recorder.trackPlayed()
        if (immediate) {
            currentTrackUri = uri
            currentTrackBpm = selection.track.bpm.toDouble()
            queuedUris.clear()
            queuedBpm.clear()
            queuedForCurrentTrack = false
        } else {
            queuedUris.addLast(uri)
            queuedBpm[uri] = selection.track.bpm.toDouble()
            queuedForCurrentTrack = true
        }
        _state.update { it.copy(selectionBpm = bpm, lastSelectionInRange = selection.inRange) }
        return true
    }

    private suspend fun onTrackChanged(np: NowPlaying) = decisionMutex.withLock {
        if (queuedUris.firstOrNull() == np.uri) queuedUris.removeFirst()
        if (currentTrackUri != null && np.uri != currentTrackUri) {
            currentTrackUri = np.uri
            currentTrackBpm = queuedBpm.remove(np.uri) ?: music.observeTrackByUri(np.uri).first()?.bpm?.toDouble()
            queuedForCurrentTrack = queuedUris.isNotEmpty()
        }
    }

    // ---- ユーザー操作（仕様書 §4.1.3 再生コントロール） ----

    fun next() = scope.launch {
        decisionMutex.withLock {
            if (queuedUris.isNotEmpty()) {
                safely { player.skipNext() }
            } else {
                selectAndPlay(targetBpmOverride ?: currentBpm() ?: lastCadence, immediate = true)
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
        updateMeasurement()
        if (enabled && _state.value.running) scope.launch { evaluate() }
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
        /** 曲終盤のこの時間内に入ったら、その時点のテンポで次曲をキューイング */
        const val QUEUE_BEFORE_END_MS = 15_000L
        /** 初回（前回テンポが未記録）の仮テンポ。一般的な歩行ピッチ */
        const val DEFAULT_START_BPM = 110f
        const val KEY_LAST_CADENCE = "last_cadence_v2"
        /** この歩数以上続けて歩いたときだけ歩行テンポを記録する */
        const val MIN_STEPS_TO_REMEMBER = 10
        /** ナビ中、曲のテンポが必要なテンポからこれ以上ずれていれば曲の途中でも切り替える */
        const val NAV_MISMATCH_BPM = 12.0
        /** ナビ中のテンポ違いによる切り替えの最短間隔 */
        const val NAV_SWITCH_INTERVAL_MS = 30_000L
    }
}
