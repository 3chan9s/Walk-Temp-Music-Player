package com.beatwalk.app.data.remote

import com.beatwalk.app.data.auth.SpotifyAuthRepository
import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject
import javax.inject.Provider

/** 各リクエストに Bearer トークンを付与する（期限前なら自動リフレッシュ） */
class AuthInterceptor @Inject constructor(
    private val auth: Provider<SpotifyAuthRepository>,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = runBlocking { auth.get().validAccessToken() }
        val request = chain.request().newBuilder().apply {
            if (token != null) header("Authorization", "Bearer $token")
        }.build()
        return chain.proceed(request)
    }
}

/** 401 を受けたら1回だけトークンをリフレッシュして再送する。仕様書 §9 Spotify認証エラー */
class TokenAuthenticator @Inject constructor(
    private val auth: Provider<SpotifyAuthRepository>,
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.priorResponse != null) return null
        val stale = response.request.header("Authorization")?.removePrefix("Bearer ")
        val fresh = runBlocking { auth.get().refresh(stale) } ?: return null
        return response.request.newBuilder().header("Authorization", "Bearer $fresh").build()
    }
}

/** 429 を受けたら Retry-After ヘッダーに従って待機後リトライする。仕様書 §9 Spotify Rate Limit */
class RateLimitInterceptor @Inject constructor() : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        var response = chain.proceed(chain.request())
        var attempt = 0
        while (response.code == 429 && attempt < MAX_RETRIES) {
            val waitSeconds = response.header("Retry-After")?.toLongOrNull() ?: DEFAULT_WAIT_SECONDS
            response.close()
            Thread.sleep(waitSeconds.coerceIn(1, MAX_WAIT_SECONDS) * 1000)
            attempt++
            response = chain.proceed(chain.request())
        }
        return response
    }

    private companion object {
        const val MAX_RETRIES = 3
        const val DEFAULT_WAIT_SECONDS = 2L
        const val MAX_WAIT_SECONDS = 30L
    }
}
