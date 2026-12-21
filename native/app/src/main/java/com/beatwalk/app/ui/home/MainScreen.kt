package com.beatwalk.app.ui.home

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.data.auth.AuthState
import com.beatwalk.app.ui.bpm.BpmScreen
import com.beatwalk.app.ui.nav.GoogleMapsKeyDialog
import com.beatwalk.app.ui.nav.GoogleMapsKeyViewModel
import com.beatwalk.app.ui.nav.NavSetupScreen
import com.beatwalk.app.ui.spotify.WarningCard

/** メイン画面のタブ */
enum class MainTab(val label: String) { BPM("BPM 連動"), NAV("ナビ") }

/**
 * アプリを開いたときの画面。上にアプリ名、左上に設定、その下で「BPM 連動」と「ナビ」を切り替える。
 * 最初は BPM 連動を出す
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    onOpenSettings: () -> Unit,
    onOpenPlaylists: () -> Unit,
    onOpenSpotify: () -> Unit,
    onNavStarted: () -> Unit,
    vm: HomeViewModel = hiltViewModel(),
    googleVm: GoogleMapsKeyViewModel = hiltViewModel(),
) {
    val authState by vm.authState.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(MainTab.BPM) }
    var googleDialog by remember { mutableStateOf(false) }
    val googleOn = googleVm.key.collectAsStateWithLifecycle().value != null
    if (googleDialog) GoogleMapsKeyDialog(onDismiss = { googleDialog = false })

    // 仕様書 §8: ACTIVITY_RECOGNITION / POST_NOTIFICATIONS はアプリ初回起動時に要求
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
    LaunchedEffect(Unit) {
        val perms = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) add(Manifest.permission.ACTIVITY_RECOGNITION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (perms.isNotEmpty()) permissionLauncher.launch(perms.toTypedArray())
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text("BeatWalk", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "設定") }
                },
                actions = {
                    // 右上: 今のタブでよく使うもの
                    when (tab) {
                        MainTab.BPM -> IconButton(onClick = onOpenPlaylists) {
                            Icon(Icons.Filled.LibraryMusic, contentDescription = "プレイリスト管理")
                        }
                        MainTab.NAV -> TextButton(onClick = { googleDialog = true }) {
                            Text(if (googleOn) "Google: 使用中" else "Google")
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            SingleChoiceSegmentedButtonRow(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            ) {
                MainTab.entries.forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = tab == t,
                        onClick = { tab = t },
                        shape = SegmentedButtonDefaults.itemShape(i, MainTab.entries.size),
                        icon = {
                            Icon(
                                if (t == MainTab.BPM) Icons.Filled.GraphicEq else Icons.Filled.Map,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                        },
                    ) { Text(t.label) }
                }
            }
            when (val s = authState) {
                is AuthState.ReLoginRequired -> SpotifyWarning("Spotify の再ログインが必要です（${s.reason}）", onOpenSpotify)
                AuthState.LoggedOut -> SpotifyWarning("Spotify 未連携です", onOpenSpotify)
                else -> Unit
            }
            Column(Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    MainTab.BPM -> BpmScreen(onBack = {}, onOpenPlaylists = onOpenPlaylists, embedded = true)
                    MainTab.NAV -> NavSetupScreen(onBack = { tab = MainTab.BPM }, onStarted = onNavStarted, embedded = true)
                }
            }
        }
    }
}

@Composable
private fun SpotifyWarning(text: String, onOpenSpotify: () -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
        WarningCard("$text。左上の設定 →「Spotify 連携」からログインしてください。")
        TextButton(onClick = onOpenSpotify, modifier = Modifier.align(Alignment.End)) { Text("Spotify 連携を開く") }
    }
}

/** 中の画面に、外側の Scaffold と重ねて余白を付けさせないための空の inset */
val NoInsets = WindowInsets(0, 0, 0, 0)
