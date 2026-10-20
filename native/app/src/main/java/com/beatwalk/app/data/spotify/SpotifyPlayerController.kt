package com.beatwalk.app.data.spotify

import android.content.Context
import android.graphics.Bitmap
import com.beatwalk.app.BuildConfig
import com.spotify.android.appremote.api.ConnectionParams
import com.spotify.android.appremote.api.Connector
import com.spotify.android.appremote.api.SpotifyAppRemote
import com.spotify.android.appremote.api.error.CouldNotFindSpotifyApp
import com.spotify.android.appremote.api.error.NotLoggedInException
import com.spotify.android.appremote.api.error.OfflineModeException
import com.spotify.android.appremote.api.error.UserNotAuthorizedException
import com.spotify.protocol.client.CallResult
import com.spotify.protocol.client.Subscription
import com.spotify.protocol.types.Image
import com.spotify.protocol.types.ImageUri
import com.spotify.protocol.types.PlayerState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class NowPlaying(
    val uri: String,
    val name: String,
    val artist: String,
    val imageUri: ImageUri?,
    val durationMs: Long,
    val positionMs: Long,
    val isPaused: Boolean,
    val isShuffling: Boolean,
    /** positionMs を取得した時刻 */
    val receivedAt: Long = System.currentTimeMillis(),
) {
    fun estimatedPositionMs(now: Long = System.currentTimeMillis()): Long =
        if (isPaused) positionMs else positionMs + (now - receivedAt)

    fun remainingMs(now: Long = System.currentTimeMillis()): Long = durationMs - estimatedPositionMs(now)
}

sealed interface RemoteState {
    data object Disconnected : RemoteState
    data object Connecting : RemoteState
    data object Connected : RemoteState
    data class Error(val message: String) : RemoteState
}

class SpotifyRemoteException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Spotify Android SDK（App Remote）による再生制御。仕様書 §5.3 の再生系操作
 * （play / pause / next / queue）を端末の Spotify アプリ経由で実行する。
 */
