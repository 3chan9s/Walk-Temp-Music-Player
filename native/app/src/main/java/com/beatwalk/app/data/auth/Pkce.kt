package com.beatwalk.app.data.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** OAuth 2.0 PKCE ヘルパー。仕様書 §5.1 ステップ1 */
object Pkce {
    private const val CHARSET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    private val random = SecureRandom()

    /** 64 文字（= 64 バイト）の code_verifier を生成 */
    fun generateVerifier(length: Int = 64): String =
        buildString(length) { repeat(length) { append(CHARSET[random.nextInt(CHARSET.length)]) } }

    /** code_challenge = BASE64URL(SHA-256(verifier))（パディングなし） */
    fun challenge(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun generateState(): String = generateVerifier(16)
}
