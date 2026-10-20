package com.beatwalk.app.ui.spotify

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.beatwalk.app.BuildConfig
import com.beatwalk.app.data.auth.AuthState
import com.beatwalk.app.data.auth.SpotifyAuthRepository
import com.beatwalk.app.data.remote.SpotifyWebApi
import com.beatwalk.app.data.spotify.RemoteState
import com.beatwalk.app.data.spotify.SpotifyPlayerController
import com.beatwalk.app.domain.WalkSessionEngine
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.common.toUserMessage
import com.beatwalk.app.ui.theme.PaceRed
import com.beatwalk.app.ui.theme.SpotifyGreen
import com.spotify.sdk.android.auth.AuthorizationClient
import com.spotify.sdk.android.auth.AuthorizationResponse
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest
import javax.inject.Inject

/** S-09 Spotify 連携: ログイン・スコープ承認・連携解除（F-05） */
@HiltViewModel
class SpotifyLinkViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val auth: SpotifyAuthRepository,
    private val player: SpotifyPlayerController,
    private val api: SpotifyWebApi,
    private val engine: WalkSessionEngine,
) : ViewModel() {
    val authState = auth.state
    val authError = auth.lastError
    val remoteState = player.state
    val isConfigured = auth.isConfigured
    val isSpotifyInstalled get() = player.isSpotifyInstalled

    /** このビルドの署名証明書 SHA1（Developer Dashboard の Android packages に登録する値） */
    val signingSha1: String by lazy {
        runCatching {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                    .signingInfo?.apkContentsSigners
            } else {
                pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES).signatures
            }
            val cert = signatures?.firstOrNull() ?: return@runCatching "不明"
            MessageDigest.getInstance("SHA-1").digest(cert.toByteArray())
                .joinToString(":") { "%02X".format(it) }
        }.getOrDefault("不明")
    }

    private val _profileName = MutableStateFlow<String?>(null)
    val profileName: StateFlow<String?> = _profileName

    init {
        viewModelScope.launch {
            if (auth.state.value == AuthState.Unknown) auth.initialize()
            auth.state.collect { if (it == AuthState.LoggedIn) loadProfile() else _profileName.value = null }
        }
    }

    fun authorizationRequest() = auth.buildAuthorizationRequest()

    fun onAuthorizationResult(response: AuthorizationResponse) {
        viewModelScope.launch {
            auth.handleAuthorizationResponse(response)
                .onSuccess { auth.reportError(null) }
                .onFailure { auth.reportError(it.message ?: "Spotify ログインに失敗しました") }
        }
    }

    private suspend fun loadProfile() {
        runCatching { api.me() }
            .onSuccess { _profileName.value = it.displayName ?: it.id }
            .onFailure { auth.reportError(it.toUserMessage()) }
    }

    fun connectRemote() {
        viewModelScope.launch { runCatching { player.ensureConnected() } }
    }

    fun logout() {
        engine.stop()
        player.disconnect()
        auth.logout()
    }
}

