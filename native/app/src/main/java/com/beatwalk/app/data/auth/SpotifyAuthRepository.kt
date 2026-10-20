package com.beatwalk.app.data.auth

import android.content.Context
import com.beatwalk.app.BuildConfig
import com.beatwalk.app.di.PlainHttpClient
import com.spotify.sdk.android.auth.AuthorizationRequest
import com.spotify.sdk.android.auth.AuthorizationResponse
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface AuthState {
    data object Unknown : AuthState
    data object LoggedOut : AuthState
    data object LoggedIn : AuthState
    /** トークン失効・リフレッシュ失敗。再ログイン誘導（仕様書 §9） */
    data class ReLoginRequired(val reason: String) : AuthState
}

class SpotifyAuthException(message: String) : Exception(message)

/**
 * Spotify 認証。仕様書 §5.1
 *
 * ログインは Spotify Auth Library（Spotify Android SDK）に任せる。
 * - Spotify アプリがインストール済み: Spotify アプリ内で認可（メールアドレス入力不要）
 * - 未インストール: ブラウザで accounts.spotify.com にフォールバック
 * どちらも PKCE で行われ、コード → トークン交換までライブラリが実施する。
 * トークンは [TokenStore] に暗号化保存し、リフレッシュはこのクラスで行う。
 */
