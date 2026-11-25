package com.beatwalk.app.ui.playlists

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.data.bpm.BpmDetection
import com.beatwalk.app.data.bpm.BpmDetector
import com.beatwalk.app.data.local.PlaylistEntity
import com.beatwalk.app.data.local.PlaylistSummary
import com.beatwalk.app.data.local.TrackEntity
import com.beatwalk.app.data.repository.MusicRepository
import com.beatwalk.app.data.spotify.NowPlaying
import com.beatwalk.app.ui.common.toUserMessage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** グリッドの 1 カード分 */
data class PlaylistCardModel(
    val summary: PlaylistSummary,
    /** 曲のアルバムアート（最大 4 枚）。Spotify のカバー画像がない場合のモザイクに使う */
    val trackImages: List<String>,
) {
    val playlist get() = summary.playlist

    /** 曲を取得済みならローカルの曲数、未取得なら Spotify 上の曲数 */
    val displayTrackCount: Int
        get() = if (summary.trackCount > 0 || playlist.syncedAt != null) summary.trackCount else playlist.remoteTotal
}

/** F-06 プレイリスト管理: 一覧・同期・JSON インポート/エクスポート */
@HiltViewModel
class PlaylistsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val music: MusicRepository,
) : ViewModel() {
    val playlists: StateFlow<List<PlaylistCardModel>> =
        combine(music.observePlaylists(), music.observePlaylistMosaics()) { summaries, mosaics ->
            summaries.map { PlaylistCardModel(it, mosaics[it.playlist.id].orEmpty()) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val audioFeaturesAvailable: Boolean? get() = music.audioFeaturesAvailable

    init {
        // 初回表示時に一覧が空なら Spotify から同期
        viewModelScope.launch {
            if (music.observePlaylists().first().isEmpty()) sync(silent = true)
        }
    }

    fun sync(silent: Boolean = false) = launchBusy {
        val n = music.syncPlaylists()
        if (!silent) _messages.emit("$n 件のプレイリストを同期しました")
    }

    fun setPreferred(id: String, value: Boolean) = viewModelScope.launch { music.setPreferred(id, value) }
    fun setEnabled(id: String, value: Boolean) = viewModelScope.launch { music.setEnabled(id, value) }

    fun importJson(uri: Uri) = launchBusy {
        val text = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes().decodeToString() }
        } ?: error("ファイルを読み込めませんでした")
        val r = music.importBpmJson(text)
        _messages.emit("インポート完了: プレイリスト ${r.playlists} 件 / 曲 ${r.tracks} 件" + if (r.skipped > 0) "（Spotify ID でない ${r.skipped} 曲はスキップ）" else "")
    }

    fun exportJson(uri: Uri) = launchBusy {
        val text = music.exportBpmJson()
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
                ?: error("ファイルに書き込めませんでした")
        }
        _messages.emit("BPM データをエクスポートしました")
    }

    private fun launchBusy(block: suspend () -> Unit) = viewModelScope.launch {
        _busy.value = true
        try {
            block()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _messages.emit(e.toUserMessage())
        } finally {
            _busy.value = false
        }
    }
}

/** BPM 自動計測の進捗 */
data class BpmDetectProgress(val done: Int, val total: Int, val currentTrack: String?, val found: Int, val failed: Int)

