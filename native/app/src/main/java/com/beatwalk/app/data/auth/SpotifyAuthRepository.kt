package com.beatwalk.app.data.auth

import android.content.Context
import android.net.Uri
import com.beatwalk.app.BuildConfig
import com.beatwalk.app.di.PlainHttpClient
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
 * OAuth 2.0 Authorization Code + PKCE フロー。仕様書 §5.1
 * クライアントシークレットは使わず、トークンは [TokenStore] に暗号化保存する。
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

    /** ステップ1-2: PKCE を生成し、accounts.spotify.com/authorize の URL を返す */
    fun buildAuthorizeUri(): Uri {
        val verifier = Pkce.generateVerifier()
        val stateParam = Pkce.generateState()
        pendingPrefs.edit().putString(KEY_VERIFIER, verifier).putString(KEY_STATE, stateParam).apply()
        return Uri.parse(AUTHORIZE_URL).buildUpon()
            .appendQueryParameter("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
            .appendQueryParameter("response_type", "code")
            .appendQueryParameter("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
            .appendQueryParameter("code_challenge_method", "S256")
            .appendQueryParameter("code_challenge", Pkce.challenge(verifier))
            .appendQueryParameter("state", stateParam)
            .appendQueryParameter("scope", SCOPES.joinToString(" "))
            .build()
    }

    fun isRedirect(uri: Uri?): Boolean =
        uri != null && uri.toString().startsWith(BuildConfig.SPOTIFY_REDIRECT_URI)

    /** ステップ3-4: beatwalk://callback を受け取り、code をトークンに交換する */
    suspend fun handleRedirect(uri: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            uri.getQueryParameter("error")?.let { throw SpotifyAuthException("認可が拒否されました: $it") }
            val code = uri.getQueryParameter("code") ?: throw SpotifyAuthException("認可コードがありません")
            val expectedState = pendingPrefs.getString(KEY_STATE, null)
            if (expectedState == null || expectedState != uri.getQueryParameter("state")) {
                throw SpotifyAuthException("state が一致しません。もう一度ログインしてください")
            }
            val verifier = pendingPrefs.getString(KEY_VERIFIER, null)
                ?: throw SpotifyAuthException("code_verifier が見つかりません")
            val body = FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", BuildConfig.SPOTIFY_REDIRECT_URI)
                .add("client_id", BuildConfig.SPOTIFY_CLIENT_ID)
                .add("code_verifier", verifier)
                .build()
            val tokens = requestToken(body, previousRefreshToken = null)
            pendingPrefs.edit().clear().apply()
            persist(tokens)
            _state.value = AuthState.LoggedIn
        }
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
            requireReLogin("リフレッシュトークンがありません")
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
        private const val AUTHORIZE_URL = "https://accounts.spotify.com/authorize"
        private const val TOKEN_URL = "https://accounts.spotify.com/api/token"
        private const val KEY_VERIFIER = "verifier"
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