@Singleton
class SpotifyAuthRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val tokenStore: TokenStore,
    @PlainHttpClient private val http: OkHttpClient,
    private val json: Json,
) {
    private val pendingPrefs = context.getSharedPreferences("spotify_auth_pending", Context.MODE_PRIVATE)
    private val refreshMutex = Mutex()

    @Volatile
    private var cached: SpotifyTokens? = null

    private val _state = MutableStateFlow<AuthState>(AuthState.Unknown)
    val state: StateFlow<AuthState> = _state.asStateFlow()

    /** 直近の認証エラー（UI 表示用） */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    val isConfigured: Boolean get() = BuildConfig.SPOTIFY_CLIENT_ID.isNotBlank()

    fun reportError(message: String?) {
        _lastError.value = message
    }

    suspend fun initialize() = withContext(Dispatchers.IO) {
        cached = tokenStore.load()
        _state.value = if (cached != null) AuthState.LoggedIn else AuthState.LoggedOut
    }

    /** ステップ1-2: Spotify Auth Library に渡す認可リクエスト（TOKEN 指定で PKCE はライブラリが自動付与） */
    fun buildAuthorizationRequest(): AuthorizationRequest {
        val stateParam = UUID.randomUUID().toString()
        pendingPrefs.edit().putString(KEY_STATE, stateParam).apply()
        return AuthorizationRequest.Builder(
            BuildConfig.SPOTIFY_CLIENT_ID,
            AuthorizationResponse.Type.TOKEN,
            BuildConfig.SPOTIFY_REDIRECT_URI,
        )
            .setState(stateParam)
            .setScopes(SCOPES.toTypedArray())
            .build()
    }

    /** ステップ3-4: Spotify Auth Library の結果を受け取り、トークンを保存する */
    suspend fun handleAuthorizationResponse(response: AuthorizationResponse): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                when (response.type) {
                    AuthorizationResponse.Type.TOKEN -> Unit
                    AuthorizationResponse.Type.ERROR -> throw SpotifyAuthException(describeError(response.error))
                    AuthorizationResponse.Type.CANCELLED, AuthorizationResponse.Type.EMPTY ->
                        throw SpotifyAuthException("ログインがキャンセルされました")
                    else -> throw SpotifyAuthException("Spotify から予期しない応答がありました (${response.type})")
                }
                val expectedState = pendingPrefs.getString(KEY_STATE, null)
                if (response.state != null && expectedState != null && response.state != expectedState) {
                    throw SpotifyAuthException("state が一致しません。もう一度ログインしてください")
                }
                val accessToken = response.accessToken ?: throw SpotifyAuthException("アクセストークンがありません")
                pendingPrefs.edit().clear().apply()
                persist(
                    SpotifyTokens(
                        accessToken = accessToken,
                        // 古い Spotify アプリ経由では refresh_token が返らない（期限切れ時は再ログイン誘導）
                        refreshToken = response.refreshToken,
                        expiresAt = System.currentTimeMillis() + (response.expiresIn.takeIf { it > 0 } ?: 3600) * 1000L,
                        scope = SCOPES.joinToString(" "),
                    )
                )
                _state.value = AuthState.LoggedIn
            }
        }

    /** Spotify アプリ / accounts.spotify.com が返すエラーコードを、対処方法つきのメッセージにする */
    private fun describeError(error: String?): String = when (error) {
        "AUTHENTICATION_SERVICE_UNAVAILABLE", "INVALID_CLIENT", "invalid_client" ->
            "Spotify ログインに失敗しました（$error）。\n" +
                "Spotify Developer Dashboard のアプリ設定で、次を確認してください。\n" +
                "・APIs used で「Android」にチェック\n" +
                "・Android packages にパッケージ名 ${BuildConfig.APPLICATION_ID} と、このビルドの SHA1 を登録\n" +
                "・Redirect URIs に ${BuildConfig.SPOTIFY_REDIRECT_URI} を登録\n" +
                "・User Management にログインするアカウントを追加（自分以外の場合）\n" +
                "保存後、反映まで数分かかることがあります。"
        "access_denied" -> "Spotify での許可がキャンセルされました"
        else -> "Spotify ログインに失敗しました: $error"
    }

    /** ステップ5: 有効期限の 60 秒前を過ぎていれば自動リフレッシュしてからアクセストークンを返す */
    suspend fun validAccessToken(): String? {
        val current = cached ?: return null
        if (System.currentTimeMillis() < current.expiresAt - REFRESH_MARGIN_MS) return current.accessToken
        return refresh(current.accessToken)
    }

    /**
     * リフレッシュを実行する。並行呼び出しは1回にまとめ、[staleAccessToken] が既に更新済みなら再利用する。
     * 失敗（invalid_grant 等）時は再ログイン誘導状態にする。
     */
    suspend fun refresh(staleAccessToken: String?): String? = refreshMutex.withLock {
        val current = cached ?: return null
        if (current.accessToken != staleAccessToken &&
            System.currentTimeMillis() < current.expiresAt - REFRESH_MARGIN_MS
        ) return current.accessToken
        val refreshToken = current.refreshToken ?: run {
            requireReLogin("ログインの有効期限が切れました")
            return null
        }
        withContext(Dispatchers.IO) {
            try {
                val body = FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", refreshToken)
                    .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
                    .build()
                val tokens = requestToken(body, previousRefreshToken = refreshToken)
                persist(tokens)
                tokens.accessToken
            } catch (e: IOException) {
                // 通信断ではログアウトさせない（オフライン時の再試行に任せる）
                null
            } catch (e: SpotifyAuthException) {
                requireReLogin(e.message ?: "トークンの更新に失敗しました")
                null
            }
        }
    }

    fun logout() {
        tokenStore.clear()
        cached = null
        _state.value = AuthState.LoggedOut
    }

    private fun requireReLogin(reason: String) {
        tokenStore.clear()
        cached = null
        _state.value = AuthState.ReLoginRequired(reason)
    }

    private fun persist(tokens: SpotifyTokens) {
        tokenStore.save(tokens)
        cached = tokens
    }

    private fun requestToken(body: FormBody, previousRefreshToken: String?): SpotifyTokens {
        val request = Request.Builder().url(TOKEN_URL).post(body).build()
        http.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw SpotifyAuthException("トークン取得に失敗しました (${response.code}) $text")
            }
            val dto = json.decodeFromString<TokenResponse>(text)
            return SpotifyTokens(
                accessToken = dto.accessToken,
                // リフレッシュ時に refresh_token が返らない場合は既存のものを使い続ける
                refreshToken = dto.refreshToken ?: previousRefreshToken,
                expiresAt = System.currentTimeMillis() + dto.expiresIn * 1000L,
                scope = dto.scope.orEmpty(),
            )
        }
    }

    @Serializable
    private data class TokenResponse(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600,
        val scope: String? = null,
    )

    companion object {
        private const val TOKEN_URL = "https://accounts.spotify.com/api/token"
        private const val KEY_STATE = "state"
        private const val REFRESH_MARGIN_MS = 60_000L

        /** 仕様書 §5.2 必要スコープ + App Remote SDK 用 */
        val SCOPES = listOf(
            "streaming",
            "user-read-playback-state",
            "user-modify-playback-state",
            "playlist-read-private",
            "user-library-read",
            "app-remote-control",
        )
    }
}
