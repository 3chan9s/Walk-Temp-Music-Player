package com.beatwalk.app.data.auth

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PkceTest {
    @Test
    fun `verifier is 64 chars of allowed charset`() {
        val v = Pkce.generateVerifier()
        assertEquals(64, v.length)
        assertTrue(v.all { it.isLetterOrDigit() || it in "-._~" })
    }

    @Test
    fun `challenge is base64url sha256 without padding`() {
        // 期待値は Node.js crypto（sha256 → base64url）で独立に算出
        assertEquals(
            "DRpPDcJ2-rPH02XavN3fjnQYohrpfAfBzre3krOtmbY",
            Pkce.challenge("dBjftJeZ4CVP-mJ92K1ikVjjyoyzjzq"),
        )
    }
}