/** プレイリスト詳細: 楽曲取得と BPM 編集 */
@HiltViewModel
class PlaylistDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val music: MusicRepository,
    private val detector: BpmDetector,
    private val preview: TrackPreview,
) : ViewModel() {
    val playlistId: String = checkNotNull(savedStateHandle["id"])

    val playlist: StateFlow<PlaylistEntity?> =
        music.observePlaylist(playlistId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val tracks: StateFlow<List<TrackEntity>> =
        music.observePlaylistTracks(playlistId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    val isLocalOnly: Boolean get() = playlistId == MusicRepository.MANUAL_PLAYLIST_ID || playlistId.startsWith("import:")

    fun fetchTracks() = viewModelScope.launch {
        _busy.value = true
        try {
            val n = music.importPlaylistTracks(playlistId)
            val af = when (music.audioFeaturesAvailable) {
                true -> "（Audio Features で BPM を補完）"
                false -> "。右上の「BPM 自動計測」で BPM を登録できます"
                null -> ""
            }
            _messages.emit("$n 曲を取得しました$af")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _messages.emit(e.toUserMessage())
        } finally {
            _busy.value = false
        }
    }

    private val _detectProgress = MutableStateFlow<BpmDetectProgress?>(null)
    val detectProgress: StateFlow<BpmDetectProgress?> = _detectProgress
    private var detectJob: Job? = null

    /** 失敗理由（曲 ID → 理由）。一覧に表示する */
    private val _detectFailures = MutableStateFlow<Map<String, String>>(emptyMap())
    val detectFailures: StateFlow<Map<String, String>> = _detectFailures

    /** BPM 未登録の曲をまとめて自動計測（Deezer → 試聴音声の解析） */
    fun autoDetectBpm() {
        if (detectJob?.isActive == true) return
        detectJob = viewModelScope.launch {
            val targets = detector.tracksWithoutBpm(playlistId)
            if (targets.isEmpty()) {
                _messages.emit("BPM 未登録の曲はありません")
                return@launch
            }
            var found = 0
            var failed = 0
            val failures = mutableMapOf<String, String>()
            try {
                targets.forEachIndexed { i, track ->
                    _detectProgress.value = BpmDetectProgress(i, targets.size, track.name, found, failed)
                    when (val r = detector.detectAndSave(track)) {
                        is BpmDetection.Found -> found++
                        is BpmDetection.Failed -> {
                            failed++
                            failures[track.id] = r.reason
                        }
                    }
                    _detectFailures.value = failures.toMap()
                    delay(DEEZER_INTERVAL_MS)
                }
                _messages.emit("BPM 自動計測が完了しました: ${found} 曲成功" + if (failed > 0) " / ${failed} 曲は手動で登録してください" else "")
            } finally {
                _detectProgress.value = null
            }
        }
    }

    fun cancelAutoDetect() {
        detectJob?.cancel()
    }

    fun setBpm(trackId: String, bpm: Float?) = viewModelScope.launch {
        music.setBpm(trackId, bpm)
        _detectFailures.value = _detectFailures.value - trackId
    }

    fun remove(trackId: String) = viewModelScope.launch { music.removeFromPlaylist(playlistId, trackId) }

    /** BPM 登録ダイアログ: その曲を流す / 止める */
    val nowPlaying: StateFlow<NowPlaying?> get() = preview.nowPlaying

    /** BPM 登録ダイアログを閉じたら、そこで流した曲を止める */
    fun stopPreview() = viewModelScope.launch { runCatching { preview.stop() } }

    fun togglePreview(uri: String) = viewModelScope.launch {
        try {
            preview.toggle(uri)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _messages.emit(e.toUserMessage())
        }
    }

    private companion object {
        /** Deezer API の制限（5 秒 50 リクエスト）に余裕を持たせる間隔 */
        const val DEEZER_INTERVAL_MS = 300L
    }
}

/** 曲検索 → BPM 付きで手動ライブラリへ追加 */
@HiltViewModel
class TrackSearchViewModel @Inject constructor(
    private val music: MusicRepository,
    private val preview: TrackPreview,
) : ViewModel() {
    private val _results = MutableStateFlow<List<TrackEntity>>(emptyList())
    val results: StateFlow<List<TrackEntity>> = _results
    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    fun search(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _busy.value = true
            try {
                _results.value = music.search(query.trim())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.emit(e.toUserMessage())
            } finally {
                _busy.value = false
            }
        }
    }

    fun add(track: TrackEntity, bpm: Float) = viewModelScope.launch {
        music.addToManualLibrary(track, bpm)
        _results.value = _results.value.map { if (it.id == track.id) it.copy(bpm = bpm) else it }
        _messages.emit("「${track.name}」を ${"%.0f".format(bpm)} BPM で登録しました")
    }

    /** BPM 登録ダイアログ: その曲を流す / 止める */
    val nowPlaying: StateFlow<NowPlaying?> get() = preview.nowPlaying

    /** BPM 登録ダイアログを閉じたら、そこで流した曲を止める */
    fun stopPreview() = viewModelScope.launch { runCatching { preview.stop() } }

    fun togglePreview(uri: String) = viewModelScope.launch {
        try {
            preview.toggle(uri)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            _messages.emit(e.toUserMessage())
        }
    }
}
