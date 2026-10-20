package com.beatwalk.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.beatwalk.app.data.auth.SpotifyAuthRepository
import com.beatwalk.app.ui.BeatWalkNavHost
import com.beatwalk.app.ui.theme.BeatWalkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var auth: SpotifyAuthRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleAuthRedirect(intent)
        setContent {
            BeatWalkTheme {
                BeatWalkNavHost()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleAuthRedirect(intent)
    }

    /** OAuth コールバック beatwalk://callback?code=... を処理する（仕様書 §5.1 ステップ3） */
    private fun handleAuthRedirect(intent: Intent?) {
        val uri = intent?.data
        if (!auth.isRedirect(uri)) return
        intent?.data = null
        lifecycleScope.launch {
            auth.handleRedirect(uri!!)
                .onSuccess { auth.reportError(null) }
                .onFailure { auth.reportError(it.message ?: "Spotify ログインに失敗しました") }
        }
    }
}
