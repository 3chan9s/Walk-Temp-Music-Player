package com.beatwalk.app.ui.playlists

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.beatwalk.app.data.local.BpmSource
import com.beatwalk.app.data.local.TrackEntity
import com.beatwalk.app.data.repository.MusicRepository
import com.beatwalk.app.ui.common.BackTopBar
import com.beatwalk.app.ui.common.BpmEditDialog
import com.beatwalk.app.ui.theme.PaceYellow
import com.beatwalk.app.ui.theme.SpotifyGreen
import kotlinx.coroutines.flow.SharedFlow

@Composable
private fun MessagesToSnackbar(messages: SharedFlow<String>, host: SnackbarHostState) {
    LaunchedEffect(messages) { messages.collect { host.showSnackbar(it) } }
}

/** プレイリスト一覧（F-06） */
@Composable
fun PlaylistsScreen(
    onBack: () -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenSearch: () -> Unit,
    vm: PlaylistsViewModel = hiltViewModel(),
) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesToSnackbar(vm.messages, snackbar)

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importJson)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(vm::exportJson)
    }

    Scaffold(
        topBar = {
            BackTopBar("プレイリスト・BPM 管理", onBack) {
                IconButton(onClick = onOpenSearch) { Icon(Icons.Filled.Search, "曲を検索して追加") }
                IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/plain")) }) {
                    Icon(Icons.Filled.FileUpload, "JSON インポート")
                }
                IconButton(onClick = { exportLauncher.launch("beatwalk_bpm_database.json") }) {
                    Icon(Icons.Filled.FileDownload, "JSON エクスポート")
                }
                IconButton(onClick = { vm.sync() }, enabled = !busy) { Icon(Icons.Filled.Refresh, "Spotify と同期") }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (vm.audioFeaturesAvailable == false) {
                Text(
                    "このアプリでは Spotify Audio Features API が利用できないため、曲の BPM は手動登録または JSON インポートで管理します。",
                    style = MaterialTheme.typography.bodySmall,
                    color = PaceYellow,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            Text(
                "★ = 優先検索するプレイリスト　スイッチ = 選曲対象に含める",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            LazyColumn(Modifier.fillMaxSize()) {
                items(playlists, key = { it.playlist.id }) { summary ->
                    val p = summary.playlist
                    ListItem(
                        modifier = Modifier.clickable { onOpenPlaylist(p.id) },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
                        leadingContent = {
                            IconButton(onClick = { vm.setPreferred(p.id, !p.preferred) }) {
                                Icon(
                                    if (p.preferred) Icons.Filled.Star else Icons.Filled.StarBorder,
                                    contentDescription = "優先",
                                    tint = if (p.preferred) PaceYellow else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        },
                        headlineContent = { Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = {
                            val owner = p.ownerName?.let { "$it ・ " }.orEmpty()
                            val status = when {
                                !p.canReadItems -> "他ユーザーのプレイリストは曲を取得できません"
                                summary.trackCount == 0 && p.syncedAt == null && p.remoteTotal > 0 -> "${p.remoteTotal} 曲（未取得）"
                                else -> "BPM 登録 ${summary.bpmCount}/${summary.trackCount} 曲"
                            }
                            Text(owner + status)
                        },
                        trailingContent = { Switch(checked = p.enabled, onCheckedChange = { vm.setEnabled(p.id, it) }) },
                    )
                    HorizontalDivider()
                }
            }
        }
    }
}

/** プレイリスト詳細: 楽曲一覧と BPM 編集 */
@Composable
fun PlaylistDetailScreen(onBack: () -> Unit, vm: PlaylistDetailViewModel = hiltViewModel()) {
    val playlist by vm.playlist.collectAsStateWithLifecycle()
    val tracks by vm.tracks.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesToSnackbar(vm.messages, snackbar)
    var editing by remember { mutableStateOf<TrackEntity?>(null) }

    val canFetch = !vm.isLocalOnly && (playlist?.canReadItems ?: false)

    Scaffold(
        topBar = {
            BackTopBar(playlist?.name ?: "プレイリスト", onBack) {
                if (canFetch) {
                    IconButton(onClick = { vm.fetchTracks() }, enabled = !busy) {
                        Icon(Icons.Filled.CloudDownload, "Spotify から曲を取得")
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (tracks.isEmpty() && !busy) {
                Column(
                    Modifier.fillMaxWidth().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("曲がありません", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (canFetch) Button(onClick = { vm.fetchTracks() }) { Text("Spotify から曲を取得") }
                    if (playlist?.canReadItems == false) {
                        Text(
                            "Spotify の仕様変更（2026年2月）により、自分が所有・共同編集しているプレイリストの曲のみ取得できます。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(tracks, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        onClick = { editing = track },
                        trailing = if (vm.playlistId == MusicRepository.MANUAL_PLAYLIST_ID) {
                            { IconButton(onClick = { vm.remove(track.id) }) { Icon(Icons.Filled.Delete, "削除") } }
                        } else null,
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    editing?.let { t ->
        BpmEditDialog(
            title = "BPM を登録",
            subtitle = "${t.name} — ${t.artist}",
            initialBpm = t.bpm,
            onDismiss = { editing = null },
            onSave = { bpm -> vm.setBpm(t.id, bpm); editing = null },
        )
    }
}

/** 曲検索（GET /v1/search、Dev Mode では最大 10 件） */
@Composable
fun TrackSearchScreen(onBack: () -> Unit, vm: TrackSearchViewModel = hiltViewModel()) {
    val results by vm.results.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    MessagesToSnackbar(vm.messages, snackbar)
    var query by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf<TrackEntity?>(null) }

    Scaffold(
        topBar = { BackTopBar("曲を検索して追加", onBack) },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("曲名・アーティスト") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { vm.search(query) }),
                trailingIcon = { IconButton(onClick = { vm.search(query) }) { Icon(Icons.Filled.Search, "検索") } },
                modifier = Modifier.fillMaxWidth().padding(16.dp),
            )
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize()) {
                items(results, key = { it.id }) { track ->
                    TrackRow(
                        track = track,
                        onClick = { adding = track },
                        trailing = { Icon(Icons.Filled.Add, "追加") },
                    )
                    HorizontalDivider()
                }
            }
        }
    }

    adding?.let { t ->
        BpmEditDialog(
            title = "BPM を指定して追加",
            subtitle = "${t.name} — ${t.artist}",
            initialBpm = t.bpm,
            allowClear = false,
            onDismiss = { adding = null },
            onSave = { bpm -> if (bpm != null) vm.add(t, bpm); adding = null },
        )
    }
}

@Composable
private fun TrackRow(track: TrackEntity, onClick: () -> Unit, trailing: (@Composable () -> Unit)?) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
        headlineContent = { Text(track.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(track.artist, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AssistChip(
                    onClick = onClick,
                    label = {
                        Text(
                            track.bpm?.let { "%.0f BPM".format(it) } ?: "BPM 未登録",
                            color = when (track.bpmSource) {
                                null -> MaterialTheme.colorScheme.onSurfaceVariant
                                BpmSource.AUDIO_FEATURES -> MaterialTheme.colorScheme.secondary
                                else -> SpotifyGreen
                            },
                        )
                    },
                )
                trailing?.invoke()
            }
        },
    )
}