@Composable
fun SpotifyLinkScreen(
    onboarding: Boolean,
    onContinue: () -> Unit,
    vm: SpotifyLinkViewModel = hiltViewModel(),
) {
    val activity = LocalActivity.current
    // Spotify Auth Library のログイン画面（Spotify アプリ or ブラウザ）を起動し、結果を受け取る
    val loginLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.onAuthorizationResult(AuthorizationClient.getResponse(result.resultCode, result.data))
    }
    val authState by vm.authState.collectAsStateWithLifecycle()
    val authError by vm.authError.collectAsStateWithLifecycle()
    val remoteState by vm.remoteState.collectAsStateWithLifecycle()
    val profileName by vm.profileName.collectAsStateWithLifecycle()
    val loggedIn = authState == AuthState.LoggedIn

    // ログイン完了したら App Remote 接続も試みる（初回は Spotify アプリの認可画面が出る）
    LaunchedEffect(loggedIn) { if (loggedIn && remoteState !is RemoteState.Connected) vm.connectRemote() }

    Scaffold(
        topBar = { if (!onboarding) BackTopBar("Spotify 連携", onBack = onContinue) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (onboarding) {
                Text("Spotify と連携", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Text(
                    "BeatWalk は歩くテンポに合わせて Spotify の曲を選んで再生します。Spotify Premium アカウントが必要です。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!vm.isConfigured) {
                WarningCard("Client ID が未設定です。native/local.properties に spotify.clientId=... を設定してビルドし直してください。")
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusRow(
                        ok = loggedIn,
                        title = "Spotify アカウント（Auth Library / PKCE）",
                        detail = when (val s = authState) {
                            AuthState.LoggedIn -> profileName?.let { "$it としてログイン中" } ?: "ログイン済み"
                            is AuthState.ReLoginRequired -> "再ログインが必要です: ${s.reason}"
                            else -> "未ログイン"
                        },
                    )
                    StatusRow(
                        ok = remoteState is RemoteState.Connected,
                        loading = remoteState is RemoteState.Connecting,
                        error = remoteState is RemoteState.Error,
                        title = "Spotify アプリ（App Remote SDK）",
                        detail = when (val s = remoteState) {
                            RemoteState.Connected -> "接続済み・再生制御が可能です"
                            RemoteState.Connecting -> "接続中…"
                            is RemoteState.Error -> s.message
                            RemoteState.Disconnected ->
                                if (vm.isSpotifyInstalled) "未接続" else "Spotify アプリがインストールされていません"
                        },
                    )
                }
            }

            authError?.let { WarningCard(it) }

            if (!loggedIn) {
                Button(
                    enabled = vm.isConfigured,
                    onClick = {
                        activity?.let {
                            loginLauncher.launch(AuthorizationClient.createLoginActivityIntent(it, vm.authorizationRequest()))
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Spotify でログイン") }
                Text(
                    if (vm.isSpotifyInstalled) {
                        "この端末の Spotify アプリでログインします（メールアドレスの入力は不要です）"
                    } else {
                        "Spotify アプリが見つからないためブラウザでログインします。うまく進まない場合は Spotify アプリをインストールしてください"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                if (remoteState !is RemoteState.Connected) {
                    OutlinedButton(onClick = vm::connectRemote, modifier = Modifier.fillMaxWidth()) {
                        Text("Spotify アプリに接続")
                    }
                }
                if (onboarding) {
                    Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text("はじめる") }
                }
                TextButton(onClick = vm::logout, modifier = Modifier.fillMaxWidth()) {
                    Text("連携を解除", color = PaceRed)
                }
            }
            if (onboarding && !loggedIn) {
                TextButton(onClick = onContinue, modifier = Modifier.fillMaxWidth()) { Text("あとで設定する") }
            }

            Text("承認されるスコープ", style = MaterialTheme.typography.titleSmall)
            Text(
                SpotifyAuthRepository.SCOPES.joinToString("\n") { "• $it" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "Redirect URI: ${BuildConfig.SPOTIFY_REDIRECT_URI}\nパッケージ名: ${BuildConfig.APPLICATION_ID}\nSHA1: ${vm.signingSha1}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusRow(ok: Boolean, title: String, detail: String, loading: Boolean = false, error: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
            loading -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
            else -> {
                val (icon: ImageVector, tint) = when {
                    ok -> Icons.Filled.CheckCircle to SpotifyGreen
                    error -> Icons.Filled.ErrorOutline to PaceRed
                    else -> Icons.Filled.RadioButtonUnchecked to MaterialTheme.colorScheme.onSurfaceVariant
                }
                Icon(icon, contentDescription = null, tint = tint)
            }
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun WarningCard(text: String) {
    Card(colors = CardDefaults.cardColors(containerColor = PaceRed.copy(alpha = 0.15f))) {
        Text(text, Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
    }
}