@Singleton
class SpotifyPlayerController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private var remote: SpotifyAppRemote? = null
    private var playerSubscription: Subscription<PlayerState>? = null
    private val connectMutex = Mutex()

    private val _state = MutableStateFlow<RemoteState>(RemoteState.Disconnected)
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val _nowPlaying = MutableStateFlow<NowPlaying?>(null)
    val nowPlaying: StateFlow<NowPlaying?> = _nowPlaying.asStateFlow()

    private val _albumArt = MutableStateFlow<Pair<String, Bitmap>?>(null)
    /** (imageUri.raw, bitmap) */
    val albumArt: StateFlow<Pair<String, Bitmap>?> = _albumArt.asStateFlow()

    val isSpotifyInstalled: Boolean get() = SpotifyAppRemote.isSpotifyInstalled(context)

    /** 接続済みならそのまま、未接続なら接続する。showAuthView=true で初回は Spotify アプリの認可画面を表示 */
    suspend fun ensureConnected(): SpotifyAppRemote = connectMutex.withLock {
        remote?.takeIf { it.isConnected }?.let { return it }
        if (BuildConfig.SPOTIFY_CLIENT_ID.isBlank()) {
            throw SpotifyRemoteException("Spotify Client ID が未設定です（local.properties の spotify.clientId）")
        }
        _state.value = RemoteState.Connecting
        try {
            val connected = withTimeout(CONNECT_TIMEOUT_MS) { connectInternal() }
            remote = connected
            _state.value = RemoteState.Connected
            subscribePlayerState(connected)
            connected
        } catch (e: Throwable) {
            val message = describe(e)
            _state.value = RemoteState.Error(message)
            throw SpotifyRemoteException(message, e)
        }
    }

    private suspend fun connectInternal(): SpotifyAppRemote = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val params = ConnectionParams.Builder(BuildConfig.SPOTIFY_CLIENT_ID)
                .setRedirectUri(BuildConfig.SPOTIFY_REDIRECT_URI)
                .showAuthView(true)
                .build()
            SpotifyAppRemote.connect(context, params, object : Connector.ConnectionListener {
                override fun onConnected(appRemote: SpotifyAppRemote) {
                    if (cont.isActive) cont.resume(appRemote) else SpotifyAppRemote.disconnect(appRemote)
                }

                override fun onFailure(error: Throwable) {
                    if (cont.isActive) {
                        cont.resumeWithException(error)
                    } else {
                        // 接続後の切断通知
                        remote = null
                        _state.value = RemoteState.Error(describe(error))
                    }
                }
            })
        }
    }

    private fun subscribePlayerState(appRemote: SpotifyAppRemote) {
        playerSubscription?.cancel()
        playerSubscription = appRemote.playerApi.subscribeToPlayerState().setEventCallback { ps ->
            applyPlayerState(appRemote, ps)
        }
    }

    /** Spotify の再生状態を [nowPlaying] に反映する */
    private fun applyPlayerState(appRemote: SpotifyAppRemote, ps: PlayerState) {
        run {
            val track = ps.track
            if (track == null) {
                _nowPlaying.value = null
                return
            }
            val previousImage = _nowPlaying.value?.imageUri
            _nowPlaying.value = NowPlaying(
                uri = track.uri,
                name = track.name.orEmpty(),
                artist = track.artist?.name.orEmpty(),
                imageUri = track.imageUri,
                durationMs = track.duration,
                positionMs = ps.playbackPosition,
                isPaused = ps.isPaused,
                isShuffling = ps.playbackOptions?.isShuffling ?: false,
            )
            if (track.imageUri != null && track.imageUri != previousImage) loadAlbumArt(appRemote, track.imageUri)
        }
    }

    private fun loadAlbumArt(appRemote: SpotifyAppRemote, imageUri: ImageUri) {
        appRemote.imagesApi.getImage(imageUri, Image.Dimension.LARGE).setResultCallback { bitmap ->
            val key = imageUri.raw ?: return@setResultCallback
            if (_nowPlaying.value?.imageUri == imageUri) _albumArt.value = key to bitmap
        }
    }

    /**
     * Spotify の最新の再生状態を取得する（購読の初回通知を待たずに確実に知りたいとき用）。
     * 一時停止中の曲を続きから再生するかの判定に使う。
     */
    suspend fun fetchNowPlaying(): NowPlaying? {
        val appRemote = ensureConnected()
        val ps = command { it.playerApi.playerState }
        withContext(Dispatchers.Main) { applyPlayerState(appRemote, ps) }
        return _nowPlaying.value
    }

    suspend fun play(uri: String) = command { it.playerApi.play(uri) }
    suspend fun queue(uri: String) = command { it.playerApi.queue(uri) }
    suspend fun pause() = command { it.playerApi.pause() }
    suspend fun resume() = command { it.playerApi.resume() }
    suspend fun skipNext() = command { it.playerApi.skipNext() }
    suspend fun skipPrevious() = command { it.playerApi.skipPrevious() }
    suspend fun seekTo(positionMs: Long) = command { it.playerApi.seekTo(positionMs) }

    fun disconnect() {
        playerSubscription?.cancel()
        playerSubscription = null
        remote?.let { SpotifyAppRemote.disconnect(it) }
        remote = null
        _state.value = RemoteState.Disconnected
    }

    private suspend fun <T> command(block: (SpotifyAppRemote) -> CallResult<T>): T {
        val appRemote = ensureConnected()
        return withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val result = block(appRemote)
                result.setResultCallback { if (cont.isActive) cont.resume(it) }
                result.setErrorCallback { if (cont.isActive) cont.resumeWithException(SpotifyRemoteException(describe(it), it)) }
                cont.invokeOnCancellation { result.cancel() }
            }
        }
    }

    private fun describe(e: Throwable): String = when (e) {
        is CouldNotFindSpotifyApp -> "Spotify アプリがインストールされていません"
        is NotLoggedInException -> "Spotify アプリでログインしてください"
        is UserNotAuthorizedException ->
            "BeatWalk が Spotify で認可されていません（Developer Dashboard のパッケージ名・SHA1 を確認）"
        is OfflineModeException -> "Spotify がオフラインモードです"
        is kotlinx.coroutines.TimeoutCancellationException -> "Spotify アプリへの接続がタイムアウトしました"
        is SpotifyRemoteException -> e.message ?: "Spotify エラー"
        else -> e.message ?: "Spotify アプリとの通信に失敗しました"
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 20_000L
    }
}
