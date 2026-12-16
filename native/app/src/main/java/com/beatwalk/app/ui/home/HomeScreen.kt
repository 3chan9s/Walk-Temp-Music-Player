package com.beatwalk.app.ui.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.data.auth.AuthState
import com.beatwalk.app.data.auth.SpotifyAuthRepository
import com.beatwalk.app.domain.WalkSessionEngine
import com.beatwalk.app.ui.spotify.WarningCard
import com.beatwalk.app.ui.theme.SpotifyGreen
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

@HiltViewModel
class HomeViewModel @Inject constructor(
    auth: SpotifyAuthRepository,
    engine: WalkSessionEngine,
) : ViewModel() {
    val authState = auth.state
    val session = engine.state
}

/** S-02 ホーム: モード選択 */
@Composable
fun HomeScreen(
    onOpenBpm: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenSpotify: () -> Unit,
    onOpenCalibration: () -> Unit,
    onOpenNavigation: () -> Unit,
    onOpenHistory: () -> Unit,
    vm: HomeViewModel = hiltViewModel(),
) {
    val authState by vm.authState.collectAsStateWithLifecycle()
    val session by vm.session.collectAsStateWithLifecycle()

    // 仕様書 §8: ACTIVITY_RECOGNITION / POST_NOTIFICATIONS はアプリ初回起動時に要求
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (perms.isNotEmpty()) permissionLauncher.launch(perms.toTypedArray())
    }

    Scaffold { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("BeatWalk", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
            Text("モードを選択してください", color = MaterialTheme.colorScheme.onSurfaceVariant)

            when (val s = authState) {
                is AuthState.ReLoginRequired -> WarningCard("Spotify の再ログインが必要です（${s.reason}）。下の「Spotify 連携」から再ログインしてください。")
                AuthState.LoggedOut -> WarningCard("Spotify 未連携です。「Spotify 連携」からログインしてください。")
                else -> Unit
            }

            ModeCard(
                icon = Icons.Filled.GraphicEq,
                title = "BPM 連動",
                description = if (session.running) "計測中・${session.steps} 歩" else "歩くテンポに合わせて自動選曲・再生",
                highlight = session.running,
                onClick = onOpenBpm,
            )
            ModeCard(
                icon = Icons.Filled.Map,
                title = "ナビゲーション",
                description = "目的地と到着時刻から必要なテンポを計算して誘導",
                onClick = onOpenNavigation,
            )
            ModeCard(
                icon = Icons.Filled.Straighten,
                title = "キャリブレーション",
                description = "決めた距離を歩いて、歩幅（距離 ÷ 歩数）を計測して保存",
                onClick = onOpenCalibration,
            )
            ModeCard(
                icon = Icons.Filled.LibraryMusic,
                title = "プレイリスト・BPM 管理",
                description = "Spotify のプレイリスト取込、曲の BPM 登録・編集",
                onClick = onOpenPlaylists,
            )
            ModeCard(
                icon = Icons.Filled.History,
                title = "履歴・統計",
                description = "歩いた記録、歩いた時間・距離・テンポ、よく流れた曲",
                onClick = onOpenHistory,
            )
            ModeCard(
                icon = Icons.Filled.Link,
                title = "Spotify 連携",
                description = "ログイン状態・Spotify アプリ接続・連携解除",
                onClick = onOpenSpotify,
            )
        }
    }
}

@Composable
private fun ModeCard(
    icon: ImageVector,
    title: String,
    description: String,
    enabled: Boolean = true,
    highlight: Boolean = false,
    onClick: () -> Unit = {},
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (highlight) SpotifyGreen.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceContainer,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            Modifier.padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
