package com.beatwalk.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import com.beatwalk.app.ui.BeatWalkNavHost
import com.beatwalk.app.ui.theme.BeatWalkTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // アプリは常にダークテーマなので、システムバーのアイコンも常に明るい色にする
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            BeatWalkTheme {
                // Surface で背景色と文字色（onBackground）を全画面に適用する
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    BeatWalkNavHost()
                }
            }
        }
    }
}
